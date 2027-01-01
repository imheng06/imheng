import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import WebSocket from "ws";
import { authOf, Phone, server, SETUP, sha } from "./kit.mjs";

let s, a, b;
const note = (id, title, more = {}) => ({ id, title, doc: '{"b":[{"s":[{"x":"text"}]}]}', createdAt: 1, updatedAt: 1, ...more });
before(async () => { s = await server(8911); });
after(() => s.stop());

test("an account needs the setup code, and there is only one", async () => {
  a = new Phone(s.base);
  assert.deepEqual(await a.call("GET", "hello"), { app: "mynotes", api: 1, account: false });
  await assert.rejects(a.call("POST", "account", { setup: "wrong", auth: authOf("p"), name: "x" }), { code: "setup" });
  await assert.rejects(a.call("POST", "login", { auth: authOf("p") }), { code: "none" });
  await a.account("secret");
  await assert.rejects(new Phone(s.base).account("other"), { code: "exists" });
  await assert.rejects(new Phone(s.base).login("wrong"), { code: "password" });
  b = await new Phone(s.base).login("secret");
});

test("without a valid sign-in nothing can be read or written", async () => {
  for (const [m, p] of [["GET", "changes?since=0"], ["POST", "push"], ["POST", "files"], ["GET", "account"], ["GET", "ai"], ["POST", "ai/code"], ["POST", "erase"], ["GET", "live"], ["GET", `file/${"a".repeat(64)}/0`], ["PUT", `file/${"a".repeat(64)}/0?parts=1&size=0`], ["DELETE", "devices/x"], ["POST", "password"]])
    for (const token of [undefined, "nope"]) { const x = new Phone(s.base); x.token = token; assert.equal((await x.raw(m, p, m === "GET" ? undefined : {})).status, 401, p); }
});

test("changes travel, and a newer version is never overwritten", async () => {
  assert.equal((await a.put("n:1", note("1", "ទីផ្សារ"))).status, "ok");
  const got = await b.get("n:1");
  assert.equal(got.title, "ទីផ្សារ");
  const r1 = await b.put("n:1", note("1", "from B"), got.ver);
  assert.equal(r1.status, "ok");
  const late = await a.put("n:1", note("1", "from A"), got.ver);
  assert.equal(late.status, "conflict"); assert.equal(JSON.parse(late.data).title, "from B"); assert.equal(late.ver, r1.ver);
  assert.equal((await a.get("n:1")).title, "from B");
  // The answer got lost and the phone sends the same again.
  assert.deepEqual(await b.put("n:1", note("1", "from B"), got.ver), { key: "n:1", status: "ok", ver: r1.ver });
  // Deleting keeps a mark, so that other phones learn of it.
  await b.put("n:1", null, r1.ver);
  assert.equal((await a.get("n:1")).gone, true);
});

test("many changes come in parts, in order, without gaps", async () => {
  const start = (await a.call("GET", "account")).seq, l = Array.from({ length: 1250 }, (_, i) => ({ key: `n:many${i}`, base: 0, data: JSON.stringify(note("many" + i, "N" + i)) }));
  for (let i = 0; i < l.length; i += 200) assert.ok((await a.call("POST", "push", { changes: l.slice(i, i + 200) })).results.every((r) => r.status === "ok"));
  const seen = []; let since = start, rounds = 0;
  for (;;) { const r = await b.call("GET", `changes?since=${since}`); rounds++; seen.push(...r.items.map((i) => i.key)); since = r.seq; if (!r.more) break; }
  assert.deepEqual(seen, l.map((c) => c.key)); assert.ok(rounds >= 3);
});

test("two phones writing at the same moment: exactly one wins, the other is told", async () => {
  const v = (await a.put("n:race", note("race", "0"))).ver;
  const r = await Promise.all(Array.from({ length: 20 }, (_, i) => (i % 2 ? a : b).put("n:race", note("race", "v" + i), v)));
  assert.equal(r.filter((x) => x.status === "ok").length, 1); assert.equal(r.filter((x) => x.status === "conflict").length, 19);
});

test("files arrive complete, once, and only then may a note use them", async () => {
  const bytes = randomBytes(3_400_000), h = sha(bytes);
  assert.equal((await a.put("a:f1", { id: "f1", note: "1", mime: "image/jpeg", blob: h })).status, "no_file");
  // Interrupted after the first part, then again from the start.
  await a.call("PUT", `file/${h}/0?parts=4&size=${bytes.length}`, bytes.subarray(0, 1_000_000));
  assert.deepEqual((await a.call("POST", "files", { hashes: [h] })).missing, [h]);
  await a.upload(bytes);
  assert.deepEqual((await b.call("POST", "files", { hashes: [h, "0".repeat(64)] })).missing, ["0".repeat(64)]);
  assert.equal((await a.put("a:f1", { id: "f1", note: "1", mime: "image/jpeg", blob: h })).status, "ok");
  const parts = []; for (let i = 0, n = 1; i < n; i++) { const r = await b.raw("GET", `file/${h}/${i}`); n = +r.headers.get("x-parts"); parts.push(Buffer.from(await r.arrayBuffer())); }
  assert.equal(sha(Buffer.concat(parts)), h);
  await assert.rejects(a.call("PUT", `file/${"b".repeat(64)}/0?parts=1&size=5`, new Uint8Array(3)), { code: "damaged" });
  { const i = await (await a.raw("GET", "account")).json(); assert.ok(i.files < 100, "a number of files, not of bytes"); }
  const empty = await a.upload(new Uint8Array(0)); assert.equal((await b.raw("GET", `file/${empty}/0`)).status, 200);
});

test("bad input is refused item by item", async () => {
  const r = (await a.call("POST", "push", { changes: [{ key: "x:1", base: 0, data: "{}" }, { key: "n:bad", base: 0, data: "{not json" }, { key: "n:big", base: 0, data: JSON.stringify({ doc: "x".repeat(1_950_000) }) }, { key: "n:good", base: 0, data: JSON.stringify(note("good", "ok")) }] })).results;
  assert.deepEqual(r.map((x) => x.status), ["invalid", "invalid", "too_large", "ok"]);
  assert.equal((await a.raw("POST", "push", { changes: "x" })).status, 400);
});

test("a phone that is looking hears about changes at once, but not about its own", async () => {
  const heard = [], ws = new WebSocket(s.base.replace("http", "ws") + "/api/live", { headers: { authorization: `Bearer ${b.token}` } });
  ws.on("message", (d) => heard.push(JSON.parse(d).seq));
  await new Promise((r) => ws.on("open", r)); await new Promise((r) => setTimeout(r, 100));
  await b.put("n:own", note("own", "x")); const v = (await a.put("n:live", note("live", "x"))).ver;
  await new Promise((r) => setTimeout(r, 200));
  assert.equal(heard.length, 2); assert.equal(heard[1], v);
  ws.close();
});

test("a new password signs other phones out; erasing needs the password", async () => {
  await a.call("POST", "password", { auth: authOf("new one") });
  await assert.rejects(b.call("GET", "changes?since=0"), { status: 401 });
  await assert.rejects(new Phone(s.base).login("secret"), { code: "password" });
  b = await new Phone(s.base).login("new one", "Tablet");
  const me = await a.call("GET", "account");
  assert.deepEqual(me.devices.map((d) => [d.name, d.current]).sort(), [["Phone A", true], ["Tablet", false]]);
  await a.call("DELETE", `devices/${me.devices.find((d) => !d.current).id}`);
  await assert.rejects(b.call("GET", "account"), { status: 401 });
  await assert.rejects(a.call("POST", "erase", { auth: authOf("no") }), { code: "password" });
  await a.call("POST", "erase", { auth: authOf("new one") });
  assert.equal((await a.raw("GET", "account")).status, 401);
  assert.equal((await new Phone(s.base).call("GET", "hello")).account, false);
  a = await new Phone(s.base).account("again");
  assert.deepEqual((await a.call("GET", "changes?since=0")).items, []);
});

test("guessing is stopped, also with the right password", async () => {
  let last; for (let i = 0; i < 25; i++) last = await new Phone(s.base).login("guess").catch((e) => e.code);
  assert.equal(last, "busy");
  await assert.rejects(new Phone(s.base).login("again"), { code: "busy" });
  assert.equal((await a.raw("GET", "account")).status, 200); // who is signed in stays so
});

