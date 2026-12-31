import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { connect, Phone, Provider, REDIRECT, server, submit } from "./kit.mjs";
import { parse, writeDoc } from "../src/doc.js";

let s, a;
const at = Date.now() - 86400e3;
const note = (id, title, md, more = {}) => ({ id, title, doc: writeDoc(parse(md)), createdAt: at, updatedAt: at, ...more });
const folder = (id, name, more = {}) => ({ id, name, createdAt: at, updatedAt: at, ...more });
const code = async () => (await a.call("POST", "ai/code")).code;
const link = async (access) => { const c = await code(), x = await connect(s.base, c, access); x.grant = (await a.call("GET", "ai")).grants.at(-1).id; return x; };

before(async () => {
  s = await server(8921); a = await new Phone(s.base).account("p");
  await a.put("f:work", folder("work", "Work")); await a.put("f:sub", folder("sub", "Plans", { parentId: "work" })); await a.put("f:diary", folder("diary", "Diary", { aiHidden: true })); await a.put("f:in", folder("in", "Inside", { parentId: "diary" })); await a.put("f:smart", folder("smart", "Smart", { rule: "{}" }));
  await a.put("n:m", note("m", "Marketing lecture", "- [ ] STP\n- [x] Read chapter 3\n\nExam on **Friday** #school", { folderId: "sub" }));
  await a.put("n:k", note("k", "ទីផ្សារ", "ខ្ញុំទៅ​ផ្សារ ដើម្បីទិញត្រី និងបន្លែ សម្រាប់អាហារពេលល្ងាច")); await a.put("n:k2", note("k2", "ទីផ្សារ ២", "ខ្ញុំទៅផ្សារ ដើម្បីទិញត្រី និងបន្លែ សម្រាប់អាហារពេលល្ងាច។"));
  await a.put("n:hid", note("hid", "Hidden secret", "hush", { folderId: "in" })); await a.put("n:del", note("del", "Old secret", "gone", { deletedAt: at }));
  await a.put("n:priv", { id: "priv", private: true, head: "AAAA", cipher: "BBBB", createdAt: at, updatedAt: at });
  const h = await a.upload(new Uint8Array([1, 2])); await a.put("a:p", { id: "p", note: "m", name: "board.jpg", mime: "image/jpeg", text: "Whiteboard: segmentation", blob: h });
});
after(() => s.stop());

test("AI access is off until the owner turns it on", async () => {
  await assert.rejects(code(), { code: "off" });
  await a.call("POST", "ai", { on: true });
  const x = await link("read");
  assert.equal((await x.c.listTools()).tools.length, 21);
  await a.call("POST", "ai", { on: false });
  assert.match((await x.ask("list_notes")).refused, /turned AI access off/);
  await a.call("POST", "ai", { on: true });
  assert.equal((await x.ask("list_notes")).total, 3);
});

test("sign-in follows the rules of ChatGPT and Claude", async () => {
  const r = await fetch(s.base + "/mcp", { method: "POST", body: "{}" });
  assert.equal(r.status, 401); assert.match(r.headers.get("www-authenticate"), /resource_metadata="http:\/\/127.0.0.1:8921\/.well-known\/oauth-protected-resource\/mcp"/);
  const m = await (await fetch(s.base + "/.well-known/oauth-authorization-server")).json();
  assert.equal(m.issuer, s.base); assert.equal(m.authorization_response_iss_parameter_supported, true); assert.deepEqual(m.code_challenge_methods_supported, ["S256"]); assert.ok(m.scopes_supported.includes("offline_access"));
  const pr = await (await fetch(s.base + "/.well-known/oauth-protected-resource")).json();
  assert.deepEqual([pr.resource, pr.authorization_servers], [s.base + "/mcp", [s.base]]);
  const reg = (uris) => fetch(s.base + "/register", { method: "POST", body: JSON.stringify({ client_name: "<script>x</script>", redirect_uris: uris }) });
  for (const u of ["https://chatgpt.com/connector_platform_oauth_redirect", "https://chatgpt.com/connector/oauth/abc_123", "https://claude.ai/api/mcp/auth_callback"]) assert.equal((await reg([u])).status, 201, u);
  for (const u of ["https://evil.example/cb", "https://chatgpt.com.evil.example/connector/oauth/a", "https://chatgpt.com/other", "https://claude.ai/other", "https://x@claude.ai/api/mcp/auth_callback", "javascript:alert(1)", "http://192.168.1.5/cb"]) assert.equal((await reg([u])).status, 400, u);
  // The name on the page comes from the address, not from what a program calls itself.
  const id = (await (await reg(["https://chatgpt.com/connector_platform_oauth_redirect"])).json()).client_id;
  const page = await fetch(`${s.base}/authorize?` + new URLSearchParams({ response_type: "code", code_challenge_method: "S256", code_challenge: "a".repeat(43), client_id: id, redirect_uri: "https://chatgpt.com/connector_platform_oauth_redirect", resource: s.base + "/mcp" })), html = await page.text();
  assert.match(html, /Connect ChatGPT to MyNotes/); assert.ok(!html.includes("<script>")); assert.match(page.headers.get("content-security-policy"), /frame-ancestors 'none'/);
  assert.equal((await fetch(`${s.base}/authorize?client_id=abc.def&redirect_uri=https://evil.example`, { redirect: "manual" })).status, 400);
  const bad = await fetch(`${s.base}/authorize?` + new URLSearchParams({ response_type: "code", code_challenge_method: "S256", code_challenge: "a".repeat(43), client_id: id, redirect_uri: "https://chatgpt.com/connector_platform_oauth_redirect", resource: "https://other.example/mcp" }), { redirect: "manual" });
  assert.equal(new URL(bad.headers.get("location")).searchParams.get("error"), "invalid_target");
});

test("a login code works once, tokens can be renewed and end with the connection", async () => {
  const x = await link("read"), token = (o) => fetch(s.base + "/token", { method: "POST", body: new URLSearchParams(o) });
  const again = await token({ grant_type: "refresh_token", refresh_token: x.p.t.refresh_token, client_id: x.p.info.client_id });
  const fresh = await again.json(); assert.ok(fresh.access_token && fresh.access_token !== x.p.t.access_token);
  assert.equal((await token({ grant_type: "refresh_token", refresh_token: fresh.refresh_token, client_id: "other" })).status, 400);
  assert.equal((await token({ grant_type: "authorization_code", code: x.code, client_id: x.p.info.client_id, redirect_uri: REDIRECT, code_verifier: x.p.v })).status, 400);
  await a.call("DELETE", `ai/grants/${x.grant}`);
  for (const t of [x.p.t.access_token, fresh.access_token]) assert.equal((await fetch(s.base + "/mcp", { method: "POST", headers: { authorization: "Bearer " + t }, body: '{"jsonrpc":"2.0","id":1,"method":"tools/list"}' })).status, 401);
  assert.equal((await token({ grant_type: "refresh_token", refresh_token: fresh.refresh_token, client_id: x.p.info.client_id })).status, 400);
  // The code from the phone also works once only.
  const c = await code(); await connect(s.base, c, "read");
  await assert.rejects(connect(s.base, c, "read"));
});

test("reading: folders, tags, search in Khmer, English and photos, whole notes", async () => {
  const x = await link("read");
  assert.deepEqual((await x.ask("list_folders")).folders.map((f) => [f.path, f.notes]), [["Work", 0], ["Work / Plans", 1]]);
  assert.deepEqual(await x.ask("list_tags"), [{ tag: "school", notes: 1 }]);
  assert.deepEqual((await x.ask("list_notes", { folder: "work" })).notes.map((n) => n.id), ["m"]);
  assert.deepEqual((await x.ask("list_notes", { tag: "#School" })).total, 1);
  assert.deepEqual((await x.ask("search_notes", { query: "ទៅផ្សារ ត្រី" })).notes.map((n) => n.id).sort(), ["k", "k2"]);
  const seg = (await x.ask("search_notes", { query: "SEGMENTATION" })).notes; assert.equal(seg[0].id, "m"); assert.match(seg[0].match, /Whiteboard/);
  assert.equal((await x.ask("search_notes", { query: "plans friday" })).total, 1);
  const n = await x.ask("read_note", { note: "marketing LECTURE" });
  assert.equal(n.content, "- [ ] STP\n- [x] Read chapter 3\n\nExam on **Friday** #school"); assert.equal(n.attachments[0].text, "Whiteboard: segmentation"); assert.ok(n.version > 0);
  assert.equal((await x.ask("read_folder", { folder: "Work" })).notes.length, 1);
  const dup = await x.ask("find_similar_notes"); assert.deepEqual(dup[0].notes.map((n) => n.id).sort(), ["k", "k2"]);
  assert.deepEqual((await x.ask("find_similar_notes", { note: "k" })).map((d) => d.notes[0].id), ["k2"]);
});

test("private, hidden and deleted notes do not exist for the AI", async () => {
  const x = await link("write");
  for (const id of ["priv", "hid", "del", "Hidden secret"]) for (const [t, more] of [["read_note", {}], ["append_to_note", { content: "x" }], ["pin_note", { pinned: true }]]) assert.match((await x.ask(t, { note: id, ...more })).refused, /no note/, t + id);
  assert.equal((await x.ask("search_notes", { query: "secret" })).total, 0); assert.equal((await x.ask("search_notes", { query: "hush" })).total, 0);
  assert.match((await x.ask("list_notes", { folder: "Diary" })).refused, /no folder/); assert.match((await x.ask("create_note", { title: "x", folder: "in" })).refused, /no folder/);
  assert.match((await x.ask("list_notes", { folder: "Smart" })).refused, /no folder/);
  assert.ok(!JSON.stringify(await x.ask("list_notes")).includes("priv"));
});

test("read-only connections change nothing", async () => {
  const x = await link("read"), before = (await a.call("GET", "account")).seq;
  for (const [t, args] of [["create_note", { title: "x" }], ["edit_note", { note: "m", title: "x" }], ["trash_notes", { notes: ["m"] }], ["create_folder", { name: "x" }], ["change_tags", { notes: ["m"], add: ["x"] }]]) assert.match((await x.ask(t, args)).refused, /only to read/);
  assert.equal((await a.call("GET", "account")).seq, before);
  // The owner may allow more later, without a new login.
  await a.call("POST", `ai/grants/${x.grant}`, { write: true, folders: null });
  assert.equal((await x.ask("create_note", { title: "Allowed now" })).status, "created");
});

test("a connection limited to some folders sees only those", async () => {
  const x = await link("write");
  await a.call("POST", `ai/grants/${x.grant}`, { write: true, folders: ["sub"] });
  assert.deepEqual((await x.ask("list_notes")).notes.map((n) => n.id), ["m"]);
  assert.match((await x.ask("read_note", { note: "k" })).refused, /no note/); assert.match((await x.ask("create_note", { title: "x" })).refused, /only some folders/); assert.match((await x.ask("move_notes", { notes: ["m"] })).refused, /only some folders/); assert.match((await x.ask("create_folder", { name: "x" })).refused, /only some folders/); assert.match((await x.ask("update_folder", { folder: "sub", parent: "" })).refused, /only some folders/);
  assert.equal((await x.ask("create_note", { title: "In plans", folder: "Plans" })).status, "created");
  await a.call("POST", `ai/grants/${x.grant}`, { write: true, folders: [] }); assert.equal((await x.ask("list_notes")).total, 0);
});

test("changing notes: every tool does it, and the phone receives it", async () => {
  const x = await link("write");
  const f = await x.ask("create_folder", { name: "AI", parent: "Work" }); assert.equal(f.path, "Work / AI");
  assert.match((await x.ask("create_folder", { name: "ai", parent: "Work" })).refused, /already exists/);
  const args = { title: "Plan", content: "## Goals\n- [ ] ភ្ជាប់\n- [ ] test", folder: "Work / AI" }, n = await x.ask("create_note", args);
  assert.equal((await x.ask("create_note", args)).id, n.id); // sent twice
  assert.deepEqual((await x.ask("update_checklist", { note: n.id, check: ["ភ្ជាប់"], add: ["third"] })).checklist, [{ text: "ភ្ជាប់", checked: true }, { text: "test", checked: false }, { text: "third", checked: false }]);
  assert.match((await x.ask("update_checklist", { note: n.id, check: ["test", "nope"] })).refused, /Nothing was changed.*"nope"/);
  await x.ask("append_to_note", { note: n.id, content: "End **bold**" });
  assert.equal((await x.ask("replace_in_note", { note: n.id, old: "End **bold**", new: "End $& done" })).status, "saved");
  assert.match((await x.ask("replace_in_note", { note: n.id, old: "- [", new: "x" })).refused, /occurs 3 times/);
  assert.deepEqual((await x.ask("change_tags", { notes: [n.id], add: ["idea"] }))[0].tags, ["idea"]);
  await x.ask("pin_note", { note: n.id, pinned: true });
  await x.ask("update_folder", { folder: f.id, name: "Assistant" });
  await x.ask("move_notes", { notes: [n.id], folder: "Plans" });
  const p = await a.get("n:" + n.id);
  assert.equal(p.folderId, "sub"); assert.equal(p.pinned, true); assert.equal((await a.get("f:" + f.id)).name, "Assistant"); assert.equal((await a.get("f:" + f.id)).parentId, "work");
  const r = await x.ask("read_note", { note: n.id });
  assert.equal(r.content, "## Goals\n- [x] ភ្ជាប់\n- [ ] test\n- [ ] third\nEnd $& done\n#idea");
  await x.ask("archive_notes", { notes: [n.id], archived: true }); assert.equal((await a.get("n:" + n.id)).archived, true); assert.equal((await a.get("n:" + n.id)).pinned, undefined);
  assert.deepEqual(await x.ask("trash_notes", { notes: [n.id] }), { movedToTrash: 1, recoverableDays: 30 });
  assert.ok((await a.get("n:" + n.id)).deletedAt > 0); // in Trash, not deleted
  assert.match((await x.ask("update_folder", { folder: "Work", parent: "Plans" })).refused, /into itself/);
});

test("rewriting needs the version that was read, so newer text is safe", async () => {
  const x = await link("write"), r = await x.ask("read_note", { note: "m" });
  const cur = await a.get("n:m"), { ver, ...data } = cur;
  await a.put("n:m", { ...data, doc: writeDoc(parse("typed on the phone")) }, ver);
  assert.match((await x.ask("edit_note", { note: "m", content: "AI text", version: r.version })).refused, /changed since you read it/);
  assert.match((await x.ask("edit_note", { note: "m", content: "AI text" })).refused, /changed since/);
  assert.equal((await x.ask("read_note", { note: "m" })).content, "typed on the phone");
  assert.equal((await x.ask("edit_note", { note: "m", content: "AI text", version: (await x.ask("read_note", { note: "m" })).version })).status, "saved");
});

test("the activity list shows everything, and undo keeps what was written since", async () => {
  const x = await link("write"), { ver, ...orig } = await a.get("n:k"), last = async () => (await a.call("GET", "ai")).log[0];
  await x.ask("edit_note", { note: "k", title: "New", content: "short", version: ver });
  let l = await last(); assert.deepEqual([l.tool, l.summary, l.ok, l.undoable, l.undone], ["edit_note", "New", true, true, false]);
  await a.call("POST", `ai/undo/${l.id}`); { const { ver: _, ...now } = await a.get("n:k"); assert.deepEqual(now, orig); }
  assert.equal((await last()).undone, true); await assert.rejects(a.call("POST", `ai/undo/${l.id}`), { code: "gone" });

  await x.ask("append_to_note", { note: "k", content: "AI" }); l = await last();
  const c = await a.get("n:k"); await a.put("n:k", { ...c, ver: undefined, title: "Edited after" }, c.ver);
  assert.deepEqual(await a.call("POST", `ai/undo/${l.id}`), { copies: 1 });
  assert.equal((await a.get("n:k")).title, orig.title); assert.equal((await x.ask("search_notes", { query: "Edited after" })).total, 1);

  await x.ask("trash_notes", { notes: ["k", "k2"] }); await a.call("POST", `ai/undo/${(await last()).id}`);
  assert.equal((await a.get("n:k")).deletedAt, undefined); assert.equal((await a.get("n:k2")).deletedAt, undefined);
  const f = await x.ask("create_folder", { name: "Temp" }); await a.call("POST", `ai/undo/${(await last()).id}`); assert.equal((await a.get("f:" + f.id)).gone, true);
  await x.ask("read_note", { note: "nope" }); assert.equal((await last()).ok, false);
});

test("undo never brings back the text of a note that was made private since", async () => {
  const x = await link("write"), n = await x.ask("create_note", { title: "Soon private", content: "readable" }); await x.ask("append_to_note", { note: n.id, content: "more" });
  const cur = await a.get("n:" + n.id); await a.put("n:" + n.id, { id: n.id, private: true, head: "x", cipher: "y", createdAt: 1, updatedAt: 2 }, cur.ver);
  const l = (await a.call("GET", "ai")).log[0]; assert.deepEqual([l.summary, l.undoable], ["", false]); await assert.rejects(a.call("POST", `ai/undo/${l.id}`), { code: "gone" });
  assert.equal((await a.get("n:" + n.id)).private, true);
  assert.equal((await x.ask("search_notes", { query: "readable" })).total, 0);
});

test("wrong arguments get a clear answer and change nothing", async () => {
  const x = await link("write"), before = (await a.call("GET", "account")).seq;
  for (const [t, args, why] of [["read_note", {}, /Missing "note"/], ["read_note", { note: 5 }, /must be/], ["move_notes", { notes: [] }, /list of texts/], ["create_note", { title: "x", wrong: 1 }, /Unknown argument/], ["nope", {}, /Unknown tool/], ["constructor", {}, /Unknown tool/], ["create_note", { title: "x", content: "y".repeat(100_001) }, /too long/], ["trash_notes", { notes: Array(21).fill("m") }, /At most 20/]]) assert.match((await x.ask(t, args)).refused, why, t);
  // The second note does not exist, so the first is not changed either.
  assert.match((await x.ask("trash_notes", { notes: ["m", "missing"] })).refused, /no note/);
  assert.equal((await a.call("GET", "account")).seq, before);
});

test("many calls at once are answered correctly", async () => {
  const x = await link("write");
  await Promise.all(Array.from({ length: 30 }, (_, i) => x.ask("append_to_note", { note: "k2", content: `line ${i}` })));
  const c = (await x.ask("read_note", { note: "k2" })).content; for (let i = 0; i < 30; i++) assert.ok(c.split("\n").includes(`line ${i}`), i);
});

test("a large collection stays fast", async () => {
  const x = await link("write"), l = Array.from({ length: 5000 }, (_, i) => ({ key: `n:big${i}`, base: 0, data: JSON.stringify(note("big" + i, `Note ${i}`, `Some text about topic ${i % 97} កំណត់ត្រា `.repeat(12))) }));
  for (let i = 0; i < l.length; i += 200) await a.call("POST", "push", { changes: l.slice(i, i + 200) });
  for (const [t, args] of [["search_notes", { query: "topic 42" }], ["list_notes", {}], ["append_to_note", { note: "k2", content: "x" }], ["find_similar_notes", { note: "k2" }]]) { const t0 = performance.now(), r = await x.ask(t, args); assert.ok(!r.refused, r.refused); console.log(`PERF 5000 notes ${t}: ${Math.round(performance.now() - t0)} ms`); }
});

test("guessing codes is stopped", async () => {
  const p = new Provider(), reg = await (await fetch(s.base + "/register", { method: "POST", body: JSON.stringify(p.clientMetadata) })).json(), url = `${s.base}/authorize?` + new URLSearchParams({ response_type: "code", code_challenge_method: "S256", code_challenge: "a".repeat(43), client_id: reg.client_id, redirect_uri: REDIRECT });
  const real = await code(); let last; for (let i = 0; i < 25; i++) last = await submit(s.base, url, "00000000");
  assert.match(await last.text(), /Too many attempts/); assert.equal((await submit(s.base, url, real)).status, 403);
});
