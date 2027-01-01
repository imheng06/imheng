/**
 * The note format, as the app stores it (see RichDoc.kt, Markdown.kt, SearchText.kt and Tags.kt). Both sides
 * are held together by the shared examples in test/markdown.json.
 */

export const MAX_CHARS = 100_000, MAX_TITLE = 300;
const MAX_INDENT = 6, MAX_COLUMNS = 20, MAX_ROWS = 300;
const LEVEL = { t: 1, h: 2, sh: 3 };
const LISTS = new Set(["ul", "ud", "ol", "cb"]);
const type = (b) => b.t ?? "p";

// --- Blocks -------------------------------------------------------------------------------------------------

export const readDoc = (s) => { if (!s) return []; try { return JSON.parse(s).b ?? []; } catch { return []; } };
export const writeDoc = (blocks) => JSON.stringify({ b: normalize(blocks) });

export function textOf(b) {
  if (type(b) === "o") {
    const o = b.o ?? {};
    if (o.t) return o.t.r.map((r) => r.join("\t")).join("\n");
    if (o.g) return o.g.join("\n");
    if (o.u != null) return [o.n ?? "", o.u.startsWith("note:") ? "" : o.u].filter((x) => x.trim()).join(" ");
    return "";
  }
  return (b.s ?? []).map((r) => r.x).join("");
}
export const plain = (blocks) => blocks.map(textOf).join("\n");
export const line = (text, t) => ({ ...(t && t !== "p" ? { t } : {}), ...(text ? { s: [{ x: text }] } : {}) });

const style = (r) => JSON.stringify([!!r.b, !!r.i, !!r.u, !!r.k, r.g ?? 0, r.l ?? null, r.y ?? 0]);
export function normalize(blocks) {
  return blocks.map((b) => {
    const t = type(b);
    if (t === "o") return b.o ? { t, o: b.o.t ? { ...b.o, t: table(b.o.t.r, b.o.t.w) } : b.o } : {};
    if (t === "hr") return { t };
    const r = [];
    for (const x of b.s ?? []) {
      if (!x.x) continue;
      const last = r.at(-1);
      if (last && style(last) === style(x)) r[r.length - 1] = { ...last, x: last.x + x.x }; else r.push(clean(x));
    }
    return clean({ t: t === "p" ? 0 : t, c: t === "cb" && b.c, s: r.length ? r : 0, n: Math.min(Math.max(b.n ?? 0, 0), MAX_INDENT), a: b.a === "s" ? 0 : b.a, f: LEVEL[t] && b.f });
  });
}
/** Leaves out everything that has its standard value, as the app does. */
const clean = (o) => Object.fromEntries(Object.entries(o).filter(([, v]) => v !== undefined && v !== null && v !== false && v !== 0));

function table(rows, widths = []) {
  const c = Math.min(Math.max(1, ...rows.map((r) => r.length)), MAX_COLUMNS);
  const r = rows.slice(0, MAX_ROWS).map((x) => Array.from({ length: c }, (_, i) => x[i] ?? ""));
  return { r: r.length ? r : [Array(c).fill("")], ...(widths.some((w) => w > 0) ? { w: Array.from({ length: c }, (_, i) => widths[i] ?? 0) } : {}) };
}

// --- Markdown -----------------------------------------------------------------------------------------------

const CHECK = /^(\s*)(?:[-*+]\s+)?\[([ xX])](?!\()\s?(.*)$/, BULLET = /^(\s*)([-*+•▪◦–])\s+(.*)$/, NUMBER = /^(\s*)\d{1,4}[.)]\s+(.*)$/;
const HEADING = /^(#{1,6})\s+(.*?)(?:\s+#+)?$/, QUOTE = /^>\s?(.*)$/, RULE = /^\s*(?:-{3,}|\*{3,}|_{3,})\s*$/;
const EMBED = /^!\[((?:[^\]\\]|\\.)*)]\((\S+?)( "small")?\)$/, ALIGNED = /^<(center|right)>(.*)<\/\1>$/;
const TABLE = /^\s*\|?\s*:?-+:?\s*(\|\s*:?-+:?\s*)*\|?\s*$/, CLOSING = /(^|\s)#+$/, LINK = /\[((?:[^\]\\]|\\.)+)]\(([^\s)]+)\)/y;
const ESCAPABLE = "\\*_<[]#-+.)`>=~|!&{", FENCE = "```", FILE = "mynotes:file:", GRAPH = "mynotes:graph", INDENT = "&emsp;";
const space = (c) => c !== undefined && /\s/.test(c);

function numbers(blocks) {
  const n = Array(MAX_INDENT + 1).fill(0);
  return blocks.map((b) => {
    const t = type(b), l = b.n ?? 0;
    if (!LISTS.has(t)) { n.fill(0); return 0; }
    n.fill(0, l + 1);
    if (t === "ol") return ++n[l];
    n[l] = 0; return 0;
  });
}

export function render(blocks) {
  const num = numbers(blocks), out = [];
  blocks.forEach((b, i) => {
    const t = type(b), mono = t === "m";
    if (mono && type(blocks[i - 1] ?? {}) !== "m") out.push(FENCE);
    out.push(mono ? textOf(b) : t === "hr" ? "---" : t === "o" ? renderEmbed(b.o ?? {}) : renderLine(b, t, num[i]));
    if (mono && type(blocks[i + 1] ?? {}) !== "m") out.push(FENCE);
  });
  return out.join("\n");
}

function renderEmbed(e) {
  const name = (s) => (s ?? "").replaceAll("\\", "\\\\").replaceAll("]", "\\]").replaceAll("\n", " ");
  const small = e.z ? ' "small"' : "";
  if (e.f != null) return `![${name(e.n)}](${FILE}${e.f}${small})`;
  if (e.g) return `![${name(e.g.join("; "))}](${GRAPH}${small})`;
  if (e.u != null) return `![${name(e.n)}](${e.u.replaceAll(" ", "%20").replaceAll(")", "%29")}${small})`;
  if (e.t) return table(e.t.r).r.map((r, i) => "| " + r.map((c) => c.replaceAll("\\", "\\\\").replaceAll("|", "\\|").replaceAll("\n", "<br>")).join(" | ") + " |" + (i ? "" : "\n| " + r.map(() => "---").join(" | ") + " |")).join("\n");
  return "";
}

function renderLine(b, t, number) {
  let s = (b.s ?? []).map(renderRun).join("");
  const a = b.a === "c" ? "center" : b.a === "e" ? "right" : "";
  if (t === "p" && !a && [CHECK, BULLET, NUMBER, HEADING, QUOTE, RULE, EMBED].some((x) => x.test(s)) || t === "p" && !a && (s.startsWith(FENCE) || s.trimStart().startsWith("|"))) {
    const lead = s.search(/\S/);
    if (lead >= 0) { const at = /\d/.test(s[lead]) ? s.search(/[.)]/) : lead; s = s.slice(0, at) + (ESCAPABLE.includes(s[at]) ? "\\" : "\u200B") + s.slice(at); }
  }
  if ((t === "ul" || t === "ud") && CHECK.test(s)) s = "\\" + s;
  if (LEVEL[t] && CLOSING.test(s)) s = s.slice(0, -1) + "\\" + s.slice(-1);
  const lead = { t: "# ", h: "## ", sh: "### ", q: "> ", ul: "- ", ud: "– ", ol: number + ". ", cb: b.c ? "- [x] " : "- [ ] " }[t] ?? "";
  return (LISTS.has(t) ? "\t" : INDENT).repeat(b.n ?? 0) + lead + (a ? `<${a}>${s}</${a}>` : s);
}

function renderRun(r) {
  const core = r.x.trim();
  if (!core) return r.x;
  const lead = r.x.slice(0, r.x.length - r.x.trimStart().length), tail = r.x.slice(lead.length + core.length);
  const m = (r.k ? "~~" : "") + (r.g ? "==" : "") + (r.b ? "**" : "") + (r.i ? "*" : "");
  let s = lead + (r.y ? `<c${r.y}>` : "") + (r.u ? "<u>" : "") + m + (r.g > 1 ? `{${r.g}}` : "") + (r.l ? "[" : "");
  for (let i = 0; i < core.length; i++) {
    const c = core[i];
    if ("\\*<".includes(c) || (c === "=" || c === "~") && (core[i + 1] === c || core[i - 1] === c || i === 0 || i === core.length - 1) || c === "[" && core.includes("](") || c === "]" && r.l || c === "&" && core.startsWith(INDENT, i) || c === "{" && i === 0 && r.g) s += "\\";
    s += c;
  }
  if (r.l) s += `](${r.l.replaceAll(" ", "%20").replaceAll(")", "%29")})`;
  return s + [...m].reverse().join("") + (r.u ? "</u>" : "") + (r.y ? `</c${r.y}>` : "") + tail;
}

export function parse(text) {
  if (!text) return [];
  const lines = text.replaceAll("\r\n", "\n").replaceAll("\r", "\n").split("\n");
  // Tabs count one level each; for spaces the smallest step in the text counts.
  const steps = lines.filter((l) => BULLET.test(l) || NUMBER.test(l) || CHECK.test(l)).map((l) => /^ */.exec(l)[0].length).filter((n) => n > 1);
  const step = steps.length ? steps.reduce((a, b) => Math.min(a, b)) : 2;
  const level = (lead) => [...lead].filter((c) => c === "\t").length + Math.floor([...lead].filter((c) => c === " ").length / step);
  const isRow = (l) => l !== undefined && l.trimStart().startsWith("|"), isRule = (l) => l !== undefined && l.includes("-") && TABLE.test(l);
  const out = [];
  for (let i = 0; i < lines.length;) {
    if (lines[i].startsWith(FENCE)) {
      const end = lines.findIndex((l, k) => k > i && l.trimEnd() === FENCE);
      if (end > 0) { for (let k = i + 1; k < end; k++) out.push(line(lines[k], "m")); i = end + 1; continue; }
    }
    if (isRow(lines[i]) && isRule(lines[i + 1])) {
      const rows = [cells(lines[i])]; i += 2;
      while (isRow(lines[i]) && !(isRow(lines[i + 1]) && isRule(lines[i + 1]))) rows.push(cells(lines[i++]));
      out.push({ t: "o", o: { t: table(rows) } }); continue;
    }
    out.push(block(lines[i++], level));
  }
  return normalize(out);
}

function cells(l) {
  const out = [], s = l.trim().replace(/^\|/, ""); let b = "";
  for (let p = 0; p < s.length; p++) {
    if (s[p] === "\\" && p + 1 < s.length && "|\\".includes(s[p + 1])) b += s[++p];
    else if (s[p] === "|") { out.push(b); b = ""; } else b += s[p];
  }
  if (b.trim()) out.push(b);
  return out.map((c) => c.trim().replaceAll("<br>", "\n"));
}

function block(l, level) {
  let m;
  if ((m = EMBED.exec(l))) {
    const n = m[1].replace(/\\(.)/g, "$1"), to = m[2], z = m[3] ? true : undefined;
    const o = to.startsWith(FILE) ? { f: to.slice(FILE.length), n, z } : to === GRAPH ? { g: n.split(";").map((x) => x.trim()).filter(Boolean), z } : { u: to, n, z };
    if (!o.n) delete o.n; if (!z) delete o.z;
    return { t: "o", o };
  }
  if (RULE.test(l)) return { t: "hr" };
  if ((m = CHECK.exec(l))) return make("cb", m[3], level(m[1]), m[2].toLowerCase() === "x");
  if ((m = BULLET.exec(l))) return make(m[2] === "–" ? "ud" : "ul", m[3], level(m[1]));
  if ((m = NUMBER.exec(l))) return make("ol", m[2], level(m[1]));
  let rest = l, n = 0;
  while (rest.startsWith(INDENT)) { rest = rest.slice(INDENT.length); n++; }
  if ((m = HEADING.exec(rest))) return make(m[1].length === 1 ? "t" : m[1].length === 2 ? "h" : "sh", m[2], n);
  if ((m = QUOTE.exec(rest))) return make("q", m[1], n);
  return make("p", rest, n);
}

function make(t, s, n, c = false) {
  const m = ALIGNED.exec(s);
  return { t, c, n, s: inline(m ? m[2] : s), a: m ? (m[1] === "center" ? "c" : "e") : "s" };
}

function inline(s, base = {}) {
  const out = []; let buf = "", r = { ...base }, p = 0;
  const flush = () => { if (buf) { out.push({ ...r, x: buf }); buf = ""; } };
  while (p < s.length) {
    const c = s[p]; let m;
    if (c === "\\" && p + 1 < s.length && ESCAPABLE.includes(s[p + 1])) { buf += s[p + 1]; p += 2; }
    else if (s.startsWith("**", p) && toggles(s, p, "**", r.b)) { flush(); r = { ...r, b: !r.b }; p += 2; }
    else if (c === "*" && toggles(s, p, "*", r.i)) { flush(); r = { ...r, i: !r.i }; p++; }
    else if (s.startsWith("~~", p) && toggles(s, p, "~~", r.k)) { flush(); r = { ...r, k: !r.k }; p += 2; }
    else if (s.startsWith("==", p) && toggles(s, p, "==", r.g > 0)) { flush(); p += 2; r = { ...r, g: r.g > 0 ? 0 : +(/^[*]*\{([2-5])\}/.exec(s.slice(p))?.[1] ?? 1) }; }
    else if (c === "{" && r.g > 1 && !buf && s.startsWith(`{${r.g}}`, p) && s.slice(0, p).replace(/\*+$/, "").endsWith("==")) p += 3;
    else if (c === "<" && !r.y && (m = /^<c([1-6])>/.exec(s.slice(p, p + 4))) && s.indexOf(`</c${m[1]}>`, p) > 0) { flush(); r = { ...r, y: +m[1] }; p += 4; }
    else if (r.y && s.startsWith(`</c${r.y}>`, p)) { flush(); r = { ...r, y: 0 }; p += 5; }
    else if (/^<u>/i.test(s.slice(p, p + 3)) && s.toLowerCase().indexOf("</u>", p) > 0) { flush(); r = { ...r, u: true }; p += 3; }
    else if (r.u && /^<\/u>/i.test(s.slice(p, p + 4))) { flush(); r = { ...r, u: false }; p += 4; }
    else if (c === "[" && !r.l && ((LINK.lastIndex = p), (m = LINK.exec(s)))) { flush(); out.push(...inline(m[1], { ...r, l: m[2] })); p += m[0].length; }
    else { buf += c; p++; }
  }
  flush();
  return out;
}

/** An opening marker counts only if it touches text and is closed later, so "2 * 3" stays as typed. */
function toggles(s, p, marker, open) {
  if (open) return true;
  const next = s[p + marker.length];
  if (next === undefined || space(next)) return false;
  for (let q = p + marker.length; (q = s.indexOf(marker, q)) >= 0; q++) {
    let esc = 0;
    while (s[q - 1 - esc] === "\\") esc++;
    if (esc % 2 === 0 && !space(s[q - 1])) return true;
  }
  return false;
}

// --- Search and tags ----------------------------------------------------------------------------------------

/** Khmer text contains invisible word boundaries, which nobody types into a search field. */
export const fold = (s) => (s ?? "").normalize("NFC").replace(/[\u200B-\u200F\u2060\uFEFF\u00AD]/g, "").replace(/[\u00C0-\u024F\u1E00-\u1EFF]/g, (c) => c.normalize("NFD")[0]).toLowerCase().replace(/\s+/g, " ").trim();
export const terms = (q) => [...new Set(fold(q).split(" ").filter(Boolean))].slice(0, 8);

export function snippet(text, words) {
  const flat = text.replace(/\s+/g, " "), low = flat.toLowerCase();
  const at = words.map((w) => low.indexOf(w)).filter((i) => i >= 0);
  const from = Math.max(0, (at.length ? Math.min(...at) : 0) - 60), to = Math.min(flat.length, from + 220);
  return (from > 0 ? "…" : "") + flat.slice(from, to).trim() + (to < flat.length ? "…" : "");
}

const TAG = /(?<![\p{L}\p{N}\p{M}_/#&])#([\p{L}\p{N}_](?:[\p{L}\p{N}\p{M}_\u200B-]*[\p{L}\p{N}\p{M}_])?)/gu;
const isTag = (n) => /\p{L}/u.test(n);
export const tagKey = (n) => fold(n.replace(/^#/, ""));

export function tagsOf(title, blocks) {
  const out = new Map();
  const scan = (s) => { for (const m of s.matchAll(TAG)) { const n = m[1].replaceAll("\u200B", ""); if (isTag(n) && !out.has(tagKey(n))) out.set(tagKey(n), n); } };
  scan(title);
  for (const b of blocks) if (type(b) !== "m") textOf(b).split(/[\n\t]/).forEach(scan);
  return [...out.values()];
}

const without = (s, key) => s.replace(TAG, (all, n) => (isTag(n) && tagKey(n) === key ? "" : all));
export const cleanTag = (s) => { const t = s.trim().replace(/^#+/, "").replace(/\s+/g, "-").replace(/[^\p{L}\p{N}\p{M}_-]/gu, "").replace(/^-+|-+$/g, "").slice(0, 50); return isTag(t) ? t : null; };

export function changeTags(title, blocks, add, remove) {
  for (const k of remove.map(tagKey)) {
    title = without(title, k).trim();
    blocks = blocks.map((b) => {
      if (type(b) === "m") return b;
      if (b.o?.t) return { ...b, o: { ...b.o, t: { ...b.o.t, r: b.o.t.r.map((r) => r.map((c) => without(c, k))) } } };
      if (b.o) return b;
      const l = textOf(b), cut = [...l.matchAll(TAG)].filter((m) => isTag(m[1]) && tagKey(m[1]) === k).map((m) => [m.index, m.index + m[0].length]);
      if (!cut.length) return b;
      let at = 0;
      return { ...b, s: b.s.map((r) => { const x = [...Array(r.x.length).keys()].filter((i) => !cut.some(([f, t]) => at + i >= f && at + i < t)).map((i) => r.x[i]).join(""); at += r.x.length; return { ...r, x }; }) };
    });
  }
  const have = new Set(tagsOf(title, blocks).map(tagKey));
  const fresh = [...new Map(add.map(cleanTag).filter(Boolean).map((t) => [tagKey(t), t])).entries()].filter(([k]) => !have.has(k)).map(([, t]) => "#" + t);
  if (fresh.length) {
    const last = blocks.at(-1), onlyTags = last && last.s?.length && textOf(last).trim().split(" ").every((w) => w.startsWith("#"));
    blocks = onlyTags ? [...blocks.slice(0, -1), { ...last, s: [...last.s, { x: " " + fresh.join(" ") }] }] : [...(plain(blocks).trim() || blocks.some((b) => b.o) ? blocks : []), line(fresh.join(" "))];
  }
  return { title, blocks };
}
