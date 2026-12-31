import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { connect, Phone, server } from "./kit.mjs";
import { parse, writeDoc } from "../src/doc.js";

// The owner stays in control: large changes, tasks, long texts and who touched what.
let s, a;
const at = Date.now() - 86400e3;
const note = (id, title, md, more = {}) => ({ id, title, doc: writeDoc(parse(md)), createdAt: at, updatedAt: at, ...more });
const link = async (access) => { const c = (await a.call("POST", "ai/code")).code, x = await connect(s.base, c, access); x.grant = (await a.call("GET", "ai")).grants.at(-1).id; return x; };

before(async () => {
  s = await server(8927, ["STORAGE_MB:202"]); a = await new Phone(s.base).account("p"); await a.call("POST", "ai", { on: true });
  await a.put("f:work", { id: "work", name: "Work", createdAt: at, updatedAt: at }); await a.put("n:w", note("w", "At work", "- [ ] Print the menu", { folderId: "work" }));
  await a.put("n:priv", { id: "priv", private: true, head: "AAAA", cipher: "BBBB", createdAt: at, updatedAt: at });
});
after(() => s.stop());

test("changes to many notes wait for the owner's yes on the phone", async () => {
  const x = await link("write"), ids = Array.from({ length: 12 }, (_, i) => "bulk" + i), held = async () => (await a.call("GET", "ai")).held, seen = async () => (await a.call("GET", "changes?since=0")).held;
  for (const id of ids) await a.put("n:" + id, note(id, "Bulk " + id, "text"));
  const moved = async () => (await Promise.all(ids.map((id) => a.get("n:" + id)))).filter((n) => n.folderId === "work").length;
  // Ten are fine, eleven are not, and asking twice does not ask the owner twice.
  assert.equal((await x.ask("change_tags", { notes: ids.slice(0, 10), add: ["few"] })).length, 10);
  for (let i = 0; i < 2; i++) { const r = await x.ask("move_notes", { notes: ids, folder: "Work" }); assert.equal(r.status, "waiting for the user"); assert.equal(r.changed, 0); }
  assert.equal(await moved(), 0); assert.equal(await seen(), 1);
  let [h] = await held(); assert.deepEqual([h.tool, h.count, h.client], ["move_notes", 12, "A program on your computer"]); assert.match(h.summary, /→ Work$/); assert.equal("args" in h, false);
  assert.deepEqual(await a.call("POST", `ai/held/${h.id}`, { allow: false }), { done: false }); assert.equal(await moved(), 0); assert.equal(await seen(), 0);
  await assert.rejects(a.call("POST", `ai/held/${h.id}`, { allow: true }), { code: "missing" });
  await x.ask("move_notes", { notes: ids, folder: "Work" }); [h] = await held();
  assert.deepEqual(await a.call("POST", `ai/held/${h.id}`, { allow: true }), { done: true }); assert.equal(await moved(), 12);
  // One undo takes all of it back. One yes is for one change only.
  await a.call("POST", `ai/undo/${(await a.call("GET", "ai")).log[0].id}`); assert.equal(await moved(), 0);
  assert.equal((await x.ask("trash_notes", { notes: ids })).status, "waiting for the user"); [h] = await held();
  // The owner can also let this connection work for ten minutes.
  assert.deepEqual(await a.call("POST", `ai/held/${h.id}`, { allow: true, minutes: 10 }), { done: true });
  await a.call("POST", `ai/undo/${(await a.call("GET", "ai")).log[0].id}`);
  assert.equal((await x.ask("archive_notes", { notes: ids, archived: true })).notes, 12);
});

test("many small changes one after the other count together, new notes do not", async () => {
  const x = await link("write"); let r;
  for (let i = 0; i < 32; i++) assert.equal((await x.ask("create_note", { title: "Series " + i, content: "a" })).status, "created");
  const l = (await x.ask("search_notes", { query: "Series", limit: 100 })).notes; assert.equal(l.length, 32);
  for (const [i, n] of l.entries()) { r = await x.ask("append_to_note", { note: n.id, content: "b" }); assert.equal(r.status, i < 30 ? "added" : "waiting for the user", i); }
  assert.equal((await a.call("GET", "ai")).held.length, 2);
  // Ending the connection also drops what it was waiting for; so does making a note private.
  const y = (await a.call("GET", "ai")).held[0]; const cur = await a.get("n:" + l[30].id); await a.put("n:" + l[30].id, { id: l[30].id, private: true, head: "x", cipher: "y", createdAt: 1, updatedAt: 2 }, cur.ver);
  assert.ok(!(await a.call("GET", "ai")).held.some((h) => h.id === y.id));
  await a.call("DELETE", `ai/grants/${x.grant}`); assert.equal((await a.call("GET", "ai")).held.length, 0);
});

test("a change too large to be undone is refused whole", async () => {
  const x = await link("write"), ids = Array.from({ length: 8 }, (_, i) => "long" + i);
  for (const id of ids) await a.put("n:" + id, note(id, id, "កំណត់ត្រា ".repeat(9000)));
  assert.match((await x.ask("archive_notes", { notes: ids, archived: true })).refused, /too long to change in one step/);
  assert.equal((await a.get("n:long0")).archived, undefined); assert.equal((await x.ask("archive_notes", { notes: ids.slice(0, 2), archived: true })).notes, 2);
  for (const id of ids) { const c = await a.get("n:" + id); await a.put("n:" + id, null, c.ver); }
});

test("tasks of all notes, and long transcripts to the end", async () => {
  const x = await link("read"), t = await x.ask("list_tasks", { folder: "Work" });
  assert.deepEqual([t.totalTasks, t.notes[0].tasks, t.notes[0].folder], [1, [{ text: "Print the menu", checked: false }], "Work"]);
  await a.put("n:meet", note("meet", "Team meeting", "- [ ] Call the printer\n- [x] Book the room")); const h = await a.upload(new Uint8Array([9]));
  const words = Array.from({ length: 9000 }, (_, i) => "word" + i).join(" "); await a.put("a:rec", { id: "rec", note: "meet", name: "Meeting.m4a", mime: "audio/mp4", text: words, blob: h });
  const all = await x.ask("list_tasks"), m = all.notes.find((n) => n.note === "meet"); assert.deepEqual(m.tasks, [{ text: "Call the printer", checked: false }]);
  assert.deepEqual((await x.ask("list_tasks", { status: "done" })).notes.find((n) => n.note === "meet").tasks, [{ text: "Book the room", checked: true }]);
  assert.match((await x.ask("list_tasks", { status: "late" })).refused, /open, done or all/);
  const p = (await x.ask("read_note", { note: "meet" })).attachments[0]; assert.equal(p.text.length, 4000); assert.equal(p.textLength, words.length);
  let got = "", at = 0; do { const r = await x.ask("read_attachment", { note: "meet", attachment: "meeting.M4A", offset: at }); got += r.text; at = r.nextOffset; } while (at);
  assert.equal(got, words); assert.match((await x.ask("read_attachment", { note: "meet", attachment: "x" })).refused, /"Meeting.m4a"/);
  assert.match((await x.ask("read_attachment", { note: "priv", attachment: "x" })).refused, /no note/);
});

test("files never take the room that notes need", async () => {
  const big = (n) => new Uint8Array(900_000).fill(n); await a.upload(big(1)); await a.upload(big(2));
  await assert.rejects(a.upload(big(3)), { code: "files_full" }); await a.upload(big(1)); // known already
  assert.equal((await a.put("n:still", note("still", "Notes still arrive", "x"))).status, "ok");
  const i = await a.call("GET", "account"); assert.equal(i.fileSpace, 2_000_000); assert.ok(i.fileBytes >= 1_800_000 && i.fileBytes < 1_810_000);
});

test("a note without a title is named by its words or its file", async () => {
  const ai = await link("write");
  await a.put("n:words", note("words", "", "Rent is due")); await a.put("n:onlyfile", note("onlyfile", "", ""));
  await a.put("a:pic", { id: "pic", note: "onlyfile", name: "receipt.jpg", mime: "image/jpeg", size: 5, blob: await a.upload(new Uint8Array([1, 2, 3, 4, 5])), createdAt: 1 });
  await ai.ask("pin_note", { note: "words", pinned: true }); await ai.ask("pin_note", { note: "onlyfile", pinned: true });
  assert.deepEqual((await a.call("GET", "ai")).log.slice(0, 2).map((l) => l.summary), ["receipt.jpg", "Rent is due"]);
});

test("every note knows which AI opened or changed it", async () => {
  const x = await link("write"), n = await x.ask("create_note", { title: "Tracked", content: "a" }); await x.ask("read_note", { note: n.id }); await x.ask("append_to_note", { note: n.id, content: "b" }); await x.ask("list_notes");
  const l = (await a.call("GET", "ai/note/" + n.id)).log; assert.deepEqual(l.map((e) => e.tool), ["append_to_note", "read_note", "create_note"]); assert.ok(l.every((e) => e.note === n.id && e.client === "A program on your computer"));
  // Its title must not stay readable in the list once the note is private.
  const cur = await a.get("n:" + n.id); await a.put("n:" + n.id, { id: n.id, private: true, head: "x", cipher: "y", createdAt: 1, updatedAt: 2 }, cur.ver);
  assert.ok((await a.call("GET", "ai/note/" + n.id)).log.every((e) => e.summary === "")); assert.ok(!JSON.stringify(await a.call("GET", "ai")).includes("Tracked"));
});
