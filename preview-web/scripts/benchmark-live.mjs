// Compare renderer CPU paths on the same document. No DOM, WebView or debounce time.
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { performance } from "node:perf_hooks";
import { renderChanges, renderMarkdown } from "../src/renderer.js";

const fixture = new URL("../../app/src/androidTest/assets/target-index-regression.md", import.meta.url);
const original = (await readFile(fixture, "utf8")).replace(/\r\n?/g, "\n");
const initial = renderChanges(original);
const mid = Math.floor(initial.blocks.length / 2);
const index = initial.blocks.findIndex((block, i) => i >= mid && block.type === "paragraph_open");
assert.ok(index > 0);
const lines = original.split("\n");
lines[initial.blocks[index].start] = "修订 " + lines[initial.blocks[index].start];
const changed = lines.join("\n");
const after = renderChanges(changed, initial.blocks);
const before = renderChanges(original, after.blocks);
assert.equal(after.prefix + after.suffix, initial.blocks.length - 1);
assert.equal(initial.html, renderMarkdown(original));
assert.equal(initial.html.replace(before.html, () => after.html), renderMarkdown(changed));

const samples = [];
let previous = initial.blocks;
const warmup = 8;
for (let i = 0; i < warmup + 30; i++) {
  const source = i % 2 ? original : changed;
  const row = {};
  // Reverse the order after each pair so both directions run first equally often.
  for (const mode of i % 4 < 2 ? ["full", "patch"] : ["patch", "full"]) {
    const start = performance.now();
    if (mode === "full") renderMarkdown(source);
    else previous = renderChanges(source, previous).blocks;
    row[mode] = +(performance.now() - start).toFixed(3);
  }
  if (i >= warmup) samples.push(row);
}
function median(key) {
  const values = samples.map((row) => row[key]).sort((a, b) => a - b);
  return +((values[14] + values[15]) / 2).toFixed(3);
}
console.log(JSON.stringify({
  node: process.version, fixture: "target-index-regression.md",
  sourceLength: original.length, blocks: initial.blocks.length,
  formulas: initial.html.split("application/x-tex").length - 1,
  reusedBlocks: after.prefix + after.suffix, verifiedHtml: true,
  warmup, measured: samples.length, fullMedianMs: median("full"), patchMedianMs: median("patch"),
  samplesMs: samples,
}, null, 2));
