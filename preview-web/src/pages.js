import { createRenderer, dependsOnMathDefinitions, renderMarkdown } from "./renderer.js";

// Use markdown-it block rules to choose safe breaks. In particular, a newline inside
// a list, table, fence, blockquote or display formula is not a page boundary.
let scanner;
function getScanner() {
  if (!scanner) {
    scanner = createRenderer();
    scanner.block.ruler.before("table", "flush_complete_blocks", (state, _start, _end, silent) => {
      if (!silent && state.level === 0 && state.tokens.length >= 512) {
        // The next top-level rule has not started. Release complete token trees as
        // we go, keeping reference definitions in the shared document environment.
        state.env.consumeBlocks(state.tokens);
        state.tokens.length = 0;
      }
      return false;
    });
  }
  return scanner;
}

export function planPages(markdown) {
  if (markdown.length < 32768 || dependsOnMathDefinitions(markdown)) return null;
  const source = markdown.replace(/\r\n?/g, "\n").replace(/\0/g, "\uFFFD");
  const starts = [0];
  for (let i = source.indexOf("\n"); i !== -1; i = source.indexOf("\n", i + 1)) starts.push(i + 1);
  if (starts.length < 512) return null;
  const pages = [];
  let start = 0;
  let count = 0;
  let total = 0;
  let rows = 0;
  let valid = true;
  const close = (end) => {
    pages.push({
      start, end, from: starts[start], to: starts[end] ?? source.length, rows: Math.max(1, rows),
    });
    start = end;
    count = 0;
    rows = 0;
  };
  const consumeBlocks = (tokens) => {
    for (const token of tokens) {
      if (token.level !== 0 || token.nesting < 0) continue;
      if (!token.map) { valid = false; return; }
      const [first, last] = token.map;
      if (count && (count >= 32 || rows >= 72 || starts[first] - starts[start] >= 6144)) close(first);
      const length = (starts[last] ?? source.length) - starts[first];
      // Offscreen estimates are replaced by measured heights upon first display.
      rows += Math.max(1, last - first, Math.ceil(length / 42));
      if (token.type === "heading_open") rows += 2;
      else if (token.type === "table_open") rows++;
      else if (token.type === "paragraph_open") rows += 0.5;
      count++;
      total++;
    }
  };
  const parser = getScanner();
  const env = { consumeBlocks };
  const tail = [];
  parser.block.parse(source, parser, env, tail);
  consumeBlocks(tail);
  if (!valid || total < 384) return null;
  if (count) close(starts.length);
  return { source, pages, references: env.references };
}

export function renderPage(plan, index) {
  const page = plan.pages[index];
  return renderMarkdown(plan.source.slice(page.from, page.to), {
    sourceOffset: page.start,
    references: plan.references,
  });
}

export function pageForLine(pages, line) {
  let lo = 0;
  let hi = pages.length;
  while (hi - lo > 1) {
    const mid = (lo + hi) >>> 1;
    if (pages[mid].start <= line) lo = mid;
    else hi = mid;
  }
  return lo;
}
