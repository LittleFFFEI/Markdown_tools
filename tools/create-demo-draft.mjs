import { createHash } from "node:crypto";
import { mkdir, writeFile } from "node:fs/promises";
import { dirname, resolve } from "node:path";

const output = resolve(
  process.argv[2] ?? "artifacts/demo-draft.json",
);
const text = `# Formula Test

行内公式：$A u = \\lambda u$。

另一种格式：\\(A u = \\lambda u\\)。

$$
\\int_a^b f(x)\\,dx
$$

\\[
A x = b
\\]

| 方法 | 复杂度 |
| --- | --- |
| CG | \\(O(n)\\) |
| GMRES | $O(mn)$ |

\`$x$\` 保持为代码。`;

const savedContentHash = createHash("sha256").update("").digest("hex");
const snapshot = {
  version: 1,
  text,
  documentUri: null,
  displayName: "formula-demo.md",
  lineEnding: "LF",
  savedContentHash,
  updatedAt: Date.now(),
  selectionStart: text.length,
  selectionEnd: text.length,
  previewMode: "SPLIT",
};

await mkdir(dirname(output), { recursive: true });
await writeFile(output, JSON.stringify(snapshot), "utf8");
console.log(output);
