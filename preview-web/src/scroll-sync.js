function clamp(value, minimum, maximum) {
  return Math.min(maximum, Math.max(minimum, value));
}

// Nested blocks can overlap. Prefix maxima let us skip all earlier blocks whose end
// cannot reach the closest candidate, while preserving source order for exact ties.
const sourceIndexes = new WeakMap();

export function indexSourceBlocks(blocks) {
  if (blocks.length < 32) return blocks;
  const ends = new Float64Array(blocks.length);
  let maxEnd = -Infinity;
  for (let i = 0; i < blocks.length; i++) {
    if (i && blocks[i].start < blocks[i - 1].start) return blocks;
    maxEnd = Math.max(maxEnd, blocks[i].end);
    ends[i] = maxEnd;
  }
  sourceIndexes.set(blocks, ends);
  return blocks;
}

function candidateRange(blocks, line) {
  const ends = sourceIndexes.get(blocks);
  if (!ends) return [0, blocks.length];
  let lo = 0;
  let hi = blocks.length;
  while (lo < hi) {
    const mid = (lo + hi) >>> 1;
    if (blocks[mid].start <= line) lo = mid + 1;
    else hi = mid;
  }
  const distance = Math.max(0, Math.min(
    lo ? line - ends[lo - 1] : Infinity,
    lo < blocks.length ? blocks[lo].start - line : Infinity,
  ));
  let from = lo;
  let to = lo;
  while (from > 0 && line - ends[from - 1] <= distance) from--;
  while (to < blocks.length && blocks[to].start - line <= distance) to++;
  return [from, to];
}

function intervalDistance(block, sourceLine) {
  if (sourceLine < block.start) return block.start - sourceLine;
  if (sourceLine >= block.end) return sourceLine - block.end;
  return 0;
}

export function selectSourceBlock(blocks, sourceLine) {
  if (!Array.isArray(blocks) || blocks.length === 0) return null;

  const compare = (left, right) => {
    const distanceDifference =
      intervalDistance(left, sourceLine) - intervalDistance(right, sourceLine);
    if (distanceDifference !== 0) return distanceDifference;

    const leftContains = left.start <= sourceLine && sourceLine < left.end;
    const rightContains = right.start <= sourceLine && sourceLine < right.end;
    if (leftContains !== rightContains) return leftContains ? -1 : 1;

    const spanDifference =
      (left.end - left.start) - (right.end - right.start);
    if (spanDifference !== 0) return spanDifference;

    return (right.depth ?? 0) - (left.depth ?? 0);
  };

  const [from, to] = candidateRange(blocks, sourceLine);
  let best = blocks[from];
  for (let index = from + 1; index < to; index += 1) {
    if (compare(blocks[index], best) < 0) best = blocks[index];
  }
  return best;
}

export function resolveScrollTop({
  blocks,
  sourceLine,
  viewportFraction,
  viewportHeight,
  documentHeight,
}) {
  const block = selectSourceBlock(blocks, sourceLine);
  if (!block) return 0;

  const span = Math.max(1, block.end - block.start);
  const progress = clamp((sourceLine - block.start) / span, 0, 1);
  const sourceY = block.top + block.height * progress;
  const desiredTop =
    sourceY - viewportHeight * clamp(viewportFraction, 0, 1);
  return clamp(desiredTop, 0, Math.max(0, documentHeight - viewportHeight));
}

function verticalDistance(block, documentY) {
  if (documentY < block.top) return block.top - documentY;
  const bottom = block.top + block.height;
  if (documentY > bottom) return documentY - bottom;
  return 0;
}

export function selectSourceBlockAtPosition(blocks, documentY) {
  if (!Array.isArray(blocks) || blocks.length === 0) return null;

  const compare = (left, right) => {
    const distanceDifference =
      verticalDistance(left, documentY) - verticalDistance(right, documentY);
    if (distanceDifference !== 0) return distanceDifference;

    const heightDifference = left.height - right.height;
    if (heightDifference !== 0) return heightDifference;

    const spanDifference =
      (left.end - left.start) - (right.end - right.start);
    if (spanDifference !== 0) return spanDifference;

    return (right.depth ?? 0) - (left.depth ?? 0);
  };

  let best = blocks[0];
  for (let index = 1; index < blocks.length; index += 1) {
    if (compare(blocks[index], best) < 0) best = blocks[index];
  }
  return best;
}

export function sourceLineForBlockPosition(block, documentY) {
  if (!block) return null;
  const height = Math.max(1, block.height);
  const progress = clamp((documentY - block.top) / height, 0, 1);
  const sourceSpan = Math.max(1, block.end - block.start);
  return clamp(
    block.start + sourceSpan * progress,
    block.start,
    block.end - 0.001,
  );
}

export function collectSourceBlocks(root, scrollTop = 0) {
  if (!root) return [];
  const blocks = [...root.querySelectorAll(
    "[data-source-start][data-source-end]",
  )].flatMap((element) => {
    const start = Number(element.dataset.sourceStart);
    const end = Number(element.dataset.sourceEnd);
    if (!Number.isFinite(start) || !Number.isFinite(end) || end <= start) {
      return [];
    }
    const rect = element.getBoundingClientRect();
    let depth = 0;
    for (let parent = element.parentElement; parent; parent = parent.parentElement) {
      depth += 1;
    }
    return [{
      start,
      end,
      top: rect.top + scrollTop,
      height: Math.max(0, rect.height),
      depth,
      element,
    }];
  });
  return indexSourceBlocks(blocks);
}
