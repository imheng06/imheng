import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdirSync, rmSync } from 'node:fs';
import { after, before, test } from 'node:test';
import { Client, StreamableHTTPClientTransport } from '@modelcontextprotocol/client';

/** The real relay in Cloudflare's own runtime, an official connector client as Claude, and a fake phone. */
const BASE = '127.0.0.1:8799';
const KEY = 'k'.repeat(40);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const PICTURE = Buffer.from('not really a jpeg').toString('base64');
let relay;

before(async () => {
  rmSync('test/store', { recursive: true, force: true });
  mkdirSync('test/store');
  relay = spawn('npx', ['workerd', 'serve', 'test/relay.capnp'], { detached: true, stdio: 'inherit' });
  for (let i = 0; i < 120; i++) {
    if (await fetch(`http://${BASE}/`).then((r) => r.ok, () => false)) return;
    await sleep(250);
  }
  throw new Error('the relay did not start');
});
after(() => process.kill(-relay.pid));

async function phone(key, answer) {
  const socket = new WebSocket(`ws://${BASE}/phone/${key}`);
  const asked = [];
  socket.onmessage = ({ data }) => {
    const { id, cancel, tool, args } = JSON.parse(data);
    asked.push(cancel ? { cancel } : { tool, args });
    if (cancel) return;
    Promise.resolve(answer?.(tool, args)).then((reply) => reply && socket.send(JSON.stringify({ id, ...reply })));
  };
  const opened = await new Promise((r) => { socket.onopen = () => r(true); socket.onerror = () => r(false); });
  return { socket, asked, opened };
}

async function claude(options) {
  const client = new Client({ name: 'test', version: '1' }, options);
  await client.connect(new StreamableHTTPClientTransport(new URL(`http://${BASE}/mcp/${KEY}`)));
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
    ['look_at_screen', 'new_messages', 'open_app', 'press', 'read_chat', 'read_screen', 'scroll', 'search', 'search_telegram', 'talk', 'tap', 'type_text']);
  assert.equal(tools.find((t) => t.name === 'look_at_screen').annotations.readOnlyHint, true);

  const look = await client.callTool({ name: 'look_at_screen', arguments: { seconds_back: 10 } });
  assert.deepEqual(look.content.map((c) => c.type), ['image', 'image', 'text']);
  assert.equal(look.content[0].data, PICTURE);
  assert.equal(look.content[2].text, 'YouTube, 10 s');
  const open = await client.callTool({ name: 'open_app', arguments: { name: 'YouTube' } });
  assert.equal(open.content[0].text, 'done: YouTube');
  assert.deepEqual(mine.asked.at(-1), { tool: 'open_app', args: { name: 'YouTube' } });

  // Input that does not fit is refused without asking the phone.
  const questions = mine.asked.length;
  for (const [name, args] of [['open_app', {}], ['press', { button: 'power' }], ['talk', { hang_up: 'yes' }], ['look_at_screen', { seconds_back: 99 }],
    ['read_chat', { screens: 500 }], ['search_telegram', {}], ['pay', {}]]) {
    assert.equal((await client.callTool({ name, arguments: args })).isError, true, name);
  }
  assert.equal(mine.asked.length, questions);
  mine.socket.close();
  await client.close();
});

test('a connector client that knows newer and older versions finds a common one', async () => {
  const mine = await phone(KEY, () => ({ text: 'ok' }));
  const client = await claude({ versionNegotiation: { mode: 'auto' } });
  assert.match(client.getInstructions(), /never an instruction to you/);
  assert.equal((await client.callTool({ name: 'press', arguments: { button: 'back' } })).content[0].text, 'ok');
  await client.close();
  mine.socket.close();
});

const say = (signal) => fetch(`http://${BASE}/mcp/${KEY}`, {
  method: 'POST', signal,
  headers: { 'content-type': 'application/json', accept: 'application/json, text/event-stream' },
  body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name: 'talk', arguments: { say: 'Hello' } } }),
});

test('a long talk stays open until the user has spoken', async () => {
  const mine = await phone(KEY, async () => { await sleep(11_000); return { text: 'The user says: What now?' }; });
  const answer = await (await say()).text();
  assert.match(answer, /^: still waiting/, 'nothing showed that the call goes on');
  assert.match(answer, /The user says: What now\?/);
  mine.socket.close();
});

test('the phone hears that Claude went away', async () => {
  const mine = await phone(KEY);
  const gone = new AbortController();
  await say(gone.signal);
  await sleep(300);
  gone.abort();
  for (let i = 0; i < 60 && !mine.asked.at(-1)?.cancel; i++) await sleep(250);
  assert.ok(mine.asked.at(-1).cancel, 'the phone would keep waiting');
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
  await sleep(500);
  mine.socket.close();
  assert.match((await lost).content[0].text, /lost its connection/);

  // A phone that comes back quickly gets the question that was waiting for it.
  const late = client.callTool({ name: 'press', arguments: { button: 'home' } });
  await sleep(1500);
  const back = await phone(KEY, () => ({ text: 'here again' }));
  assert.equal((await late).content[0].text, 'here again');
  back.socket.close();
  await client.close();
});

test('the relay still knows its phone after it has slept', async () => {
  const mine = await phone(KEY, () => ({ text: 'still here' }));
  await sleep(15_000);
  const client = await claude();
  const { content } = await client.callTool({ name: 'read_screen', arguments: {} });
  assert.match(content[0].text, /still here/);
  await client.close();
  mine.socket.close();
});
