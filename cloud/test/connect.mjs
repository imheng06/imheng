// Connects to a running server as ChatGPT or Claude would, using the code shown in the app.
//   node test/connect.mjs https://server-address 12345678 [--claude]
// With --claude it then lets the installed Claude Code work through the same connection.
import { spawnSync } from "node:child_process";
import { connect } from "./kit.mjs";

const [base, code, claude] = process.argv.slice(2);
const { c, p, ask } = await connect(base, code, "write", undefined);
const call = async (name, args = {}) => { const r = await ask(name, args); console.log((r.refused ? "REFUSED " : "OK ") + name, JSON.stringify(r).slice(0, 200)); return r; };
console.log("TOOLS", (await c.listTools()).tools.length);
await call("list_notes");
await call("create_note", { title: "From the connection test", content: "- [ ] ភ្ជាប់ AI\n- **works**" });
await call("search_notes", { query: "ភ្ជាប់" });
if (claude) {
  const cfg = JSON.stringify({ mcpServers: { mynotes: { type: "http", url: `${base}/mcp`, headers: { Authorization: `Bearer ${p.tokens().access_token}` } } } });
  const r = spawnSync("claude", ["-p", "Use the mynotes tools. 1) Find my note about marketing and read it. 2) Create a folder Study and in it a note titled 'Summary by AI' with a two-item checklist based on that note. 3) Add the line 'Write down the answers' at the end of the marketing note. Then answer with one short sentence.", "--mcp-config", cfg, "--strict-mcp-config", "--allowedTools", "mcp__mynotes"], { encoding: "utf8", timeout: 300_000, cwd: "/tmp" });
  console.log("CLAUDE", (r.stdout || r.stderr || String(r.error)).trim().slice(0, 600));
}
process.exit(0);
