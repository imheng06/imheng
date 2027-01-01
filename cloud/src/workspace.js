import { DurableObject } from "cloudflare:workers";
import { json, random, Refused, same, sha256 } from "./util.js";
import { Held, LARGE_MS, runTool, undoTool } from "./tools.js";
import { assist } from "./assist.js";

const ACCESS_S = 3600, REFRESH_MS = 180 * 86400e3, PAIR_MS = 5 * 60e3;
/** One database row holds at most 2 MB. */
const MAX_ITEM = 1_900_000, MAX_PART = 1_500_000, MAX_LOG = 500, HELD_MS = 86400e3, MAX_HELD = 20;
const KEY = /^(v:1|[fna]:[\w-]{1,64})$/, HASH = /^[0-9a-f]{64}$/;

/**
 * The whole workspace of one person in one SQLite database.
 *
 * Every item (folder, note, attachment, vault) has the number of its last change. A phone asks for everything
 * after the last number it knows, and says which version it changed; if that is not the current one any more,
 * nothing is overwritten and the phone gets the newer one to merge.
 */
export class Workspace extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.db = ctx.storage.sql;
    this.db.exec(`
      CREATE TABLE IF NOT EXISTS meta(k TEXT PRIMARY KEY, v) WITHOUT ROWID;
      CREATE TABLE IF NOT EXISTS items(key TEXT PRIMARY KEY, ver INTEGER NOT NULL, data TEXT, blob TEXT);
      CREATE INDEX IF NOT EXISTS items_ver ON items(ver);
      CREATE INDEX IF NOT EXISTS items_blob ON items(blob) WHERE blob IS NOT NULL;
      CREATE TABLE IF NOT EXISTS files(hash TEXT PRIMARY KEY, size INTEGER, parts INTEGER, at INTEGER) WITHOUT ROWID;
      CREATE TABLE IF NOT EXISTS parts(hash TEXT, n INTEGER, data BLOB, PRIMARY KEY(hash, n)) WITHOUT ROWID;
      CREATE TABLE IF NOT EXISTS devices(id TEXT PRIMARY KEY, name TEXT, token TEXT UNIQUE, created INTEGER, seen INTEGER);
      CREATE TABLE IF NOT EXISTS grants(id TEXT PRIMARY KEY, client TEXT, created INTEGER, seen INTEGER, write INTEGER, folders TEXT, free INTEGER DEFAULT 0);
      CREATE TABLE IF NOT EXISTS tokens(hash TEXT PRIMARY KEY, kind TEXT, grantId TEXT, clientId TEXT, redirect TEXT, challenge TEXT, until INTEGER) WITHOUT ROWID;
      CREATE TABLE IF NOT EXISTS log(id INTEGER PRIMARY KEY, at INTEGER, grantId TEXT, client TEXT, tool TEXT, summary TEXT, ok INTEGER, undo TEXT, undone INTEGER DEFAULT 0, notes TEXT, edits INTEGER DEFAULT 0);
      CREATE TABLE IF NOT EXISTS held(id INTEGER PRIMARY KEY, at INTEGER, grantId TEXT, client TEXT, tool TEXT, args TEXT, summary TEXT, notes TEXT);`);
    // A server that was set up with an earlier version gets the newer columns; nothing else changes.
    for (const [t, c, type] of [["grants", "free", "INTEGER DEFAULT 0"], ["log", "notes", "TEXT"], ["log", "edits", "INTEGER DEFAULT 0"]])
      if (!this.one("SELECT 1 FROM pragma_table_info(?) WHERE name = ?", t, c)) this.db.exec(`ALTER TABLE ${t} ADD COLUMN ${c} ${type}`);
  }

  all(q, ...a) { return this.db.exec(q, ...a).toArray(); }
  one(q, ...a) { return this.all(q, ...a)[0]; }
  meta(k) { return this.one("SELECT v FROM meta WHERE k = ?", k)?.v; }
  setMeta(k, v) { this.db.exec("INSERT INTO meta(k, v) VALUES(?, ?) ON CONFLICT(k) DO UPDATE SET v = excluded.v", k, v); }
  seq() { return this.meta("seq") ?? 0; }

  // --- Items ------------------------------------------------------------------------------------------------

  /** Stores an item and returns its new version. Null as data means deleted. */
  put(key, data, blob = null) {
    const ver = this.seq() + 1;
    this.setMeta("seq", ver);
    this.db.exec("INSERT INTO items(key, ver, data, blob) VALUES(?, ?, ?, ?) ON CONFLICT(key) DO UPDATE SET ver = excluded.ver, data = excluded.data, blob = excluded.blob", key, ver, data, blob);
    return ver;
  }
  item(key) { return this.one("SELECT ver, data FROM items WHERE key = ?", key); }

  /** Tells phones that are looking that there is something new. */
  announce(except) { const m = JSON.stringify({ seq: this.seq() }); for (const w of this.ctx.getWebSockets()) if (w.deserializeAttachment()?.device !== except) try { w.send(m); } catch {} }

  // --- The app's side ---------------------------------------------------------------------------------------

  async fetch(request) {
    try { return await this.api(request); } catch (e) {
      if (e instanceof Refused) return json({ error: e.code, message: e.message }, e.status);
      // Nothing about the request is logged, as it may contain notes.
      return json({ error: /SQLITE_FULL|storage/i.test(String(e?.message)) ? "full" : "server", message: "The cloud could not do this." }, 500);
    }
  }

  async api(request) {
    const url = new URL(request.url), path = url.pathname.slice(5), [root, a, b] = path.split("/"), is = (m, p) => request.method === m && path === p;
    const body = async () => { const o = await request.json().catch(() => null); if (!o || typeof o !== "object") throw new Refused("Invalid request"); return o; };

    if (is("GET", "hello")) return json({ app: "mynotes", api: 1, account: !!this.meta("auth") });
    if (is("POST", "account")) {
      this.slow();
      const o = await body();
      if (!(await same(String(o.setup ?? ""), this.env.SETUP_CODE))) throw new Refused("The setup code is not correct", 403, "setup");
      if (this.meta("auth")) throw new Refused("There is an account already", 409, "exists");
      this.setMeta("auth", await sha256(this.secret(o.auth)));
      return json(await this.device(o.name));
    }
    if (is("POST", "login")) {
      this.slow();
      const o = await body(), auth = this.meta("auth");
      if (!auth) throw new Refused("There is no account yet", 404, "none");
      if (!(await same(await sha256(this.secret(o.auth)), auth))) throw new Refused("The password is not correct", 403, "password");
      return json(await this.device(o.name));
    }

    const token = /^Bearer (\S+)$/.exec(request.headers.get("authorization") ?? "")?.[1];
    const me = token && this.one("SELECT id, seen FROM devices WHERE token = ?", await sha256(token));
    if (!me) throw new Refused("This device is signed out", 401, "signed_out");
    if (me.seen < Date.now() - 3600e3) this.db.exec("UPDATE devices SET seen = ? WHERE id = ?", Date.now(), me.id);

    if (is("GET", "live")) {
      if (request.headers.get("upgrade")?.toLowerCase() !== "websocket") throw new Refused("Expected WebSocket", 426);
      const [client, server] = Object.values(new WebSocketPair());
      for (const w of this.ctx.getWebSockets()) if (w.deserializeAttachment()?.device === me.id) w.close(4000, "Replaced");
      server.serializeAttachment({ device: me.id });
      this.ctx.acceptWebSocket(server);
      server.send(JSON.stringify({ seq: this.seq() }));
      return new Response(null, { status: 101, webSocket: client });
    }
    if (is("GET", "changes")) return json(this.changes(+(url.searchParams.get("since") ?? 0)));
    if (is("POST", "push")) return json(this.push((await body()).changes, me.id));
    if (is("POST", "files")) {
      const l = (await body()).hashes;
      if (!Array.isArray(l) || l.length > 500 || !l.every((h) => HASH.test(h))) throw new Refused("Invalid request");
      return json({ missing: l.filter((h) => !this.one("SELECT 1 FROM files WHERE hash = ?", h)) });
    }
    if (root === "file" && HASH.test(a) && /^\d{1,6}$/.test(b)) {
      if (request.method === "GET") {
        const p = this.one("SELECT data FROM parts WHERE hash = ? AND n = ?", a, +b), f = this.one("SELECT size, parts FROM files WHERE hash = ?", a);
        if (!p || !f) throw new Refused("Not found", 404, "missing");
        return new Response(p.data, { headers: { "content-type": "application/octet-stream", "cache-control": "no-store", "x-parts": f.parts, "x-size": f.size } });
      }
      if (request.method === "PUT") return json(await this.upload(a, +b, +(url.searchParams.get("parts") ?? 0), +(url.searchParams.get("size") ?? -1), await request.arrayBuffer()));
    }

    if (is("GET", "account")) return json({
      seq: this.seq(), bytes: this.db.databaseSize, fileBytes: this.fileBytes(), fileSpace: this.fileSpace(), notes: this.one("SELECT COUNT(*) AS c FROM items WHERE key >= 'n:' AND key < 'n;' AND data IS NOT NULL").c,
      files: this.one("SELECT COUNT(*) AS c FROM items WHERE key >= 'a:' AND key < 'a;' AND data IS NOT NULL").c,
      devices: this.all("SELECT id, name, created, seen FROM devices ORDER BY seen DESC").map((d) => ({ ...d, current: d.id === me.id })),
    });
    if (is("POST", "password")) {
      this.slow();
      const o = await body();
      this.setMeta("auth", await sha256(this.secret(o.auth)));
      // A new password signs every other device out.
      for (const d of this.all("SELECT id FROM devices WHERE id != ?", me.id)) this.signOut(d.id);
      return json({});
    }
    if (request.method === "DELETE" && root === "devices" && a) { this.signOut(a === "current" ? me.id : a); return json({}); }
    if (is("POST", "erase")) {
      this.slow();
      if (!(await same(await sha256(this.secret((await body()).auth)), this.meta("auth")))) throw new Refused("The password is not correct", 403, "password");
      for (const w of this.ctx.getWebSockets()) w.close(4001, "Signed out");
      for (const t of ["items", "files", "parts", "devices", "grants", "tokens", "log", "held", "meta"]) this.db.exec(`DELETE FROM ${t}`);
      return json({});
    }

    if (is("GET", "ai")) return json({
      on: this.aiOn(), grants: this.all("SELECT * FROM grants ORDER BY created").map((g) => ({ ...g, write: !!g.write, folders: g.folders && JSON.parse(g.folders) })),
      held: this.waiting().map((h) => ({ id: h.id, at: h.at, client: h.client, tool: h.tool, summary: h.summary, count: JSON.parse(h.notes).length })), log: this.activity(),
    });
    if (request.method === "GET" && root === "ai" && a === "note" && b) return json({ log: this.activity(b) });
    if (request.method === "POST" && root === "ai" && a === "held" && b) return json(this.decide(+b, await body()));
    if (is("POST", "ai")) { this.setMeta("ai", (await body()).on === true ? 1 : 0); return json({}); }
    if (is("POST", "ai/code")) {
      if (!this.aiOn()) throw new Refused("AI access is off", 409, "off");
      // An unbiased eight-digit number.
      let n; do { n = crypto.getRandomValues(new Uint32Array(1))[0]; } while (n >= 4_200_000_000);
      const code = String(n % 100_000_000).padStart(8, "0");
      this.setMeta("pair", JSON.stringify({ hash: await sha256(code), until: Date.now() + PAIR_MS }));
      return json({ code, seconds: PAIR_MS / 1000 });
    }
    if (root === "ai" && a === "grants" && b) {
      if (request.method === "DELETE") { this.revoke(b); return json({}); }
      if (request.method === "POST") {
        const o = await body(), f = o.folders;
        if (f !== null && !(Array.isArray(f) && f.length <= 2000 && f.every((x) => typeof x === "string"))) throw new Refused("Invalid request");
        this.db.exec("UPDATE grants SET write = ?, folders = ? WHERE id = ?", o.write === true ? 1 : 0, f && JSON.stringify(f), b);
        return json({});
      }
    }
    if (request.method === "POST" && root === "ai" && a === "undo" && b) { const r = undoTool(this, +b); this.announce(); return json(r); }
    if (request.method === "POST" && root === "assist" && a && !b) return json(await assist(this, a, await body()));
    if (is("DELETE", "ai/log")) { this.db.exec("DELETE FROM log"); return json({}); }
    throw new Refused("Not found", 404, "missing");
  }

  aiOn() { return this.meta("ai") === 1; }
  /** What the AI did, newest first; with [note] only what touched that one. */
  activity(note) {
    return this.all(`SELECT id, at, client, tool, summary, ok, undo IS NOT NULL AS undoable, undone, notes FROM log ${note ? "WHERE EXISTS (SELECT 1 FROM json_each(log.notes) j WHERE j.value = ?)" : ""} ORDER BY id DESC LIMIT ${note ? 20 : 200}`, ...(note ? [note] : []))
      .map(({ notes, ...l }) => { const n = JSON.parse(notes ?? "[]"); return { ...l, ok: !!l.ok, undoable: !!l.undoable, undone: !!l.undone, ...(n.length === 1 ? { note: n[0] } : {}) }; });
  }
  waiting() { return this.all("SELECT * FROM held WHERE at > ? ORDER BY id", Date.now() - HELD_MS); }

  /** At most 20 attempts to guess a password or code in ten minutes, all attempts together. */
  slow() {
    const now = Date.now();
    // Kept in the database, because the memory of this object is emptied whenever nobody uses it.
    const tries = JSON.parse(this.meta("tries") ?? "[]").filter((t) => t > now - 600e3);
    if (tries.length >= 20) throw new Refused("Too many attempts. Wait ten minutes.", 429, "busy");
    this.setMeta("tries", JSON.stringify([...tries, now]));
  }
  /** The phone turns the password into a key before sending it, so the password itself never travels. */
  secret(s) { if (typeof s !== "string" || !HASH.test(s)) throw new Refused("Invalid request"); return s; }

  async device(name) {
    const id = crypto.randomUUID(), token = random(), now = Date.now();
    this.db.exec("INSERT INTO devices VALUES(?, ?, ?, ?, ?)", id, String(name ?? "Phone").slice(0, 60), await sha256(token), now, now);
    return { token, device: id };
  }
  signOut(id) {
    this.db.exec("DELETE FROM devices WHERE id = ?", id);
    for (const w of this.ctx.getWebSockets()) if (w.deserializeAttachment()?.device === id) w.close(4001, "Signed out");
  }

  changes(since) {
    const out = [];
    let size = 0, more = false;
    for (const r of this.db.exec("SELECT key, ver, data FROM items WHERE ver > ? ORDER BY ver LIMIT 501", Number.isSafeInteger(since) ? since : 0)) {
      size += (r.data?.length ?? 0) + 60;
      if (out.length && (size > 2_000_000 || out.length === 500)) { more = true; break; }
      out.push(r);
    }
    return { items: out, more, seq: out.at(-1)?.ver ?? this.seq(), held: this.aiOn() ? this.waiting().length : 0 };
  }

  /** All or nothing would block a phone on one bad item, so every item gets its own answer. */
  push(list, device) {
    if (!Array.isArray(list) || list.length > 200) throw new Refused("Invalid request");
    let changed = false;
    const results = list.map((c) => {
      if (!KEY.test(c?.key) || !(c.data === null || typeof c.data === "string") || !Number.isSafeInteger(c.base)) return { key: c?.key, status: "invalid" };
      if (c.data !== null && (c.data.length > MAX_ITEM || new TextEncoder().encode(c.data).length > MAX_ITEM)) return { key: c.key, status: "too_large" };
      const cur = this.item(c.key);
      if (cur && cur.data === c.data) return { key: c.key, status: "ok", ver: cur.ver };
      if ((cur?.ver ?? 0) !== c.base) return cur ? { key: c.key, status: "conflict", ver: cur.ver, data: cur.data } : { key: c.key, status: "conflict", ver: 0, data: null };
      let blob = null;
      if (c.data !== null) {
        try { blob = JSON.parse(c.data).blob ?? null; } catch { return { key: c.key, status: "invalid" }; }
        if (blob !== null && !this.one("SELECT 1 FROM files WHERE hash = ?", blob)) return { key: c.key, status: "no_file" };
      }
      // The activity list must not keep readable copies of notes that were made private or erased.
      if (c.key[0] === "n" && (c.data === null || JSON.parse(c.data).private)) {
        this.db.exec("UPDATE log SET undo = NULL, summary = '' WHERE instr(undo, ?1) > 0 OR instr(notes, ?2) > 0", c.key, JSON.stringify(c.key.slice(2)));
        this.db.exec("DELETE FROM held WHERE instr(notes, ?) > 0", JSON.stringify(c.key.slice(2)));
      }
      changed = true;
      return { key: c.key, status: "ok", ver: this.put(c.key, c.data, blob) };
    });
    if (changed) { this.announce(device); this.tidy(); }
    return { results, seq: this.seq() };
  }

  fileBytes() { return this.one("SELECT SUM(size) AS s FROM files").s ?? 0; }
  /** A database on the free plan holds 1 GB. Files leave room in it, so that notes always fit. STORAGE_MB tells of a larger plan. */
  fileSpace() { return Math.max(0, +(this.env.STORAGE_MB ?? 1000) - 200) * 1e6; }

  async upload(hash, n, parts, size, data) {
    if (!(parts > 0 && parts <= 100_000 && n < parts && size >= 0) || data.byteLength > MAX_PART) throw new Refused("Invalid request");
    if (this.one("SELECT 1 FROM files WHERE hash = ?", hash)) return { done: true };
    if (!this.meta("up:" + hash) && this.fileBytes() + size > this.fileSpace()) throw new Refused("The space for files is used up", 507, "files_full");
    this.db.exec("INSERT INTO parts VALUES(?, ?, ?) ON CONFLICT(hash, n) DO UPDATE SET data = excluded.data", hash, n, data);
    if (!this.meta("up:" + hash)) { this.setMeta("up:" + hash, Date.now()); this.tidy(); }
    const have = this.one("SELECT COUNT(*) AS c, SUM(LENGTH(data)) AS s FROM parts WHERE hash = ?", hash);
    if (have.c < parts) return { done: false };
    if (have.s !== size) { this.db.exec("DELETE FROM parts WHERE hash = ?", hash); throw new Refused("The file arrived damaged", 409, "damaged"); }
    this.db.exec("INSERT OR IGNORE INTO files VALUES(?, ?, ?, ?)", hash, size, parts, Date.now());
    this.db.exec("DELETE FROM meta WHERE k = ?", "up:" + hash);
    return { done: true };
  }

  tidy() { this.ctx.storage.getAlarm().then((t) => t ?? this.ctx.storage.setAlarm(Date.now() + 86400e3)); }

  /** Once a day after changes: removes files no note uses, unfinished uploads and expired logins. */
  async alarm() {
    const old = Date.now() - 86400e3;
    for (const { hash } of this.all("SELECT hash FROM files WHERE at < ? AND NOT EXISTS (SELECT 1 FROM items WHERE blob = hash)", old)) { this.db.exec("DELETE FROM files WHERE hash = ?", hash); this.db.exec("DELETE FROM parts WHERE hash = ?", hash); }
    for (const { k } of this.all("SELECT k FROM meta WHERE k LIKE 'up:%' AND v < ?", old)) { this.db.exec("DELETE FROM parts WHERE hash = ?", k.slice(3)); this.db.exec("DELETE FROM meta WHERE k = ?", k); }
    this.db.exec("DELETE FROM tokens WHERE until < ?", Date.now());
    this.db.exec("DELETE FROM held WHERE at < ?", Date.now() - HELD_MS);
  }

  webSocketMessage() {}
  webSocketClose(ws, code) { try { ws.close(code === 1005 || code === 1006 ? 1000 : code); } catch {} }

  // --- ChatGPT and Claude -----------------------------------------------------------------------------------

  /** Runs one tool in one step: if something fails half-way, nothing is changed. */
  tool(grantId, name, args, allowed = false) {
    const g = this.one("SELECT * FROM grants WHERE id = ?", grantId);
    if (!g) return { ok: false, text: "This connection was ended in MyNotes." };
    if (!this.aiOn()) return { ok: false, text: "The user has turned AI access off in MyNotes." };
    const before = this.seq(), grant = { ...g, folders: g.folders && JSON.parse(g.folders) }, tool = String(name).slice(0, 40);
    let r;
    try {
      // The entry in the activity list belongs to the change: there is never one without the other.
      r = this.ctx.storage.transactionSync(() => { const x = runTool(this, grant, name, args, allowed); this.note(g, tool, x.summary, 1, x); return x; });
    } catch (e) {
      if (e instanceof Held) return this.hold(g, tool, args, e);
      if (!(e instanceof Refused)) throw e;
      this.note(g, tool, e.message, 0); r = { error: e.message };
    }
    if (this.seq() !== before) this.announce();
    return r.error ? { ok: false, text: r.error } : { ok: true, text: JSON.stringify(r.result) };
  }

  note(g, tool, summary, ok, { undo = null, notes = [], edits = 0 } = {}) {
    this.db.exec("INSERT INTO log(at, grantId, client, tool, summary, ok, undo, notes, edits) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)", Date.now(), g.id, g.client, tool, (summary ?? "").slice(0, 300), ok, undo, JSON.stringify(notes), edits);
    this.db.exec("DELETE FROM log WHERE id <= (SELECT MAX(id) FROM log) - ?", MAX_LOG);
  }

  /** Puts a large change aside until the user has seen it on the phone. */
  hold(g, tool, args, { summary, notes }) {
    const text = JSON.stringify(args), l = this.waiting().filter((h) => h.grantId === g.id), same = l.find((h) => h.tool === tool && h.args === text);
    if (!same && (l.length >= MAX_HELD || new TextEncoder().encode(text).length > 1_000_000)) return { ok: false, text: "Nothing was changed. Too many large changes are waiting for the user already. Ask them to open MyNotes, Settings, ChatGPT and Claude, and decide." };
    if (!same) { this.db.exec("INSERT INTO held(at, grantId, client, tool, args, summary, notes) VALUES(?, ?, ?, ?, ?, ?, ?)", Date.now(), g.id, g.client, tool, text, (summary ?? "").slice(0, 300), JSON.stringify(notes)); this.tidy(); this.announce(); }
    return { ok: true, text: JSON.stringify({ status: "waiting for the user", changed: 0, notes: notes.length, message: "Nothing has changed yet. The user has to allow large changes in the MyNotes app: Settings, ChatGPT and Claude. Tell them this. Once they allow it, MyNotes carries it out by itself: do not repeat it and do not split it into smaller calls." }) };
  }

  /** The user's answer to a large change. [minutes] lets this connection go on without asking for a short while. */
  decide(id, { allow, minutes }) {
    const h = this.waiting().find((x) => x.id === id);
    if (!h) throw new Refused("This is no longer waiting.", 404, "missing");
    this.db.exec("DELETE FROM held WHERE id = ?", id);
    const g = this.one("SELECT * FROM grants WHERE id = ?", h.grantId);
    if (allow !== true || !g) { if (g) this.note(g, h.tool, h.summary, 0, { notes: JSON.parse(h.notes) }); this.announce(); return { done: false }; }
    if (minutes === LARGE_MS / 60e3) this.db.exec("UPDATE grants SET free = ? WHERE id = ?", Date.now() + LARGE_MS, g.id);
    const r = this.tool(g.id, h.tool, JSON.parse(h.args), true);
    return { done: r.ok, ...(r.ok ? {} : { message: r.text }) };
  }

  revoke(id) { this.db.exec("DELETE FROM held WHERE grantId = ?", id); this.db.exec("DELETE FROM tokens WHERE grantId = ?", id); this.db.exec("DELETE FROM grants WHERE id = ?", id); }

  async pair(code, client, write, clientId, redirect, challenge) {
    try { this.slow(); } catch { return { error: "busy" }; }
    const p = JSON.parse(this.meta("pair") ?? "null");
    if (!this.aiOn() || !p || p.until < Date.now() || !(await same(p.hash, await sha256(code.replace(/\D/g, ""))))) return { error: "wrong" };
    this.db.exec("DELETE FROM meta WHERE k = 'pair'");
    const id = crypto.randomUUID(), c = random(), now = Date.now();
    this.db.exec("INSERT INTO grants(id, client, created, seen, write, folders) VALUES(?, ?, ?, ?, ?, NULL)", id, client, now, now, write ? 1 : 0);
    this.db.exec("INSERT INTO tokens VALUES(?, 'code', ?, ?, ?, ?, ?)", await sha256(c), id, clientId, redirect, challenge, now + 120e3);
    this.announce();
    return { code: c };
  }

  async issue(grant, clientId) {
    const access = random(), refresh = random(), now = Date.now();
    this.db.exec("INSERT INTO tokens VALUES(?, 'access', ?, ?, NULL, NULL, ?)", await sha256(access), grant, clientId, now + ACCESS_S * 1000);
    this.db.exec("INSERT INTO tokens VALUES(?, 'refresh', ?, ?, NULL, NULL, ?)", await sha256(refresh), grant, clientId, now + REFRESH_MS);
    this.tidy();
    return { access, refresh, seconds: ACCESS_S };
  }

  async exchange(code, clientId, redirect, challenge) {
    const h = await sha256(code), c = this.one("SELECT * FROM tokens WHERE hash = ? AND kind = 'code'", h);
    if (!c) return null;
    this.db.exec("DELETE FROM tokens WHERE hash = ?", h);
    if (c.until < Date.now() || c.clientId !== clientId || c.redirect !== redirect || c.challenge !== challenge) { this.revoke(c.grantId); return null; }
    return this.issue(c.grantId, clientId);
  }

  async refresh(token, clientId) {
    const h = await sha256(token), r = this.one("SELECT * FROM tokens WHERE hash = ? AND kind = 'refresh'", h);
    if (!r || r.until < Date.now() || r.clientId !== clientId) return null;
    // The old token works a little longer in case the answer with the new one gets lost.
    this.db.exec("UPDATE tokens SET until = MIN(until, ?) WHERE hash = ?", Date.now() + 600e3, h);
    return this.issue(r.grantId, clientId);
  }

  async check(token) {
    const t = this.one("SELECT t.grantId, t.until, g.seen FROM tokens t JOIN grants g ON g.id = t.grantId WHERE t.hash = ? AND t.kind = 'access'", await sha256(token));
    if (!t || t.until < Date.now()) return null;
    if (t.seen < Date.now() - 600e3) this.db.exec("UPDATE grants SET seen = ? WHERE id = ?", Date.now(), t.grantId);
    return t.grantId;
  }
}
