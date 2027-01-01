import { describe, expect, it } from "vitest";
import { applySourcePatch } from "../src/source-patch.js";

describe("the live preview source", () => {
  const base = "甲🌕\r\n乙";
  const edit = { baseRevision: 7, revision: 8, baseLength: base.length, from: 1, to: 3, insert: "🌙" };

  it("replaces one Unicode character without changing line endings", () => {
    expect(applySourcePatch(base, 7, edit)).toBe("甲🌙\r\n乙");
  });

  it("handles append, removal and an empty result", () => {
    expect(applySourcePatch(base, 7, { ...edit, from: 6, to: 6 })).toBe(base + "🌙");
    expect(applySourcePatch(base, 7, { ...edit, insert: "" })).toBe("甲\r\n乙");
    expect(applySourcePatch(base, 7, { ...edit, from: 0, to: 6, insert: "" })).toBe("");
  });

  it("rejects lost, reordered or repeated updates and invalid indices", () => {
    expect(applySourcePatch(null, 7, edit)).toBeNull();
    expect(applySourcePatch(base, 8, edit)).toBeNull();
    for (const invalid of [
      { baseRevision: 6 }, { revision: 9 }, { baseLength: 7 }, { from: -1 },
      { to: 7 }, { from: 2.5 }, { to: 0 }, { from: "1" }, { insert: null },
    ]) expect(applySourcePatch(base, 7, { ...edit, ...invalid })).toBeNull();
  });
});
