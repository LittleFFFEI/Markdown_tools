import MarkdownIt from "markdown-it";
import { katex } from "@mdit/plugin-katex";

const SAFE_SCHEMES = new Set(["http:", "https:", "mailto:"]);
const SOURCE_START_ATTRIBUTE = "data-source-start";
const SOURCE_END_ATTRIBUTE = "data-source-end";

function sourceAttributes(token) {
  if (!Array.isArray(token.map) || token.map.length !== 2) return "";
  const [start, end] = token.map;
  return ` ${SOURCE_START_ATTRIBUTE}="${start}" ${SOURCE_END_ATTRIBUTE}="${end}"`;
}

function installSourcePositions(renderer) {
  renderer.core.ruler.after("block", "source_positions", (state) => {
    for (const token of state.tokens) {
      if (!Array.isArray(token.map) || token.map.length !== 2) continue;
      const offset = state.env.sourceOffset;
      if (offset) token.map = [token.map[0] + offset, token.map[1] + offset];
      if (
        token.nesting === 1
        || token.type === "fence"
        || token.type === "code_block"
        || token.type === "hr"
      ) {
        token.attrSet(SOURCE_START_ATTRIBUTE, String(token.map[0]));
        token.attrSet(SOURCE_END_ATTRIBUTE, String(token.map[1]));
      }
    }
  });

  const originalMathBlock = renderer.renderer.rules.math_block;
  if (originalMathBlock) {
    renderer.renderer.rules.math_block = (...args) => {
      const token = args[0][args[1]];
      return `<div class="math-source-block"${sourceAttributes(token)}>`
        + `${originalMathBlock(...args)}</div>`;
    };
  }
}

export function createRenderer(macros = {}) {
  const renderer = new MarkdownIt({
    html: false,
    linkify: true,
    typographer: false,
    breaks: false,
  }).use(katex, {
    delimiters: "all",
    macros,
    throwOnError: false,
    errorColor: "#b3261e",
    strict: "warn",
  });
  installSourcePositions(renderer);
  renderer.renderer.rules.task_toggle = (tokens, index) => {
    const checked = tokens[index].meta.checked;
    return '<button class="task-toggle" type="button" role="checkbox" aria-label="任务"'
      + ' aria-checked="' + checked + '"></button>';
  };
  renderer.core.ruler.after("inline", "task_markers", ({ tokens, Token }) => {
    for (let i = 2; i < tokens.length; i++) {
      const item = tokens[i - 2];
      if (item.type !== "list_item_open" || tokens[i].type !== "inline"
          || item.map?.[0] !== tokens[i].map?.[0]) continue;
      const first = tokens[i].children?.[0];
      if (first?.type !== "text") continue;
      const task = /^\[([ xX])\][ \t]+/.exec(first.content);
      if (!task || !tokens[i].content.startsWith(task[0])) continue;
      item.attrSet("data-task", task[1] === " " ? "open" : "done");
      first.content = first.content.slice(task[0].length);
      const button = new Token("task_toggle", "button", 0);
      button.meta = { checked: task[1] !== " " };
      tokens[i].children.unshift(button);
    }
  });

  renderer.validateLink = (url) => {
    if (url.startsWith("#")) return true;
    try {
      return SAFE_SCHEMES.has(new URL(url).protocol);
    } catch {
      return false;
    }
  };

  const originalTableOpen = renderer.renderer.rules.table_open
    ?? ((tokens, index, options, environment, self) =>
      self.renderToken(tokens, index, options));
  const originalTableClose = renderer.renderer.rules.table_close
    ?? ((tokens, index, options, environment, self) =>
      self.renderToken(tokens, index, options));
  renderer.renderer.rules.table_open = (...args) =>
    `<div class="table-wrapper">${originalTableOpen(...args)}`;
  renderer.renderer.rules.table_close = (...args) =>
    `${originalTableClose(...args)}</div>`;

  return renderer;
}

const macros = {};
const renderer = createRenderer(macros);

function resetMacros() {
  for (const name of Object.keys(macros)) delete macros[name];
}

export function renderMarkdown(source, env = {}) {
  resetMacros();
  return renderer.render(source ?? "", env);
}

export function dependsOnMathDefinitions(source) {
  return /\\(?:gdef|xdef|global|def|let|newcommand|renewcommand|providecommand)\b/.test(source);
}

// Parse the entire document so that list boundaries, fences and reference definitions are
// always correct. Only render the changed top-level blocks. Cached descriptors never keep
// markdown-it token trees, generated HTML or detached WebView nodes alive.
export function renderChanges(markdown, previous = []) {
  resetMacros();
  const source = markdown.replace(/\r\n?/g, "\n");
  const env = {};
  const tokens = renderer.parse(source, env);
  const lines = [0];
  for (let i = source.indexOf("\n"); i >= 0; i = source.indexOf("\n", i + 1)) {
    lines.push(i + 1);
  }
  const blocks = [];
  const indices = [];
  let reusable = !env.references && !dependsOnMathDefinitions(source);
  for (let i = 0; i < tokens.length; i++) {
    const token = tokens[i];
    if (token.level !== 0 || token.nesting < 0) continue;
    if (!token.map) {
      reusable = false;
      break;
    }
    const [start, end] = token.map;
    blocks.push({
      type: token.type,
      start,
      end,
      source: source.slice(lines[start], lines[end] ?? source.length),
    });
    indices.push(i);
  }
  indices.push(tokens.length);
  const full = () => {
    resetMacros();
    return renderer.renderer.render(tokens, renderer.options, env);
  };
  if (!reusable) return { html: full(), blocks: [], prefix: 0, suffix: 0, shift: 0 };
  const equal = (a, b, shift) =>
    a.type === b.type && a.start === b.start + shift && a.end === b.end + shift &&
    a.source === b.source;
  let prefix = 0;
  let suffix = 0;
  const common = Math.min(previous.length, blocks.length);
  while (prefix < common && equal(blocks[prefix], previous[prefix], 0)) prefix++;
  const shift = common ? blocks[blocks.length - 1].end - previous[previous.length - 1].end : 0;
  while (prefix + suffix < common &&
    equal(blocks[blocks.length - 1 - suffix], previous[previous.length - 1 - suffix], shift)) {
    suffix++;
  }
  const changed = tokens.slice(indices[prefix], indices[blocks.length - suffix]);
  const html = renderer.renderer.render(changed, renderer.options, env);
  // KaTeX can define persistent commands. Never let such a definition leak into another edit.
  if (Object.keys(macros).length) {
    return { html: full(), blocks: [], prefix: 0, suffix: 0, shift: 0 };
  }
  return { html, blocks, prefix, suffix, shift };
}
