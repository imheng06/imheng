// Starts the real server locally and offers what an app and an AI client need to talk to it.
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { createHash, pbkdf2Sync } from "node:crypto";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StreamableHTTPClientTransport } from "@modelcontextprotocol/sdk/client/streamableHttp.js";

export const SETUP = "test-setup-code-1234", REDIRECT = "http://localhost:3999/callback";
export const sha = (b) => createHash("sha256").update(b).digest("hex");
export const authOf = (password) => pbkdf2Sync(password, "test", 1000, 32, "sha256").toString("hex");

export async function server(port, vars = [], dir = `/tmp/mynotes-cloud-test-${process.pid}-${port}`) {
  const base = `http://127.0.0.1:${port}`, inspector = port + 1000;
  const dev = spawn("npx", ["wrangler", "dev", "--config", new URL("wrangler.jsonc", import.meta.url).pathname, "--port", port, "--inspector-port", inspector, "--var", `SETUP_CODE:${SETUP}`, ...vars.flatMap((v) => ["--var", v]), "--persist-to", dir], { stdio: "ignore", detached: true });
  for (let i = 0; i < 160; i++) { try { if ((await fetch(base)).ok) return { base, dir, stop: () => process.kill(-dev.pid) }; } catch {} await new Promise((r) => setTimeout(r, 250)); }
  throw new Error("Server did not start");
}

/** The app's side of the protocol, without any merging. */
export class Phone {
  constructor(base) { this.base = base; }
  async raw(method, path, body, headers = {}) { return fetch(`${this.base}/api/${path}`, { method, headers: { ...(this.token ? { authorization: `Bearer ${this.token}` } : {}), ...headers }, body: body === undefined ? undefined : body instanceof Uint8Array ? body : JSON.stringify(body) }); }
  async call(method, path, body) { const r = await this.raw(method, path, body), o = await r.json(); if (!r.ok) throw Object.assign(new Error(o.message), { status: r.status, code: o.error }); return o; }
  async account(password) { this.token = (await this.call("POST", "account", { setup: SETUP, auth: authOf(password), name: "Phone A" })).token; return this; }
  async login(password, name = "Phone B") { this.token = (await this.call("POST", "login", { auth: authOf(password), name })).token; return this; }
  async put(key, o, base = 0) { return (await this.call("POST", "push", { changes: [{ key, base, data: o && JSON.stringify(o) }] })).results[0]; }
  async get(key) { let since = 0; for (;;) { const r = await this.call("GET", `changes?since=${since}`); const i = r.items.find((x) => x.key === key); if (i) return { ver: i.ver, ...(i.data ? JSON.parse(i.data) : { gone: true }) }; if (!r.more) return null; since = r.seq; } }
  async upload(bytes, part = 1_000_000) { const h = sha(bytes), n = Math.max(1, Math.ceil(bytes.length / part)); let r; for (let i = 0; i < n; i++) r = await this.call("PUT", `file/${h}/${i}?parts=${n}&size=${bytes.length}`, bytes.subarray(i * part, (i + 1) * part)); assert.equal(r.done, true); return h; }
}

export class Provider {
  constructor(redirect = REDIRECT) { this.redirectUrl = redirect; this.clientMetadata = { client_name: "x", redirect_uris: [redirect], grant_types: ["authorization_code", "refresh_token"], response_types: ["code"], token_endpoint_auth_method: "none" }; }
  state() { return "st4te"; }
  clientInformation() { return this.info; } saveClientInformation(i) { this.info = i; }
  tokens() { return this.t; } saveTokens(t) { this.t = t; }
  redirectToAuthorization(u) { this.url = u; }
  saveCodeVerifier(v) { this.v = v; } codeVerifier() { return this.v; }
}

export async function submit(base, url, code, access = "read", more = {}) {
  const html = await (await fetch(url)).text(), f = new URLSearchParams({ access, code, ...more });
  for (const [, n, v] of html.matchAll(/type="hidden" name="(\w+)" value="([^"]*)"/g)) f.set(n, v.replace(/&#(\d+);/g, (_, d) => String.fromCharCode(d)));
  return fetch(`${base}/authorize`, { method: "POST", body: f, redirect: "manual" });
}

/** The whole login as ChatGPT or Claude does it, with the official MCP client. */
export async function connect(base, code, access, redirect) {
  const p = new Provider(redirect), mk = () => new StreamableHTTPClientTransport(new URL(`${base}/mcp`), { authProvider: p }), first = mk();
  await new Client({ name: "x", version: "1" }).connect(first).then(() => assert.fail("no login needed"), () => {});
  const r = await submit(base, p.url, code, access);
  assert.equal(r.status, 302, await r.text());
  const back = new URL(r.headers.get("location"));
  assert.equal(back.searchParams.get("state"), "st4te"); assert.equal(back.searchParams.get("iss"), base);
  await first.finishAuth(back.searchParams.get("code"));
  const c = new Client({ name: "x", version: "1" });
  await c.connect(mk());
  const ask = async (name, args = {}) => { const x = await c.callTool({ name, arguments: args }); return x.isError ? { refused: x.content[0].text } : JSON.parse(x.content[0].text); };
  return { c, p, ask, code: back.searchParams.get("code") };
}
