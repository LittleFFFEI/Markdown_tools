import { describe, expect, it, vi } from "vitest";
import { readFileSync } from "node:fs";
import { renderMarkdown } from "../src/renderer.js";
import {
  resolveScrollTop,
  selectSourceBlock,
  selectSourceBlockAtPosition,
  sourceLineForBlockPosition,
} from "../src/scroll-sync.js";

const reportedRegression = String.raw`\[
\boxed{
\nu_H(a_-)\ge1,
\qquad
\nu_H(b_+)\le n_H-1.
}
\]`;

describe("Markdown preview renderer", () => {
  it("renders dollar and bracket inline math", () => {
    const html = renderMarkdown("A: $x^2$. B: \\(y^2\\).");
    expect(html.match(/class="katex"/g)?.length).toBe(2);
  });

  it("renders both display math syntaxes", () => {
    const html = renderMarkdown("$$\nx^2\n$$\n\n\\[\ny^2\n\\]");
    expect(html.match(/class="katex-display"/g)?.length).toBe(2);
  });

  it("keeps math delimiters literal inside code", () => {
    const html = renderMarkdown("`$x$`\n\n```\n\\(y\\)\n```");
    expect(html).toContain("<code>$x$</code>");
    expect(html).toContain("\\(y\\)");
    expect(html).not.toContain('class="katex"');
  });

  it("wraps tables in a horizontal scroll container", () => {
    const html = renderMarkdown("| A | B |\n|---|---|\n| 1 | $x$ |");
    expect(html).toContain('<div class="table-wrapper"><table ');
    expect(html).toContain('class="katex"');
  });

  it("annotates rendered blocks with half-open source line ranges", () => {
    const source = String.raw`# Heading

Paragraph
continued

- item
  - nested

\[
x^2
\]

| A | B |
|---|---|
| 1 | 2 |

\`\`\`
code
\`\`\``.replaceAll("\\`", "`");
    const html = renderMarkdown(source);

    expect(html).toContain(
      '<h1 data-source-start="0" data-source-end="1">',
    );
    expect(html).toContain(
      '<p data-source-start="2" data-source-end="4">',
    );
    expect(html).toContain(
      '<ul data-source-start="5" data-source-end="8">',
    );
    expect(html).toContain(
      '<li data-source-start="6" data-source-end="8">',
    );
    expect(html).toMatch(
      /class="math-source-block" data-source-start="\d+" data-source-end="\d+"/,
    );
    expect(html).toMatch(
      /<table data-source-start="\d+" data-source-end="\d+">/,
    );
    expect(html).toMatch(
      /<pre><code data-source-start="\d+" data-source-end="\d+">/,
    );
  });

  it("maps quotes, all math delimiters, blank gaps, rules, and unclosed syntax", () => {
    const source = String.raw`> quoted $x_i$ and \(y_i\)

$$
z_i
$$

\[
w_i
\]

---

**unclosed`;
    const html = renderMarkdown(source);

    expect(html).toMatch(
      /<blockquote data-source-start="0" data-source-end="1">/,
    );
    expect(html.match(/class="katex"/g)?.length).toBe(4);
    expect(html.match(/class="math-source-block"/g)?.length).toBe(2);
    expect(html).toMatch(
      /<hr data-source-start="\d+" data-source-end="\d+">/,
    );
    expect(html).toMatch(
      /<p data-source-start="\d+" data-source-end="\d+">\*\*unclosed<\/p>/,
    );
  });

  it("does not allow raw HTML or javascript links", () => {
    const html = renderMarkdown(
      "<script>alert(1)</script>\n\n[x](javascript:alert(1))",
    );
    expect(html).not.toContain("<script>");
    expect(html).not.toContain('href="javascript:');
  });

  it("does not let an unclosed delimiter consume the page", () => {
    const html = renderMarkdown("价格是 $20。\n\n后续段落仍然存在。");
    expect(html).toContain("后续段落仍然存在");
  });

  it("does not interpret ordinary currency amounts as math", () => {
    const html = renderMarkdown("价格是 $20，折扣后 $18。");
    expect(html).toContain("$20");
    expect(html).toContain("$18");
    expect(html).not.toContain('class="katex"');
  });

  it("emits HTML classes matching the bundled KaTeX 0.18 CSS", () => {
    const html = renderMarkdown(String.raw`$x_i^H + a\neq b$`);
    expect(html).toContain('class="katex-base"');
    expect(html).toContain("katex-sizing reset-size6 size3");
    expect(html).toContain('class="katex-strut"');
    expect(html).toContain('class="katex-inner"');
    expect(html).not.toMatch(/class="(?:base|strut|sizing|inner|stretchy)"/);
  });

  it("renders reported relation and arrow symbols semantically", () => {
    const html = renderMarkdown(
      String.raw`$a\neq b,\quad a\Longrightarrow b$`,
    );
    expect(html).toContain("<mo mathvariant=\"normal\">≠</mo>");
    expect(html).toContain("<mo>⟹</mo>");
    expect(html).not.toContain('class="katex-error"');
  });

  it("renders the reported boxed inertia condition without stale layout classes", () => {
    const html = renderMarkdown(reportedRegression);
    expect(html.match(/<msub><mi>ν<\/mi><mi>H<\/mi><\/msub>/g)).toHaveLength(2);
    expect(html).toContain("katex-stretchy fbox");
    expect(html).not.toContain('class="stretchy fbox"');
    expect(html).not.toContain('class="katex-error"');
  });

  it("renders a systematic KaTeX symbol and structure matrix", () => {
    const formulas = [
      String.raw`\alpha+\beta+\Gamma+\Omega`,
      String.raw`a\neq b,\ a\le b,\ b\ge a,\ a\equiv b,\ a\approx b`,
      String.raw`A\subseteq B,\ A\supsetneq C,\ x\in A,\ y\notin A`,
      String.raw`a\to b,\ a\mapsto b,\ A\Rightarrow B,\ A\Longleftrightarrow B`,
      String.raw`x_i^H+x_{ij}^{(k)}+\prescript{n}{}{A}_m`,
      String.raw`\frac{a+b}{c-d}+\sqrt[n]{x}+\binom{n}{k}`,
      String.raw`\sum_{i=1}^{n}i+\prod_{j=1}^{m}j+\int_a^b f(x)\,dx`,
      String.raw`\left\lVert x\right\rVert_2+\left\langle x,y\right\rangle`,
      String.raw`\hat{x}+\bar{x}+\widetilde{x}+\overbrace{a+b}^{c}`,
      String.raw`\mathbf A+\mathbb R+\mathcal H+\mathfrak g+\operatorname{rank}(A)`,
      String.raw`\begin{bmatrix}a&b\\c&d\end{bmatrix}`,
      String.raw`\begin{cases}x,&x\ge0\\-x,&x<0\end{cases}`,
      String.raw`\boxed{\nu_H(a_-)\ge1,\qquad\nu_H(b_+)\le n_H-1}`,
    ];
    const source = formulas.map((formula) => `\\[\n${formula}\n\\]`).join("\n\n");
    const html = renderMarkdown(source);
    expect(html.match(/class="katex-display"/g)).toHaveLength(formulas.length);
    expect(html.match(/encoding="application\/x-tex"/g)).toHaveLength(
      formulas.length,
    );
    expect(html).not.toContain('class="katex-error"');
  });

  it("renders every atomic math symbol shipped by KaTeX", () => {
    const symbolSource = readFileSync(
      new URL("../node_modules/katex/src/symbols.ts", import.meta.url),
      "utf8",
    );
    const commands = [
      ...new Set(
        [...symbolSource.matchAll(
          /defineSymbol\(math,\s*\w+,\s*(\w+),[^;]+?,\s*"(\\\\[^"]+)"(?:,\s*true)?\);/g,
        )]
          .filter((match) => match[1] !== "accent")
          .map((match) => match[2].replaceAll("\\\\", "\\")),
      ),
    ].filter((command) => command.trim() === command);
    expect(commands.length).toBeGreaterThan(200);

    for (const command of commands) {
      const warnings = [];
      const warningSpy = vi
        .spyOn(console, "warn")
        .mockImplementation((...parts) => warnings.push(parts.join(" ")));
      const html = renderMarkdown(`$${command}$`);
      warningSpy.mockRestore();
      expect(html, `Failed to render ${command}`).toContain('class="katex"');
      expect(html, `KaTeX error for ${command}`).not.toContain(
        'class="katex-error"',
      );
      expect(html, `Stale layout class for ${command}`).not.toMatch(
        /class="(?:base|strut|sizing|inner|stretchy)(?:\s|")/,
      );
      if (command === "\\origof" || command === "\\imageof") {
        expect(warnings, `Expected documented fallback for ${command}`)
          .toHaveLength(1);
        expect(warnings[0]).toContain("No character metrics");
      } else {
        expect(warnings, `Unexpected font warning for ${command}`).toEqual([]);
      }
    }
  });

  it(
    "renders a one-megabyte document without losing the tail",
    () => {
      const paragraph = "## 性能段落\n\n普通文本和中文内容。\n\n";
      const source = paragraph.repeat(
        Math.ceil(1024 * 1024 / paragraph.length),
      ) + "\nTAIL_MARKER";
      const html = renderMarkdown(source);
      expect(html).toContain("TAIL_MARKER");
    },
    15000,
  );
});

describe("source-aware scroll mapping", () => {
  const blocks = [
    { start: 0, end: 20, top: 0, height: 800, depth: 1 },
    { start: 4, end: 8, top: 160, height: 180, depth: 3 },
    { start: 4, end: 8, top: 170, height: 120, depth: 5 },
    { start: 22, end: 24, top: 900, height: 80, depth: 1 },
  ];

  it("prefers the narrowest and deepest block containing the source line", () => {
    expect(selectSourceBlock(blocks, 5)).toEqual(blocks[2]);
  });

  it("selects the nearest block when a blank source line has no element", () => {
    expect(selectSourceBlock(blocks.slice(1), 20)).toEqual(blocks[3]);
  });

  it("interpolates inside a block and aligns the viewport anchor", () => {
    expect(resolveScrollTop({
      blocks: [{ start: 10, end: 20, top: 100, height: 400, depth: 1 }],
      sourceLine: 15,
      viewportFraction: 1 / 3,
      viewportHeight: 300,
      documentHeight: 1200,
    })).toBeCloseTo(200);
  });

  it("clamps source-aware scrolling at document boundaries", () => {
    expect(resolveScrollTop({
      blocks: [{ start: 0, end: 1, top: 0, height: 40, depth: 1 }],
      sourceLine: 0,
      viewportFraction: 1 / 3,
      viewportHeight: 300,
      documentHeight: 1000,
    })).toBe(0);
    expect(resolveScrollTop({
      blocks: [{ start: 99, end: 100, top: 980, height: 40, depth: 1 }],
      sourceLine: 99.9,
      viewportFraction: 1 / 3,
      viewportHeight: 300,
      documentHeight: 1000,
    })).toBe(700);
  });

  it("maps a preview double-click position to the most specific source block", () => {
    const visualBlocks = [
      { start: 10, end: 20, top: 100, height: 400, depth: 1 },
      { start: 13, end: 17, top: 190, height: 140, depth: 4 },
      { start: 14, end: 16, top: 220, height: 60, depth: 6 },
    ];
    const selected = selectSourceBlockAtPosition(visualBlocks, 250);

    expect(selected).toEqual(visualBlocks[2]);
    expect(sourceLineForBlockPosition(selected, 250)).toBeCloseTo(15);
  });

  it("clamps preview positions to a valid line inside the source interval", () => {
    const block = { start: 8, end: 10, top: 100, height: 50, depth: 1 };

    expect(sourceLineForBlockPosition(block, 0)).toBe(8);
    expect(sourceLineForBlockPosition(block, 1000)).toBeCloseTo(9.999);
  });
});
