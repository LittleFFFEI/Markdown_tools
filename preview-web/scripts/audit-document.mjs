import { readFile } from "node:fs/promises";
import { resolve } from "node:path";
import { renderMarkdown } from "../src/renderer.js";

const input = process.argv[2];
if (!input) {
  throw new Error("Usage: npm run audit:document -- <markdown-file>");
}

const source = await readFile(resolve(input), "utf8");
const html = renderMarkdown(source);
const formulas = [
  ...html.matchAll(
    /<annotation encoding="application\/x-tex">([\s\S]*?)<\/annotation>/g,
  ),
];
const errors = [
  ...html.matchAll(/class="katex-error"[^>]*title="([^"]*)"/g),
].map((match) => match[1]);
const obsoleteLayoutClasses = [
  ...html.matchAll(
    /class="(?:base|strut|sizing|inner|stretchy)(?:\s|")/g,
  ),
];
const commands = [
  ...new Set(
    [...source.matchAll(/\\([A-Za-z]+|[^\sA-Za-z])/g)]
      .map((match) => match[1]),
  ),
].sort();

const report = {
  file: resolve(input),
  sourceCharacters: source.length,
  renderedFormulas: formulas.length,
  uniqueTexCommands: commands.length,
  commands,
  katexErrors: errors,
  obsoleteLayoutClasses: obsoleteLayoutClasses.length,
  regressionSymbols: {
    notEqual: html.includes("\u2260"),
    longImplication: html.includes("\u27F9"),
  },
  matchingLayoutClasses: {
    scriptSizing: html.includes("katex-sizing reset-size6 size3"),
    overlay: html.includes('class="katex-inner"'),
    stretchy: html.includes("katex-stretchy"),
  },
};

console.log(JSON.stringify(report, null, 2));

if (
  errors.length > 0
  || obsoleteLayoutClasses.length > 0
  || formulas.length === 0
) {
  process.exitCode = 1;
}
