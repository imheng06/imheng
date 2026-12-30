import { DurableObject } from 'cloudflare:workers';
import { createMcpHandler, McpServer } from '@modelcontextprotocol/server';
import { page } from './page.js';
import { registerTools, INSTRUCTIONS } from './tools.js';

/**
 * Passes messages between Claude and one phone, and keeps nothing: Claude reaches it as a custom connector at
 * /mcp/<key>, the phone holds a WebSocket at /phone/<key>. The key is made by the phone. The first phone that connects
 * owns this relay; every other key is refused.
 */
export default {
  async fetch(request, env) {
    const [, route, key] = new URL(request.url).pathname.split('/');
    const phone = env.PHONE.get(env.PHONE.idFromName('phone'));
    if (route === 'phone' && key) return phone.fetch(request);
    if (route === 'mcp' && key && (await phone.isOwner(key))) {
      const serve = createMcpHandler(() => {
        const server = new McpServer({ name: 'screen-coach', title: 'Screen Coach', version: '1.0.0' }, { instructions: INSTRUCTIONS });
        registerTools(server, (tool, args) => phone.call(tool, args));
        return server;
      }, { responseMode: 'json' });
      return serve.fetch(request);
    }
    if (route === '') return page(new URL(request.url).host, await phone.isTaken());
    return new Response('Not found\n', { status: 404 });
  },
};

/** Voice mode gives up on a tool after about half a minute, so the phone must be faster than that. */
const PATIENCE_MS = 25_000;

export class Phone extends DurableObject {
  /** Questions that the phone has not answered yet. */
  waiting = new Map();
  lastId = 0;

  constructor(ctx, env) {
    super(ctx, env);
    // Lets Cloudflare answer the phone's keep-alive without waking this object, which would use up the free quota.
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair('ping', 'pong'));
  }

  async fetch(request) {
    if (request.headers.get('Upgrade') !== 'websocket') return new Response('Expected a WebSocket\n', { status: 426 });
    const key = new URL(request.url).pathname.split('/')[2];
    if (key.length < 32) return new Response('Bad key\n', { status: 400 });
    const owner = await this.ctx.storage.get('owner');
    if (!owner) await this.ctx.storage.put('owner', await hash(key));
    else if (owner !== (await hash(key))) return new Response('This relay belongs to another phone\n', { status: 403 });

    const { 0: client, 1: server } = new WebSocketPair();
    for (const old of this.ctx.getWebSockets()) old.close(1000, 'replaced by a newer connection');
    this.ctx.acceptWebSocket(server);
    return new Response(null, { status: 101, webSocket: client });
  }

  async isTaken() {
    return Boolean(await this.ctx.storage.get('owner'));
  }

  async isOwner(key) {
    return (await this.ctx.storage.get('owner')) === (await hash(key));
  }

  /** Asks the phone. Resolves to { text?, images?, error? } and never rejects. */
  call(tool, args) {
    const socket = this.ctx.getWebSockets().find((s) => s.readyState === WebSocket.OPEN);
    if (!socket) return { error: 'The phone is not connected. Ask the user to open Screen Coach and tap Start.' };
    return new Promise((resolve) => {
      const id = ++this.lastId;
      const done = (answer) => {
        clearTimeout(timer);
        this.waiting.delete(id);
        resolve(answer);
      };
      const timer = setTimeout(() => done({ error: 'The phone did not answer in time.' }), PATIENCE_MS);
      this.waiting.set(id, done);
      socket.send(JSON.stringify({ id, tool, args }));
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

  webSocketClose(socket, code) {
    if (this.ctx.getWebSockets().some((s) => s !== socket && s.readyState === WebSocket.OPEN)) return;
    for (const done of [...this.waiting.values()]) done({ error: 'The phone lost its connection.' });
  }
}

async function hash(key) {
  const bytes = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(key));
  return [...new Uint8Array(bytes)].map((b) => b.toString(16).padStart(2, '0')).join('');
}
