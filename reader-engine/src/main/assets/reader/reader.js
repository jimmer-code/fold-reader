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

  function safeId(value) {
    return String(value || "").replace(/\\/g, "\\\\").replace(/"/g, '\\"');
  }

  function blocksHtml(blocks) {
    return (blocks || []).map(function (block) {
      return block.outerHtml || "";
    }).join("");
  }

  function setPageDimensions() {
    var chromeHeight = (document.getElementById("fr-chrome-top") || {}).offsetHeight || 24;
    chromeHeight += (document.getElementById("fr-chrome-bottom") || {}).offsetHeight || 24;
    var width = Math.max(240, viewport.clientWidth);
    var height = Math.max(200, viewport.clientHeight);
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

  function activeBlock() {
    var candidates = Array.prototype.slice.call(track.querySelectorAll("[data-fr-block]"));
    if (!candidates.length) return null;
    var viewportRect = viewport.getBoundingClientRect();
    var best = null;
    var bestScore = Infinity;
    candidates.forEach(function (node) {
      var rect = node.getBoundingClientRect();
      if (rect.width <= 0 && rect.height <= 0) return;
      if (rect.right <= viewportRect.left + 1 || rect.left >= viewportRect.right - 1) return;
      if (rect.bottom <= viewportRect.top + 1 || rect.top >= viewportRect.bottom - 1) return;
      var score = Math.max(0, rect.left - viewportRect.left) * 0.25 + Math.max(0, rect.top - viewportRect.top);
      if (score < bestScore) {
        best = node;
        bestScore = score;
      }
    });
    return best || candidates[0];
  }

  function captureAnchor() {
    var node = activeBlock();
    if (!node) return { blockId: state.anchorBlockId, spreadIndex: state.spreadIndex };
    return {
      blockId: node.getAttribute("data-fr-block"),
      spreadIndex: spreadForNode(node),
      fragment: null
    };
  }

  function spreadForNode(node) {
    var spread = node.closest(".fr-spread");
    if (spread) {
      var spreads = Array.prototype.indexOf.call(track.children, spread);
      return Math.max(0, spreads);
    }
    var flow = track.querySelector(".fr-flow");
    if (!flow) return 0;
    var mx = Math.max(0, Number(state.typography.marginHorizontalDp || 24));
    var flowRect = flow.getBoundingClientRect();
    var rect = node.getBoundingClientRect();
    var relLeft = rect.left - (flowRect.left + mx);
    var pitch = Math.max(1, state.colW + state.colGap);
    var column = Math.max(0, Math.floor((relLeft + 2) / pitch));
    return state.mode === "DUAL_PAGE" ? Math.floor(column / 2) : column;
  }

  function restoreAnchor(anchor) {
    if (!anchor) return;
    var node = null;
    if (anchor.blockId) {
      node = Array.prototype.find.call(track.querySelectorAll("[data-fr-block]"), function (item) {
        return item.getAttribute("data-fr-block") === anchor.blockId;
      });
    }
    if (node) {
      state.anchorBlockId = anchor.blockId;
      state.spreadIndex = clamp(spreadForNode(node), 0, Math.max(0, state.totalSpreads - 1));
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
      var pageHeight = Math.max(1, viewport.clientHeight - 2 * Number(state.typography.marginVerticalDp || 20));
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
    var width = Math.max(1, viewport.clientWidth);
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
    state.anchorBlockId = (activeBlock() || {}).getAttribute
      ? activeBlock().getAttribute("data-fr-block")
      : state.anchorBlockId;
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
        alignmentStrategy: state.payload && state.payload.alignmentStrategy || null
      }));
    }
  }

  function renderPayload(payload, anchor, targetFragment, atEnd) {
    var token = ++state.renderToken;
    state.payload = payload;
    state.chapterIndex = Number(payload.chapterIndex || state.chapterIndex);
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
        state.totalColumns = countCssColumns(flow);
        state.totalSpreads = state.mode === "DUAL_PAGE" ? Math.max(1, Math.ceil(state.totalColumns / 2)) : state.totalColumns;
        return state.totalSpreads;
      });
    }
    renderPromise.then(function () {
      if (token !== state.renderToken) return;
      updateTransform(false);
      if (atEnd) state.spreadIndex = Math.max(0, state.totalSpreads - 1);
      restoreAnchor(anchor || (state.config && state.config.initialLocator ? {
        blockId: state.config.initialLocator.blockId,
        spreadIndex: 0
      } : null));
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
      if (token === state.renderToken) state.loading = false;
    });
  }

  function loadChapter(index, anchor, targetFragment, atEnd) {
    state.requestToken++;
    var requestToken = state.requestToken;
    state.loading = true;
    var params = new URLSearchParams();
    params.set("mode", state.mode);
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
    var link = event.target.closest ? event.target.closest("a") : null;
    if (link && viewport.contains(link)) {
      event.preventDefault();
      handleLink(link);
      return;
    }
    var row = event.target.closest ? event.target.closest(".fr-row") : null;
    if (row) highlightRow(row);
    var ratio = event.clientX / Math.max(1, viewport.clientWidth);
    if (ratio < 0.26) prevPage();
    else if (ratio > 0.74) nextPage();
    else toggleHud();
  });

  viewport.addEventListener("pointerdown", function (event) {
    if (event.pointerType !== "touch" && event.pointerType !== "pen") return;
    gesture = { x: event.clientX, y: event.clientY, id: event.pointerId };
  });

  viewport.addEventListener("pointerup", function (event) {
    if (!gesture || gesture.id !== event.pointerId) return;
    var dx = event.clientX - gesture.x;
    var dy = event.clientY - gesture.y;
    gesture = null;
    if (Math.abs(dx) < 48 || Math.abs(dx) < Math.abs(dy) * 1.2) return;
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
      if (state.payload) renderPayload(state.payload, anchor);
    }, 100);
  });

  window.FoldReaderHost = {
    configure: function (config) {
      state.config = config || {};
      state.mode = state.config.mode || "SINGLE_PAGE";
      state.typography = Object.assign({}, defaultTypography, state.config.typography || {});
      state.chapterIndex = state.config.initialLocator ? Number(state.config.initialLocator.chapterIndex || 0) : 0;
      applyTypography();
      loadChapter(state.chapterIndex, {
        blockId: state.config.initialLocator && state.config.initialLocator.blockId,
        spreadIndex: 0
      });
    },
    setMode: function (mode, typography) {
      var anchor = captureAnchor();
      var nextMode = mode || state.mode;
      var nextTypography = Object.assign({}, state.typography, typography || {});
      var needsReload = !state.payload ||
        nextMode !== state.loadedMode ||
        !!nextTypography.swapBilingualSides !== !!state.loadedSwap;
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
      state.spreadIndex = clamp(Math.round(clamp(Number(fraction) || 0, 0, 1) * Math.max(0, state.totalSpreads - 1)), 0, Math.max(0, state.totalSpreads - 1));
      updateTransform(false);
      reportState();
    },
    reload: function () { loadChapter(state.chapterIndex, captureAnchor()); }
  };
})();
