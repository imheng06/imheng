// Connects to a running relay as Claude would, using the code shown in the app, and uses every kind of tool.
//   node test/connect.mjs https://relay-address 12345678 [--claude]
// With --claude it then lets the installed Claude Code answer a question through the same connection.
import { spawnSync } from "node:child_process";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StreamableHTTPClientTransport } from "@modelcontextprotocol/sdk/client/streamableHttp.js";

const [base, code, claude] = process.argv.slice(2);
const redirect = "http://localhost:3999/callback";
let info, tokens, verifier, url;
const auth = {
  redirectUrl: redirect,
  clientMetadata: { client_name: "Claude", redirect_uris: [redirect], grant_types: ["authorization_code", "refresh_token"], response_types: ["code"], token_endpoint_auth_method: "none" },
  state: () => "s", clientInformation: () => info, saveClientInformation: (i) => { info = i; }, tokens: () => tokens, saveTokens: (t) => { tokens = t; },
  redirectToAuthorization: (u) => { url = u; }, saveCodeVerifier: (v) => { verifier = v; }, codeVerifier: () => verifier,
};
const transport = () => new StreamableHTTPClientTransport(new URL(`${base}/mcp`), { authProvider: auth });
const first = transport();
await new Client({ name: "connect", version: "1" }).connect(first).catch(() => {});
const html = await (await fetch(url)).text();
const form = new URLSearchParams();
for (const [, n, v] of html.matchAll(/type="hidden" name="(\w+)" value="([^"]*)"/g)) form.set(n, v.replace(/&#(\d+);/g, (_, d) => String.fromCharCode(d)));
form.set("code", code);
const res = await fetch(`${base}/authorize`, { method: "POST", body: form, redirect: "manual" });
if (res.status !== 302) { console.error("The code was not accepted"); process.exit(1); }
await first.finishAuth(new URL(res.headers.get("location")).searchParams.get("code"));
const c = new Client({ name: "connect", version: "1" });
await c.connect(transport());
const call = async (name, args = {}) => { const r = await c.callTool({ name, arguments: args }); console.log((r.isError ? "REFUSED " : "OK ") + name, r.content[0].text.slice(0, 200)); return r; };
console.log("TOOLS", (await c.listTools()).tools.length);
await call("list_notes");
await call("create_note", { title: "From the connection test", content: "- [ ] ភ្ជាប់ Claude\n- **works**" });
await call("search_notes", { query: "ភ្ជាប់" });
if (claude) {
  const cfg = JSON.stringify({ mcpServers: { mynotes: { type: "http", url: `${base}/mcp`, headers: { Authorization: `Bearer ${tokens.access_token}` } } } });
  const r = spawnSync("claude", ["-p", "Use the mynotes tools. 1) Find my note about marketing and read it. 2) Create a note titled 'Summary by Claude' in the folder Study with a two-item checklist based on it. Then answer with one short sentence.", "--mcp-config", cfg, "--strict-mcp-config", "--allowedTools", "mcp__mynotes"], { encoding: "utf8", timeout: 240_000, cwd: "/tmp" });
  console.log("CLAUDE", (r.stdout || r.stderr || String(r.error)).trim().slice(0, 600));
}
process.exit(0);
