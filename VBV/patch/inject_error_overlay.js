#!/usr/bin/env node
"use strict";
/* Small, dependency-free startup diagnostics for the standalone Eagler HTML. */
const fs = require("node:fs");
const [, , input, output] = process.argv;
if (!input || !output) { console.error("usage: node inject_error_overlay.js <in.html> <out.html> [--pack-index <file>]"); process.exit(2); }

function diag() {
  var t0 = Date.now(), errors = [], wasmLines = [], maxGap = 0, lastBeat = t0;
  var box = null, pre = null, collapsed = false, timer = null;
  // A launch that dies (tab killed, out of memory, frozen tab closed) leaves
  // nothing behind except the console nobody saw. The journal keeps the last
  // stage and errors in localStorage so the next launch can say what happened.
  var JOURNAL_KEY = "vbv.diag.journal.v1";
  var previous = null, previousFailures = 0, lastPersist = 0;
  var safe = false;
  try { safe = /[?&]safe(=|&|$)/.test(window.location.search); } catch (e) {}
  window.__vbvSafeMode = safe;
  try {
    var journalRaw = localStorage.getItem(JOURNAL_KEY);
    if (journalRaw) previous = JSON.parse(journalRaw);
  } catch (e) { previous = null; }
  try { previousFailures = Math.round(Number(localStorage.getItem(JOURNAL_KEY + ".failures")) || 0); } catch (e) {}
  if (previous && previous.finished !== true) {
    previousFailures += 1;
    try { localStorage.setItem(JOURNAL_KEY + ".failures", String(previousFailures)); } catch (e) {}
  }
  window.__vbvPreviousFailures = previousFailures;

  function secs(ms) { return (ms / 1000).toFixed(1) + "s"; }
  function short(v, n) { v = String(v); return v.length > n ? v.slice(0, n) + "..." : v; }
  function errText(e) { return e && e.stack ? String(e.stack).split("\n").slice(0, 4).join(" | ") : String(e); }
  function note(list, msg) { list.push("[" + secs(Date.now() - t0) + "] " + short(msg, 300)); if (list.length > 40) list.shift(); }
  function stageText() {
    try { return (document.getElementById("boot_status") || {}).textContent || ""; } catch (e) { return ""; }
  }
  function persist(finished) {
    try {
      localStorage.setItem(JOURNAL_KEY, JSON.stringify({
        started: t0,
        at: Date.now(),
        finished: finished === true,
        loaded: window.__loaded === true,
        stage: short(stageText(), 300),
        heapMb: heapUsedMb(),
        limitMb: heapLimitMb(),
        errors: errors.slice(-3)
      }));
      if (finished === true) { localStorage.setItem(JOURNAL_KEY + ".failures", "0"); }
    } catch (e) {}
  }

  // Do not monkey-patch Function/WebAssembly or any Eagler runtime primitive.
  // The diagnostics are observational only so they cannot alter startup.
  window.__vbvDiagReady = true;
  window.addEventListener("error", function(e) {
    var detail = "ERROR ";
    if (e && e.message) detail += e.message;
    if (e && e.filename) detail += " @ " + e.filename + ":" + (e.lineno || "?") + ":" + (e.colno || "?");
    if (e && e.error) detail += " :: " + errText(e.error);
    note(errors, detail);
  }, true);
  window.addEventListener("unhandledrejection", function(e) { note(errors, "REJECTED " + errText(e.reason)); });

  // A lost WebGL context leaves the canvas as a dead grey rectangle with no message.
  // preventDefault keeps the context restorable; the panel explains what happened and
  // offers the only reliable recovery, because the game does not rebuild its textures.
  var glPanel = null;
  function glNote(kind, detail) {
    note(errors, kind + " " + detail);
    try {
      if (glPanel && glPanel.isConnected) return;
      glPanel = document.createElement("div");
      glPanel.id = "vbv-webgl-guard";
      glPanel.style.cssText = "position:fixed;inset:0;z-index:2147483646;display:flex;align-items:center;justify-content:center;background:rgba(0,0,0,.9);color:#fff;font:14px/1.5 'Trebuchet MS','Segoe UI',sans-serif;text-align:center;padding:24px";
      var panel = document.createElement("div");
      panel.style.cssText = "max-width:560px";
      var title = document.createElement("strong");
      title.textContent = "The graphics context was lost";
      title.style.cssText = "display:block;font-size:18px;margin-bottom:10px;color:#ffe97a";
      var body = document.createElement("div");
      body.textContent = detail + " The game stopped drawing. Reload to continue; progress since the last save may be lost.";
      var button = document.createElement("button");
      button.textContent = "Reload";
      button.style.cssText = "margin-top:16px;padding:10px 22px;font:600 13px/1 'Trebuchet MS',sans-serif;cursor:pointer";
      button.onclick = function () { location.reload(); };
      panel.appendChild(title); panel.appendChild(body); panel.appendChild(button);
      glPanel.appendChild(panel);
      (document.body || document.documentElement).appendChild(glPanel);
    } catch (e) {}
  }
  window.addEventListener("webglcontextlost", function (event) {
    try { event.preventDefault(); } catch (e) {}
    glNote("WEBGL-LOST", window.__loaded === true
      ? "The browser or graphics driver dropped the page's WebGL context (grey screen)."
      : "The browser dropped the WebGL context during start-up.");
  }, true);
  window.addEventListener("webglcontextcreationerror", function (event) {
    glNote("WEBGL-CREATE-ERROR", (event && event.statusMessage) || "The browser could not create a WebGL context.");
  }, true);

  function capabilities() {
    var c = [];
    try { c.push("WasmGC=" + WebAssembly.validate(new Uint8Array([0,97,115,109,1,0,0,0,1,5,1,95,1,120,0]))); } catch(e) { c.push("WasmGC=?"); }
    c.push("compileStreaming=" + (typeof WebAssembly.compileStreaming === "function"));
    c.push("SharedArrayBuffer=" + (typeof SharedArrayBuffer !== "undefined"));
    c.push("crossOriginIsolated=" + (window.crossOriginIsolated === true));
    c.push("deviceMemoryGB=" + (navigator.deviceMemory || "?"));
    c.push("cores=" + (navigator.hardwareConcurrency || "?"));
    return c.join("  ");
  }
  function heapUsedMb() {
    try { if (performance && performance.memory) return Math.round(performance.memory.usedJSHeapSize / 1048576); } catch(e) {}
    return -1;
  }
  function heapLimitMb() {
    try { if (performance && performance.memory) return Math.round(performance.memory.jsHeapSizeLimit / 1048576); } catch(e) {}
    return -1;
  }
  function memory() {
    var used = heapUsedMb(), limit = heapLimitMb();
    return used >= 0 ? "jsHeap " + used + " MB used / limit " + limit + " MB" : "jsHeap n/a";
  }
  // The launcher writes the stamp into this page. A report without it cannot be matched to a build.
  function buildText() {
    try { var b = window.__vbvBuild; if (b && b.id) return b.id + (b.date ? " (" + b.date + ")" : ""); } catch(e) {}
    try { var el = document.getElementById("vbv-build"); if (el) return String(el.textContent || "").trim(); } catch(e) {}
    return "";
  }
  function report() {
    var out = [], status = "", stage = "?";
    try { status = stageText(); } catch(e) {}
    try { var s = window.__eaglerCrashJournal && window.__eaglerCrashJournal.snapshot(); if (s) stage = s.stage + " (" + s.state + ")"; } catch(e) {}
    out.push("VBV RUNTIME CONSOLE  build " + (buildText() || "unknown") + "  elapsed " + secs(Date.now() - t0) + "   main-thread max block " + secs(maxGap));
    out.push("screen text : " + status);
    out.push("loader stage: " + stage + "   loaded=" + !!window.__loaded + (window.__err ? "   __err=" + window.__err : ""));
    out.push(memory());
    out.push(capabilities());
    out.push("safe mode   : " + (safe ? "ON (settings are not saved this session)" : "off")
      + "   previous unfinished launches: " + previousFailures);
    if (previous && previous.finished !== true) {
      out.push("last launch : stopped at " + short(previous.stage || "(no stage recorded)", 160)
        + " after " + secs(Math.max(0, (previous.at || 0) - (previous.started || 0)))
        + (previous.heapMb >= 0 ? " at jsHeap " + previous.heapMb + " MB" : "")
        + (previous.errors && previous.errors.length ? " :: " + short(previous.errors[previous.errors.length - 1], 200) : ""));
    }
    out.push("--- loader log ---");
    try { Array.prototype.push.apply(out, (window.__log || []).slice(-16).map(function(x) { return short(x, 320); })); } catch(e) {}
    if (errors.length) { out.push("--- errors ---"); Array.prototype.push.apply(out, errors.slice(-10)); }
    if (wasmLines.length) { out.push("--- runtime traps ---"); Array.prototype.push.apply(out, wasmLines.slice(-10)); }
    if (Date.now() - t0 > 20000 && status.indexOf("Loading Eaglercraft") === 0) out.push(">>> startup has not completed");
    return out.join("\n");
  }
  function removeBox() {
    if (box && box.parentNode) box.parentNode.removeChild(box);
    box = null;
    pre = null;
  }
  function ensureBox() {
    if (box && box.isConnected) return true;
    var host = document.body || document.documentElement;
    if (!host) return false;
    box = document.createElement("div");
    box.id = "vbv-diag-box";
    box.style.cssText = "position:fixed;left:0;right:0;bottom:0;max-height:55vh;overflow:auto;background:rgba(0,0,0,.94);color:#ffe97a;font:12px/1.35 monospace;z-index:2147483647;border-top:2px solid #ffe97a;pointer-events:auto";
    var bar = document.createElement("div");
    bar.style.cssText = "position:sticky;top:0;background:#222;padding:5px 8px;display:flex;gap:8px;align-items:center";
    var title = document.createElement("b");
    title.textContent = "VBV runtime console (tap to collapse)";
    title.style.flex = "1";
    bar.onclick = function() { collapsed = !collapsed; pre.style.display = collapsed ? "none" : "block"; };
    if (!safe && previousFailures > 0) {
      var safeLink = document.createElement("a");
      safeLink.href = "?safe";
      safeLink.textContent = "Reload in safe mode";
      safeLink.style.cssText = "color:#7ec8ff;text-decoration:underline;white-space:nowrap";
      bar.appendChild(safeLink);
    }
    var btn = document.createElement("button");
    btn.textContent = "Save report";
    btn.onclick = function(ev) {
      ev.stopPropagation();
      try {
        var a = document.createElement("a");
        a.href = URL.createObjectURL(new Blob([report()], {type:"text/plain"}));
        a.download = "vbv-runtime-report.txt";
        a.click();
        setTimeout(function() { URL.revokeObjectURL(a.href); }, 1000);
        btn.textContent = "Saved";
      } catch(e) { btn.textContent = "Save failed"; }
      setTimeout(function() { btn.textContent = "Save report"; }, 2000);
    };
    // One click turns the log into a bug report. The full text goes to the clipboard and the issue
    // opens with the short version, because a log this size does not fit in a URL. Nothing is sent
    // until the player presses Create in GitHub, and nothing leaves the page before that.
    var reportBtn = document.createElement("button");
    reportBtn.textContent = "Report";
    reportBtn.onclick = function(ev) {
      ev.stopPropagation();
      var full = report();
      var copied = false;
      try { navigator.clipboard.writeText(full); copied = true; } catch(e) {}
      var lines = full.split("\n").slice(0, 8).map(function(line) { return short(line, 200); });
      if (lines.length > 1) lines.splice(1, 0, "build: " + (buildText() || "unknown"));
      lines.push("", copied ? "(the full log is on the clipboard; paste it below)" : "(use Save report for the full log)");
      var url = "https://github.com/melonman106/Eagler-26.2-Client/issues/new?labels=bug&title="
        + encodeURIComponent("Runtime report: " + (buildText() || "unknown build"))
        + "&body=" + encodeURIComponent(lines.join("\n"));
      window.open(url, "_blank", "noopener");
      reportBtn.textContent = copied ? "Copied" : "Opened";
      setTimeout(function() { reportBtn.textContent = "Report"; }, 2500);
    };
    bar.appendChild(title); bar.appendChild(btn); bar.appendChild(reportBtn);
    pre = document.createElement("pre");
    pre.style.cssText = "margin:0;padding:6px 8px;white-space:pre-wrap;word-break:break-word;user-select:text";
    box.appendChild(bar); box.appendChild(pre); host.appendChild(box); return true;
  }
  function refresh() {
    try {
      // Do not create the box while the parser is still running. On a large page
      // the launcher markup arrives after this script, so an early box would sit
      // over the launcher for a moment before the gate can remove it.
      if (document.readyState === "loading") return;
      // The console is a startup diagnostic only. Once Minecraft reports that
      // the main client is loaded, remove it completely and stop refreshing.
      if (window.__loaded === true) {
        persist(true);
        removeBox();
        if (timer !== null) { clearInterval(timer); timer = null; }
        return;
      }
      // The pre-game launcher owns the first screen. This console is a boot
      // diagnostic for the game, so it appears only after Play starts the boot.
      if (window.__vbvPregameStarted !== true && document.getElementById("launch_countdown_screen")) {
        removeBox();
        return;
      }
      if (ensureBox() && !collapsed) pre.textContent = report();
      var now = Date.now();
      if (now - lastPersist > 5000) { lastPersist = now; persist(false); }
    } catch(e) { try { if(pre) pre.textContent = "VBV console internal error: " + errText(e); } catch(ignore) {} }
  }
  refresh();
  timer = setInterval(function() { var now = Date.now(); maxGap = Math.max(maxGap, now - lastBeat - 1000); lastBeat = now; refresh(); }, 1000);
}

const diagTag = '<script id="vbv-diag-script">(' + diag.toString() + ")();</script>";
let packTag = "";
const packArg = process.argv.indexOf("--pack-index");
if (packArg > 0 && process.argv[packArg + 1]) {
  try {
    const text = fs.readFileSync(process.argv[packArg + 1], "utf8").trim();
    if (text) {
      const encoded = JSON.stringify(text).replace(/<\/script/gi, "<\\/script");
      packTag = '<script id="vbv-pack-index">window.__vbvPackIndexText=' + encoded + ";</script>";
    }
  } catch (error) {
    console.warn("[overlay] resource-pack index not embedded: " + error.message);
  }
}
const coiTag = `<script id="vbv-coi-bootstrap">(function(){
  if (window.crossOriginIsolated === true) { try { sessionStorage.removeItem("vbv-coi-reload"); } catch(e) {} return; }
  if (!("serviceWorker" in navigator) || location.protocol === "file:") return;
  try { if (sessionStorage.getItem("vbv-coi-reload") === "1") return; sessionStorage.setItem("vbv-coi-reload", "1"); } catch(e) {}
  var reloading = false;
  function reloadOnce() { if (reloading || window.crossOriginIsolated === true) return; reloading = true; location.reload(); }
  navigator.serviceWorker.addEventListener("controllerchange", reloadOnce, { once: true });
  navigator.serviceWorker.register("./vbv-sw.js", { scope: "./", updateViaCache: "none" })
    .then(function() { return navigator.serviceWorker.ready; })
    .then(function() { if (navigator.serviceWorker.controller) reloadOnce(); })
    .catch(function(error) {
      try { sessionStorage.removeItem("vbv-coi-reload"); } catch(e) {}
      console.warn("[VBV] Cross-origin isolation unavailable; using the single-thread fallback.", error);
    });
})();</script>`;
let html = fs.readFileSync(input, "utf8");
if (!html.includes('id="vbv-coi-bootstrap"') || !html.includes('id="vbv-diag-script"') || (packTag && !html.includes('id="vbv-pack-index"'))) {
  const head = /<head[^>]*>/i.exec(html), body = /<body[^>]*>/i.exec(html);
  if (!head && !body) { console.error("[overlay] ERROR: no <body> or <head> found"); process.exit(1); }
  const at = head ? head.index + head[0].length : body.index + body[0].length;
  const tags = (!html.includes('id="vbv-pack-index"') ? packTag : "")
    + (!html.includes('id="vbv-coi-bootstrap"') ? coiTag : "")
    + (!html.includes('id="vbv-diag-script"') ? diagTag : "");
  html = html.slice(0, at) + tags + html.slice(at);
}
fs.writeFileSync(output, html);
console.log("[overlay] injected diagnostics, safe mode and cross-origin-isolation bootstrap into " + output);
