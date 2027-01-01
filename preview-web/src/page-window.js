import { pageForLine, renderPage } from "./pages.js";

function samePage(before, after, index) {
  const a = before.pages[index];
  const b = after.pages[index];
  return !before.references && !after.references && a.start === b.start
    && a.to - a.from === b.to - b.from
    && before.source.slice(a.from, a.to) === after.source.slice(b.from, b.to);
}

// Each placeholder starts at an estimated height. Once displayed, a page keeps its
// measured height when its DOM is released. Only the current page and its neighbors
// hold rendered HTML, including large KaTeX trees, at any one time.
export class PageWindow {
  constructor(root, plan, previous, request) {
    this.plan = plan;
    const oldIndex = previous?.indexAt(window.scrollY);
    const oldTop = previous?.nodes[oldIndex].getBoundingClientRect().top;
    const oldLine = previous?.plan.pages[oldIndex].start ?? 0;
    const reuse = previous && previous.nodes.length === plan.pages.length;
    this.center = -1;
    this.mounted = reuse ? previous.mounted : new Set();
    if (reuse) {
      this.nodes = previous.nodes;
    } else {
      const fragment = document.createDocumentFragment();
      this.nodes = plan.pages.map((page) => {
        const node = document.createElement("div");
        node.className = "preview-page";
        node.style.height = `${page.rows * 1.78}em`;
        fragment.appendChild(node);
        return node;
      });
      root.replaceChildren(fragment);
    }
    const index = request?.restoreY != null ? this.indexAt(request.restoreY)
      : pageForLine(plan.pages, request?.sourceLine ?? oldLine);
    this.mount(index, reuse ? previous.plan : null);
    if (!request && previous) this.anchor(index, oldTop);
  }

  indexAt(y) {
    let lo = 0;
    let hi = this.nodes.length;
    const target = y - window.scrollY;
    while (hi - lo > 1) {
      const mid = (lo + hi) >>> 1;
      if (this.nodes[mid].getBoundingClientRect().top <= target) lo = mid;
      else hi = mid;
    }
    return lo;
  }

  anchor(index, oldTop) {
    const delta = this.nodes[index].getBoundingClientRect().top - oldTop;
    if (Math.abs(delta) > 0.5) window.scrollBy(0, delta);
  }

  mount(index, previous = null) {
    if (index === this.center) return false;
    const start = Math.max(0, index - 1);
    const end = Math.min(this.nodes.length, index + 2);
    const leaving = [];
    for (const i of this.mounted) {
      if (i < start || i >= end) {
        const node = this.nodes[i];
        leaving.push([i, node.getBoundingClientRect().height]);
      }
    }
    for (const [i, height] of leaving) {
      this.nodes[i].style.height = `${height}px`;
      this.nodes[i].replaceChildren();
      this.mounted.delete(i);
    }
    for (let i = start; i < end; i++) {
      if (this.mounted.has(i) && (!previous || samePage(previous, this.plan, i))) continue;
      const node = this.nodes[i];
      node.style.height = "";
      node.innerHTML = renderPage(this.plan, i);
      this.mounted.add(i);
    }
    this.center = index;
    return true;
  }

  showRequest(request) {
    const index = request.restoreY != null ? this.indexAt(request.restoreY)
      : pageForLine(this.plan.pages, request.sourceLine);
    return this.mount(index);
  }

  showViewport() {
    const index = this.indexAt(window.scrollY + window.innerHeight / 2);
    if (index === this.center) return false;
    const atEnd = window.scrollY + window.innerHeight >= document.documentElement.scrollHeight - 2;
    const top = this.nodes[index].getBoundingClientRect().top;
    this.mount(index);
    if (atEnd) window.scrollTo(0, document.documentElement.scrollHeight);
    else this.anchor(index, top);
    return true;
  }
}
