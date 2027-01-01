// The server must read and write notes exactly as the app does. The app's tests create the examples.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { parse, render, plain, readDoc, writeDoc, tagsOf, fold, changeTags, line, textOf } from "../src/doc.js";

const examples = JSON.parse(readFileSync(new URL("format.json", import.meta.url)));
const sorted = (o) => (Array.isArray(o) ? o.map(sorted) : o && typeof o === "object" ? Object.fromEntries(Object.entries(o).sort().map(([k, v]) => [k, sorted(v)])) : o);

test(`${examples.length} examples from the app give the same result here`, () => {
  for (const e of examples) {
    const b = parse(e.md), at = JSON.stringify(e.md);
    assert.deepEqual(sorted(JSON.parse(writeDoc(b))), sorted({ ...JSON.parse(e.doc) }.b ? JSON.parse(e.doc) : { b: [] }), at);
    assert.equal(render(readDoc(e.doc)), e.back, at);
    assert.equal(plain(readDoc(e.doc)), e.plain, at);
    assert.deepEqual(tagsOf(("#title " + e.md).split(/\r\n|\n|\r/)[0], readDoc(e.doc)), e.tags, at);
    assert.equal(fold(e.md), e.fold, at);
  }
});

test("tags are added once and removed everywhere, also across formatting", () => {
  const blocks = [line("See #work and #home"), { s: [{ x: "#wo" }, { x: "rk", b: true }, { x: " done" }] }];
  const r = changeTags("Plan #work", blocks, ["new tag", "#Home"], ["Work"]);
  assert.equal(r.title, "Plan");
  assert.deepEqual(r.blocks.map(textOf), ["See  and #home", " done", "#new-tag"]);
  assert.deepEqual(changeTags("", r.blocks, ["x"], []).blocks.map(textOf).at(-1), "#new-tag #x");
});
