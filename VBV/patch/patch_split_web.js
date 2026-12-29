#!/usr/bin/env node
"use strict";
/*
 * Apply the shared VBV runtime transforms to the split Wasm-GC web build.
 *
 * The split build (target_teavm_wasm_gc/build/web: index.html, the runtime,
 * the Wasm and EPK files) is copied by wasm-toolchain/deploy_wasm_web.sh and
 * never passes through build-single-html.js. Without this step it has the raw
 * worker defaults, the unpatched TeaVM runtime and no i64 boundary guards.
 *
 * Usage: node VBV/patch/patch_split_web.js <web folder>
 *
 * Patches classes.wasm-runtime.js with vbvPatchRuntimeJs() and index.html with
 * vbvPatchHtml() (storage manager, i64 guards, low-memory worker bootstrap and
 * deferred server Wasm compile, Mods/launcher waits). Both files are written
 * only after every check passes; a rerun is a no-op.
 */
const fs = require("node:fs");
const path = require("node:path");
const { vbvPatchHtml, vbvPatchRuntimeJs } = require("./vbv_runtime_patch.js");

const dirArg = process.argv[2];
if (!dirArg) {
  console.error("usage: node patch_split_web.js <web folder>");
  process.exit(2);
}
const webDir = path.resolve(dirArg);
const files = {
  html: path.join(webDir, "index.html"),
  runtime: path.join(webDir, "classes.wasm-runtime.js"),
  storage: path.join(__dirname, "storage_manager.js"),
  guard: path.join(__dirname, "wasm_i64_guard.js")
};
for (const [key, file] of Object.entries(files)) {
  if (!fs.existsSync(file)) {
    console.error(`::error::patch_split_web: missing ${key} file: ${file}`);
    process.exit(1);
  }
}

const originalRuntime = fs.readFileSync(files.runtime, "utf8");
const originalHtml = fs.readFileSync(files.html, "utf8");

const runtime = vbvPatchRuntimeJs(originalRuntime);
if (!runtime.includes("VBV_WASM_GC_ASYNC_I64_BRIDGE")) {
  throw new Error("patch_split_web: classes.wasm-runtime.js is missing the async i64 bridge marker");
}
// The pinned TeaVM runtime has no unminified dynamic global resolver. Keep the
// standalone HTML guarantee here too and fail if that ever changes.
if (runtime.includes('new Function("return " + name + ";")') ||
    runtime.includes('new Function("value", name + " = value;")')) {
  throw new Error("patch_split_web: classes.wasm-runtime.js contains the unsafe dynamic global resolver");
}

const html = vbvPatchHtml(originalHtml, {
  storageScript: fs.readFileSync(files.storage, "utf8"),
  guardScript: fs.readFileSync(files.guard, "utf8"),
  patchInlineRuntime: false
});
for (const token of [
  "VBV_STORAGE_MANAGER_V1",
  "VBV_WASM_I64_EXPORT_GUARD_V1",
  "const enableWorkers = window.location.search.indexOf(\"workers\") >= 0 && window.location.search.indexOf(\"singlethread\") < 0;",
  "/* VBV low-memory worker bootstrap */",
  "window.__vbvStartServerModule",
  "/* VBV mods folder ready */",
  "/* VBV launcher packs ready */"
]) {
  if (!html.includes(token)) {
    throw new Error(`patch_split_web: index.html is missing required marker: ${token}`);
  }
}
if (html.includes('new Function("return " + name + ";")') ||
    html.includes('new Function("value", name + " = value;")')) {
  throw new Error("patch_split_web: index.html contains the unsafe dynamic global resolver");
}

// Write both files only after all checks have passed.
fs.writeFileSync(files.runtime, runtime, "utf8");
fs.writeFileSync(files.html, html, "utf8");
console.log(`[VBV split web] patched index.html and classes.wasm-runtime.js in ${webDir}`);
