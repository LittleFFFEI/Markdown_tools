// Android and the WebView both count offsets in UTF-16 units.
export function applySourcePatch(source, revision, edit) {
  if (
    typeof source !== "string"
    || typeof edit.insert !== "string"
    || edit.baseRevision !== revision
    || edit.revision !== revision + 1
    || edit.baseLength !== source.length
    || !Number.isInteger(edit.from) || !Number.isInteger(edit.to)
    || edit.from < 0 || edit.to < edit.from || edit.to > source.length
  ) return null;
  return source.slice(0, edit.from) + edit.insert + source.slice(edit.to);
}
