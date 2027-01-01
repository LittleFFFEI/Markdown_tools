import { describe, expect, it } from "vitest";
import { renderChanges, renderMarkdown } from "../src/renderer.js";
import { indexSourceBlocks, selectSourceBlock } from "../src/scroll-sync.js";

describe("live preview", () => {
  it("renders exactly the new block and accounts for displaced source lines", () => {
    const before = renderChanges("# Heading\n\nalpha\n\n- item\n- next\n\n$$\nx^2\n$$");
    expect(before.blocks).toHaveLength(4);
    const update = renderChanges("# Heading\n\nbeta\nnew line\n\n- item\n- next\n\n$$\nx^2\n$$", before.blocks);
    expect(update.prefix).toBe(1);
    expect(update.suffix).toBe(2);
    expect(update.shift).toBe(1);
    expect(update.html).toContain('data-source-start="2" data-source-end="4"');
    expect(update.html).toContain("beta\nnew line");
    expect(update.html).not.toContain("katex");
    expect(update.html).not.toContain("<ul");
  });

  it("handles insert, delete, no-op and all-empty edits", () => {
    const first = renderChanges("# One\n\n# Two");
    const second = renderChanges("# One\n\n> middle\n\n# Two", first.blocks);
    expect(second).toMatchObject({ prefix: 1, suffix: 1, shift: 2 });
    expect(second.html).toContain("<blockquote");
    const third = renderChanges("# One\n\n# Two", second.blocks);
    expect(third).toMatchObject({ prefix: 1, suffix: 1, shift: -2, html: "" });
    const fourth = renderChanges("# One\n\n# Two", third.blocks);
    expect(fourth).toMatchObject({ prefix: 2, suffix: 0, html: "" });
    expect(renderChanges("", fourth.blocks).blocks).toHaveLength(0);
  });

  it("reparses list and fence boundaries after incomplete input", () => {
    const initial = renderChanges("intro\n\n```\n# Code\n```\n\n## Tail");
    const changed = renderChanges("intro\n\n```\n# Code\n\n## Tail", initial.blocks);
    expect(changed.prefix).toBe(1);
    expect(changed.suffix).toBe(0);
    expect(changed.html).toContain("## Tail");
    expect(changed.html).not.toContain("<h2");
    const bullet = renderChanges("- a\n- b\n\nTail");
    const items = renderChanges("1. a\n2. b\n\nTail", bullet.blocks);
    expect(items.html).toContain("<ol ");
    expect(items.suffix).toBe(1);
  });

  it("updates reference links even if only the definition changes", () => {
    const initial = renderChanges("[site][id]\n\n[id]: https://example.com");
    expect(initial.blocks).toEqual([]);
    const changed = renderChanges("[site][id]\n\n[id]: https://example.org", initial.blocks);
    expect(changed.html).toContain("https://example.org");
    const removed = renderChanges("[site][id]", changed.blocks);
    expect(removed.html).not.toContain("<a ");
  });

  it("isolates global math definitions between renders", () => {
    const source = "$\\gdef\\projectcommand{42}$\n\n$\\projectcommand$";
    const first = renderChanges(source);
    expect(first.blocks).toHaveLength(0);
    expect(first.html).not.toContain('mathcolor="#b3261e"');
    const changed = renderChanges("$\\projectcommand$", first.blocks);
    expect(changed.html).toContain("#b3261e");
    renderMarkdown(source);
    expect(renderMarkdown("$\\projectcommand$")).toContain("#b3261e");
  });

  it("keeps task markers and raw HTML distinct", () => {
    const html = renderMarkdown("- [x] done\n- [ ] todo\n- \\[x] plain\n- <input>");
    expect(html.match(/data-task=/g)).toHaveLength(2);
    expect(html).toContain('data-task="done"');
    expect(html).toContain('data-task="open"');
    expect(html).toContain("[x] plain");
    expect(html).not.toContain("<input>");
  });

  it("identifies only actual task items and keeps shifted source lines on the list", () => {
    const text = "1. [x] done\n   - [ ] todo\n\n> - [X] done\n\n`- [x]`\n\n~~~\n- [x] code\n~~~";
    const html = renderMarkdown(text);
    expect(html.match(/class="task-toggle"/g)).toHaveLength(3);
    expect(html.match(/aria-checked="true"/g)).toHaveLength(2);
    expect(html.match(/aria-checked="false"/g)).toHaveLength(1);
    expect(html).toContain('data-source-start="3" data-source-end="4" data-task="done"');
    expect(renderMarkdown("- [ ] a\n\n  [x] normal paragraph").match(/role="checkbox"/g)).toHaveLength(1);
    expect(renderMarkdown("-\n  [ ] continued")).not.toContain('role="checkbox"');
  });

  it("matches full rendering for initial documents with mixed delimiters and line endings", () => {
    for (const source of [
      "# 第一节\r\n\r\n$z$ 与 \\(x\\)\n\n---\n\n> block",
      "1. list\n   - nested\n\n   more\n\n|x|y|\n|---|---|\n|1|2|",
      "~~~~html\n<script>\n~~~~\n\n\\[\nx^2\n\\]",
      "$$a+b$$\n\n- [x] task",
      "[test](https://example.org) <img src=x>",
    ]) expect(renderChanges(source).html).toEqual(renderMarkdown(source));
  });
});

describe("source index", () => {
  it("agrees with exhaustive selection for nested blocks, gaps, ties and fractional positions", () => {
    const entries = [];
    for (let i = 0; i < 500; i += 5) {
      entries.push({ start: i, end: i + 4, depth: 1 });
      entries.push({ start: i, end: i + 1, depth: 2 });
      entries.push({ start: i + 1, end: i + 3, depth: 2 });
      entries.push({ start: i + 1, end: i + 3, depth: 3 });
    }
    const indexed = indexSourceBlocks([...entries]);
    for (let line = -1; line <= 501; line += 0.25) {
      expect(selectSourceBlock(indexed, line)).toBe(selectSourceBlock(entries, line));
    }
  });

  it("falls back to scanning for non-monotone maps", () => {
    const entries = Array.from({ length: 100 }, (_, i) => ({ start: i, end: i + 1 })).reverse();
    expect(selectSourceBlock(indexSourceBlocks(entries), 16.9).start).toBe(16);
  });
});
