// Runs the real Worker locally and talks to it with the official MCP client, including the whole login.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import WebSocket from "ws";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StreamableHTTPClientTransport } from "@modelcontextprotocol/sdk/client/streamableHttp.js";
import { UnauthorizedError } from "@modelcontextprotocol/sdk/client/auth.js";

const KEY = "test-key-test-key-test-key-test-key-test-key";
const PORT = 8911, BASE = `http://127.0.0.1:${PORT}`;
const REDIRECT = "http://localhost:3999/callback";
let dev;

before(async () => {
  dev = spawn("npx", ["wrangler", "dev", "--port", PORT, "--var", `RELAY_KEY:${KEY}`, "--persist-to", `/tmp/mynotes-relay-test-${process.pid}`], { stdio: "ignore", detached: true });
  for (let i = 0; i < 120; i++) { try { if ((await fetch(BASE)).ok) return; } catch {} await new Promise((r) => setTimeout(r, 250)); }
  throw new Error("Worker did not start");
});
after(() => process.kill(-dev.pid));

class Phone {
  grants = new Set(); calls = []; code = "12345678";
  async on() {
    this.ws = new WebSocket(`ws://127.0.0.1:${PORT}/device`, { headers: { authorization: `Bearer ${KEY}` } });
    await new Promise((ok, no) => { this.ws.on("open", ok); this.ws.on("error", no); });
    this.ws.on("message", (d) => {
      const m = JSON.parse(d);
      let ok = false, text = "";
      if (m.t === "pair" && m.code === this.code) { text = `g${this.grants.size + 1}`; this.grants.add(text); ok = true; }
      if (m.t === "call") { this.calls.push(m); ok = this.grants.has(m.grant); text = ok ? JSON.stringify({ echo: m.args }) : "revoked"; }
      this.ws.send(JSON.stringify({ t: "result", id: m.id, ok, text }));
    });
    this.hello();
    await new Promise((r) => setTimeout(r, 200));
    return this;
  }
  hello() { this.ws.send(JSON.stringify({ t: "hello", v: 1, grants: [...this.grants], tools: [{ name: "search_notes", description: "d", inputSchema: { type: "object" } }] })); }
  off() { return new Promise((r) => { this.ws.on("close", r); this.ws.close(); }); }
}

class Provider {
  redirectUrl = REDIRECT;
  clientMetadata = { client_name: "Claude", redirect_uris: [REDIRECT], grant_types: ["authorization_code", "refresh_token"], response_types: ["code"], token_endpoint_auth_method: "none" };
  state() { return "st4te"; }
  clientInformation() { return this.info; } saveClientInformation(i) { this.info = i; }
  tokens() { return this.t; } saveTokens(t) { this.t = t; }
  redirectToAuthorization(u) { this.url = u; }
  saveCodeVerifier(v) { this.v = v; } codeVerifier() { return this.v; }
}

async function submit(url, code) {
  const html = await (await fetch(url)).text();
  const f = new URLSearchParams();
  for (const [, n, v] of html.matchAll(/type="hidden" name="(\w+)" value="([^"]*)"/g)) f.set(n, v.replace(/&#(\d+);/g, (_, d) => String.fromCharCode(d)));
  f.set("code", code);
  return fetch(`${BASE}/authorize`, { method: "POST", body: f, redirect: "manual" });
}

async function connect(phone) {
  const p = new Provider();
  const mk = () => new StreamableHTTPClientTransport(new URL(`${BASE}/mcp`), { authProvider: p });
  let t = mk();
  await assert.rejects(new Client({ name: "x", version: "1" }).connect(t), UnauthorizedError);
  const r = await submit(p.url, phone.code);
  assert.equal(r.status, 302);
  const back = new URL(r.headers.get("location"));
  assert.equal(back.searchParams.get("state"), "st4te");
  await t.finishAuth(back.searchParams.get("code"));
  const c = new Client({ name: "x", version: "1" });
  await c.connect(mk());
  return { c, p, code: back.searchParams.get("code") };
}

test("login, tools, calls, phone offline, revoke", async () => {
  const phone = await new Phone().on();
  const { c, p, code } = await connect(phone);
  phone.hello(); await new Promise((r) => setTimeout(r, 200));
  assert.deepEqual((await c.listTools()).tools.map((t) => t.name), ["search_notes"]);
  const r = await c.callTool({ name: "search_notes", arguments: { query: "ទីផ្សារ" } });
  assert.equal(r.isError, false);
  assert.deepEqual(JSON.parse(r.content[0].text), { echo: { query: "ទីផ្សារ" } });

  // A code works once.
  const again = await fetch(`${BASE}/token`, { method: "POST", body: new URLSearchParams({ grant_type: "authorization_code", code, client_id: p.info.client_id, redirect_uri: REDIRECT, code_verifier: p.v }) });
  assert.equal(again.status, 400);
  // Refresh gives a new working token.
  const ref = await fetch(`${BASE}/token`, { method: "POST", body: new URLSearchParams({ grant_type: "refresh_token", refresh_token: p.t.refresh_token, client_id: p.info.client_id }) });
  const fresh = await ref.json();
  assert.ok(fresh.access_token && fresh.access_token !== p.t.access_token);

  await phone.off();
  const off = await c.callTool({ name: "search_notes", arguments: {} });
  assert.equal(off.isError, true);
  assert.match(off.content[0].text, /not reachable/);

  // Revoked on the phone: after its next hello the relay refuses the token.
  phone.grants.clear(); await phone.on();
  const res = await fetch(`${BASE}/mcp`, { method: "POST", headers: { authorization: `Bearer ${fresh.access_token}`, "content-type": "application/json" }, body: '{"jsonrpc":"2.0","id":1,"method":"tools/list"}' });
  assert.equal(res.status, 401);
  await phone.off();
});

test("many calls at once are answered correctly", async () => {
  const phone = await new Phone().on();
  const { c } = await connect(phone);
  const rs = await Promise.all(Array.from({ length: 40 }, (_, i) => c.callTool({ name: "search_notes", arguments: { i } })));
  rs.forEach((r, i) => assert.equal(JSON.parse(r.content[0].text).echo.i, i));
  await phone.off();
});

test("strangers are kept out", async () => {
  const post = (path, body, h = {}) => fetch(BASE + path, { method: "POST", headers: { "content-type": "application/json", ...h }, body: JSON.stringify(body) });
  assert.equal((await post("/mcp", { jsonrpc: "2.0", id: 1, method: "tools/list" })).status, 401);
  assert.equal((await post("/mcp", {}, { authorization: "Bearer nope" })).status, 401);
  assert.equal((await fetch(BASE + "/device", { headers: { authorization: "Bearer wrong" } })).status, 401);
  for (const u of ["https://evil.example/cb", "https://claude.ai.evil.example/api/mcp/auth_callback", "https://claude.ai/other", "https://x@claude.ai/api/mcp/auth_callback", "javascript:alert(1)", "http://192.168.1.5/cb"])
    assert.equal((await post("/register", { redirect_uris: [u] })).status, 400, u);
  assert.equal((await post("/register", { redirect_uris: ["https://claude.ai/api/mcp/auth_callback"] })).status, 201);
  // Forged client id, and markup in the client name.
  assert.equal((await fetch(`${BASE}/authorize?client_id=abc.def&redirect_uri=https://evil.example`, { redirect: "manual" })).status, 400);
  const r = await (await post("/register", { client_name: "<script>x</script>", redirect_uris: [REDIRECT] })).json();
  const html = await (await fetch(`${BASE}/authorize?response_type=code&code_challenge_method=S256&code_challenge=${"a".repeat(43)}&client_id=${r.client_id}&redirect_uri=${encodeURIComponent(REDIRECT)}`)).text();
  assert.ok(!html.includes("<script>"));
});

test("wrong codes fail and guessing is stopped", async () => {
  const phone = await new Phone().on();
  const r = await (await fetch(`${BASE}/register`, { method: "POST", body: JSON.stringify({ redirect_uris: [REDIRECT] }) })).json();
  const url = `${BASE}/authorize?response_type=code&code_challenge_method=S256&code_challenge=${"a".repeat(43)}&client_id=${r.client_id}&redirect_uri=${encodeURIComponent(REDIRECT)}`;
  let last;
  for (let i = 0; i < 25; i++) last = await submit(url, "00000000");
  assert.equal(last.status, 403);
  assert.match(await last.text(), /Too many attempts/);
  assert.equal((await submit(url, phone.code)).status, 403);
  await phone.off();
});
