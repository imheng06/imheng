import { DurableObject } from 'cloudflare:workers';
import { page } from './page.js';
import { INSTRUCTIONS, TOOLS, wrongInput } from './tools.js';

/**
 * Passes messages between Claude and one phone, and keeps nothing: Claude reaches it as a custom connector at
 * /mcp/<key>, the phone holds a WebSocket at /phone/<key>. The key is made by the phone. The first phone that connects
 * owns this relay; every other key is refused.
 *
 * Without any library, because Cloudflare's free plan allows only 10 ms of computing for each request.
 */
export default {
  async fetch(request, env, ctx) {
    const { pathname, host } = new URL(request.url);
    const [, route, key = ''] = pathname.split('/');
    const phone = env.PHONE.get(env.PHONE.idFromName('phone'));
    if (route === '') return page(host, await phone.isTaken());
    if (key.length >= 32 && route === 'phone') return phone.fetch(request);
    if (key.length >= 32 && route === 'mcp' && (await phone.isOwner(key))) return connector(request, ctx, phone);
    return new Response('Not found\n', { status: 404 });
  },
};

// Claude's side: the Model Context Protocol over HTTP, without sessions.

/** Versions of the protocol that work the same way here. Claude and the relay agree on one of them. */
const VERSIONS = ['2025-11-25', '2025-06-18', '2025-03-26'];

/** Shows Claude's side during a long wait that the call is still going on. */
const KEEP_ALIVE_MS = 10_000;

async function connector(request, ctx, phone) {
  if (request.method !== 'POST') return new Response(null, { status: 405, headers: { allow: 'POST' } });
  let message;
  try {
    message = await request.json();
  } catch {
    return Response.json(failure(null, -32700, 'Not JSON'), { status: 400 });
  }
  const { id, method, params = {} } = message ?? {};
  if (id === undefined || !method) return new Response(null, { status: 202 }); // Only news, not a question.
  if (method === 'tools/call') return toolCall(request, ctx, phone, id, params);
  const result = {
    initialize: () => ({
      protocolVersion: VERSIONS.includes(params.protocolVersion) ? params.protocolVersion : VERSIONS[0],
      capabilities: { tools: {} },
      serverInfo: { name: 'screen-coach', title: 'Screen Coach', version: '3.0.0' },
      instructions: INSTRUCTIONS,
    }),
    ping: () => ({}),
    'tools/list': () => ({ tools: TOOLS }),
  }[method]?.();
  return Response.json(result ? success(id, result) : failure(id, -32601, `Unknown method: ${method}`));
}

function toolCall(request, ctx, phone, id, { name, arguments: args = {} }) {
  const call = crypto.randomUUID();
  const reply = async () => {
    const wrong = wrongInput(name, args);
    const { text, images = [], error } = wrong ? { error: wrong } : await phone.ask(call, name, args);
    const content = images.map((i) => ({ type: 'image', data: i.data, mimeType: 'image/jpeg' }));
    if (error || text) content.push({ type: 'text', text: error ?? text });
    return JSON.stringify(success(id, { content, isError: Boolean(error) }));
  };
  if (!request.headers.get('accept')?.includes('text/event-stream')) {
    return reply().then((json) => new Response(json, { headers: { 'content-type': 'application/json' } }));
  }

  // Claude's side went away, so the phone need not listen for it any longer.
  request.signal.addEventListener('abort', () => ctx.waitUntil(phone.cancel(call)));
  const { readable, writable } = new IdentityTransformStream();
  const writer = writable.getWriter();
  const write = (line) => writer.write(new TextEncoder().encode(`${line}\n\n`)).catch(() => {});
  const keepAlive = setInterval(() => write(': still waiting'), KEEP_ALIVE_MS);
  ctx.waitUntil(reply().then((json) => write(`event: message\ndata: ${json}`)).finally(() => {
    clearInterval(keepAlive);
    return writer.close().catch(() => {});
  }));
  return new Response(readable, { headers: { 'content-type': 'text/event-stream', 'cache-control': 'no-store' } });
}

const success = (id, result) => ({ jsonrpc: '2.0', id, result });
const failure = (id, code, message) => ({ jsonrpc: '2.0', id, error: { code, message } });

// The phone's side.

/** Claude waits 60 seconds for an answer. The phone lets the user talk for up to 55, and asks for up to 20 before a serious tap. */
const PATIENCE_MS = { talk: 57_000, other: 45_000 };

/** A phone that changes from Wi-Fi to mobile data is away for a moment. */
const COMING_BACK_MS = 8_000;

export class Phone extends DurableObject {
  /** Questions that the phone has not answered yet. */
  waiting = new Map();
  /** Calls that wait for the phone to connect. */
  arrivals = new Set();

  async fetch(request) {
    if (request.headers.get('Upgrade') !== 'websocket') return new Response('Expected a WebSocket\n', { status: 426 });
    const mine = await hash(new URL(request.url).pathname.split('/')[2]);
    const owner = await this.ctx.storage.get('owner');
    if (!owner) await this.ctx.storage.put('owner', mine);
    else if (owner !== mine) return new Response('This relay belongs to another phone\n', { status: 403 });

    const { 0: client, 1: server } = new WebSocketPair();
    for (const old of this.ctx.getWebSockets()) old.close(1000, 'replaced by a newer connection');
    // Lets this object sleep while nothing happens, although the phone stays connected.
    this.ctx.acceptWebSocket(server);
    for (const arrived of [...this.arrivals]) arrived();
    return new Response(null, { status: 101, webSocket: client });
  }

  async isTaken() {
    return Boolean(await this.ctx.storage.get('owner'));
  }

  async isOwner(key) {
    return (await this.ctx.storage.get('owner')) === (await hash(key));
  }

  /** Asks the phone. Resolves to { text?, images?, error? } and never rejects. */
  async ask(id, tool, args) {
    const end = Date.now() + (PATIENCE_MS[tool] ?? PATIENCE_MS.other);
    if (!this.connected()) await this.arrival();
    const socket = this.connected();
    if (!socket) return { error: 'The phone is not connected. The user has to open Screen Coach and tap Start.' };
    return new Promise((resolve) => {
      const done = (answer) => {
        clearTimeout(timer);
        this.waiting.delete(id);
        resolve(answer);
      };
      const timer = setTimeout(() => this.cancel(id, 'The phone did not answer in time. Try once more.'), end - Date.now());
      this.waiting.set(id, done);
      socket.send(JSON.stringify({ id, tool, args }));
    });
  }

  /** The phone keeps what the user has said in the meantime for Claude's next call. */
  cancel(id, error = 'Cancelled.') {
    this.waiting.get(id)?.({ error });
    this.connected()?.send(JSON.stringify({ cancel: id }));
  }

  connected() {
    return this.ctx.getWebSockets().find((s) => s.readyState === WebSocket.OPEN);
  }

  arrival() {
    return new Promise((resolve) => {
      const done = () => {
        clearTimeout(timer);
        this.arrivals.delete(done);
        resolve();
      };
      const timer = setTimeout(done, COMING_BACK_MS);
      this.arrivals.add(done);
    });
  }

  webSocketMessage(socket, message) {
    let answer;
    try {
      answer = JSON.parse(message);
    } catch {
      return;
    }
    this.waiting.get(answer.id)?.(answer);
  }

  webSocketClose(closed) {
    if (this.ctx.getWebSockets().some((s) => s !== closed && s.readyState === WebSocket.OPEN)) return;
    for (const done of [...this.waiting.values()]) done({ error: 'The phone lost its connection for a moment. Try once more.' });
  }
}

async function hash(key) {
  const bytes = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(key));
  return [...new Uint8Array(bytes)].map((b) => b.toString(16).padStart(2, '0')).join('');
}
