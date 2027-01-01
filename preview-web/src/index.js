import "katex/dist/katex.min.css";
import "./styles.css";
import { renderChanges, renderMarkdown } from "./renderer.js";
import { applySourcePatch } from "./source-patch.js";
import { planPages } from "./pages.js";
import { PageWindow } from "./page-window.js";
import {
  collectSourceBlocks,
  resolveScrollTop,
  selectSourceBlockAtPosition,
  sourceLineForBlockPosition,
} from "./scroll-sync.js";

const preview = document.querySelector("#preview");
let latestScrollRequest = null;
let drivenY = 0;
let revision = 0;
let currentSource = null;
let pendingScrollFrame = null;
let lastAppliedSequence = -1;
let cachedSourceBlocks = [];
let renderedBlocks = [];
let pageWindow = null;
let viewportFrame = null;
let pendingGeometryFrame = null;
const sourceNavigationBridgeName = "markdownSourceNavigation";

function parsePayload(serialized) {
  return typeof serialized === "string"
    ? JSON.parse(serialized)
    : serialized;
}

function applyScrollRequest() {
  pendingScrollFrame = null;
  const request = latestScrollRequest;
  if (!request || request.sequence < lastAppliedSequence) return;
  if (pageWindow?.showRequest(request)) rebuildSourceBlockCache();

  const scrollingElement = document.scrollingElement
    ?? document.documentElement;
  const viewportHeight = window.innerHeight;
  const target = resolveScrollTop({
    blocks: cachedSourceBlocks,
    sourceLine: request.sourceLine,
    viewportFraction: request.viewportFraction,
    viewportHeight,
    documentHeight: scrollingElement.scrollHeight,
  });
  const restored = request.restoreBlockTop == null ? null
    : cachedSourceBlocks.find((block) => block.start === request.sourceLine);
  if (restored) {
    window.scrollBy(0, restored.element.getBoundingClientRect().top - request.restoreBlockTop);
  } else {
    window.scrollTo(0, request.restoreY ?? target);
  }
  drivenY = window.scrollY;
  lastAppliedSequence = request.sequence;
  document.documentElement.dataset.scrollSequence = String(request.sequence);
  document.documentElement.dataset.scrollSourceLine = String(request.sourceLine);
  if (Number.isFinite(request.sentAtEpochMillis)) {
    document.documentElement.dataset.scrollLatencyMs = String(
      Math.max(0, Date.now() - request.sentAtEpochMillis),
    );
  }
  const appliedCount =
    Number(document.documentElement.dataset.scrollAppliedCount ?? "0") + 1;
  document.documentElement.dataset.scrollAppliedCount = String(appliedCount);
}

function rebuildSourceBlockCache() {
  const scrollingElement = document.scrollingElement
    ?? document.documentElement;
  cachedSourceBlocks = collectSourceBlocks(
    preview,
    scrollingElement.scrollTop,
  );
}

function sourceBlockForDoubleClick(event, documentY) {
  const sourceElement = event.target instanceof Element
    ? event.target.closest("[data-source-start][data-source-end]")
    : null;
  if (sourceElement && preview.contains(sourceElement)) {
    const cached = cachedSourceBlocks.find(
      (block) => block.element === sourceElement,
    );
    if (cached) return cached;

    const start = Number(sourceElement.dataset.sourceStart);
    const end = Number(sourceElement.dataset.sourceEnd);
    if (Number.isFinite(start) && Number.isFinite(end) && end > start) {
      const scrollingElement = document.scrollingElement
        ?? document.documentElement;
      const rect = sourceElement.getBoundingClientRect();
      return {
        start,
        end,
        top: rect.top + scrollingElement.scrollTop,
        height: Math.max(0, rect.height),
        element: sourceElement,
      };
    }
  }
  return selectSourceBlockAtPosition(cachedSourceBlocks, documentY);
}

function postSourceNavigation(sourceLine) {
  const payload = JSON.stringify({
    type: "navigateToSource",
    sourceLine,
  });
  const bridge = window[sourceNavigationBridgeName];
  if (bridge && typeof bridge.postMessage === "function") {
    bridge.postMessage(payload);
    return;
  }
  window.location.href =
    `markdowneditor://navigate?sourceLine=${encodeURIComponent(sourceLine)}`;
}

function navigateToSourceAtViewportPoint(clientX, clientY, eventTarget = null) {
  const scrollingElement = document.scrollingElement
    ?? document.documentElement;
  const documentY = clientY + scrollingElement.scrollTop;
  const target = eventTarget ?? document.elementFromPoint(clientX, clientY);
  if (target instanceof Element && target.closest(".task-toggle")) return false;
  const block = sourceBlockForDoubleClick({ target }, documentY);
  const sourceLine = sourceLineForBlockPosition(block, documentY);
  if (!Number.isFinite(sourceLine)) return false;

  window.getSelection()?.removeAllRanges();
  document.documentElement.dataset.navigationSourceLine = String(sourceLine);
  postSourceNavigation(sourceLine);
  return true;
}

function handlePreviewDoubleClick(event) {
  if (
    navigateToSourceAtViewportPoint(
      event.clientX,
      event.clientY,
      event.target,
    )
  ) {
    event.preventDefault();
  }
}

function scheduleGeometryRefresh() {
  if (pendingGeometryFrame !== null) return;
  pendingGeometryFrame = window.requestAnimationFrame(() => {
    pendingGeometryFrame = null;
    rebuildSourceBlockCache();
    if (latestScrollRequest) {
      scheduleScroll(latestScrollRequest, true);
    }
  });
}

function scheduleScroll(payload, force = false) {
  const sequence = Number(payload.sequence);
  const sourceLine = Number(payload.sourceLine);
  const viewportFraction = Number(payload.viewportFraction);
  if (
    !Number.isFinite(sequence)
    || !Number.isFinite(sourceLine)
    || !Number.isFinite(viewportFraction)
  ) {
    return;
  }
  if (!force && sequence <= lastAppliedSequence) return;
  if (latestScrollRequest && sequence < latestScrollRequest.sequence) return;

  latestScrollRequest = {
    sequence,
    restoreBlockTop: Number.isFinite(payload.restoreBlockTop) ? payload.restoreBlockTop : null,
    restoreY: Number.isFinite(payload.restoreY) ? Math.max(0, payload.restoreY) : null,
    sourceLine: Math.max(0, sourceLine),
    viewportFraction: Math.min(1, Math.max(0, viewportFraction)),
    sentAtEpochMillis: Number(payload.sentAtEpochMillis),
  };
  if (pendingScrollFrame === null) {
    pendingScrollFrame = window.requestAnimationFrame(applyScrollRequest);
  }
}

function updateDocument(markdown) {
  const plan = planPages(markdown);
  if (plan) {
    document.documentElement.dataset.paged = "true";
    renderedBlocks = [];
    cachedSourceBlocks = [];
    pageWindow = new PageWindow(preview, plan, pageWindow, latestScrollRequest);
    return;
  }
  if (pageWindow) {
    delete document.documentElement.dataset.paged;
    pageWindow = null;
    cachedSourceBlocks = [];
  }
  if (preview.children.length !== renderedBlocks.length) renderedBlocks = [];
  const patch = renderChanges(markdown, renderedBlocks);
  const { prefix, suffix, shift } = patch;
  if (!prefix && !suffix) {
    preview.innerHTML = patch.html;
  } else {
    const children = preview.children;
    const keep = suffix ? children[children.length - suffix] : null;
    if (shift && keep) {
      for (let element = keep; element; element = element.nextElementSibling) {
        const move = (node) => {
          node.dataset.sourceStart = String(Number(node.dataset.sourceStart) + shift);
          node.dataset.sourceEnd = String(Number(node.dataset.sourceEnd) + shift);
        };
        if (element.hasAttribute("data-source-start")) move(element);
        element.querySelectorAll("[data-source-start][data-source-end]").forEach(move);
      }
    }
    const range = document.createRange();
    if (prefix) range.setStartAfter(children[prefix - 1]);
    else range.setStart(preview, 0);
    if (keep) range.setEndBefore(keep);
    else range.setEnd(preview, preview.childNodes.length);
    range.deleteContents();
    if (patch.html) {
      const template = document.createElement("template");
      template.innerHTML = patch.html;
      preview.insertBefore(template.content, keep);
    }
    if (preview.children.length !== patch.blocks.length) {
      // Unknown or multi-element plug-in output must fall back to a complete render.
      preview.innerHTML = renderMarkdown(markdown);
    }
  }
  renderedBlocks = preview.children.length === patch.blocks.length ? patch.blocks : [];
}

function applyRenderPayload(payload) {
  document.documentElement.dataset.theme =
    payload.theme === "dark" ? "dark" : "light";
  document.documentElement.style.setProperty(
    "--preview-font-size",
    `${Math.min(24, Math.max(12, Number(payload.fontSize) || 16))}px`,
  );
  if (payload.type !== "appearance") {
    const bridge = window[sourceNavigationBridgeName];
    const next = payload.type === "patch"
      ? applySourcePatch(currentSource, revision, payload)
      : String(payload.markdown ?? "");
    if (next === null) {
      bridge?.postMessage(JSON.stringify({ type: "needSource", revision: payload.revision }));
      return;
    }
    updateDocument(next);
    revision = payload.revision ?? 0;
    currentSource = null;
    if (payload.trackSource && revision && bridge?.postMessage) {
      currentSource = next;
      bridge.postMessage(JSON.stringify({ type: "sourceReady", revision }));
    }
  }
  scheduleGeometryRefresh();
  if (document.fonts?.status === "loading") document.fonts.ready.then(scheduleGeometryRefresh);
}

function applyPayload(serialized) {
  try {
    const payload = parsePayload(serialized);
    if (payload?.type === "scroll") {
      scheduleScroll(payload);
    } else {
      applyRenderPayload(payload ?? {});
    }
  } catch (error) {
    currentSource = null;
    pageWindow = null;
    delete document.documentElement.dataset.paged;
    revision = 0;
    renderedBlocks = [];
    cachedSourceBlocks = [];
    const title = document.createElement("p");
    title.className = "render-error";
    title.textContent = "预览失败";
    preview.replaceChildren(title);
  }
}

// Rebuilt pages above the viewport have estimated heights again. Locate a visible
// outer block by its global source line so earlier estimates cannot move the reader.
window.previewReadingPosition = () => {
  if (!pageWindow) return null;
  const block = selectSourceBlockAtPosition(
    cachedSourceBlocks.filter((b) => b.element.parentElement?.classList.contains("preview-page")),
    window.scrollY + window.innerHeight / 3,
  );
  if (!block) return null;
  return { revision, line: block.start, top: block.element.getBoundingClientRect().top };
};
window.renderMarkdownPayload = applyPayload;
window.navigateToSourceAtViewportPoint = navigateToSourceAtViewportPoint;
window.addEventListener("message", (event) => {
  if (event.origin === location.origin || event.origin === "" || event.origin === "null") {
    applyPayload(event.data);
  }
});
window.addEventListener("resize", scheduleGeometryRefresh);
document.fonts?.ready?.then(scheduleGeometryRefresh);
preview.addEventListener("dblclick", handlePreviewDoubleClick);
preview.addEventListener("click", (event) => {
  const button = event.target instanceof Element && event.target.closest(".task-toggle");
  if (!button || !revision) return;
  const item = button.closest("li[data-task][data-source-start]");
  const line = Number(item?.dataset.sourceStart);
  if (!Number.isInteger(line) || line < 0) return;
  const bridge = window[sourceNavigationBridgeName];
  bridge?.postMessage(JSON.stringify({
    type: "toggleTask", revision, line, checked: item.dataset.task === "done",
  }));
});
// A manual scroll takes precedence over the previous editor anchor on font load or a task edit.
window.addEventListener("scroll", () => {
  if (pendingScrollFrame === null && Math.abs(window.scrollY - drivenY) > 2) {
    latestScrollRequest = null;
  }
  if (pageWindow && viewportFrame === null) {
    viewportFrame = window.requestAnimationFrame(() => {
      viewportFrame = null;
      if (pageWindow?.showViewport()) rebuildSourceBlockCache();
    });
  }
}, { passive: true });
