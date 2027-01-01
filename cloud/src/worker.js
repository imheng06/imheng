/**
 * MyNotes cloud: the owner's own copy of their notes, on the owner's own Cloudflare account.
 *
 *  /api/…   the app: sign-in, sync, files, AI connections (see workspace.js)
 *  /mcp     ChatGPT and Claude, as a standard MCP server with OAuth 2.1 (see tools.js)
 *
 * One deployment serves one person. Private notes arrive encrypted with a key this server never sees.
 * docs/CLOUD.md describes everything for people.
 */
import { Workspace } from "./workspace.js";
import { definitions, instructions } from "./tools.js";
import { hmac, json, same, sha256, text64, unb64u } from "./util.js";
export { Workspace };

const oauthError = (error, error_description, status = 400) => json({ error, error_description }, status, CORS);
const CORS = { "access-control-allow-origin": "*" };
const SCOPES = ["notes:read", "notes:write", "offline_access"];

/** Only ChatGPT, Claude, or a program running on the user's own computer may receive a login. */
export function redirectAllowed(uri) {
  let u;
  try { u = new URL(uri); } catch { return false; }
  if (u.username || u.password || u.hash) return false;
  if (u.protocol === "https:") {
    if (u.host === "claude.ai" || u.host === "claude.com") return u.pathname === "/api/mcp/auth_callback";
    return u.host === "chatgpt.com" && (u.pathname === "/connector_platform_oauth_redirect" || /^\/connector\/oauth\/[\w-]+$/.test(u.pathname));
  }
  return u.protocol === "http:" && (u.hostname === "localhost" || u.hostname === "127.0.0.1" || u.hostname === "[::1]");
}

/** Who asks, judged by where the login goes; a name sent by the program could claim to be anything. */
const nameOf = (redirect) => ({ "chatgpt.com": "ChatGPT", "claude.ai": "Claude", "claude.com": "Claude" })[new URL(redirect).host] ?? "A program on your computer";

/** A client id carries its own registration, signed, so that strangers cannot fill up storage. */
async function makeClient(env, uris) {
  const body = text64(JSON.stringify(uris));
  return body + "." + (await hmac("client:" + env.SETUP_CODE, body));
}
async function readClient(env, id) {
  const [body, sig] = String(id ?? "").split(".");
  if (!body || !sig || !(await same(sig, await hmac("client:" + env.SETUP_CODE, body)))) return null;
  return JSON.parse(new TextDecoder().decode(unb64u(body)));
}

const esc = (s) => String(s).replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);

function page(title, body, status = 200) {
  return new Response(
    `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${esc(title)}</title>
<style>:root{color-scheme:light dark}body{font:17px/1.6 system-ui,sans-serif;max-width:26rem;margin:10vh auto;padding:0 1.5rem}
h1{font-size:1.5rem;line-height:1.3}input[name=code]{font:600 1.6rem/1 ui-monospace,monospace;letter-spacing:.2em;width:100%;box-sizing:border-box;padding:.8rem;border:2px solid #8888;border-radius:.8rem;text-align:center}
label{display:block;padding:.35rem 0}button{font:600 1rem system-ui;width:100%;margin-top:1rem;padding:1rem;border:0;border-radius:.8rem;background:#ffcc00;color:#1c1c1e}.e{color:#d0342c}</style>${body}</html>`,
    { status, headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store", "x-frame-options": "DENY", "referrer-policy": "no-referrer", "x-content-type-options": "nosniff", "content-security-policy": "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'" } },
  );
}

const PARAMS = ["client_id", "redirect_uri", "state", "code_challenge", "code_challenge_method", "response_type", "scope", "resource"];

async function authorize(request, env, hub, origin) {
  const q = request.method === "POST" ? await request.formData() : new URL(request.url).searchParams;
  const p = Object.fromEntries(PARAMS.map((k) => [k, String(q.get(k) ?? "")]));
  const redirects = await readClient(env, p.client_id);
  // Never redirect to an address that was not verified.
  if (!redirects?.includes(p.redirect_uri) || !redirectAllowed(p.redirect_uri))
    return page("MyNotes", "<h1>This link is not valid</h1><p>Start again in ChatGPT or Claude.</p>", 400);
  const back = (params) => {
    const u = new URL(p.redirect_uri);
    for (const [k, v] of Object.entries({ ...params, state: p.state, iss: origin })) if (v) u.searchParams.set(k, v);
    return new Response(null, { status: 302, headers: { location: u.toString(), "cache-control": "no-store", "referrer-policy": "no-referrer" } });
  };
  if (p.response_type !== "code") return back({ error: "unsupported_response_type" });
  if (p.code_challenge_method !== "S256" || !/^[\w-]{43}$/.test(p.code_challenge)) return back({ error: "invalid_request" });
  if (p.resource && !resourceOk(p.resource, origin)) return back({ error: "invalid_target" });

  const who = nameOf(p.redirect_uri);
  let error = "";
  if (request.method === "POST") {
    if (q.get("deny")) return back({ error: "access_denied" });
    const r = await hub.pair(String(q.get("code") ?? ""), who, q.get("access") === "write", p.client_id, p.redirect_uri, p.code_challenge);
    if (r.code) return back({ code: r.code });
    error = { busy: "Too many attempts. Wait ten minutes.", wrong: "That code is not correct or has expired. Get a new one in MyNotes." }[r.error];
  }
  const hidden = PARAMS.map((k) => `<input type="hidden" name="${k}" value="${esc(p[k])}">`).join("");
  return page("Connect to MyNotes", `<h1>Connect ${esc(who)} to MyNotes</h1>
<p>On your phone open MyNotes, then <b>Settings, ChatGPT and Claude, Connect</b>, and type the code shown there.</p>
${error ? `<p class="e" role="alert">${esc(error)}</p>` : ""}
<form method="post" action="/authorize">${hidden}<input name="code" inputmode="numeric" autocomplete="one-time-code" maxlength="9" aria-label="Code" required autofocus>
<p><label><input type="radio" name="access" value="read" checked> Only read my notes</label><label><input type="radio" name="access" value="write"> Read and change my notes</label></p>
<button>Connect</button></form>
<p>Private notes are never shown. You can change or end this at any time in MyNotes. Only continue if you started this yourself.</p>`, error ? 403 : 200);
}

const resourceOk = (r, origin) => r === origin + "/mcp" || r === origin || r === origin + "/";
const VERSIONS = ["2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05"];

async function mcp(request, hub, origin) {
  const token = /^Bearer (\S+)$/i.exec(request.headers.get("authorization") ?? "")?.[1];
  const grant = token && (await hub.check(token));
  if (!grant) return json({ error: "invalid_token" }, 401, { ...CORS, "access-control-expose-headers": "www-authenticate", "www-authenticate": `Bearer resource_metadata="${origin}/.well-known/oauth-protected-resource/mcp", scope="notes:read notes:write"` });
  if (request.method !== "POST") return new Response(null, { status: 405, headers: { allow: "POST" } });
  const fail = (id, code, message, status = 200) => json({ jsonrpc: "2.0", id, error: { code, message } }, status, CORS);
  let m;
  try { m = await request.json(); } catch { return fail(null, -32700, "Parse error", 400); }
  if (typeof m?.method !== "string") return m && ("result" in m || "error" in m) ? new Response(null, { status: 202 }) : fail(null, -32600, "Invalid request", 400);
  if (m.id === undefined) return new Response(null, { status: 202 });
  const ok = (result) => json({ jsonrpc: "2.0", id: m.id, result }, 200, CORS);
  switch (m.method) {
    case "initialize":
      return ok({ protocolVersion: VERSIONS.includes(m.params?.protocolVersion) ? m.params.protocolVersion : VERSIONS[1], capabilities: { tools: {} }, serverInfo: { name: "MyNotes", title: "MyNotes", version: "1.0.0" }, instructions });
    case "ping": return ok({});
    // Changing tools stay in the list for a read-only connection: the user can allow them later, and the refusal says how.
    case "tools/list": return ok({ tools: definitions });
    case "tools/call": {
      const r = await hub.tool(grant, String(m.params?.name ?? ""), m.params?.arguments ?? {});
      return ok({ content: [{ type: "text", text: r.text }], isError: !r.ok });
    }
    default: return fail(m.id, -32601, "Method not found");
  }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url), origin = url.origin, path = url.pathname;
    if (!env.SETUP_CODE || env.SETUP_CODE.length < 16) return new Response("The secret SETUP_CODE is missing or shorter than 16 characters. See docs/CLOUD.md.", { status: 500 });
    if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: { ...CORS, "access-control-allow-headers": "authorization, content-type, mcp-protocol-version, mcp-session-id", "access-control-allow-methods": "GET, POST" } });
    const hub = env.WORKSPACE.get(env.WORKSPACE.idFromName("main"));
    if (path.startsWith("/api/")) return hub.fetch(request);

    switch (path) {
      case "/": return page("MyNotes cloud", "<h1>MyNotes cloud</h1><p>This address belongs to one person's MyNotes app. There is nothing to see here.</p>");
      case "/.well-known/oauth-protected-resource":
      case "/.well-known/oauth-protected-resource/mcp":
        return json({ resource: `${origin}/mcp`, authorization_servers: [origin], scopes_supported: SCOPES, bearer_methods_supported: ["header"], resource_name: "MyNotes" }, 200, CORS);
      case "/.well-known/oauth-authorization-server":
      case "/.well-known/oauth-authorization-server/mcp":
        return json({
          issuer: origin, authorization_endpoint: `${origin}/authorize`, token_endpoint: `${origin}/token`, registration_endpoint: `${origin}/register`, authorization_response_iss_parameter_supported: true,
          scopes_supported: SCOPES, response_types_supported: ["code"], grant_types_supported: ["authorization_code", "refresh_token"], code_challenge_methods_supported: ["S256"], token_endpoint_auth_methods_supported: ["none"],
        }, 200, CORS);
      case "/register": {
        if (request.method !== "POST") return new Response(null, { status: 405 });
        const r = await request.json().catch(() => null), uris = r?.redirect_uris;
        if (!Array.isArray(uris) || !uris.length || uris.length > 5 || !uris.every((u) => typeof u === "string" && u.length < 300 && redirectAllowed(u))) return oauthError("invalid_redirect_uri", "Only ChatGPT and Claude can connect to MyNotes");
        return json({ client_id: await makeClient(env, uris), client_name: String(r.client_name ?? "").slice(0, 60), redirect_uris: uris, token_endpoint_auth_method: "none", grant_types: ["authorization_code", "refresh_token"], response_types: ["code"] }, 201, CORS);
      }
      case "/authorize":
        if (request.method !== "GET" && request.method !== "POST") return new Response(null, { status: 405 });
        return authorize(request, env, hub, origin);
      case "/token": {
        if (request.method !== "POST") return new Response(null, { status: 405 });
        const f = await request.formData().catch(() => null);
        if (!f) return oauthError("invalid_request", "Form data expected");
        const g = (k) => String(f.get(k) ?? "");
        if (g("resource") && !resourceOk(g("resource"), origin)) return oauthError("invalid_target", "Unknown resource");
        const t = g("grant_type") === "authorization_code" ? await hub.exchange(g("code"), g("client_id"), g("redirect_uri"), await sha256(g("code_verifier")))
          : g("grant_type") === "refresh_token" ? await hub.refresh(g("refresh_token"), g("client_id")) : undefined;
        if (t === undefined) return oauthError("unsupported_grant_type", "");
        return t ? json({ access_token: t.access, token_type: "Bearer", expires_in: t.seconds, refresh_token: t.refresh, scope: SCOPES.join(" ") }, 200, CORS) : oauthError("invalid_grant", "Expired or revoked");
      }
      case "/mcp": return mcp(request, hub, origin);
    }
    return new Response("Not found", { status: 404 });
  },
};
