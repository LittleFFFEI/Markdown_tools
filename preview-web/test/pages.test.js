import { describe, expect, it } from "vitest";
import { planPages, renderPage, pageForLine } from "../src/pages.js";
import { renderMarkdown } from "../src/renderer.js";

const note = [
  "## Header with emoji 🌕",
  "Long paragraph with a [reference][site], *emphasis* and $x^2$.",
  "> A quote with two lines\n> and *nested* formatting.",
  "1. numbered\n2. more\n   - [x] child\n   - [ ] other\n\n   Further explanation.",
  "~~~md\n# not a real heading\n\n- [x] inside code\n~~~",
  "|Column A|Column B|\n|---|---|\n|中文|$y$|",
  "$$\nA x = \\lambda B x\n$$",
  "section\n========",
  "---",
].join("\n\n") + "\n\n";

function joined(plan) {
  return plan.pages.map((_, index) => renderPage(plan, index)).join("");
}

describe("windowed preview", () => {
  it("renders the same blocks and global source lines across mixed syntax and references", () => {
    const source = "\r\n" + note.repeat(110).replace(/\n/g, "\r\n") + "[site]: https://example.org\n";
    const plan = planPages(source);
    expect(plan.pages.length).toBeGreaterThan(10);
    expect(joined(plan)).toEqual(renderMarkdown(source));
    expect(plan.pages.map((p) => plan.source.slice(p.from, p.to)).join("")).toEqual(plan.source);
    const parts = plan.pages;
    for (let i = 0; i < parts.length; i++) {
      expect(pageForLine(parts, parts[i].start)).toBe(i);
      expect(pageForLine(parts, parts[i].end - 0.001)).toBe(i);
    }
    expect(pageForLine(parts, -1)).toBe(0);
    expect(pageForLine(parts, Infinity)).toBe(parts.length - 1);
  });

  it("leaves small files, global math definitions and single giant blocks on the full path", () => {
    expect(planPages(note)).toBeNull();
    expect(planPages("$\\gdef\\project{123}$\n\n" + note.repeat(120))).toBeNull();
    expect(planPages("paragraph line\n".repeat(6000))).toBeNull();
    expect(planPages("```\n" + note.repeat(120) + "```")).toBeNull();
  });

  it("keeps the complete tail and correct line numbers on a megabyte of formulas and tables", () => {
    const block = "## 性能段落\n\n中文与公式 $x$。\n\n| 方法 | 复杂度 |\n| --- | --- |\n| CG | \\(O(n)\\) |\n";
    const plan = planPages(block.repeat(10000) + "\n# End");
    const last = plan.pages.length - 1;
    expect(plan.pages.length).toBeGreaterThan(500);
    expect(renderPage(plan, last)).toContain('data-source-start="70001"');
    expect(renderPage(plan, last)).toContain('>End</h1>');
    expect(renderPage(plan, 0).match(/class="katex"/g).length).toBeLessThan(40);
  });

  it("does not split a deep list or a long fenced code block to reach a size target", () => {
    const block = "~~~\n" + "line\n".repeat(1600) + "~~~\n\n";
    const list = "- parent\n" + "    - child\n".repeat(1000) + "\n";
    const source = note.repeat(50) + block + list + note.repeat(50);
    const plan = planPages(source);
    expect(joined(plan)).toEqual(renderMarkdown(source));
  });
});
