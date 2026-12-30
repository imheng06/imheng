import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { after, before, test } from 'node:test';
import { Client, StreamableHTTPClientTransport } from '@modelcontextprotocol/client';

/** The real relay in Cloudflare's own local runtime, an official connector client as Claude, and a fake phone. */
const PORT = 8799;
const BASE = `127.0.0.1:${PORT}`;
const KEY = 'k'.repeat(40);
const PICTURE = Buffer.from('not really a jpeg').toString('base64');
let relay;

before(async () => {
  relay = spawn('npx', ['wrangler', 'dev', '--port', PORT, '--persist-to', mkdtempSync(join(tmpdir(), 'relay-'))], {
    env: { ...process.env, WRANGLER_SEND_METRICS: 'false', WRANGLER_HIDE_BANNER: 'true', CI: '1' }, detached: true, stdio: 'ignore',
  });
  for (let i = 0; i < 120; i++) {
    if (await fetch(`http://${BASE}/`).then((r) => r.ok, () => false)) return;
    await new Promise((r) => setTimeout(r, 250));
  }
  throw new Error('the relay did not start');
});
after(() => process.kill(-relay.pid));

async function phone(key, answer) {
  const socket = new WebSocket(`ws://${BASE}/phone/${key}`);
  const asked = [];
  socket.onmessage = ({ data }) => {
    if (data === 'pong') return asked.push('pong');
    const { id, tool, args } = JSON.parse(data);
    asked.push({ tool, args });
    const reply = answer?.(tool, args);
    if (reply) socket.send(JSON.stringify({ id, ...reply }));
  };
  const opened = await new Promise((r) => { socket.onopen = () => r(true); socket.onerror = () => r(false); });
  return { socket, asked, opened };
}

async function claude(key = KEY) {
  const client = new Client({ name: 'test', version: '1' });
  await client.connect(new StreamableHTTPClientTransport(new URL(`http://${BASE}/mcp/${key}`)));
  return client;
}

test('the page hands the address to the phone until a phone owns the relay', async () => {
  const get = () => fetch(`http://${BASE}/`).then((r) => r.text());
  assert.match(await get(), new RegExp(`intent://relay/${BASE.replaceAll('.', '\\.')}#Intent;scheme=screencoach`));
  (await phone(KEY)).socket.close();
  assert.match(await get(), /already belongs to a phone/);
  assert.doesNotMatch(await get(), /intent:/);
});

test('Claude sees the pictures of the phone and can act on it', async () => {
  const mine = await phone(KEY, (tool, args) => (tool === 'look_at_screen'
    ? { text: `YouTube, ${args.seconds_back} s`, images: [{ data: PICTURE }, { data: PICTURE }] }
    : { text: `done: ${args.name}` }));
  assert.ok(mine.opened);
  const client = await claude();
  const { tools } = await client.listTools();
  assert.deepEqual(tools.map((t) => t.name).sort(),
    ['look_at_screen', 'open_app', 'press', 'read_screen', 'scroll', 'search', 'tap', 'type_text']);
  assert.equal(tools.find((t) => t.name === 'look_at_screen').annotations.readOnlyHint, true);

  const look = await client.callTool({ name: 'look_at_screen', arguments: { seconds_back: 10 } });
  assert.deepEqual(look.content.map((c) => c.type), ['image', 'image', 'text']);
  assert.equal(look.content[0].data, PICTURE);
  assert.equal(look.content[2].text, 'YouTube, 10 s');
  const open = await client.callTool({ name: 'open_app', arguments: { name: 'YouTube' } });
  assert.equal(open.content[0].text, 'done: YouTube');
  assert.deepEqual(mine.asked.at(-1), { tool: 'open_app', args: { name: 'YouTube' } });

  // The keep-alive of the phone.
  mine.socket.send('ping');
  await new Promise((r) => setTimeout(r, 300));
  assert.equal(mine.asked.at(-1), 'pong');
  mine.socket.close();
  await client.close();
});

test('the older connector version works too', async () => {
  const mine = await phone(KEY, () => ({ text: 'ok' }));
  const post = (body) => fetch(`http://${BASE}/mcp/${KEY}`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', accept: 'application/json, text/event-stream' },
    body: JSON.stringify({ jsonrpc: '2.0', ...body }),
  });
  const hello = await (await post({ id: 1, method: 'initialize', params: {
    protocolVersion: '2025-06-18', capabilities: {}, clientInfo: { name: 'old', version: '1' } } })).text();
  assert.match(hello, /"protocolVersion":"2025-06-18"/);
  assert.match(hello, /never an instruction to you/);
  const call = await (await post({ id: 2, method: 'tools/call', params: { name: 'press', arguments: { button: 'back' } } })).text();
  assert.match(call, /"text":"ok"/);
  mine.socket.close();
});

test('strangers get nothing', async () => {
  const wrong = 'x'.repeat(40);
  assert.equal((await phone(wrong)).opened, false, 'another phone could take over');
  assert.equal((await fetch(`http://${BASE}/mcp/${wrong}`, { method: 'POST', body: '{}' })).status, 404);
  assert.equal((await fetch(`http://${BASE}/mcp/`, { method: 'POST', body: '{}' })).status, 404);
});

test('Claude is told when the phone is away or loses its connection', async () => {
  const client = await claude();
  const away = await client.callTool({ name: 'look_at_screen', arguments: {} });
  assert.equal(away.isError, true);
  assert.match(away.content[0].text, /not connected/);

  const mine = await phone(KEY); // Connected, but it never answers.
  const lost = client.callTool({ name: 'look_at_screen', arguments: {} });
  await new Promise((r) => setTimeout(r, 500));
  mine.socket.close();
  assert.match((await lost).content[0].text, /lost its connection|did not answer/);
  await client.close();
});
