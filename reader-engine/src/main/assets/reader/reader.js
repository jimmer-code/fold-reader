(function () {
  "use strict";

  var reader = document.getElementById("fr-reader");
  var viewport = document.getElementById("fr-page-viewport");
  var track = document.getElementById("fr-track");
  var titleNode = document.getElementById("fr-chapter-title");
  var counterNode = document.getElementById("fr-page-counter");
  var overallNode = document.getElementById("fr-overall-progress");
  var bridge = window.FoldReader || {};
  var defaultTypography = {
    fontSizeSp: 18,
    lineHeight: 1.65,
    marginHorizontalDp: 24,
    marginVerticalDp: 20,
    hingeGutterDp: 36,
    swapBilingualSides: false,
    animatePageTurn: true,
    theme: "PAPER"
  };
  var state = {
    mode: "SINGLE_PAGE",
    loadedMode: null,
    loadedSwap: false,
    typography: defaultTypography,
    config: null,
    payload: null,
    chapterIndex: 0,
    spreadIndex: 0,
    totalSpreads: 1,
    totalColumns: 1,
    spreadStep: 1,
    colW: 320,
    colGap: 48,
    spreadPitch: 368,
    anchorBlockId: null,
    progressInChapter: 0,
    renderToken: 0,
    requestToken: 0,
    loading: false,
    atEnd: false
  };
  var resizeTimer = 0;
  var gesture = null;
  var suppressClickUntil = 0;

  function clamp(value, min, max) {
    return Math.max(min, Math.min(max, value));
  }

  let highlights = [];
  let painted = [];
  const linkedNotes = new Map();
  let flashTimer;
  let focusAnchor = null;

  function isSecondary(node) {
    const side = node.closest("[data-fr-side]");
    return !!side && (side.dataset.frSide === "right") !== state.loadedSwap;
  }

  function sideChapter(secondary) {
    if (!secondary) return state.chapterIndex;
    return state.loadedSwap ? state.payload.leftChapterIndex : state.payload.rightChapterIndex;
  }

  function findBlock(id, secondary) {
    if (!/^b[0-9]+$/.test(id)) return null;
    return [...track.querySelectorAll('[data-fr-block="' + id + '"]')]
      .find(node => isSecondary(node) === !!secondary);
  }

  // Offsets are UTF-16 code units in textContent, identical to EpubSearch.
  function textRange(block, start, length) {
    const walker = document.createTreeWalker(block, NodeFilter.SHOW_TEXT);
    const range = document.createRange();
    let offset = 0;
    let started = false;
    while (walker.nextNode()) {
      const node = walker.currentNode;
      const end = offset + node.length;
      if (!started && start < end) {
        range.setStart(node, start - offset);
        started = true;
      }
      if (started && start + length <= end) {
        range.setEnd(node, start + length - offset);
        return range;
      }
      offset = end;
    }
    if (!started) return null;
    range.setEnd(block, block.childNodes.length);
    return range;
  }

  function otherSide(block) {
    const side = block.closest("[data-fr-side]");
    return side && side.parentElement.querySelector('[data-fr-side]:not([data-fr-side="' + side.dataset.frSide + '"])');
  }

  function annotate(paragraph) {
    const selection = window.getSelection();
    if (!selection.rangeCount || selection.isCollapsed) return;
    const range = selection.getRangeAt(0);
    const blocks = [...track.querySelectorAll("[data-fr-block]")].filter(node => range.intersectsNode(node));
    const first = blocks[0];
    if (!first) return;
    const secondary = isSecondary(first);
    const selected = paragraph ? [first] : blocks.filter(node => isSecondary(node) === secondary);
    const counterparts = new Set();
    let charOffset = 0;
    let excerpt = "";
    for (const block of selected) {
      const part = document.createRange();
      part.selectNodeContents(block);
      if (!paragraph && block.contains(range.startContainer)) {
        part.setEnd(range.startContainer, range.startOffset);
        charOffset = part.toString().length;
        part.selectNodeContents(block);
        part.setStart(range.startContainer, range.startOffset);
      }
      if (!paragraph && block.contains(range.endContainer)) part.setEnd(range.endContainer, range.endOffset);
      excerpt += part.toString();
      const other = otherSide(block);
      if (other) counterparts.add(other);
    }
    if (!excerpt.trim()) return;
    bridge.onSelection(JSON.stringify({
      locator: { chapterIndex: sideChapter(secondary), blockId: first.dataset.frBlock, charOffset },
      secondary,
      chapterTitle: secondary ? (state.loadedSwap ? state.payload.leftTitle : state.payload.rightTitle) : state.payload.title,
      excerpt,
      counterpart: [...counterparts].map(node => node.textContent.trim()).join("\n")
    }));
    selection.removeAllRanges();
  }

  function paintHighlights() {
    painted = [];
    linkedNotes.clear();
    if (!state.payload) return;
    if (CSS.highlights) CSS.highlights.clear();
    track.querySelectorAll("mark[data-fr-ink]").forEach(mark => mark.replaceWith(...mark.childNodes));
    track.querySelectorAll("[data-fr-linked]").forEach(node => delete node.dataset.frLinked);
    for (const mark of highlights) {
      const {chapterIndex, blockId, charOffset} = mark.locator;
      if (chapterIndex !== sideChapter(mark.secondary)) continue;
      let number = Number(blockId.slice(1));
      let remaining = mark.length;
      let start = charOffset;
      while (remaining > 0) {
        const block = findBlock("b" + number++, mark.secondary);
        if (!block) break;
        const length = Math.min(remaining, block.textContent.length - start);
        if (length > 0) {
          const range = textRange(block, start, length);
          if (range) {
            if (CSS.highlights) {
              if (!CSS.highlights.has(mark.color)) CSS.highlights.set(mark.color, new Highlight());
              CSS.highlights.get(mark.color).add(range);
            } else {
              wrapRange(block, start, length, mark.color);
            }
            painted.push({block, start, length, id: mark.id});
            const other = mark.linked && otherSide(block);
            if (other && other.textContent.trim()) {
              other.dataset.frLinked = mark.color;
              linkedNotes.set(other, mark.id);
            }
          }
          remaining -= length;
        }
        start = 0;
      }
    }
  }

  // Older WebViews can only paint one text node at a time. Keep inline elements intact.
  function wrapRange(block, start, length, color) {
    const walker = document.createTreeWalker(block, NodeFilter.SHOW_TEXT);
    const pieces = [];
    let offset = 0;
    while (walker.nextNode()) {
      const node = walker.currentNode;
      const end = offset + node.length;
      if (end > start && offset < start + length) {
        const piece = document.createRange();
        piece.setStart(node, Math.max(0, start - offset));
        piece.setEnd(node, Math.min(node.length, start + length - offset));
        pieces.push(piece);
      }
      offset = end;
    }
    for (const piece of pieces) {
      const mark = document.createElement("mark");
      mark.dataset.frInk = color;
      piece.surroundContents(mark);
    }
  }

  function hitHighlight(event) {
    for (const item of painted) {
      if (!item.block.contains(event.target)) continue;
      const range = textRange(item.block, item.start, item.length);
      if (range && [...range.getClientRects()].some(rect =>
        event.clientX >= rect.left && event.clientX <= rect.right &&
        event.clientY >= rect.top && event.clientY <= rect.bottom)) {
        bridge.onHighlightClick(String(item.id));
        return true;
      }
    }
    const linked = linkedNotes.get(event.target.closest("[data-fr-side]"));
    if (linked && !event.target.closest("a")) {
      bridge.onHighlightClick(String(linked));
      return true;
    }
    return false;
  }

  function flash(block, offset, length) {
    clearTimeout(flashTimer);
    const range = textRange(block, offset, length);
    if (!range) return;
    const rect = range.getClientRects()[0];
    if (rect) {
      for (const box of [block.closest(".fr-table"), block.closest(".is-oversized")]) {
        if (!box) continue;
        const bounds = box.getBoundingClientRect();
        box.scrollTop += rect.top - bounds.top - 16;
        box.scrollLeft += rect.left - bounds.left - 16;
      }
    }
    if (CSS.highlights) CSS.highlights.set("focus", new Highlight(range));
    else wrapRange(block, offset, length, "focus");
    flashTimer = setTimeout(paintHighlights, 1600);
  }

  function blocksHtml(blocks) {
    return (blocks || []).map(function (block) {
      return block.outerHtml || "";
    }).join("");
  }

  function setPageDimensions() {
    // Some Android WebViews resolve vh/dvh to zero inside an edge-to-edge AndroidView.
    document.documentElement.style.height = window.innerHeight + "px";
    reader.style.height = window.innerHeight + "px";
    var chromeHeight = (document.getElementById("fr-chrome-top") || {}).offsetHeight || 24;
    chromeHeight += (document.getElementById("fr-chrome-bottom") || {}).offsetHeight || 24;
    var width = Math.max(240, viewport.getBoundingClientRect().width);
    var height = Math.max(1, viewport.getBoundingClientRect().height);
    var mx = Math.max(0, Number(state.typography.marginHorizontalDp || 24));
    var my = Math.max(0, Number(state.typography.marginVerticalDp || 20));
    var gutter = Math.max(0, Number(state.typography.hingeGutterDp || 36));
    var colW, colGap, spreadPitch;
    if (state.mode === "DUAL_PAGE") {
      colW = Math.max(120, (width - 2 * mx - gutter) / 2);
      colGap = gutter;
      spreadPitch = 2 * (colW + colGap);
    } else {
      colW = Math.max(120, width - 2 * mx);
      colGap = 2 * mx;
      spreadPitch = colW + colGap;
    }
    state.colW = colW;
    state.colGap = colGap;
    state.spreadPitch = spreadPitch;
    reader.style.setProperty("--fr-page-h", height + "px");
    reader.style.setProperty("--page-h", height + "px");
    reader.style.setProperty("--fr-font-size", Math.max(10, Number(state.typography.fontSizeSp || 18)) + "px");
    reader.style.setProperty("--font-size", Math.max(10, Number(state.typography.fontSizeSp || 18)) + "px");
    reader.style.setProperty("--fr-line-height", Math.max(1.1, Number(state.typography.lineHeight || 1.65)));
    reader.style.setProperty("--line-height", Math.max(1.1, Number(state.typography.lineHeight || 1.65)));
    reader.style.setProperty("--fr-margin-x", mx + "px");
    reader.style.setProperty("--margin-x", mx + "px");
    reader.style.setProperty("--fr-margin-y", my + "px");
    reader.style.setProperty("--margin-y", my + "px");
    reader.style.setProperty("--fr-hinge-gutter", gutter + "px");
    reader.style.setProperty("--hinge-gutter", gutter + "px");
    reader.style.setProperty("--fr-page-w", width + "px");
    reader.style.setProperty("--fr-column-width", colW + "px");
    reader.style.setProperty("--fr-column-gap", colGap + "px");
    reader.style.setProperty("--fr-chrome-h", chromeHeight + "px");
  }

  function applyTypography() {
    var typography = state.typography || defaultTypography;
    reader.dataset.mode = state.mode;
    reader.dataset.theme = typography.theme || "PAPER";
    setPageDimensions();
    track.classList.toggle("fr-no-animation", typography.animatePageTurn === false);
  }

  function setTitle(title) {
    titleNode.textContent = title || "";
  }

  function waitForAssets(container) {
    container.querySelectorAll("table").forEach(table => {
      const box = document.createElement("div");
      box.className = "fr-table";
      box.tabIndex = 0;
      table.replaceWith(box);
      box.appendChild(table);
    });
    var imagePromises = Array.prototype.map.call(container.querySelectorAll("img"), function (image) {
      if (typeof image.decode === "function") {
        return image.decode().catch(function () {});
      }
      return Promise.resolve();
    });
    var stylePromises = Array.prototype.map.call(document.querySelectorAll("link.fr-chapter-style"), function (link) {
      if (link.sheet) return Promise.resolve();
      return new Promise(function (resolve) {
        link.addEventListener("load", resolve, { once: true });
        link.addEventListener("error", resolve, { once: true });
      });
    });
    var fonts = document.fonts && document.fonts.ready ? document.fonts.ready.catch(function () {}) : Promise.resolve();
    var timeout = new Promise(function (resolve) { window.setTimeout(resolve, 1500); });
    return Promise.race([Promise.all([fonts].concat(imagePromises, stylePromises)), timeout]);
  }

  function appendStylesheets(urls, side) {
    (urls || []).forEach(function (url) {
      var link = document.createElement("link");
      link.className = "fr-chapter-style";
      link.rel = "stylesheet";
      link.dataset.side = side || "primary";
      link.href = url;
      document.head.appendChild(link);
    });
  }

  function clearStylesheets() {
    document.querySelectorAll("link.fr-chapter-style").forEach(function (node) { node.remove(); });
  }

  function createBlockSide(blocks, side) {
    var node = document.createElement("div");
    node.className = "fr-side fr-side-" + side;
    node.dataset.frSide = side;
    node.innerHTML = blocksHtml(blocks);
    return node;
  }

  function createRow(row) {
    var node = document.createElement("section");
    node.className = "fr-row";
    node.dataset.frRowId = row.rowId || "";
    node.appendChild(createBlockSide(row.leftBlocks, "left"));
    var hinge = document.createElement("span");
    hinge.className = "fr-row-hinge";
    hinge.setAttribute("aria-hidden", "true");
    node.appendChild(hinge);
    node.appendChild(createBlockSide(row.rightBlocks, "right"));
    return node;
  }

  function createSpread() {
    var spread = document.createElement("section");
    spread.className = "fr-spread";
    spread.setAttribute("aria-label", "阅读页");
    var content = document.createElement("div");
    content.className = "fr-spread-content";
    spread.appendChild(content);
    return spread;
  }

  function renderInterleaved(payload) {
    var flow = document.createElement("article");
    flow.className = "fr-flow fr-interleaved-flow";
    (payload.rows || []).forEach(function (row) {
      var section = document.createElement("section");
      section.className = "fr-interleaved-row";
      section.dataset.frRowId = row.rowId || "";
      var primary = document.createElement("div");
      primary.className = "fr-primary";
      primary.dataset.frSide = "left";
      primary.innerHTML = blocksHtml(row.leftBlocks);
      var secondary = document.createElement("div");
      secondary.className = "fr-secondary";
      secondary.dataset.frSide = "right";
      secondary.innerHTML = blocksHtml(row.rightBlocks);
      section.appendChild(primary);
      section.appendChild(secondary);
      flow.appendChild(section);
    });
    if (!payload.rows || !payload.rows.length) flow.innerHTML = payload.bodyHtml || blocksHtml(payload.blocks);
    track.appendChild(flow);
    return flow;
  }

  function renderSingle(payload) {
    var flow = document.createElement("article");
    flow.className = "fr-flow";
    flow.innerHTML = payload.bodyHtml || blocksHtml(payload.blocks);
    track.appendChild(flow);
    return flow;
  }

  function appendEndSentinel(flow) {
    var sentinel = document.createElement("span");
    sentinel.className = "fr-end-sentinel";
    sentinel.setAttribute("aria-hidden", "true");
    flow.appendChild(sentinel);
    return sentinel;
  }

  function captureAnchor() {
    if (focusAnchor) return focusAnchor;
    const viewportRect = viewport.getBoundingClientRect();
    const trackLeft = track.getBoundingClientRect().left;
    const pitch = state.mode === "BILINGUAL_SIDE_BY_SIDE" ? viewportRect.width : state.spreadPitch;
    const left = trackLeft + state.spreadIndex * pitch;
    const right = left + viewportRect.width;
    for (const block of track.querySelectorAll("[data-fr-block]")) {
      if (isSecondary(block)) continue;
      const box = block.closest(".fr-table") || block;
      if (![...box.getClientRects()].some(rect => rect.right > left && rect.left < right)) continue;
      let lo = 0;
      let hi = block.textContent.length;
      if (spreadForNode(block) < state.spreadIndex) {
        while (lo < hi) {
          const mid = Math.floor((lo + hi) / 2);
          const range = textRange(block, mid, 1);
          if (range && spreadForNode(block, range) < state.spreadIndex) lo = mid + 1;
          else hi = mid;
        }
      }
      return { blockId: block.dataset.frBlock, charOffset: lo, spreadIndex: state.spreadIndex };
    }
    return { spreadIndex: state.spreadIndex };
  }

  function spreadForNode(node, range) {
    var spread = node.closest(".fr-spread");
    if (spread) {
      var spreads = Array.prototype.indexOf.call(track.children, spread);
      return Math.max(0, spreads);
    }
    var flow = track.querySelector(".fr-flow");
    if (!flow) return 0;
    var mx = Math.max(0, Number(state.typography.marginHorizontalDp || 24));
    var flowRect = flow.getBoundingClientRect();
    // A horizontally scrolling cell can lie several columns beyond its page.
    const target = node.closest(".fr-table") || range || node;
    var rect = target.getClientRects()[0] || node.getBoundingClientRect();
    var relLeft = rect.left - (flowRect.left + mx);
    var pitch = Math.max(1, state.colW + state.colGap);
    var column = Math.max(0, Math.floor((relLeft + 2) / pitch));
    return state.mode === "DUAL_PAGE" ? Math.floor(column / 2) : column;
  }

  function restoreAnchor(anchor) {
    if (!anchor) return;
    const node = findBlock(anchor.blockId, anchor.secondary);
    if (node) {
      const range = textRange(node, anchor.charOffset || 0, 1);
      focusAnchor = anchor;
      state.anchorBlockId = anchor.blockId;
      state.spreadIndex = clamp(spreadForNode(node, range), 0, Math.max(0, state.totalSpreads - 1));
    } else if (typeof anchor.spreadIndex === "number") {
      state.spreadIndex = clamp(anchor.spreadIndex, 0, Math.max(0, state.totalSpreads - 1));
    }
    updateTransform(false);
  }

  function packBilingualRows(rows) {
    var measure = document.createElement("div");
    measure.className = "fr-spread fr-measure";
    measure.style.position = "absolute";
    measure.style.inset = "0";
    measure.style.blockSize = "auto";
    measure.style.visibility = "hidden";
    measure.style.pointerEvents = "none";
    var measureContent = document.createElement("div");
    measureContent.className = "fr-spread-content";
    measure.appendChild(measureContent);
    track.appendChild(measure);
    var nodes = (rows || []).map(function (row) {
      var node = createRow(row);
      measureContent.appendChild(node);
      return node;
    });
    return waitForAssets(measure).then(function () {
      if (!measure.isConnected) return;
      var pageHeight = Math.max(1, viewport.getBoundingClientRect().height - 2 * Number(state.typography.marginVerticalDp || 20));
      var heights = nodes.map(function (node) { return node.getBoundingClientRect().height; });
      measure.remove();
      track.innerHTML = "";
      var spreads = [];
      var current = null;
      var used = 0;
      nodes.forEach(function (node, index) {
        var height = heights[index];
        if (!current || (used > 0 && used + height > pageHeight)) {
          current = createSpread();
          track.appendChild(current);
          spreads.push(current);
          used = 0;
        }
        if (height > pageHeight) {
          node.classList.add("is-oversized");
        }
        current.firstElementChild.appendChild(node);
        used += Math.min(height, pageHeight);
      });
      if (!spreads.length) track.appendChild(createSpread());
      state.totalSpreads = Math.max(1, spreads.length);
      state.totalColumns = state.totalSpreads;
      return state.totalSpreads;
    });
  }

  function countCssColumns(flow) {
    var mx = Math.max(0, Number(state.typography.marginHorizontalDp || 24));
    var pitch = Math.max(1, state.colW + state.colGap);
    var sentinel = flow.querySelector(".fr-end-sentinel");
    if (sentinel) {
      var flowRect = flow.getBoundingClientRect();
      var sentinelRect = sentinel.getBoundingClientRect();
      var endOffset = sentinelRect.left - (flowRect.left + mx);
      if (isFinite(endOffset) && endOffset >= 0) {
        return Math.max(1, Math.floor((endOffset + 1) / pitch) + 1);
      }
    }
    var contentWidth = Math.max(state.colW, (flow.scrollWidth || 0) - 2 * mx);
    return Math.max(1, Math.ceil((contentWidth + state.colGap - 2) / pitch));
  }

  function updateTransform(animate) {
    var width = Math.max(1, viewport.getBoundingClientRect().width);
    var isBilingualGrid = state.mode === "BILINGUAL_SIDE_BY_SIDE" && !!track.querySelector(".fr-spread");
    track.style.inlineSize = "100%";
    if (isBilingualGrid) {
      Array.prototype.forEach.call(track.children, function (child) {
        child.style.flex = "0 0 " + width + "px";
      });
    }
    if (animate === false || state.typography.animatePageTurn === false) track.classList.add("fr-no-animation");
    else track.classList.remove("fr-no-animation");
    var offsetPx = isBilingualGrid ? (state.spreadIndex * width) : (state.spreadIndex * state.spreadPitch);
    track.style.transform = "translateX(-" + offsetPx + "px)";
  }

  function pageLabel() {
    if (state.mode === "DUAL_PAGE") {
      var first = state.spreadIndex * 2 + 1;
      var last = Math.min(state.totalColumns, first + 1);
      return first === last ? first + " / " + state.totalColumns : first + "-" + last + " / " + state.totalColumns;
    }
    return (state.spreadIndex + 1) + " / " + state.totalSpreads;
  }

  function reportState() {
    var progress = state.totalSpreads <= 1 ? 0 : state.spreadIndex / (state.totalSpreads - 1);
    state.progressInChapter = clamp(progress, 0, 1);
    var overall = state.config && Number(state.config.spineCount) > 0
      ? clamp((state.chapterIndex + state.progressInChapter) / Number(state.config.spineCount), 0, 1)
      : state.progressInChapter;
    const anchor = captureAnchor();
    const peer = anchor.secondary ? findBlock(anchor.blockId, true) : null;
    const primary = peer ? otherSide(peer)?.querySelector("[data-fr-block]") : null;
    state.anchorBlockId = primary?.dataset.frBlock || anchor.blockId;
    counterNode.textContent = pageLabel();
    overallNode.textContent = Math.round(overall * 100) + "%";
    if (typeof bridge.onPageState === "function") {
      bridge.onPageState(JSON.stringify({
        chapterIndex: state.chapterIndex,
        chapterTitle: titleNode.textContent || "",
        pageInChapter: state.spreadIndex,
        totalPagesInChapter: state.totalSpreads,
        spreadStep: state.spreadStep,
        progressInChapter: state.progressInChapter,
        overallProgress: overall,
        anchorBlockId: state.anchorBlockId || null,
        charOffset: anchor.secondary ? 0 : anchor.charOffset || 0,
        alignmentStrategy: state.payload && state.payload.alignmentStrategy || null
      }));
    }
  }

  function renderPayload(payload, anchor, targetFragment, atEnd) {
    var token = ++state.renderToken;
    state.payload = payload;
    state.chapterIndex = Number(payload.chapterIndex);
    focusAnchor = null;
    state.spreadIndex = 0;
    state.totalSpreads = 1;
    state.totalColumns = 1;
    state.spreadStep = state.mode === "DUAL_PAGE" ? 2 : 1;
    setTitle(payload.title || payload.leftTitle || "");
    clearStylesheets();
    if (state.mode === "BILINGUAL_SIDE_BY_SIDE" || state.mode === "BILINGUAL_INTERLEAVED") {
      appendStylesheets(payload.leftStylesheets, "left");
      appendStylesheets(payload.rightStylesheets, "right");
    } else {
      appendStylesheets(payload.stylesheets, "primary");
    }
    track.innerHTML = "";
    track.style.transform = "translateX(0px)";
    setPageDimensions();
    var renderPromise;
    if (state.mode === "BILINGUAL_SIDE_BY_SIDE" && payload.rows && payload.rows.length) {
      renderPromise = packBilingualRows(payload.rows);
    } else {
      var flow = state.mode === "BILINGUAL_INTERLEAVED" ? renderInterleaved(payload) : renderSingle(payload);
      appendEndSentinel(flow);
      renderPromise = waitForAssets(flow).then(function () {
        if (token !== state.renderToken) return;
        state.totalColumns = countCssColumns(flow);
        state.totalSpreads = state.mode === "DUAL_PAGE" ? Math.max(1, Math.ceil(state.totalColumns / 2)) : state.totalColumns;
        return state.totalSpreads;
      });
    }
    renderPromise.then(function () {
      if (token !== state.renderToken) return;
      updateTransform(false);
      if (atEnd) state.spreadIndex = Math.max(0, state.totalSpreads - 1);
      paintHighlights();
      restoreAnchor(atEnd ? {spreadIndex: state.spreadIndex} : anchor);
      if (anchor?.length) {
        const target = findBlock(anchor.blockId, anchor.secondary);
        if (target) flash(target, anchor.charOffset, anchor.length);
        delete anchor.length;
      }
      if (targetFragment) {
        var target = document.getElementById(targetFragment);
        if (target) {
          state.spreadIndex = clamp(spreadForNode(target), 0, state.totalSpreads - 1);
          updateTransform(false);
        }
      }
      state.loading = false;
      reportState();
    }).catch(function () {
      if (token !== state.renderToken) return;
      state.loading = false;
      titleNode.textContent = "章节排版失败";
    });
  }

  function loadChapter(index, anchor, targetFragment, atEnd) {
    state.requestToken++;
    state.renderToken++;
    var requestToken = state.requestToken;
    state.loading = true;
    var params = new URLSearchParams();
    params.set("mode", state.mode);
    if (anchor?.secondary) params.set("secondary", String(anchor.chapterIndex));
    params.set("index", String(Math.max(0, Number(index) || 0)));
    params.set("swap", state.typography.swapBilingualSides ? "true" : "false");
    fetch("/api/chapter?" + params.toString(), { cache: "no-store" })
      .then(function (response) {
        if (!response.ok) throw new Error("chapter request failed");
        return response.json();
      })
      .then(function (payload) {
        if (requestToken !== state.requestToken) return;
        state.loadedMode = state.mode;
        state.loadedSwap = !!state.typography.swapBilingualSides;
        renderPayload(payload, anchor, targetFragment, atEnd);
      })
      .catch(function () {
        if (requestToken !== state.requestToken) return;
        state.loading = false;
        titleNode.textContent = "无法打开章节";
      });
  }

  function nextPage() {
    if (state.loading) return;
    focusAnchor = null;
    if (state.spreadIndex < state.totalSpreads - 1) {
      state.spreadIndex++;
      updateTransform(true);
      reportState();
    } else if (typeof bridge.onRequestNextChapter === "function") {
      bridge.onRequestNextChapter();
    }
  }

  function prevPage() {
    if (state.loading) return;
    focusAnchor = null;
    if (state.spreadIndex > 0) {
      state.spreadIndex--;
      updateTransform(true);
      reportState();
    } else if (typeof bridge.onRequestPrevChapter === "function") {
      bridge.onRequestPrevChapter();
    }
  }

  function toggleHud() {
    if (typeof bridge.onToggleHud === "function") bridge.onToggleHud();
  }

  function highlightRow(node) {
    var row = node.closest(".fr-row");
    if (!row) return;
    document.querySelectorAll(".fr-row.is-highlighted").forEach(function (item) {
      if (item !== row) item.classList.remove("is-highlighted");
    });
    row.classList.remove("is-highlighted");
    void row.offsetWidth;
    row.classList.add("is-highlighted");
  }

  function likelyFootnote(link, href) {
    var type = (link.getAttribute("epub:type") || link.getAttribute("data-epub-type") || "").toLowerCase();
    var role = (link.getAttribute("role") || "").toLowerCase();
    var target = (href || "").toLowerCase();
    return type.indexOf("noteref") >= 0 ||
      role.indexOf("doc-noteref") >= 0 ||
      !!link.closest("sup") ||
      /(^|[#/_-])(fn|note|footnote|endnote)[-_0-9]*/i.test(target);
  }

  function handleLink(link) {
    var href = link.getAttribute("href") || "";
    var resolved = link.getAttribute("data-fr-resolved-href") || href;
    var sideNode = link.closest("[data-fr-side]");
    var side = sideNode ? (sideNode.dataset.frSide || "left") : "left";
    var text = (link.textContent || "").trim();
    if (likelyFootnote(link, href)) {
      if (typeof bridge.onFootnoteClicked === "function") {
        var chapterHref = side === "right"
          ? (state.payload && state.payload.rightHref) || ""
          : (state.payload && (state.payload.href || state.payload.leftHref)) || "";
        bridge.onFootnoteClicked(side, chapterHref, href, text);
      }
      return;
    }
    if (href.charAt(0) === "#") {
      var local = document.getElementById(href.substring(1));
      if (local) {
        focusAnchor = null;
        state.spreadIndex = clamp(spreadForNode(local), 0, state.totalSpreads - 1);
        updateTransform(false);
        reportState();
      }
      return;
    }
    if (/^(data:|mailto:|https?:|javascript:)/i.test(href)) return;
    if (typeof bridge.onInternalLinkClicked === "function") {
      var linkChapterHref = side === "right"
        ? (state.payload && state.payload.rightHref) || ""
        : (state.payload && (state.payload.href || state.payload.leftHref)) || "";
      bridge.onInternalLinkClicked(side, linkChapterHref, href || resolved);
    }
  }

  viewport.addEventListener("click", function (event) {
    if (Date.now() < suppressClickUntil) {
      event.preventDefault();
      return;
    }
    if (!window.getSelection().isCollapsed || hitHighlight(event)) {
      event.preventDefault();
      return;
    }
    var link = event.target.closest ? event.target.closest("a") : null;
    if (link && viewport.contains(link)) {
      event.preventDefault();
      handleLink(link);
      return;
    }
    var row = event.target.closest ? event.target.closest(".fr-row") : null;
    if (row) highlightRow(row);
    var ratio = event.clientX / Math.max(1, viewport.getBoundingClientRect().width);
    if (ratio < 0.26) prevPage();
    else if (ratio > 0.74) nextPage();
    else toggleHud();
  });

  viewport.addEventListener("pointerdown", function (event) {
    if (event.pointerType !== "touch" && event.pointerType !== "pen") return;
    if (event.target.closest(".fr-table") || !window.getSelection().isCollapsed) return;
    gesture = { x: event.clientX, y: event.clientY, id: event.pointerId };
  });

  viewport.addEventListener("pointerup", function (event) {
    if (!gesture || gesture.id !== event.pointerId) return;
    var dx = event.clientX - gesture.x;
    var dy = event.clientY - gesture.y;
    gesture = null;
    if (!window.getSelection().isCollapsed || Math.abs(dx) < 48 || Math.abs(dx) < Math.abs(dy) * 1.2) return;
    suppressClickUntil = Date.now() + 260;
    if (dx < 0) nextPage();
    else prevPage();
  });

  viewport.addEventListener("pointercancel", function () { gesture = null; });
  document.addEventListener("keydown", function (event) {
    if (event.key === "ArrowRight" || event.key === "PageDown") {
      event.preventDefault();
      nextPage();
    } else if (event.key === "ArrowLeft" || event.key === "PageUp") {
      event.preventDefault();
      prevPage();
    }
  });

  window.addEventListener("resize", function () {
    window.clearTimeout(resizeTimer);
    resizeTimer = window.setTimeout(function () {
      var anchor = captureAnchor();
      applyTypography();
      if (state.payload && !state.loading) renderPayload(state.payload, anchor);
    }, 100);
  });

  window.FoldReaderHost = {
    annotate,
    setHighlights: function (items) {
      highlights = items;
      if (!state.loading) paintHighlights();
    },
    locate: function (index, locator, secondary, length, mode, typography) {
      state.mode = mode;
      state.typography = Object.assign({}, defaultTypography, typography);
      applyTypography();
      loadChapter(index, {...locator, secondary, length});
    },
    configure: function (config) {
      state.config = config || {};
      state.mode = state.config.mode || "SINGLE_PAGE";
      state.typography = Object.assign({}, defaultTypography, state.config.typography || {});
      state.chapterIndex = state.config.initialLocator ? Number(state.config.initialLocator.chapterIndex || 0) : 0;
      applyTypography();
      loadChapter(state.chapterIndex, state.config.initialLocator);
    },
    setMode: function (mode, typography) {
      var anchor = captureAnchor();
      var nextMode = mode || state.mode;
      var nextTypography = Object.assign({}, state.typography, typography || {});
      if (state.loading && nextMode === state.mode &&
          JSON.stringify(nextTypography) === JSON.stringify(state.typography)) return;
      var needsReload = !state.payload ||
        nextMode !== state.loadedMode ||
        !!nextTypography.swapBilingualSides !== !!state.loadedSwap;
      if (anchor.secondary && !nextMode.startsWith("BILINGUAL")) {
        const peer = findBlock(anchor.blockId, true);
        anchor = {blockId: peer && otherSide(peer)?.querySelector("[data-fr-block]")?.dataset.frBlock};
      }
      state.mode = nextMode;
      state.typography = nextTypography;
      applyTypography();
      if (needsReload) loadChapter(state.chapterIndex, anchor);
      else renderPayload(state.payload, anchor);
    },
    setTypography: function (typography) {
      var anchor = captureAnchor();
      state.typography = Object.assign({}, state.typography, typography || {});
      applyTypography();
      if (state.payload) renderPayload(state.payload, anchor);
    },
    nextPage: nextPage,
    prevPage: prevPage,
    toggleHud: toggleHud,
    goToChapter: function (index, blockOrFragment, atEnd) {
      var targetBlock = null;
      var targetFragment = null;
      if (blockOrFragment) {
        if (String(blockOrFragment).indexOf("b") === 0) targetBlock = String(blockOrFragment);
        else targetFragment = String(blockOrFragment).replace(/^#/, "");
      }
      loadChapter(index, targetBlock ? { blockId: targetBlock } : null, targetFragment, atEnd === true);
    },
    goToChapterAnchor: function (index, fragment, atEnd) {
      loadChapter(index, null, String(fragment || "").replace(/^#/, ""), atEnd === true);
    },
    goToProgressInChapter: function (fraction) {
      focusAnchor = null;
      state.spreadIndex = clamp(Math.round(clamp(Number(fraction) || 0, 0, 1) * Math.max(0, state.totalSpreads - 1)), 0, Math.max(0, state.totalSpreads - 1));
      updateTransform(false);
      reportState();
    },
    reload: function () { loadChapter(state.chapterIndex, captureAnchor()); }
  };
})();
