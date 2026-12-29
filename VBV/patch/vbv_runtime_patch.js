/*
 * Shared VBV runtime transforms for the Eaglercraft Wasm-GC web build.
 *
 * The single-HTML packager embeds this file into
 * wasm-toolchain/build-single-html.js (see patch_wasm_runtime.py) and calls
 * vbvPatchHtml() on the final standalone HTML. The split web build (index.html
 * plus classes.wasm-runtime.js) calls the same functions through
 * patch_split_web.js, so both builds get the same worker, Mods-folder and
 * BigInt boundary fixes. Every transform fails closed when its anchor or
 * marker is missing.
 */

function vbvValidateExecutableJavaScript(html) {
  // The HTML can contain large application/octet-stream script tags carrying
  // binary WASM/assets. Only parse executable JavaScript blocks.
  const blocks = [...html.matchAll(/<script([^>]*)>([\s\S]*?)<\/script>/gi)];
  let checked = 0;
  for (let i = 0; i < blocks.length; ++i) {
    const attrs = blocks[i][1] || "";
    const script = blocks[i][2] || "";
    const typeMatch = attrs.match(/\btype=["']([^"']+)["']/i);
    const type = typeMatch ? typeMatch[1].toLowerCase() : "text/javascript";
    if (!["text/javascript", "application/javascript", "module", "text/ecmascript"].includes(type)) continue;
    if (!script.trim()) continue;
    try {
      const vm = require("node:vm");
      if (type === "module") {
        // vm.Script is deliberately used for classic script syntax only. A
        // module block is still checked by wrapping it as a Script-compatible
        // source where possible; if it contains imports/exports, skip it here
        // rather than falsely rejecting valid module syntax.
        if (/^\s*(?:import|export)\b/m.test(script)) continue;
      }
      new vm.Script(script, { filename: `vbv-html-script-${i}.js` });
      checked++;
    } catch (error) {
      throw new Error(`VBV HTML JavaScript syntax error in script block ${i}: ${error.message}`);
    }
  }
  if (checked === 0) throw new Error("VBV HTML validation found no executable JavaScript blocks");
  console.log(`[VBV runtime] validated ${checked} executable JavaScript blocks`);
}

function vbvPatchRuntimeJs(source) {
  let js = Buffer.isBuffer(source) ? source.toString("utf8") : String(source);
  // TeaVM WASM-GC async callbacks can receive safe integer continuation tokens
  // as JavaScript Numbers, while the compiled callback ABI expects Java longs
  // as BigInts. Normalize only safe integers at this boundary.
  const asyncBridgeNeedle = "return setTimeout(()=>{t(e)},r)";
  const asyncBridgeMarker = "VBV_WASM_GC_ASYNC_I64_BRIDGE";
  if (!js.includes(asyncBridgeMarker)) {
    const asyncBridgeCount = js.split(asyncBridgeNeedle).length - 1;
    if (asyncBridgeCount < 1) {
      throw new Error("VBV WASM-GC async bridge: expected TeaVM teavmAsync.offer callback was not found");
    }
    js = js.split(asyncBridgeNeedle).join(
      'return setTimeout(()=>{t(typeof e === typeof 0 && Number.isSafeInteger(e) ? BigInt(e) : e)},r)/* ' + asyncBridgeMarker + ' */'
    );
    console.log("[VBV runtime] normalized " + asyncBridgeCount + " TeaVM WASM-GC async i64 callback bridge(s)");
  }
  return js;
}

function vbvPatchHtml(source, options) {
  options = options || {};
  let html = Buffer.isBuffer(source) ? source.toString("utf8") : String(source);

  // The standalone HTML inlines classes.wasm-runtime.js; the split page loads
  // it as a separate file, so the caller patches that file with
  // vbvPatchRuntimeJs() instead of patching this HTML for the async bridge.
  const patchInlineRuntime = options.patchInlineRuntime !== false;
  if (patchInlineRuntime) html = vbvPatchRuntimeJs(html);

  const storageScript = options.storageScript;
  if (storageScript && !html.includes("VBV_STORAGE_MANAGER_V1")) {
    const storageTag = "<script>" + storageScript + "</script>";
    const headEnd = html.lastIndexOf("</head>");
    if (headEnd < 0) throw new Error("VBV storage manager: HTML has no closing </head> tag");
    html = html.slice(0, headEnd) + storageTag + html.slice(headEnd);
  }

  // Guards for TeaVM WASM-GC i64 boundaries (export wrappers and Table#get).
  const guardScript = options.guardScript;
  if (guardScript && !html.includes("VBV_WASM_I64_EXPORT_GUARD_V1")) {
    const guardTag = "<script>" + guardScript + "</script>";
    const headEnd = html.lastIndexOf("</head>");
    if (headEnd < 0) throw new Error("VBV i64 guard: HTML has no closing </head> tag");
    html = html.slice(0, headEnd) + guardTag + html.slice(headEnd);
  }

  // Mesh workers stay opt-in (?workers) to keep memory and start-up low.
  // The integrated server is different: on Wasm-GC the world can only be started by the server
  // worker (nothing hands a world to a same-thread server), so serverWorker keeps upstream's
  // default (on unless ?singlethread). With it off, "Starting Integrated Server" waits forever.
  const enableWorkers = '(window.location.search.indexOf("workers") >= 0) && window.location.search.indexOf("singlethread") < 0';

  const serverWorkerPattern = /serverWorker:\s*window\.location\.search\.indexOf\("singlethread"\)\s*<\s*0/g;
  const meshWorkerPattern = /meshWorkers:\s*window\.location\.search\.indexOf\("singlethread"\)\s*<\s*0/g;
  const meshWorkersPatched = `meshWorkers: ${enableWorkers}`;
  if (!html.includes(meshWorkersPatched)) {
    if (!serverWorkerPattern.test(html) || !meshWorkerPattern.test(html)) {
      throw new Error("VBV low-memory patch: generated HTML is missing the expected worker options");
    }
    serverWorkerPattern.lastIndex = 0;
    meshWorkerPattern.lastIndex = 0;
    // The comment records the original option. Skip this replacement when the
    // patched prefix is already present so a second run (patch_split_web.js)
    // does not rewrite the comment and break the surrounding code.
    html = html.replace(
      meshWorkerPattern,
      `${meshWorkersPatched} /* meshWorkers: window.location.search.indexOf("singlethread") < 0 */`
    );
  }

  if (!html.includes("/* VBV low-memory worker bootstrap */")) {
    const meshStart = html.indexOf("const meshModulePromise = WebAssembly.compileStreaming(");
    const serverStart = html.indexOf("const serverModulePromise =", meshStart + 1);
    const workersLine = "const workerModules = await Promise.all([meshModulePromise, serverModulePromise]);";
    const workersStart = html.indexOf(workersLine, serverStart + 1);

    if (meshStart < 0 || serverStart < 0 || workersStart < 0) {
      throw new Error("VBV low-memory patch: generated u2 HTML does not contain the expected mesh/server worker bootstrap");
    }

    // Replace the complete three-declaration region. Do not use a regexp to
    // strip the terminating semicolon: the generated blocks can contain
    // comments/newlines after the expression, and leaving that semicolon in a
    // ternary expression produces the exact `Unexpected token ';'` seen by
    // Android WebView.
    const meshBlock = html.slice(meshStart, serverStart);
    const serverBlock = html.slice(serverStart, workersStart);

    // Find the first top-level semicolon terminating each declaration.
    // lastIndexOf() is unsafe because callbacks/comments may contain semicolons.
    function findDeclarationSemicolon(source) {
      let round = 0, square = 0, curly = 0;
      let quote = null, escaped = false, lineComment = false, blockComment = false;
      for (let i = 0; i < source.length; ++i) {
        const ch = source[i], next = source[i + 1];
        if (lineComment) { if (ch === "\n") lineComment = false; continue; }
        if (blockComment) {
          if (ch === "*" && next === "/") { blockComment = false; ++i; }
          continue;
        }
        if (quote !== null) {
          if (escaped) { escaped = false; continue; }
          if (ch === "\\") { escaped = true; continue; }
          if (ch.charCodeAt(0) === quote) quote = null;
          continue;
        }
        if (ch === "/" && next === "/") { lineComment = true; ++i; continue; }
        if (ch === "/" && next === "*") { blockComment = true; ++i; continue; }
        if (ch === "'" || ch === '"') { quote = ch.charCodeAt(0); continue; }
        if (ch.charCodeAt(0) === 96) { quote = 96; continue; }
        if (ch === "(") ++round;
        else if (ch === ")") --round;
        else if (ch === "[") ++square;
        else if (ch === "]") --square;
        else if (ch === "{") ++curly;
        else if (ch === "}") --curly;
        else if (ch === ";" && round === 0 && square === 0 && curly === 0) return i;
      }
      return -1;
    }

    const meshSemicolon = findDeclarationSemicolon(meshBlock);
    const serverSemicolon = findDeclarationSemicolon(serverBlock);
    if (meshSemicolon < 0 || serverSemicolon < 0) {
      throw new Error("VBV low-memory patch: top-level worker promise declaration terminator not found");
    }

    const meshBefore = meshBlock.slice(0, meshSemicolon);
    const serverBefore = serverBlock.slice(0, serverSemicolon);
    const meshExpr = meshBefore.replace(
      "const meshModulePromise = WebAssembly.compileStreaming(",
      "const meshModulePromise = enableWorkers ? WebAssembly.compileStreaming("
    );
    // The server compile expression is wrapped in a function so it can run in two places: right
    // away with ?workers, otherwise once the client has finished booting (see the deferred start).
    const serverCompile = serverBefore.replace("const serverModulePromise =", "").trim();
    const serverExpr =
      "const vbvStartServerModule = () => (" + serverCompile + "\n);\n" +
      "const serverModulePromise = enableWorkers ? vbvStartServerModule()";
    if (meshExpr === meshBefore || serverCompile === serverBefore.trim()) {
      throw new Error("VBV low-memory patch: worker compile expression was not rewritten");
    }

    const replacement =
      "/* VBV low-memory worker bootstrap */\n" +
      "const enableWorkers = window.location.search.indexOf(\"workers\") >= 0 && window.location.search.indexOf(\"singlethread\") < 0;\n" +
      "console.info(\"[VBV runtime] worker mode:\", enableWorkers ? \"mesh + server workers\" : (window.location.search.indexOf(\"singlethread\") < 0 ? \"server worker only (singleplayer)\" : \"single-threaded (no singleplayer)\"));\n" +
      meshExpr + " : Promise.resolve(null);" + meshBlock.slice(meshSemicolon + 1) +
      serverExpr + " : Promise.resolve(null);" + serverBlock.slice(serverSemicolon + 1) +
      // Singleplayer without ?workers: compile the server module on the first world launch, not
      // during boot. Two WebAssembly modules in one renderer, plus a second base64 decode, was the
      // boot-time peak that killed small tabs. The worker URL resolves before the module exists,
      // and the worker bootstrap queues its role messages until the compile finishes (the Java
      // side is patched in post_vbv_fixes.py). Releasing the decoded Wasm bytes right after the
      // compile gives back the largest temporary copy the page holds.
      "if (!enableWorkers && window.location.search.indexOf(\"singlethread\") < 0) {\n" +
      "  let vbvServerModulePromise = null;\n" +
      "  window.__vbvStartServerModule = () => {\n" +
      "    if (vbvServerModulePromise) return vbvServerModulePromise;\n" +
      "    console.info(\"[VBV runtime] compiling the integrated-server worker module on demand\");\n" +
      "    vbvServerModulePromise = vbvStartServerModule().then((serverModule) => {\n" +
      "      if (serverModule) window.__eaglerServerWasmModule = serverModule;\n" +
      "      if (typeof window.__eagReleaseInlineWasm === \"function\") window.__eagReleaseInlineWasm();\n" +
      "      console.info(\"[VBV runtime] integrated-server worker module:\", serverModule ? \"ready\" : \"unavailable\");\n" +
      "      return serverModule;\n" +
      "    }).catch((error) => {\n" +
      "      console.error(\"[VBV runtime] integrated-server worker module failed to compile:\", error);\n" +
      "      throw error;\n" +
      "    });\n" +
      "    window.__vbvServerModulePromise = vbvServerModulePromise;\n" +
      "    return vbvServerModulePromise;\n" +
      "  };\n" +
      "}\n" +
      "const workerModules = enableWorkers ? await Promise.all([meshModulePromise, serverModulePromise]) : [null, null];";

    html = html.slice(0, meshStart) + replacement + html.slice(workersStart + workersLine.length);
  }

  // Wait (briefly) for the Mods folder to be read before the game starts: the browser can only read files
  // asynchronously, and the importable mods are registered while the game boots, so the zips found there are
  // collected first. Never fatal: if it fails or takes too long the game starts with the mods already stored.
  const modsReadyMarker = "/* VBV mods folder ready */";
  if (!html.includes(modsReadyMarker)) {
    const modsAnchor = "const workerModules = enableWorkers ? await Promise.all([meshModulePromise, serverModulePromise]) : [null, null];";
    const modsAt = html.indexOf(modsAnchor);
    if (modsAt < 0 || html.indexOf(modsAnchor, modsAt + 1) >= 0) {
      throw new Error("VBV mods folder: the worker bootstrap line was not found exactly once");
    }
    const modsEnd = modsAt + modsAnchor.length;
    html = html.slice(0, modsEnd) +
      "\n" + modsReadyMarker + "\n" +
      "try { if (window.VBVStorage && window.VBVStorage.modsReady) await window.VBVStorage.modsReady(); } " +
      "catch (error) { console.warn(\"[VBV runtime] the Mods folder could not be read before start-up:\", error); }\n" +
      "/* VBV launcher packs ready */\n" +
      "try { if (window.VBVLauncherPacks && window.VBVLauncherPacks.ready) await window.VBVLauncherPacks.ready(); } " +
      "catch (error) { console.warn(\"[VBV runtime] the launcher packs could not be read before start-up:\", error); }" +
      html.slice(modsEnd);
  }

  // A tree that already has the Mods wait but not the packs wait (an older generated page)
  // still gets the packs wait, so applying the patch twice is safe.
  const packsReadyMarker = "/* VBV launcher packs ready */";
  if (!html.includes(packsReadyMarker)) {
    const modsWaitEnd = "catch (error) { console.warn(\"[VBV runtime] the Mods folder could not be read before start-up:\", error); }";
    const at = html.indexOf(modsWaitEnd);
    if (at < 0) throw new Error("VBV launcher packs: the Mods folder wait was not found");
    const end = at + modsWaitEnd.length;
    const packsWait = "\n/* VBV launcher packs ready */\n" +
      "try { if (window.VBVLauncherPacks && window.VBVLauncherPacks.ready) await window.VBVLauncherPacks.ready(); } " +
      "catch (error) { console.warn(\"[VBV runtime] the launcher packs could not be read before start-up:\", error); }";
    html = html.slice(0, end) + packsWait + html.slice(end);
  }

  const requiredRuntime = [
    "const enableWorkers = window.location.search.indexOf(\"workers\") >= 0 && window.location.search.indexOf(\"singlethread\") < 0;",
    "/* VBV low-memory worker bootstrap */",
    "window.__vbvStartServerModule",
    "const workerModules = enableWorkers ? await Promise.all([meshModulePromise, serverModulePromise]) : [null, null];",
    "VBV_STORAGE_MANAGER_V1",
    "/* VBV mods folder ready */",
    "/* VBV launcher packs ready */"
  ];
  if (patchInlineRuntime) requiredRuntime.push("VBV_WASM_GC_ASYNC_I64_BRIDGE");
  if (guardScript) requiredRuntime.push("VBV_WASM_I64_EXPORT_GUARD_V1");
  for (const token of requiredRuntime) {
    if (!html.includes(token)) {
      throw new Error(`VBV low-memory patch: final HTML is missing required runtime marker: ${token}`);
    }
  }

  if (!html.includes("[VBV runtime]")) {
    const bootMarker = '<div id="boot_status"';
    const diagnostic = '<script>window.addEventListener("error",function(e){console.error("[VBV runtime] uncaught startup error:",e.error||e.message,e.filename||"",e.lineno||"");});window.addEventListener("unhandledrejection",function(e){console.error("[VBV runtime] unhandled startup rejection:",e.reason);});console.info("[VBV runtime] standalone bootstrap loaded");</script>';
    const bootPos = html.indexOf(bootMarker);
    if (bootPos >= 0) html = html.slice(0, bootPos) + diagnostic + html.slice(bootPos);
  }

  vbvValidateExecutableJavaScript(html);
  return html;
}

if (typeof module !== "undefined" && module.exports) {
  module.exports = { vbvValidateExecutableJavaScript, vbvPatchHtml, vbvPatchRuntimeJs };
}
