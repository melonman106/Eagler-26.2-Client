#!/usr/bin/env node
"use strict";

const fs = require("node:fs");
const path = require("node:path");
const crypto = require("node:crypto");
const os = require("node:os");
const zlib = require("node:zlib");
const { spawnSync } = require("node:child_process");
const {
  persistVerifiedBrotli,
  readVerifiedBrotli
} = require("./content-verified-brotli.js");

const repo = path.resolve(__dirname, "..");
const webDir = path.join(repo, "target_teavm_wasm_gc", "build", "web");
// deploy_wasm_web.sh intentionally removes music.epk from the Wasm-GC output.
// Music remains produced by the regular TeaVM asset build and is shared with
// both the inline compatibility client and the optional resource-pack ZIP.
const musicSource = path.join(repo, "target_teavm", "build", "web", "music.epk");
const args = new Set(process.argv.slice(2));
const skipBuild = args.has("--skip-build") || args.has("--pack-only");
const reuseClient = args.has("--reuse-client");
const reuseMesh = args.has("--reuse-mesh");
const reuseServer = args.has("--reuse-server");
const liteBuild = args.has("--lite");
const diagnosticBuild = args.has("--diagnostic");
const fastPackage = args.has("--fast-package");
const fastAnalysis = process.env.EAGLER_FAST_ANALYSIS === "1";
const fastServerAnalysis = process.env.EAGLER_SERVER_FAST_ANALYSIS === "1";
// Match the lean Eagler 1.8 distribution: gameplay/UI/animal effects remain in
// sounds.epk, while background music and records ship as an optional imported
// resource pack. --with-music remains available for a deliberately monolithic
// compatibility build.
const withoutMusic = !args.has("--with-music");
const withMusic = !withoutMusic;
const MAX_BUILD_LIMIT_MIB = 13 * 1024;
const detectedMemory = detectBuildMemory();
const buildLimitMiB = Number(process.env.EAGLER_BUILD_CAP_MIB || (skipBuild ? MAX_BUILD_LIMIT_MIB : detectedMemory.capMiB));
const gradleHeapMiB = Number(process.env.EAGLER_BUILD_XMX_MIB || Math.max(1024, Math.min(12288, buildLimitMiB - 2048)));
const WASM_GC_RUNTIME_SHA256 = "1e80092312d7bfe6efa74f8bb372d5521bc0549dcfbf384f25a145261a80d124";
const WASM_GC_RUNTIME_BYTES = 13984;

function detectBuildMemory() {
  const mib = 1024 * 1024;
  let total = os.totalmem();
  let available = os.freemem();
  if (process.platform === "linux") {
    try {
      const info = fs.readFileSync("/proc/meminfo", "utf8");
      const totalKiB = info.match(/^MemTotal:\s+(\d+)\s+kB$/m);
      const availableKiB = info.match(/^MemAvailable:\s+(\d+)\s+kB$/m);
      if (totalKiB) total = Math.min(total, Number(totalKiB[1]) * 1024);
      if (availableKiB) available = Math.min(available, Number(availableKiB[1]) * 1024);
    } catch {}

    const applyCgroup = (root, relative, maxName, currentName, unlimited) => {
      const base = path.resolve(root);
      let group = path.resolve(base, relative.replace(/^\/+/, ""));
      if (group !== base && !group.startsWith(base + path.sep)) return;
      for (let dir = group; dir && (dir === base || dir.startsWith(base + path.sep)); dir = path.dirname(dir)) {
        try {
          const limitText = fs.readFileSync(path.join(dir, maxName), "utf8").trim();
          if (limitText === unlimited) continue;
          const limit = Number(limitText);
          const used = Number(fs.readFileSync(path.join(dir, currentName), "utf8").trim());
          if (!Number.isSafeInteger(limit) || limit <= 0 || !Number.isSafeInteger(used) || used < 0) continue;
          total = Math.min(total, limit);
          available = Math.min(available, Math.max(0, limit - used));
        } catch {}
        if (dir === base) break;
      }
    };
    try {
      const groups = fs.readFileSync("/proc/self/cgroup", "utf8").split(/\r?\n/);
      const v2 = groups.find((line) => line.startsWith("0::"));
      if (v2) {
        applyCgroup("/sys/fs/cgroup", v2.slice(3), "memory.max", "memory.current", "max");
      } else {
        const memory = groups.find((line) => line.split(":")[1]?.split(",").includes("memory"));
        if (memory) applyCgroup("/sys/fs/cgroup/memory", memory.split(":").slice(2).join(":"),
            "memory.limit_in_bytes", "memory.usage_in_bytes", "max");
      }
    } catch {}
  }
  const reserveMiB = Math.max(2048, total / mib / 8);
  const budgetMiB = Math.max(0, available / mib - reserveMiB);
  return {
    totalMiB: Math.floor(total / mib),
    availableMiB: Math.floor(available / mib),
    reserveMiB: Math.ceil(reserveMiB),
    capMiB: Math.min(MAX_BUILD_LIMIT_MIB, Math.floor(budgetMiB / 256) * 256)
  };
}

const rawArgs = process.argv.slice(2);
const valueFlags = new Set(["--output", "--music-pack-output"]);
const booleanFlags = new Set([
  "--skip-build", "--pack-only", "--reuse-client", "--reuse-mesh",
  "--reuse-server", "--lite", "--diagnostic", "--fast-package", "--with-music", "--help", "-h"
]);
for (let i = 0; i < rawArgs.length; ++i) {
  const arg = rawArgs[i];
  if (valueFlags.has(arg)) {
    if (++i >= rawArgs.length) fail(`${arg} requires a path`);
  } else if (!booleanFlags.has(arg)) {
    fail(`unknown argument: ${arg}`);
  }
}

if (args.has("--help") || args.has("-h")) {
  console.log(`Usage: node wasm-toolchain/build-single-html.js [options]

Build precise hosted Wasm images and package a standalone Eaglercraft HTML.

  --reuse-client        Reuse a source-fresh precise classes.wasm
  --reuse-mesh          Reuse a source-fresh precise mesh-worker.wasm
  --reuse-server        Reuse a source-fresh precise server-worker.wasm
  --lite                Build a multiplayer-only demo without the server-worker payload
  --skip-build          Package the already assembled hosted build
  --output PATH         Set the standalone HTML output path
  --with-music          Embed optional music instead of making a lean client
  --music-pack-output P Set the optional music-pack output path
  --diagnostic          Produce a local-only named performance build
  --fast-package        Use faster lossless compression for larger test HTMLs

The linker process tree is hard-capped at 13 GiB. Fast/global-analysis Wasm is
not accepted as a release or reusable artifact.`);
  process.exit(0);
}

function valueAfter(flag, fallback) {
  const argv = process.argv.slice(2);
  const i = argv.indexOf(flag);
  return i >= 0 && i + 1 < argv.length ? argv[i + 1] : fallback;
}

/* VBV low-memory standalone HTML patch */
function vbvValidateExecutableJavaScript(html) {
  // The standalone HTML contains large application/octet-stream script tags
  // carrying binary WASM/assets. Only parse executable JavaScript blocks.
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
      new vm.Script(script, { filename: `vbv-standalone-script-${i}.js` });
      checked++;
    } catch (error) {
      throw new Error(`VBV final HTML JavaScript syntax error in script block ${i}: ${error.message}`);
    }
  }
  if (checked === 0) throw new Error("VBV final HTML validation found no executable JavaScript blocks");
  console.log(`[VBV runtime] validated ${checked} executable JavaScript blocks before writing standalone HTML`);
}

function vbvPatchStandaloneHtml(source) {
  let html = Buffer.isBuffer(source) ? source.toString("utf8") : String(source);

  // TeaVM WASM-GC async callbacks can receive safe integer continuation tokens
  // as JavaScript Numbers, while the compiled callback ABI expects Java longs
  // as BigInts. Normalize only safe integers at this boundary.
  const asyncBridgeNeedle = "return setTimeout(()=>{t(e)},r)";
  const asyncBridgeMarker = "VBV_WASM_GC_ASYNC_I64_BRIDGE";
  if (!html.includes(asyncBridgeMarker)) {
    const asyncBridgeCount = html.split(asyncBridgeNeedle).length - 1;
    if (asyncBridgeCount < 1) {
      throw new Error("VBV WASM-GC async bridge: expected TeaVM teavmAsync.offer callback was not found");
    }
    html = html.split(asyncBridgeNeedle).join(
      'return setTimeout(()=>{t(typeof e === typeof 0 && Number.isSafeInteger(e) ? BigInt(e) : e)},r)/* ' + asyncBridgeMarker + ' */'
    );
    console.log("[VBV runtime] normalized " + asyncBridgeCount + " TeaVM WASM-GC async i64 callback bridge(s)");
  }

  const storageScript = "/* VBV_STORAGE_MANAGER_V1 */\n(function () {\n  \"use strict\";\n  if (window.VBVStorage && window.VBVStorage.version) return;\n\n  const DB_NAME = \"vbv-storage-handles-v1\";\n  const STORE = \"handles\";\n  const KV_STORE = \"data\";\n  const LAYOUT = [\"Worlds\",\"WorldMap\",\"Resource Packs\",\"Resource Packs/Global\",\"Resource Packs/Servers\",\"Datapacks\",\"Datapacks/Global\",\"Datapacks/Servers\",\"Server Profiles\",\"Backups\",\"Backups/WorldMap\",\"Backups/Worlds\",\"Screenshots\",\"Cache\",\"Settings\",\"Mods\"];\n  const cache = new Map(); const pending = new Map();\n  let root = null, rootName = \"\", revision = 0, activeAddress = \"\", activeProfile = null, writeError = \"\", dbPromise;\n  let savedHandleSeen = false, savedName = \"\", initPromise = null;\n  function openDB(){if(dbPromise)return dbPromise;dbPromise=new Promise((resolve,reject)=>{if(!( \"indexedDB\" in window))return reject(new Error(\"IndexedDB is unavailable\"));const request=indexedDB.open(DB_NAME,2);request.onupgradeneeded=()=>{const db=request.result;if(!db.objectStoreNames.contains(STORE))db.createObjectStore(STORE);if(!db.objectStoreNames.contains(KV_STORE))db.createObjectStore(KV_STORE);};request.onsuccess=()=>resolve(request.result);request.onerror=()=>reject(request.error||new Error(\"Could not open storage metadata\"));});return dbPromise;}\n  async function kvSet(key,value){const db=await openDB();return new Promise((resolve,reject)=>{const tx=db.transaction(KV_STORE,\"readwrite\");tx.objectStore(KV_STORE).put(String(value),String(key));tx.oncomplete=resolve;tx.onerror=()=>reject(tx.error);});}\n  async function kvLoadAll(){const db=await openDB();return new Promise((resolve,reject)=>{const tx=db.transaction(KV_STORE,\"readonly\"),r=tx.objectStore(KV_STORE).getAll(),k=tx.objectStore(KV_STORE).getAllKeys();tx.oncomplete=()=>resolve((k.result||[]).map((x,i)=>[String(x),String(r.result[i])]));tx.onerror=()=>reject(tx.error);});}\n  async function handleGet(key){const db=await openDB();return new Promise((resolve,reject)=>{const r=db.transaction(STORE,\"readonly\").objectStore(STORE).get(key);r.onsuccess=()=>resolve(r.result||null);r.onerror=()=>reject(r.error);});}\n  async function handleSet(key,value){const db=await openDB();return new Promise((resolve,reject)=>{const tx=db.transaction(STORE,\"readwrite\");tx.objectStore(STORE).put(value,key);tx.oncomplete=resolve;tx.onerror=()=>reject(tx.error);});}\n  async function permission(handle,ask){if(!handle)return false;const opts={mode:\"readwrite\"};let s=await handle.queryPermission(opts);if(s!==\"granted\"&&ask)s=await handle.requestPermission(opts);return s===\"granted\";}\n  async function dir(path,create){if(!root)throw new Error(\"Choose an Eaglercraft storage folder first.\");let current=root;for(const part of path.split(\"/\").filter(Boolean))current=await current.getDirectoryHandle(part,{create:!!create});return current;}\n  async function readFile(path){const slash=path.lastIndexOf(\"/\"),folder=await dir(slash<0?\"\":path.slice(0,slash),false),handle=await folder.getFileHandle(path.slice(slash+1));return await(await handle.getFile()).text();}\n  async function writeFile(path,content){const slash=path.lastIndexOf(\"/\"),folder=await dir(slash<0?\"\":path.slice(0,slash),true),name=path.slice(slash+1);const handle=await folder.getFileHandle(name,{create:true});const writer=await handle.createWritable();await writer.write(content);await writer.close();}\n  async function writeBlob(path,blob){const slash=path.lastIndexOf(\"/\"),folder=await dir(slash<0?\"\":path.slice(0,slash),true),name=path.slice(slash+1);const handle=await folder.getFileHandle(name,{create:true});const writer=await handle.createWritable();await writer.write(blob);await writer.close();}\n  function queueWrite(path,content){pending.set(path,{content});const item=pending.get(path);if(item.timer)clearTimeout(item.timer);item.timer=setTimeout(async()=>{const current=pending.get(path);if(!current)return;pending.delete(path);try{await writeFile(path,current.content);writeError=\"\";}catch(e){writeError=String(e&&e.message||e);}updateStatus();},350);}\n  function pathForKey(key){return key===\"vbv.server-profiles.v1\"?\"Server Profiles/profiles.json\":key===\"vbv.screenshots.v1\"?\"Screenshots/index.tsv\":\"Settings/\"+encodeURIComponent(key)+\".json\";}\n  function getTextSync(key){return cache.has(key)?String(cache.get(key)):((()=>{try{return localStorage.getItem(key)||\"\";}catch(_){return \"\";}})());}\n  function setTextSync(key,value){cache.set(key,String(value));revision++;try{localStorage.setItem(key,String(value));}catch(_){}kvSet(key,String(value)).catch(()=>{});if(root)queueWrite(pathForKey(key),String(value));updateStatus();return true;}\n  async function kvDelete(key){const db=await openDB();return new Promise((resolve,reject)=>{const tx=db.transaction(KV_STORE,\"readwrite\");tx.objectStore(KV_STORE).delete(String(key));tx.oncomplete=resolve;tx.onerror=()=>reject(tx.error);});}\n  // Removes one saved text from every copy the client keeps: the in-memory cache, localStorage,\n  // the IndexedDB mirror and the Settings/ file of a connected folder. The World Map reset uses it.\n  function removeText(key){const name=String(key||\"\");if(!name)return false;cache.delete(name);const path=pathForKey(name);const item=pending.get(path);if(item&&item.timer)clearTimeout(item.timer);pending.delete(path);try{localStorage.removeItem(name);}catch(_){}kvDelete(name).catch(()=>{});if(root){const slash=path.lastIndexOf(\"/\");dir(slash<0?\"\":path.slice(0,slash),false).then(folder=>folder.removeEntry(path.slice(slash+1))).catch(()=>{});}revision++;updateStatus();return true;}\n  function normalizedAddress(address){return String(address||\"\").trim().toLowerCase();}\n  function profileList(){try{return JSON.parse(getTextSync(\"vbv.server-profiles.v1\")||\"[]\");}catch(_){return [];}}\n  function saveProfiles(list){setTextSync(\"vbv.server-profiles.v1\",JSON.stringify(list,null,2));if(activeAddress)activeProfile=profileList().find(p=>normalizedAddress(p.address)===activeAddress)||null;}\n  function saveProfile(name,address,renderDistance){const addr=normalizedAddress(address);if(!addr)return false;const list=profileList();let p=list.find(x=>normalizedAddress(x.address)===addr);if(!p)p={id:\"server-\"+Date.now().toString(36),resourcePacks:[],serverResourcePacks:[],datapacks:[],serverDatapacks:[],settings:{}};p.name=String(name||addr).trim()||addr;p.address=addr;p.settings=p.settings||{};p.settings.renderDistance=Math.max(2,Math.min(128,Number(renderDistance)||16));const i=list.findIndex(x=>x.id===p.id);if(i>=0)list[i]=p;else list.push(p);saveProfiles(list);return true;}\n  function getProfilesText(){return profileList().map(p=>[String(p.name||p.address||\"Server\").replace(/[\\\\t\\\\r\\\\n]/g,\" \"),String(p.address||\"\").replace(/[\\\\t\\\\r\\\\n]/g,\" \"),String(Math.max(2,Math.min(128,Number(p.settings&&p.settings.renderDistance)||16)))].join(\"\\\\t\")).join(\"\\\\n\");}\n  function profileRenderDistance(address){const addr=normalizedAddress(address);const p=profileList().find(x=>normalizedAddress(x.address)===addr);return p&&p.settings?Math.max(2,Math.min(128,Number(p.settings.renderDistance)||16)):0;}\n  function deleteProfile(address){const addr=normalizedAddress(address);const list=profileList();const next=list.filter(p=>normalizedAddress(p.address)!==addr);if(next.length===list.length)return false;saveProfiles(next);if(activeAddress===addr)activeProfile=null;return true;}\n  function updateStatus(){const status={connected:!!root,folder:rootName,revision,activeAddress,activeProfile:activeProfile?.name||\"\",writeError};window.VBVStorageStatus=status;window.dispatchEvent(new CustomEvent(\"vbv:storage-status\",{detail:status}));}\n  function matchServer(address){activeAddress=normalizedAddress(address);activeProfile=profileList().find(p=>normalizedAddress(p.address)===activeAddress)||null;updateStatus();}\n  async function ensureLayout(){for(const path of LAYOUT)await dir(path,true);}\n  async function loadProfiles(){try{const raw=await readFile(\"Server Profiles/profiles.json\"),parsed=JSON.parse(raw);if(Array.isArray(parsed))cache.set(\"vbv.server-profiles.v1\",JSON.stringify(parsed));}catch(_){} }\n  async function connectWithHandle(handle){if(!await permission(handle,true))throw new Error(\"Folder permission was not granted.\");root=handle;rootName=handle.name||\"Eaglercraft Storage\";await handleSet(\"root\",handle);savedHandleSeen=true;await ensureLayout();await loadProfiles();revision++;updateStatus();startModsScan();return true;}\n  async function chooseFolder(){try{return await connectWithHandle(await window.showDirectoryPicker({mode:\"readwrite\"}));}catch(e){if(e&&e.name!==\"AbortError\")alert(\"Could not choose storage folder: \"+e.message);return false;}}\n  async function reconnect(ask){try{const h=await handleGet(\"root\");if(h&&await permission(h,!!ask)){root=h;rootName=h.name||\"Eaglercraft Storage\";await ensureLayout();await loadProfiles();revision++;updateStatus();startModsScan();return true;}}catch(e){console.warn(\"[VBV Storage] reconnect failed\",e);}return false;}\n\n  // Minimal NBT reader used only for .litematic metadata. It skips huge BlockStates\n  // long arrays, so importing a large schematic does not duplicate it in JS memory.\n  function u8(d,p){return d.getUint8(p);} function i8(d,p){return d.getInt8(p);} function i16(d,p){return d.getInt16(p,false);} function i32(d,p){return d.getInt32(p,false);} function i64(d,p){return d.getBigInt64(p,false);} function str(d,p){const n=u16(d,p);return [new TextDecoder().decode(new Uint8Array(d.buffer,p+2,n)),p+2+n];} function u16(d,p){return d.getUint16(p,false);}\n  function skipPayload(d,p,type){if(type===1)return p+1;if(type===2)return p+2;if(type===3||type===4)return p+4;if(type===5||type===6)return p+8;if(type===7){const n=i32(d,p);return p+4+n;}if(type===8){const x=str(d,p);return x[1];}if(type===9){const elem=u8(d,p),n=i32(d,p+1);p+=5;for(let i=0;i<n;i++)p=skipPayload(d,p,elem);return p;}if(type===10)return skipCompound(d,p);if(type===11){const n=i32(d,p);return p+4+n*4;}if(type===12){const n=i32(d,p);return p+4+n*8;}throw new Error(\"Unknown NBT tag \"+type);}\n  function skipCompound(d,p){while(p<d.byteLength){const type=u8(d,p++);if(type===0)return p;const name=str(d,p);p=name[1];p=skipPayload(d,p,type);}return p;}\n  function readCompound(d,p,out,depth){if(depth>8)return skipCompound(d,p);while(p<d.byteLength){const type=u8(d,p++);if(type===0)return p;const name=str(d,p);const key=name[0];p=name[1];if(type===8){const x=str(d,p);p=x[1];if(key===\"Name\"||key===\"Author\"||key===\"Description\")out[key]=x[0];}else if(type===3){const v=i32(d,p);p+=4;if(key===\"Width\"||key===\"Height\"||key===\"Length\")out[key]=v;}else if(type===10){const child={};p=readCompound(d,p,child,depth+1);if(key===\"Metadata\")Object.assign(out,{metadata:child});else if(key===\"Regions\")out.regionCount=Object.keys(child).length;else if(key===\"BlockStatePalette\")out.paletteCount=Object.keys(child).length;}else if(type===9){const elem=u8(d,p),n=i32(d,p+1);p+=5;if(key===\"BlockStatePalette\"){out.paletteCount=n;p=skipPayloadList(d,p,elem,n);}else{for(let i=0;i<n;i++)p=skipPayload(d,p,elem);}}else p=skipPayload(d,p,type);}return p;}\n  function skipPayloadList(d,p,elem,n){for(let i=0;i<n;i++)p=skipPayload(d,p,elem);return p;}\n  async function inspectLitematic(file){try{let buf=await file.arrayBuffer();let bytes=new Uint8Array(buf);if(bytes[0]===0x1f&&bytes[1]===0x8b&&\"DecompressionStream\" in window){const stream=new Blob([bytes]).stream().pipeThrough(new DecompressionStream(\"gzip\"));buf=await new Response(stream).arrayBuffer();}const d=new DataView(buf);const type=u8(d,0);if(type!==10)throw new Error(\"Not an NBT compound\");const root=str(d,1);const out={file:file.name,size:file.size};readCompound(d,root[1],out,0);const m=out.metadata||{};window.VBVLitematicaSummary={name:file.name,size:file.size,author:m.Author||out.Author||\"\",description:m.Description||\"\",width:m.Width||0,height:m.Height||0,length:m.Length||0,regions:out.regionCount||0,palette:out.paletteCount||0};}catch(e){window.VBVLitematicaSummary={name:file.name,size:file.size,error:String(e&&e.message||e)};}}\n\n  async function importFile(kind,accept,targetFolder){try{if(!root){const ok=await chooseFolder();if(!ok)return false;}const input=document.createElement(\"input\");input.type=\"file\";input.accept=accept||\"*/*\";input.multiple=false;const picked=await new Promise(resolve=>{input.onchange=()=>resolve(input.files&&input.files[0]||null);input.click();});if(!picked)return false;const safe=picked.name.replace(/[^A-Za-z0-9._() -]/g,\"_\");const folder=String(targetFolder||\"Cache\").replace(/^\\/+|\\/+$/g,\"\");await writeBlob(folder+\"/\"+safe,picked);window.VBVStorageLastImport={kind:String(kind||\"file\"),name:picked.name,size:picked.size,path:folder+\"/\"+safe};if(String(kind)===\"litematic\")inspectLitematic(picked);revision++;updateStatus();return true;}catch(e){writeError=String(e&&e.message||e);updateStatus();alert(\"Import failed: \"+writeError);return false;}}\n  // Screenshots: the game hands over an RGBA canvas after an F2 capture. The PNG is written into\n  // Screenshots/ in the managed folder, or downloaded when no folder is connected, and the small\n  // index lets the native Screenshot Manager list and manage the files later.\n  function screenshotIndex(){return String(getTextSync(\"vbv.screenshots.v1\")||\"\");}\n  function screenshotEntries(){return screenshotIndex().split(\"\\n\").filter(Boolean).map(function(line){const f=line.split(\"\\t\");return{name:f[0]||\"\",path:f[1]||\"\",bytes:Number(f[2])||0,width:Number(f[3])||0,height:Number(f[4])||0,at:Number(f[5])||0};});}\n  function writeScreenshotEntries(list){setTextSync(\"vbv.screenshots.v1\",list.slice(0,200).map(function(e){return[e.name,e.path,e.bytes,e.width,e.height,e.at].join(\"\\t\");}).join(\"\\n\"));}\n  function addScreenshotEntry(name,path,bytes,width,height,at){const list=screenshotEntries().filter(function(e){return e.path!==path;});list.unshift({name,path,bytes,width,height,at});writeScreenshotEntries(list);revision++;updateStatus();}\n  function updateScreenshotBytes(path,bytes){const list=screenshotEntries();let changed=false;for(const entry of list){if(entry.path===path){entry.bytes=Number(bytes)||0;changed=true;}}if(changed)writeScreenshotEntries(list);}\n  function markScreenshotDownloaded(name){const list=screenshotEntries();let changed=false;for(const entry of list){if(entry.name===name){entry.path=\"Downloads/\"+name;entry.bytes=0;changed=true;}}if(changed)writeScreenshotEntries(list);}\n  function saveScreenshotData(canvas,name,width,height){\n    const safe=String(name||\"screenshot.png\").replace(/[^A-Za-z0-9._ -]/g,\"_\");\n    const at=Date.now();\n    const path=(root?\"Screenshots/\":\"Downloads/\")+safe;\n    function fallbackDownload(){try{const url=canvas.toDataURL(\"image/png\");const el=document.createElement(\"a\");el.style.display=\"none\";el.href=url;el.download=safe;document.body.appendChild(el);el.click();document.body.removeChild(el);}catch(e){writeError=String(e&&e.message||e);updateStatus();}}\n    try{\n      if(root){\n        canvas.toBlob(function(blob){\n          if(!blob){fallbackDownload();return;}\n          writeBlob(path,blob).then(function(){updateScreenshotBytes(path,blob.size);revision++;updateStatus();}).catch(function(e){writeError=String(e&&e.message||e);updateStatus();markScreenshotDownloaded(safe);fallbackDownload();});\n        },\"image/png\");\n      }else fallbackDownload();\n    }catch(e){writeError=String(e&&e.message||e);fallbackDownload();}\n    addScreenshotEntry(safe,path,0,width,height,at);\n    return path;\n  }\n  async function fetchScreenshotFile(path){if(!root)return null;const slash=String(path).lastIndexOf(\"/\");const folder=await dir(String(path).slice(0,slash),false);const handle=await folder.getFileHandle(String(path).slice(slash+1));return await handle.getFile();}\n  async function openScreenshot(path){try{const file=await fetchScreenshotFile(path);if(!file)return false;const url=URL.createObjectURL(file);const el=document.createElement(\"a\");el.href=url;el.target=\"_blank\";el.rel=\"noopener\";el.style.display=\"none\";document.body.appendChild(el);el.click();document.body.removeChild(el);setTimeout(function(){URL.revokeObjectURL(url);},60000);return true;}catch(e){writeError=String(e&&e.message||e);updateStatus();return false;}}\n  async function downloadScreenshot(path){try{const file=await fetchScreenshotFile(path);if(!file)return false;const url=URL.createObjectURL(file);const el=document.createElement(\"a\");el.style.display=\"none\";el.href=url;el.download=file.name||\"screenshot.png\";document.body.appendChild(el);el.click();document.body.removeChild(el);setTimeout(function(){URL.revokeObjectURL(url);},60000);return true;}catch(e){writeError=String(e&&e.message||e);updateStatus();return false;}}\n  async function deleteScreenshot(path){const text=String(path||\"\");if(root&&text.indexOf(\"Screenshots/\")===0){try{const slash=text.lastIndexOf(\"/\");const folder=await dir(text.slice(0,slash),false);await folder.removeEntry(text.slice(slash+1));}catch(e){writeError=String(e&&e.message||e);updateStatus();return false;}}writeScreenshotEntries(screenshotEntries().filter(function(e){return e.path!==path;}));revision++;updateStatus();return true;}\n\n  // World backups. The game copies a world into a small versioned archive, writes it to Worlds/,\n  // and hands the bytes here; the file lands in Worlds/<name>.vbvworld. A restore reads it back. The\n  // game side is synchronous, so the folder is listed into a cache and a read reports through a job object\n  // that the game polls each tick, the same shape the Mods folder uses.\n  const WORLD_DIR = \"Worlds\";\n  let worldJob = { state: \"idle\", kind: \"\", name: \"\", size: 0, error: \"\", bytes: null };\n  let worldEntries = [], worldScan = \"idle\", worldGeneration = 0;\n  function worldSafeName(name) {\n    let safe = String(name || \"world\").replace(/[^A-Za-z0-9._() -]/g, \"_\");\n    if (!/\\.vbvworld$/i.test(safe)) safe += \".vbvworld\";\n    return safe;\n  }\n  function worldJobStart(kind, name) { worldJob = { state: \"working\", kind: kind, name: String(name || \"\"), size: 0, error: \"\", bytes: null }; }\n  function worldJobFail(error) { worldJob.state = \"error\"; worldJob.error = String(error && error.message || error); writeError = worldJob.error; updateStatus(); }\n  async function worldFolder(create) { return dir(WORLD_DIR, !!create); }\n  function worldRefresh() {\n    if (worldScan === \"working\") return;\n    worldScan = \"working\";\n    (async function () {\n      const out = [];\n      try {\n        if (root) {\n          const folder = await worldFolder(false);\n          for await (const [name, handle] of folder.entries()) {\n            if (!handle || handle.kind !== \"file\" || !/\\.vbvworld$/i.test(name)) continue;\n            const file = await handle.getFile();\n            out.push({ name: name, size: file.size, at: file.lastModified });\n          }\n        }\n      } catch (e) {\n        if (!e || e.name !== \"NotFoundError\") writeError = String(e && e.message || e);\n      }\n      out.sort(function (a, b) { return b.at - a.at; });\n      worldEntries = out;\n      worldScan = \"ready\";\n      worldGeneration++;\n      revision++;\n      updateStatus();\n    })();\n  }\n  function worldList() {\n    if (worldScan === \"idle\") worldRefresh();\n    return JSON.stringify(worldEntries);\n  }\n  async function worldSave(name, view) {\n    const safe = worldSafeName(name);\n    worldJobStart(\"save\", safe);\n    try {\n      if (!root) throw new Error(\"No storage folder is connected. Choose one in Storage first.\");\n      const folder = await worldFolder(true);\n      const handle = await folder.getFileHandle(safe, { create: true });\n      const writer = await handle.createWritable();\n      await writer.write(new Blob([view]));\n      await writer.close();\n      worldJob.size = view.byteLength;\n      worldJob.state = \"done\";\n      worldRefresh();\n      return true;\n    } catch (e) { worldJobFail(e); return false; }\n  }\n  function worldRead(name) {\n    const safe = worldSafeName(name);\n    worldJobStart(\"read\", safe);\n    (async function () {\n      try {\n        if (!root) throw new Error(\"No storage folder is connected.\");\n        const folder = await worldFolder(false);\n        const file = await (await folder.getFileHandle(safe)).getFile();\n        if (file.size > 256 * 1024 * 1024) throw new Error(\"This backup is larger than the 256 MB restore limit.\");\n        worldJob.bytes = new Int8Array(await file.arrayBuffer());\n        worldJob.size = file.size;\n        worldJob.state = \"ready\";\n      } catch (e) { worldJobFail(e); }\n    })();\n  }\n  async function worldDelete(name) {\n    try {\n      if (!root) return false;\n      const folder = await worldFolder(false);\n      await folder.removeEntry(worldSafeName(name));\n      worldRefresh();\n      return true;\n    } catch (e) { worldJobFail(e); return false; }\n  }\n  function worldState() { return String(worldJob.state || \"idle\"); }\n  function worldError() { return String(worldJob.error || \"\"); }\n  function worldBytes() { return worldJob.bytes || null; }\n  function worldClear() { worldJob = { state: \"idle\", kind: \"\", name: \"\", size: 0, error: \"\", bytes: null }; }\n  function worldScanState() { return String(worldScan); }\n  function worldListGeneration() { return worldGeneration; }\n\n  // Per-server packs: a profile keeps the pack ids that were selected when the player captured them.\n  function profileEntry(address) { const addr = normalizedAddress(address); return addr ? profileList().find(p => normalizedAddress(p.address) === addr) || null : null; }\n  function profilePacks(address) {\n    const p = profileEntry(address);\n    return JSON.stringify({ global: p && Array.isArray(p.resourcePacks) ? p.resourcePacks : [], server: p && Array.isArray(p.serverResourcePacks) ? p.serverResourcePacks : [] });\n  }\n  function packIdList(json) {\n    try { const list = JSON.parse(json); return Array.isArray(list) ? list.filter(x => typeof x === \"string\" && x).slice(0, 64) : []; } catch (e) { return []; }\n  }\n  function setProfilePacks(address, globalJson, serverJson) {\n    const addr = normalizedAddress(address);\n    if (!addr) return false;\n    const list = profileList();\n    let p = list.find(x => normalizedAddress(x.address) === addr);\n    if (!p) { p = { id: \"server-\" + Date.now().toString(36), name: addr, address: addr, settings: {} }; list.push(p); }\n    p.resourcePacks = packIdList(globalJson);\n    p.serverResourcePacks = packIdList(serverJson);\n    p.datapacks = Array.isArray(p.datapacks) ? p.datapacks : [];\n    p.serverDatapacks = Array.isArray(p.serverDatapacks) ? p.serverDatapacks : [];\n    saveProfiles(list);\n    return true;\n  }\n  // Resource Packs/Servers/<address>/ holds zips for one server; the folder name is the lower-case address\n  // with anything outside a-z0-9._- replaced by _ (so play.example.net:25565 becomes play.example.net_25565).\n  const serverPackQueue = [];\n  let serverPackScan = \"idle\";\n  function serverPackFolderName(address) { return String(address || \"\").trim().toLowerCase().replace(/[^a-z0-9._-]/g, \"_\"); }\n  async function runServerPackScan(address) {\n    serverPackScan = \"working\";\n    serverPackQueue.length = 0;\n    try {\n      if (!root) throw new Error(\"No storage folder is connected.\");\n      const name = serverPackFolderName(address);\n      if (!name) throw new Error(\"No server address was given.\");\n      let folder = null;\n      try { folder = await dir(\"Resource Packs/Servers/\" + name, false); }\n      catch (e) { if (e && e.name === \"NotFoundError\") { serverPackScan = \"ready\"; return; } throw e; }\n      for await (const [file, handle] of folder.entries()) {\n        if (!handle || handle.kind !== \"file\" || !/\\.zip$/i.test(file)) continue;\n        const blob = await handle.getFile();\n        if (blob.size > 64 * 1024 * 1024) continue;\n        serverPackQueue.push({ name: file, bytes: new Int8Array(await blob.arrayBuffer()) });\n      }\n      serverPackScan = \"ready\";\n    } catch (e) {\n      serverPackScan = \"error\";\n      writeError = String(e && e.message || e);\n      updateStatus();\n    }\n  }\n  function serverPackScanStart(address) { runServerPackScan(address); }\n  function serverPackState() { return String(serverPackScan); }\n  function serverPackCount() { return serverPackQueue.length; }\n  function serverPackName(i) { const p = serverPackQueue[i]; return p ? String(p.name) : \"\"; }\n  function serverPackBytes(i) { const p = serverPackQueue[i]; return p ? p.bytes : null; }\n\n  // Mods folder. Zips placed in Mods/ of the storage folder are read before the game starts, so a mod can be added,\n  // changed or removed while the game is closed. The browser can only read files asynchronously, so the folder is read\n  // here (modsReady, awaited by the start-up script) and the game then asks for the result with the synchronous\n  // getters below. Nothing here asks for permission: that needs a click, which the Mods screen provides.\n  const MODS_DIR = \"Mods\", MODS_MAX_FILES = 200, MODS_MAX_FILE = 24 * 1024 * 1024, MODS_MAX_TOTAL = 96 * 1024 * 1024;\n  let modsSnap = { state: \"off\", folder: \"\", error: \"\", files: [] }, modsRun = null, modsAgain = false, modsDone = 0;\n  async function readPermission(handle) { try { return !!handle && (await handle.queryPermission({ mode: \"read\" })) === \"granted\"; } catch (_) { return false; } }\n  async function scanMods() {\n    const snap = { state: \"off\", folder: rootName || savedName || \"\", error: \"\", files: [] };\n    try {\n      if (!root) { if (savedHandleSeen) snap.state = \"needs-permission\"; return snap; }\n      if (!await readPermission(root)) { snap.state = \"needs-permission\"; return snap; }\n      let folder = null;\n      try { folder = await dir(MODS_DIR, false); } catch (e) { if (!e || e.name !== \"NotFoundError\") throw e; }\n      let total = 0;\n      if (folder) {\n        for await (const [name, handle] of folder.entries()) {\n          if (!handle || handle.kind !== \"file\" || !/\\.zip$/i.test(name)) continue;\n          // A listing that stops early must not look complete (the game removes the mods of files it no longer sees),\n          // so too many files is an error, not a partial list.\n          if (snap.files.length >= MODS_MAX_FILES) throw new Error(\"The Mods folder has more than \" + MODS_MAX_FILES + \" zip files, which is more than the game reads. Remove some and sync again.\");\n          const entry = { name, size: 0, modified: 0, tooBig: false, bytes: null };\n          try {\n            const file = await handle.getFile();\n            entry.size = file.size; entry.modified = file.lastModified;\n            if (file.size > MODS_MAX_FILE || total + file.size > MODS_MAX_TOTAL) entry.tooBig = true;\n            else { entry.bytes = await file.arrayBuffer(); total += file.size; }\n          } catch (_) { entry.bytes = null; }\n          snap.files.push(entry);\n        }\n      }\n      snap.state = \"ready\";\n    } catch (e) { snap.state = \"error\"; snap.error = String(e && e.message || e); snap.files = []; }\n    return snap;\n  }\n  function startModsScan() {\n    if (modsRun) { modsAgain = true; return modsRun; }\n    modsRun = (async function () {\n      do {\n        modsAgain = false;\n        let snap;\n        try { snap = await scanMods(); } catch (e) { snap = { state: \"error\", folder: rootName, error: String(e && e.message || e), files: [] }; }\n        modsSnap = snap; modsDone++;\n      } while (modsAgain);\n      modsRun = null;\n    })();\n    return modsRun;\n  }\n  function modsFile(i) { return modsSnap.files[i] || null; }\n  // Resolves (never rejects) once the storage folder has been opened and the Mods folder read, or after a few seconds.\n  function modsReady() {\n    return Promise.race([window.VBVStorage.initialize(), new Promise(function (resolve) { setTimeout(resolve, 8000); })]).then(function () { return true; }, function () { return false; });\n  }\n  function openUI(){if(window.VBVStorageNativeRequested)window.dispatchEvent(new CustomEvent(\"vbv:storage-native-open\"));}\n  window.VBVStorage={version:7,openUI,chooseFolder,reconnect:(()=>reconnect(true)),getTextSync,setTextSync,removeText,revision:()=>revision,refresh:()=>{revision++;updateStatus();},updateServer:matchServer,saveProfile,getProfilesText,profileRenderDistance,deleteProfile,importFile,saveScreenshotData,screenshotsText:screenshotIndex,openScreenshot,downloadScreenshot,deleteScreenshot,status:()=>({connected:!!root,folder:rootName,revision,activeAddress,activeProfile,writeError}),initialize(){if(!initPromise)initPromise=runInitialize();return initPromise;},worldList,worldRefresh,worldScanState,worldListGeneration,worldSave,worldRead,worldDelete,worldState,worldError,worldBytes,worldClear,profilePacks,setProfilePacks,serverPackScan:serverPackScanStart,serverPackState,serverPackCount,serverPackName,serverPackBytes,modsReady,modsScanStart:()=>{startModsScan();},modsScanning:()=>!!modsRun,modsGeneration:()=>modsDone,modsState:()=>String(modsSnap.state||\"off\"),modsFolderName:()=>String(modsSnap.folder||\"\"),modsError:()=>String(modsSnap.error||\"\"),modsCount:()=>modsSnap.files.length,modsFileName:(i)=>{const f=modsFile(i);return f?String(f.name):\"\";},modsFileSize:(i)=>{const f=modsFile(i);return f?Number(f.size)||0:0;},modsFileModified:(i)=>{const f=modsFile(i);return f?Number(f.modified)||0:0;},modsFileTooBig:(i)=>{const f=modsFile(i);return !!(f&&f.tooBig);},modsFileBytes:(i)=>{const f=modsFile(i);return f&&f.bytes?f.bytes:null;},modsRelease:()=>{for(const f of modsSnap.files)f.bytes=null;}};\n  async function runInitialize(){try{const saved=await kvLoadAll();for(const [k,v] of saved)cache.set(k,v);}catch(_){}try{const h=await handleGet(\"root\");if(h){savedHandleSeen=true;savedName=h.name||\"\";}if(h&&await permission(h,false)){root=h;rootName=h.name||\"Eaglercraft Storage\";await ensureLayout();await loadProfiles();revision++;}}catch(_){}updateStatus();try{await startModsScan();}catch(_){}}\n  if(document.readyState===\"loading\")document.addEventListener(\"DOMContentLoaded\",()=>window.VBVStorage.initialize());else window.VBVStorage.initialize();\n})();\n";
  if (!html.includes("VBV_STORAGE_MANAGER_V1")) {
    const storageTag = "<script>" + storageScript + "</script>";
    const headEnd = html.lastIndexOf("</head>");
    if (headEnd < 0) throw new Error("VBV storage manager: standalone HTML has no closing </head> tag");
    html = html.slice(0, headEnd) + storageTag + html.slice(headEnd);
  }
  // Mesh workers stay opt-in (?workers) to keep memory and start-up low.
  // The integrated server is different: on Wasm-GC the world can only be started by the server
  // worker (nothing hands a world to a same-thread server), so serverWorker keeps upstream's
  // default (on unless ?singlethread). With it off, "Starting Integrated Server" waits forever.
  const enableWorkers = '(window.location.search.indexOf("workers") >= 0) && window.location.search.indexOf("singlethread") < 0';

  const serverWorkerPattern = /serverWorker:\s*window\.location\.search\.indexOf\("singlethread"\)\s*<\s*0/g;
  const meshWorkerPattern = /meshWorkers:\s*window\.location\.search\.indexOf\("singlethread"\)\s*<\s*0/g;
  if (!serverWorkerPattern.test(html) || !meshWorkerPattern.test(html)) {
    throw new Error("VBV low-memory patch: generated HTML is missing the expected worker options");
  }
  serverWorkerPattern.lastIndex = 0;
  meshWorkerPattern.lastIndex = 0;

  html = html.replace(
    meshWorkerPattern,
    `meshWorkers: ${enableWorkers} /* meshWorkers: window.location.search.indexOf("singlethread") < 0 */`
  );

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
    "VBV_WASM_GC_ASYNC_I64_BRIDGE",
    "/* VBV mods folder ready */",
    "/* VBV launcher packs ready */"
  ];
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

  /* VBV safe global resolver patch */
  // TeaVM's generated runtime changes shape between toolchain revisions. Do
  // not require a particular unminified resolver declaration. First detect the
  // exact unsafe dynamic-global operations that this patch is meant to remove.
  const unsafeGet = 'new Function("return " + name + ";")';
  const unsafeSet = 'new Function("value", name + " = value;")';
  const hasUnsafeGlobalResolver = html.includes(unsafeGet) || html.includes(unsafeSet);

  // Some u2 TeaVM outputs no longer contain the old resolver at all. In that
  // case there is nothing to replace, and failing the entire release build is
  // incorrect. Keep the final validation below as the authoritative check.
  if (!hasUnsafeGlobalResolver) {
    console.info("[VBV runtime] TeaVM final HTML contains no known unsafe dynamic global resolver; no replacement needed");
  } else {
    const resolverStart = html.indexOf("let globalsCache = new Map();");
    const getGlobalMarker = "let getGlobalName = function(name) {";
    const setGlobalMarker = "let setGlobalName = function(name, value) {";
    const getGlobalStart = html.indexOf(getGlobalMarker, Math.max(0, resolverStart));
    const setGlobalStart = html.indexOf(setGlobalMarker, Math.max(0, resolverStart));

    if (resolverStart < 0 || getGlobalStart < 0 || setGlobalStart < 0 ||
        !(resolverStart < getGlobalStart && getGlobalStart < setGlobalStart)) {
      throw new Error("VBV safe global resolver patch: unsafe TeaVM global resolver is present, but its generated structure is not recognized");
    }

    // Keep TeaVM's exception-frame regular expression verbatim. It is unrelated
    // to global lookup and is used by the runtime's stack deobfuscator.
    const exceptionMarker = "let exceptionFrameRegex = ";
    const exceptionStart = html.indexOf(exceptionMarker, resolverStart);
    const exceptionEnd = exceptionStart < 0 ? -1 : html.indexOf("\n", exceptionStart);
    if (exceptionStart < 0 || exceptionEnd < 0 || exceptionStart > getGlobalStart) {
      throw new Error("VBV safe global resolver patch: TeaVM exception-frame regex was not found in the resolver block");
    }
    const exceptionLine = html.slice(exceptionStart, exceptionEnd);

    const setterEnd = html.indexOf("\n}", setGlobalStart);
    if (setterEnd < 0) {
      throw new Error("VBV safe global resolver patch: TeaVM global setter terminator was not found");
    }
    const resolverEnd = setterEnd + 2;

    const safeResolver = String.raw`let globalsCache = new Map();
let stackDeobfuscator = null;
${exceptionLine}
function globalPath(name) {
    if (!/^[A-Za-z_$][A-Za-z0-9_$]*(?:\.[A-Za-z_$][A-Za-z0-9_$]*)*$/.test(name)) {
        throw new Error("Unsafe global path: " + name);
    }
    let parts = name.split(".");
    if (parts[0] === "globalThis") parts.shift();
    return parts;
}
let getGlobalName = function(name) {
    let result = globalsCache.get(name);
    if (typeof result === "undefined") {
        let parts = globalPath(name);
        // One- and two-part names are most of the lookups: return the value without an iterator or a loop.
        if (parts.length === 1) {
            let p0 = parts[0];
            result = function() { return globalThis[p0]; };
        } else if (parts.length === 2) {
            let p0 = parts[0], p1 = parts[1];
            result = function() { return globalThis[p0][p1]; };
        } else {
            result = function() {
                let value = globalThis;
                for (let i = 0; i < parts.length; ++i) value = value[parts[i]];
                return value;
            };
        }
        globalsCache.set(name, result);
    }
    return result();
}
let setGlobalName = function(name, value) {
    let parts = globalPath(name);
    if (parts.length === 0) throw new Error("Cannot replace globalThis");
    let target = globalThis;
    for (let i = 0; i + 1 < parts.length; ++i) target = target[parts[i]];
    target[parts[parts.length - 1]] = value;
}`;

    html = html.slice(0, resolverStart) + safeResolver + html.slice(resolverEnd);
    if (html.includes(unsafeGet) || html.includes(unsafeSet)) {
      throw new Error("VBV safe global resolver patch: dynamic global resolver remains in final HTML");
    }
    console.info("[VBV runtime] replaced TeaVM dynamic global resolver with validated property traversal");
  }

  vbvValidateExecutableJavaScript(html);
  return html;
}

const vbvOriginalWriteFileSync = fs.writeFileSync;
fs.writeFileSync = function(file, data, ...args) {
  if (path.resolve(String(file)) === output) {
    data = Buffer.from(vbvPatchStandaloneHtml(data), "utf8");
  }
  return vbvOriginalWriteFileSync.call(fs, file, data, ...args);
};

/* VBV WASM i64 guard packager hook */
const vbvI64GuardScript = "/* VBV_WASM_I64_EXPORT_GUARD_V1 */\nfunction vbvWrapWasmInstance(instance) {\n  if (!instance || !instance.exports || instance.__vbvI64GuardWrapped) return instance;\n  // Every exported function is called on the hot path (Java operations, array helpers, GL glue), so the wrapper\n  // keeps the normal call free of rest arrays, Reflect.apply and Proxy or Map lookups: fixed arities call the\n  // export directly, and only a TypeError that mentions BigInt/i64 runs the recovery search below.\n  function recover(fn, self, args, error) {\n    const message = String(error && error.message || error);\n    if (!(error instanceof TypeError) || !/(?:BigInt|i64)/i.test(message)) throw error;\n    const numeric = [];\n    for (let index = 0; index < args.length && numeric.length < 8; ++index) {\n      if (typeof args[index] === \"number\" && Number.isSafeInteger(args[index])) numeric.push(index);\n    }\n    if (!numeric.length) throw error;\n    const limit = numeric.length;\n    const count = 1 << limit;\n    for (let mask = 1; mask < count; ++mask) {\n      const candidate = Array.prototype.slice.call(args);\n      for (let bit = 0; bit < limit; ++bit) {\n        if (mask & (1 << bit)) candidate[numeric[bit]] = BigInt(candidate[numeric[bit]]);\n      }\n      try { return fn.apply(self, candidate); }\n      catch (_) {}\n    }\n    throw error;\n  }\n  function wrapExport(fn) {\n    return function(a0, a1, a2, a3, a4, a5) {\n      try {\n        switch (arguments.length) {\n          case 0: return fn.call(this);\n          case 1: return fn.call(this, a0);\n          case 2: return fn.call(this, a0, a1);\n          case 3: return fn.call(this, a0, a1, a2);\n          case 4: return fn.call(this, a0, a1, a2, a3);\n          case 5: return fn.call(this, a0, a1, a2, a3, a4);\n          case 6: return fn.call(this, a0, a1, a2, a3, a4, a5);\n          default: return fn.apply(this, arguments);\n        }\n      } catch (error) {\n        return recover(fn, this, arguments, error);\n      }\n    };\n  }\n  // One plain object of wrapped exports built at instantiation: reads no longer go through an exports Proxy and\n  // a Map on every call. The instance Proxy only answers `exports`; every other property passes through.\n  const source = instance.exports;\n  const wrappedExports = Object.create(null);\n  for (const key of Object.getOwnPropertyNames(source)) {\n    const value = source[key];\n    wrappedExports[key] = typeof value === \"function\" ? wrapExport(value) : value;\n  }\n  Object.defineProperty(instance, \"__vbvI64GuardWrapped\", { value: true });\n  return new Proxy(instance, {\n    get(target, property, receiver) {\n      if (property === \"exports\") return wrappedExports;\n      return Reflect.get(target, property, receiver);\n    }\n  });\n}\n\n/* VBV_WASM_GC_TABLE_I64_GET_BRIDGE_V1\n *\n * WASM-GC tables with a 64-bit address type require WebAssembly.Table#get()\n * to receive a BigInt. TeaVM's generated async continuation path can hand the\n * table accessor a safe JS Number (for example continuation index 1). Chrome\n * then throws \"Cannot convert 1 to a BigInt\" before the WASM function runs.\n *\n * Retry only a safe integer after the native Number call rejects. This keeps\n * normal Number-indexed tables unchanged and only activates the BigInt ABI\n * when the browser proves that the table requires it.\n */\nconst vbvNativeTableGet = WebAssembly.Table.prototype.get;\nWebAssembly.Table.prototype.get = function(index) {\n  try {\n    return vbvNativeTableGet.call(this, index);\n  } catch (error) {\n    const message = String(error && error.message || error);\n    if (error instanceof TypeError && typeof index === \"number\" &&\n        Number.isSafeInteger(index) && /BigInt|bigint/i.test(message)) {\n      return vbvNativeTableGet.call(this, BigInt(index));\n    }\n    throw error;\n  }\n}\n\nconst vbvNativeInstance = WebAssembly.Instance;\nWebAssembly.Instance = new Proxy(vbvNativeInstance, {\n  construct(target, args) { return vbvWrapWasmInstance(Reflect.construct(target, args)); },\n  apply(target, thisArg, args) { return vbvWrapWasmInstance(Reflect.apply(target, thisArg, args)); }\n});\n\nconst vbvNativeInstantiate = WebAssembly.instantiate;\nWebAssembly.instantiate = async function(...args) {\n  const result = await vbvNativeInstantiate.apply(this, args);\n  if (result && result.instance) result.instance = vbvWrapWasmInstance(result.instance);\n  return result;\n};\n\nconst vbvNativeInstantiateStreaming = WebAssembly.instantiateStreaming;\nif (typeof vbvNativeInstantiateStreaming === \"function\") {\n  WebAssembly.instantiateStreaming = async function(...args) {\n    const result = await vbvNativeInstantiateStreaming.apply(this, args);\n    if (result && result.instance) result.instance = vbvWrapWasmInstance(result.instance);\n    return result;\n  };\n}\n";
const vbvOriginalWriteFileSyncI64Guard = fs.writeFileSync;
fs.writeFileSync = function(file, data, ...args) {
  if (path.resolve(String(file)) === output) {
    let html = Buffer.isBuffer(data) ? data.toString("utf8") : String(data);
    if (!html.includes("VBV_WASM_I64_EXPORT_GUARD_V1")) {
      const head = html.lastIndexOf("</head>");
      if (head < 0) throw new Error("VBV i64 guard: standalone HTML has no closing </head> tag");
      html = html.slice(0, head) + "<script>" + vbvI64GuardScript + "</script>" + html.slice(head);
    }
    data = Buffer.from(html, "utf8");
  }
  return vbvOriginalWriteFileSyncI64Guard.call(fs, file, data, ...args);
};
const output = path.resolve(repo, valueAfter(
  "--output",
  diagnosticBuild ? "eaglercraft-26.4.1-diagnostic.html" : "eaglercraft-26.4.1-single.html"
));
const musicPackOutput = path.resolve(repo, valueAfter(
  "--music-pack-output",
  "eaglercraft-26.4.1-optional-music.zip"
));

function fail(message) {
  console.error(`[single-html] ERROR: ${message}`);
  process.exit(1);
}

if (!Number.isInteger(buildLimitMiB) || buildLimitMiB < 1024 || buildLimitMiB > MAX_BUILD_LIMIT_MIB) {
  fail(`EAGLER_BUILD_CAP_MIB must be an integer from 1024 through ${MAX_BUILD_LIMIT_MIB}`);
}
if (!skipBuild && buildLimitMiB < 10 * 1024) {
  fail(`Full builds need at least 10 GiB after the system reserve. Requested budget: ${(buildLimitMiB / 1024).toFixed(1)} GiB; hardware budget: ${(detectedMemory.capMiB / 1024).toFixed(1)} GiB from ${(detectedMemory.availableMiB / 1024).toFixed(1)} GiB available.`);
}
if (!skipBuild && (!Number.isInteger(gradleHeapMiB) || gradleHeapMiB < 8192 || gradleHeapMiB > 12288
    || gradleHeapMiB > buildLimitMiB - 2048)) {
  fail("EAGLER_BUILD_XMX_MIB must be at least 8192 MiB and leave 2 GiB under EAGLER_BUILD_CAP_MIB");
}
if (liteBuild && reuseServer) {
  fail("--reuse-server is unnecessary and incompatible with --lite");
}
if (!skipBuild) {
  console.log(`[single-html] RAM: ${(detectedMemory.availableMiB / 1024).toFixed(1)} GiB available; reserve ${(detectedMemory.reserveMiB / 1024).toFixed(1)} GiB; process cap ${buildLimitMiB} MiB; Java heap ${gradleHeapMiB} MiB.`);
}

function run(command, commandArgs, extraEnv = {}) {
  console.log(`[single-html] ${command} ${commandArgs.join(" ")}`);
  const capRunner = path.join(repo, "wasm-toolchain", "run-memory-capped.js");
  const result = spawnSync(process.execPath, [
    capRunner,
    "--limit-mib",
    buildLimitMiB,
    command,
    ...commandArgs
  ], { cwd: repo, stdio: "inherit", env: { ...process.env, ...extraEnv } });
  if (result.error) fail(result.error.message);
  if (result.status !== 0) fail(`${command} exited with code ${result.status}`);
}

function read(name) {
  const file = path.join(webDir, name);
  if (!fs.existsSync(file)) fail(`missing ${file}`);
  return fs.readFileSync(file);
}

function newestSourceMtime(entry) {
  if (!fs.existsSync(entry)) return 0;
  const stat = fs.statSync(entry);
  if (stat.isFile()) return stat.mtimeMs;
  let newest = 0;
  for (const name of fs.readdirSync(entry)) {
    if (name === "build" || name === ".gradle" || name === "node_modules") continue;
    newest = Math.max(newest, newestSourceMtime(path.join(entry, name)));
  }
  return newest;
}

const commonLinkInputs = [
  "build.gradle.kts", "game/src/main/java", "game/build.gradle.kts",
  "platform/src", "platform/build.gradle.kts", "platform-teavm/src",
  "platform-teavm/build.gradle.kts", "teavm-compat/src",
  "teavm-compat/build.gradle.kts", "wasm-toolchain/teavm-eagler-patch",
  "wasm-toolchain/StandaloneTeaVMLinker.java", "wasm-toolchain/standalone-classpaths.js",
  "wasm-toolchain/standalone-link-cache.js"
];

function linkInputs(target) {
  const linkerInputs = target === "target_teavm_wasm_gc_server" ? [
    "wasm-toolchain/build-server-fastutil-slice.js",
    "wasm-toolchain/link-server-standalone.js"
  ] : [
    "wasm-toolchain/link-web-target-standalone.js"
  ];
  return commonLinkInputs.concat(linkerInputs,
      [`${target}/src`, `${target}/build.gradle.kts`])
    .map(name => path.join(repo, name));
}

function verifyReusableArtifact(file, flag, target, label) {
  if (!fs.existsSync(file)) fail(`${flag} requested, but no existing ${label} is available`);
  const modeFile = `${file}.link-mode`;
  if (!fs.existsSync(modeFile) || fs.readFileSync(modeFile, "utf8").trim() !== "precise") {
    fail(`${flag} refused: ${label} is not recorded as a precise link`);
  }
  const artifactMtime = fs.statSync(file).mtimeMs;
  const newestInput = Math.max(...linkInputs(target).map(newestSourceMtime));
  if (newestInput > artifactMtime + 1000) {
    fail(`${flag} refused: a ${target} source/toolchain input is newer than ${label}`);
  }
  console.log(`[single-html] Reusing source-fresh precise ${label} (${fs.statSync(file).size.toLocaleString()} bytes)`);
}

function prepareBaseAssets() {
  console.log(`[single-html] Gradle heap limit: ${gradleHeapMiB} MiB (process cap: ${buildLimitMiB} MiB)`);
  run("./gradlew", [
    ":target_lwjgl_desktop:buildAssetsEPK",
    "--console=plain",
    "--no-daemon",
    "--max-workers=1",
    "-Dorg.gradle.parallel=false",
    `-Dorg.gradle.jvmargs=-Xmx${gradleHeapMiB}m -Xss4m -XX:MaxMetaspaceSize=768m -XX:+UseG1GC`
  ]);
  const packed = path.join(repo, "target_lwjgl_desktop", "build", "epk", "assets.epk");
  const hosted = path.join(repo, "target_teavm", "build", "web", "assets.epk");
  if (!fs.existsSync(packed)) fail("buildAssetsEPK completed without producing assets.epk");
  fs.mkdirSync(path.dirname(hosted), { recursive: true });
  fs.copyFileSync(packed, hosted);
  console.log(`[single-html] Installed source-matched assets.epk (${fs.statSync(hosted).size.toLocaleString()} bytes)`);
}

function compressedWasm(name, bytes) {
  const rawPath = path.join(webDir, name);
  const requestedQuality = diagnosticBuild || fastPackage ? 4 : 11;
  const cached = readVerifiedBrotli(rawPath, bytes, requestedQuality, {
    allowHigherQuality: diagnosticBuild || fastPackage
  });
  if (cached) {
    console.log(`[single-html] Reusing content-verified q${cached.quality} ${name}.br`);
    return cached.compressed;
  }
  const start = performance.now();
  console.log(`[single-html] Brotli-compressing ${bytes.length.toLocaleString()} byte ${name} at quality ${requestedQuality}`);
  const compressed = zlib.brotliCompressSync(bytes, {
    params: {
      [zlib.constants.BROTLI_PARAM_QUALITY]: requestedQuality,
      [zlib.constants.BROTLI_PARAM_LGWIN]: 24,
      [zlib.constants.BROTLI_PARAM_SIZE_HINT]: bytes.length
    }
  });
  persistVerifiedBrotli(rawPath, bytes, compressed, requestedQuality);
  console.log(`[single-html] Cached q${requestedQuality} ${name}.br (${((performance.now() - start) / 1000).toFixed(2)}s)`);
  return compressed;
}

function payloadTag(id, bytes) {
  const encoded = bytes.toString("base64");
  const lines = [];
  const width = 256 * 1024;
  for (let i = 0; i < encoded.length; i += width) {
    lines.push(encoded.slice(i, i + width));
  }
  return `<script type="application/octet-stream" id="${id}" data-size="${bytes.length}">\n${lines.join("\n")}\n</script>`;
}

function browserDecoderSource(source) {
  let out = source
    .replace(/import\.meta\.url/g, '"about:blank"')
    .replace(/export class /g, "class ")
    .replace(/export const /g, "const ")
    .replace(/export function /g, "function ")
    .replace(/export\{h as initSync,N as default\};?/, "window.__eagBrotli={initSync:h,decompress:decompress};");
  if (!out.includes("window.__eagBrotli=")) {
    fail("unsupported brotli-dec-wasm browser wrapper");
  }
  return out.replace(/<\/script/gi, "<\\/script");
}

if (!skipBuild) {
  const clientArtifact = path.join(
    repo,
    "target_teavm_wasm_gc",
    "build",
    "generated",
    "teavm",
    "wasm-gc",
    "classes.wasm"
  );
  if (reuseClient) {
    if (diagnosticBuild) fail("--reuse-client cannot promote a diagnostic build");
    verifyReusableArtifact(clientArtifact, "--reuse-client", "target_teavm_wasm_gc", "classes.wasm");
  } else {
    const standaloneClientArgs = ["wasm-toolchain/link-web-target-standalone.js", "client"];
    if (diagnosticBuild) standaloneClientArgs.push("--diagnostic");
    if (fastAnalysis) standaloneClientArgs.push("--fast-analysis");
    run(process.execPath, standaloneClientArgs);
    if (fastAnalysis) {
      const fastDir = path.join(repo, "target_teavm_wasm_gc", "build", "generated", "teavm", "wasm-gc-fast-analysis");
      const outDir = path.join(repo, "target_teavm_wasm_gc", "build", "generated", "teavm", "wasm-gc");
      fs.mkdirSync(outDir, { recursive: true });
      for (const name of ["classes.wasm", "classes.wasm-runtime.js"]) {
        fs.copyFileSync(path.join(fastDir, name), path.join(outDir, name));
      }
    }
  }
  if (reuseMesh) {
    const meshArtifact = path.join(
      repo,
      "target_teavm_wasm_gc_mesh",
      "build",
      "generated",
      "teavm",
      "wasm-gc",
      "mesh-worker.wasm"
    );
    verifyReusableArtifact(meshArtifact, "--reuse-mesh", "target_teavm_wasm_gc_mesh", "mesh-worker.wasm");
  } else {
    run(process.execPath, ["wasm-toolchain/link-web-target-standalone.js", "mesh"]);
  }
  if (!liteBuild) {
    const serverArtifact = path.join(
      repo,
      "target_teavm_wasm_gc_server",
      "build",
      "generated",
      "teavm",
      "wasm-gc",
      "server-worker.wasm"
    );
    if (reuseServer) {
      verifyReusableArtifact(serverArtifact, "--reuse-server", "target_teavm_wasm_gc_server", "server-worker.wasm");
    } else {
      // Keep exact dependency analysis and ADVANCED optimization, but link it in
      // a standalone JVM so Gradle does not consume the 13 GiB process-tree cap.
      run(process.execPath, ["wasm-toolchain/link-server-standalone.js"]);
      if (fastServerAnalysis) {
        const fastDir = path.join(repo, "target_teavm_wasm_gc_server", "build", "generated", "teavm", "wasm-gc-fast-analysis");
        const outDir = path.join(repo, "target_teavm_wasm_gc_server", "build", "generated", "teavm", "wasm-gc");
        fs.mkdirSync(outDir, { recursive: true });
        fs.copyFileSync(path.join(fastDir, "server-worker.wasm"), path.join(outDir, "server-worker.wasm"));
      }
    }
  } else {
    console.log("[single-html] Lite mode: skipping the dedicated integrated-server link");
  }
  // The client linker installs the generic runtime glue from the authenticated
  // TeaVM 0.13.1 tool classpath. Fail before deployment/compression if a clean
  // or reused build did not provide that exact resource.
  const runtimeArtifact = path.join(
    repo,
    "target_teavm_wasm_gc",
    "build",
    "generated", "teavm", "wasm-gc",
    "classes.wasm-runtime.js"
  );
  if (!fs.existsSync(runtimeArtifact)) {
    fail(`client linker did not install the required TeaVM 0.13.1 runtime JS: ${runtimeArtifact}`);
  }
  const runtimeBytes = fs.readFileSync(runtimeArtifact);
  const runtimeHash = crypto.createHash("sha256").update(runtimeBytes).digest("hex");
  if (runtimeBytes.length !== WASM_GC_RUNTIME_BYTES || runtimeHash !== WASM_GC_RUNTIME_SHA256) {
    fail(`invalid TeaVM 0.13.1 runtime JS at ${runtimeArtifact}: bytes=${runtimeBytes.length} sha256=${runtimeHash}`);
  }
  prepareBaseAssets();
  run("bash", ["wasm-toolchain/deploy_wasm_web.sh"], {
    EAGLER_USE_DEDICATED_SERVER_WASM: liteBuild ? "0" : "1",
    EAGLER_ALLOW_NO_SERVER_WORKER: liteBuild ? "1" : "0"
  });
  run("bash", ["wasm-toolchain/precompress-web.sh"], fastPackage ? {
    EAGLER_BROTLI_QUALITY: "4",
    EAGLER_SKIP_GZIP: "1",
    EAGLER_REUSE_HIGHER_BROTLI_QUALITY: "1"
  } : {});
}

const diagnosticMarker = path.join(webDir, "DIAGNOSTIC_BUILD_DO_NOT_DEPLOY");
if (diagnosticBuild) {
  fs.writeFileSync(diagnosticMarker,
    "Temporary 0.5 performance diagnostic build with named Wasm and verbose perfdebug hooks.\n" +
    "Rebuild without --diagnostic before Cloudflare staging.\n");
} else if (!skipBuild && fs.existsSync(diagnosticMarker)) {
  fs.unlinkSync(diagnosticMarker);
}

const decoderRoot = path.join(repo, "node_modules", "brotli-dec-wasm", "pkg");
if (!fs.existsSync(decoderRoot)) {
  fail("dependency missing; run `npm install` once, then rerun this command");
}

let html = read("index.html").toString("utf8");
if (liteBuild) {
  const serverWorkerOption = 'serverWorker: window.location.search.indexOf("singlethread") < 0,';
  if (!html.includes(serverWorkerOption)) {
    fail("Lite packaging could not find the standalone serverWorker option");
  }
  html = html.replace(serverWorkerOption,
    'serverWorker: false,\n\t\t\t\tliteMode: true,');
  html = html.replaceAll("Eaglercraft 26.4.1 U1", "Eaglercraft 26.4.1 U1 Lite Demo");
  html = html.replace(/<title>[^<]*<\/title>/, "<title>Eaglercraft 26.4.1 U1 Lite Demo</title>");
}
const iwaBundleURL = String(process.env.EAGLER_IWA_BUNDLE_URL || "").trim();
if (iwaBundleURL) {
  let parsedIwaBundleURL;
  try {
    parsedIwaBundleURL = new URL(iwaBundleURL);
  } catch (error) {
    fail("EAGLER_IWA_BUNDLE_URL must be an absolute HTTPS URL");
  }
  if (parsedIwaBundleURL.protocol !== "https:") {
    fail("EAGLER_IWA_BUNDLE_URL must use HTTPS");
  }
  const marker = 'window.eaglercraftXIwaBundleURL = "";';
  if (!html.includes(marker)) fail("IWA bundle URL marker is missing from index.html");
  html = html.replace(marker,
    `window.eaglercraftXIwaBundleURL = ${JSON.stringify(parsedIwaBundleURL.href)};`);
}
const runtimeJs = read("classes.wasm-runtime.js").toString("utf8");
const workerJs = read("worker-bootstrap.js").toString("utf8");
const wasm = read("classes.wasm");
const meshWasm = read("mesh-worker.wasm");
// The slim Wasm-GC client intentionally excludes IntegratedServer. A matching
// dedicated server image is therefore required for hosted and standalone use.
const serverWasm = liteBuild ? null : read("server-worker.wasm");
const assets = read("assets.epk");
const sounds = read("sounds.epk");
if (!fs.existsSync(musicSource)) {
  fail(`missing music EPK at ${musicSource}; build the regular TeaVM web assets first`);
}
const music = withMusic ? fs.readFileSync(musicSource) : null;
const favicon = fs.readFileSync(path.join(repo, "game", "src", "main", "resources", "pack.png"));
const decoderJs = browserDecoderSource(
  fs.readFileSync(path.join(decoderRoot, "brotli_dec_wasm.js"), "utf8")
);
const decoderWasm = fs.readFileSync(path.join(decoderRoot, "brotli_dec_wasm_bg.wasm"));

// Hosted preloads save startup latency, but a standalone file must not ask the
// browser to fetch sibling payloads before the inline fetch shim is installed.
// Besides producing noisy file:// origin errors, those speculative requests can
// contend with decoding the embedded payloads on low-memory devices.
html = html.replace(
  /\s*<link rel="preload" href="(?:(?:classes|mesh-worker|server-worker)\.wasm|assets\.epk|sounds\.epk|music\.epk)(?:\?v=[^"]*)?"[^>]*\/?>/g,
  ""
);

if (wasm.length > 130_000_000 && !diagnosticBuild) {
  fail(`classes.wasm is ${wasm.length} bytes; release obfuscation did not strip the debug name section`);
}
if (diagnosticBuild) {
  console.log("[single-html] DIAGNOSTIC build: Wasm function names and local perfdebug tooling are retained; do not stage or deploy");
}

const wasmBrotli = compressedWasm("classes.wasm", wasm);
const meshWasmBrotli = compressedWasm("mesh-worker.wasm", meshWasm);
const serverWasmBrotli = serverWasm ? compressedWasm("server-worker.wasm", serverWasm) : null;

html = html.replace(
  /<script type="text\/javascript" src="classes\.wasm-runtime\.js(?:\?v=[^"]+)?"><\/script>/,
  `<script type="text/javascript">\n${runtimeJs}\n</script>`
);
html = html.replace(
  /<script type="text\/javascript" src="worker-bootstrap\.js(?:\?v=[^"]+)?"><\/script>/,
  `<script type="text/javascript">\n${workerJs}\n</script>`
);

if (withoutMusic) {
  html = html.replace(
    '{ url: "sounds.epk", path: "" },\n\t\t\t\t{ url: "music.epk", path: "" }',
    '{ url: "sounds.epk", path: "" }'
  );
}

html = html.replace(
  'href="favicon.png"',
  `href="data:image/png;base64,${favicon.toString("base64")}"`
);

const payloads = [
  payloadTag("eag-inline-decoder", decoderWasm),
  payloadTag("eag-inline-wasm-br", wasmBrotli),
  payloadTag("eag-inline-mesh-wasm-br", meshWasmBrotli),
  payloadTag("eag-inline-assets", assets),
  payloadTag("eag-inline-sounds", sounds)
];
if (serverWasmBrotli) payloads.splice(3, 0, payloadTag("eag-inline-server-wasm-br", serverWasmBrotli));
if (music) payloads.push(payloadTag("eag-inline-music", music));

let prelude = `
${payloads.join("\n")}
<script type="text/javascript">
${decoderJs}
</script>
<script type="text/javascript">
(function () {
  "use strict";
  var originalFetch = window.fetch.bind(window);
  var cachedWasm = null;
  var cachedMeshWasm = null;
  var cachedServerWasm = null;
  var inlinePayloadCache = Object.create(null);
  var inlinePayloadCacheBytes = 0;
  var inlinePayloadPrefix = "eagler-inline-payload://";
  var payloadIds = {
    "assets.epk": "eag-inline-assets",
    "sounds.epk": "eag-inline-sounds"${music ? ',\n    "music.epk": "eag-inline-music"' : ""}
  };

  function decodePayload(id) {
    var node = document.getElementById(id);
    if (!node) throw new Error("single-file payload already released or missing: " + id);
    var encoded = node.textContent;
    var out = new Uint8Array(Number(node.getAttribute("data-size")) || 0);
    var offset = 0;
    var start = 0;
    while (start < encoded.length) {
      while (start < encoded.length && encoded.charCodeAt(start) <= 32) ++start;
      if (start >= encoded.length) break;
      var end = encoded.indexOf("\\n", start);
      if (end < 0) end = encoded.length;
      while (end > start && encoded.charCodeAt(end - 1) <= 32) --end;
      var binary = atob(encoded.slice(start, end));
      for (var i = 0; i < binary.length; ++i) out[offset + i] = binary.charCodeAt(i);
      offset += binary.length;
      binary = "";
      start = end + 1;
    }
    encoded = "";
    node.textContent = "";
    node.remove();
    if (offset !== out.length) throw new Error("inline payload size mismatch: " + id);
    return out;
  }

  function decodePayloadAsync(id) {
    if (inlinePayloadCache[id]) return inlinePayloadCache[id];
    var node = document.getElementById(id);
    if (!node) throw new Error("single-file payload already released or missing: " + id);
    var size = Number(node.getAttribute("data-size")) || 0;
    var encoded = node.textContent;
    var out = new Uint8Array(size);
    var offset = 0;
    var start = 0;
    inlinePayloadCacheBytes += size;
    window.__eaglerInlinePayloadCacheBytes = inlinePayloadCacheBytes;
    inlinePayloadCache[id] = new Promise(function (resolve, reject) {
      function step() {
        try {
          while (start < encoded.length && encoded.charCodeAt(start) <= 32) ++start;
          if (start >= encoded.length) {
            encoded = "";
            node.textContent = "";
            node.remove();
            if (offset !== out.length) throw new Error("inline payload size mismatch: " + id);
            resolve(out.buffer);
            return;
          }
          var end = encoded.indexOf("\\n", start);
          if (end < 0) end = encoded.length;
          while (end > start && encoded.charCodeAt(end - 1) <= 32) --end;
          var binary = atob(encoded.slice(start, end));
          for (var i = 0; i < binary.length; ++i) out[offset + i] = binary.charCodeAt(i);
          offset += binary.length;
          binary = "";
          start = end + 1;
          setTimeout(step, 0);
        } catch (ex) {
          reject(ex);
        }
      }
      setTimeout(step, 0);
    }).then(function (buffer) {
      delete inlinePayloadCache[id];
      inlinePayloadCacheBytes -= size;
      window.__eaglerInlinePayloadCacheBytes = inlinePayloadCacheBytes;
      out = null;
      return buffer;
    }, function (error) {
      delete inlinePayloadCache[id];
      inlinePayloadCacheBytes -= size;
      window.__eaglerInlinePayloadCacheBytes = inlinePayloadCacheBytes;
      out = null;
      throw error;
    });
    return inlinePayloadCache[id];
  }

  var decoderBytes = decodePayload("eag-inline-decoder");
  window.__eagBrotli.initSync({ module: decoderBytes });
  decoderBytes = null;

  window.__eagPrepareInlineAssets = function () {
    var entries = window.eaglercraftXOpts && window.eaglercraftXOpts.assetsURI;
    if (!Array.isArray(entries)) return;
    for (var i = 0; i < entries.length; ++i) {
      var name = String(entries[i].url || "").split("/").pop().split(/[?#]/)[0];
      var id = payloadIds[name];
      if (!id) continue;
      entries[i].url = inlinePayloadPrefix + name;
    }
  };

  window.__eaglerInlinePayloadCacheBytes = 0;

  window.fetch = function (input, init) {
    var url = typeof input === "string" ? input : (input && input.url) || String(input);
    if (url.indexOf(inlinePayloadPrefix) === 0) {
      var name = url.slice(inlinePayloadPrefix.length).split(/[?#]/)[0];
      var id = payloadIds[name];
      if (!id) return Promise.reject(new Error("unknown inline payload: " + name));
      return decodePayloadAsync(id).then(function (raw) {
        return new Response(raw, { status: 200, headers: { "Content-Type": "application/octet-stream" } });
      });
    }
    var clean = url.split("?")[0].split("#")[0].split("/").pop();
    if (clean === "mesh-worker.wasm") {
      if (!cachedMeshWasm) {
        cachedMeshWasm = Promise.resolve().then(function () {
          var compressed = decodePayload("eag-inline-mesh-wasm-br");
          var raw = window.__eagBrotli.decompress(compressed);
          compressed = null;
          return raw;
        });
      }
      return cachedMeshWasm.then(function (raw) {
        return new Response(raw, { status: 200, headers: { "Content-Type": "application/wasm" } });
      });
    }
    if (clean === "server-worker.wasm") {
      if (!cachedServerWasm) {
        cachedServerWasm = Promise.resolve().then(function () {
          var compressed = decodePayload("eag-inline-server-wasm-br");
          var raw = window.__eagBrotli.decompress(compressed);
          compressed = null;
          return raw;
        });
      }
      return cachedServerWasm.then(function (raw) {
        return new Response(raw, { status: 200, headers: { "Content-Type": "application/wasm" } });
      });
    }
    if (clean !== "classes.wasm") return originalFetch(input, init);
    if (!cachedWasm) {
      cachedWasm = Promise.resolve().then(function () {
        var compressed = decodePayload("eag-inline-wasm-br");
        var raw = window.__eagBrotli.decompress(compressed);
        compressed = null;
        return raw;
      });
    }
    return cachedWasm.then(function (raw) {
      return new Response(raw, { status: 200, headers: { "Content-Type": "application/wasm" } });
    });
  };

  // The asset downloader uses XMLHttpRequest for EPKs when it requests the
  // browser cache. Route our synthetic inline URLs through the same verified
  // payload decoder instead of letting the browser reject the custom scheme.
  var OriginalXMLHttpRequest = window.XMLHttpRequest;
  if (typeof OriginalXMLHttpRequest === "function") {
    window.XMLHttpRequest = function () {
      var xhr = new OriginalXMLHttpRequest();
      var originalOpen = xhr.open;
      var originalSend = xhr.send;
      var inlineURL = null;
      xhr.open = function (method, url) {
        var value = String(url);
        if (value.indexOf(inlinePayloadPrefix) === 0) {
          inlineURL = value;
          return;
        }
        inlineURL = null;
        return originalOpen.apply(xhr, arguments);
      };
      xhr.send = function (body) {
        if (!inlineURL) return originalSend.call(xhr, body);
        var name = inlineURL.slice(inlinePayloadPrefix.length).split(/[?#]/)[0];
        var id = payloadIds[name];
        if (!id) {
          xhr.dispatchEvent(new ProgressEvent("error"));
          xhr.dispatchEvent(new ProgressEvent("loadend"));
          return;
        }
        decodePayloadAsync(id).then(function (raw) {
          Object.defineProperty(xhr, "response", { configurable: true, value: raw });
          xhr.dispatchEvent(new ProgressEvent("progress", {
            lengthComputable: true,
            loaded: raw.byteLength,
            total: raw.byteLength
          }));
          xhr.dispatchEvent(new ProgressEvent("load"));
          xhr.dispatchEvent(new ProgressEvent("loadend"));
        }, function (error) {
          console.error("[single-html] inline XHR payload failed: " + name, error);
          xhr.dispatchEvent(new ProgressEvent("error"));
          xhr.dispatchEvent(new ProgressEvent("loadend"));
        });
      };
      return xhr;
    };
    window.XMLHttpRequest.prototype = OriginalXMLHttpRequest.prototype;
  }

  window.__eagReleaseInlineWasm = function () { cachedWasm = null; cachedMeshWasm = null; cachedServerWasm = null; };
  // Keep the worker self-contained. A file:// document has an opaque origin, so a worker
  // created from one blob:null URL cannot importScripts() a second blob:null runtime URL.
  window.__eaglerInlineWorkerBlobURL = URL.createObjectURL(new Blob([
    ${JSON.stringify(runtimeJs)}, ${JSON.stringify("\n")}, ${JSON.stringify(workerJs)}
  ], { type: "text/javascript" }));
  var serverAssetNode = document.getElementById("eag-inline-assets");
  window.__eaglerWasmServerWorkerBootstrapURL = URL.createObjectURL(new Blob([
    ${JSON.stringify(`(function () {
  "use strict";
  var originalFetch = self.fetch.bind(self);
  var OriginalXHR = self.XMLHttpRequest;
  var encoded = \``)},
    serverAssetNode ? serverAssetNode.textContent : "",
    ${JSON.stringify(`\`;
  var assetBuffer = null;
  function decodeAsset() {
    if (assetBuffer) return assetBuffer;
    var size = ${assets.length};
    var out = new Uint8Array(size);
    var offset = 0;
    var start = 0;
    while (start < encoded.length) {
      while (start < encoded.length && encoded.charCodeAt(start) <= 32) ++start;
      if (start >= encoded.length) break;
      var end = encoded.indexOf("\\n", start);
      if (end < 0) end = encoded.length;
      while (end > start && encoded.charCodeAt(end - 1) <= 32) --end;
      var binary = atob(encoded.slice(start, end));
      for (var i = 0; i < binary.length; ++i) out[offset + i] = binary.charCodeAt(i);
      offset += binary.length;
      start = end + 1;
    }
    encoded = "";
    if (offset !== size) throw new Error("inline server asset size mismatch");
    assetBuffer = out.buffer;
    return assetBuffer;
  }
  self.fetch = function (input, init) {
    var url = typeof input === "string" ? input : (input && input.url) || String(input);
    if (url.indexOf("eagler-inline-payload://assets.epk") !== 0) {
      return originalFetch(input, init);
    }
    return Promise.resolve(new Response(decodeAsset(), {
      status: 200,
      headers: { "Content-Type": "application/octet-stream" }
    }));
  };
  self.XMLHttpRequest = function () {
    var delegate = null;
    var listeners = Object.create(null);
    var inline = false;
    var url = "";
    this.status = 0;
    this.response = null;
    this.responseType = "";
    this.addEventListener = function (type, listener) {
      listeners[type] = listener;
      if (delegate) delegate.addEventListener(type, listener);
    };
    this.open = function (method, nextURL, async) {
      url = String(nextURL);
      inline = url.indexOf("eagler-inline-payload://assets.epk") === 0;
      if (!inline) {
        delegate = new OriginalXHR();
        delegate.responseType = this.responseType;
        for (var type in listeners) delegate.addEventListener(type, listeners[type]);
        delegate.open(method, nextURL, async);
      }
    };
    this.send = function (body) {
      if (!inline) {
        delegate.responseType = this.responseType;
        delegate.send(body);
        return;
      }
      var selfXHR = this;
      setTimeout(function () {
        try {
          selfXHR.status = 200;
          selfXHR.response = decodeAsset();
          if (listeners.load) listeners.load.call(selfXHR, { target: selfXHR });
        } catch (ex) {
          if (listeners.error) listeners.error.call(selfXHR, { target: selfXHR, error: ex });
        }
      }, 0);
    };
  };
})();
`)},
    ${JSON.stringify(runtimeJs)}, ${JSON.stringify("\n")}, ${JSON.stringify(workerJs)}
  ], { type: "text/javascript" }));
})();
</script>`;

if (liteBuild) {
  const startMarker = '  window.__eaglerWasmServerWorkerBootstrapURL = URL.createObjectURL(new Blob([';
  const endMarker = '  ], { type: "text/javascript" }));';
  const start = prelude.indexOf(startMarker);
  const end = prelude.indexOf(endMarker, start);
  if (start < 0 || end < 0) fail("Lite packaging could not remove the server-worker bootstrap");
  prelude = prelude.slice(0, start) + "  window.__eaglerWasmServerWorkerBootstrapURL = null;" +
    prelude.slice(end + endMarker.length);
}

html = html.replace("<head>", `<head>\n${prelude}`);
html = html.replace(
  "\t\t(async () => {\n\t\t\ttry {",
  "\t\t(async () => {\n\t\t\ttry {\n\t\t\t\twindow.__eagPrepareInlineAssets();"
);
html = html.replace(
  /new URL\("classes\.wasm-runtime\.js(?:\?v=[^"]+)?", location\.href\)\.href/g,
  'null'
);
html = html.replace(
  /new URL\("worker-bootstrap\.js(?:\?v=[^"]+)?", location\.href\)\.href/g,
  '(window.__eaglerInlineWorkerBlobURL || new URL("worker-bootstrap.js", location.href).href)'
);
html = html.replace(
  "window.__eaglerWasmModule = module;",
  "window.__eaglerWasmModule = module;\n\t\t\t\t\twindow.__eagReleaseInlineWasm();"
);

fs.mkdirSync(path.dirname(output), { recursive: true });
fs.writeFileSync(output, html);
const outputBytes = fs.statSync(output).size;
// Wasm + game assets + effects expand by 4/3 in base64. Music is deliberately
// outside this ceiling because it ships as the optional ZIP beside the client.
// The dedicated 26.4.1 server image keeps singleplayer lossless.
// 26.4.1 port: the seeded 26.4.1 resources make assets.epk ~86.5 MB and the kit
// sounds.epk ~25.9 MB. Both archives are already compressed, so base64 adds 4/3
// and the lean q11 standalone is ~190.0 MB. The old 90 MB ceiling is raised to
// 200 MB with headroom; the guard still fails on unexpected bloat.
const target = 200_000_000;

console.log("[single-html] size breakdown:");
console.log(`  Wasm raw:        ${wasm.length.toLocaleString()} B`);
console.log(`  Wasm Brotli:     ${wasmBrotli.length.toLocaleString()} B`);
console.log(`  Mesh Wasm raw:   ${meshWasm.length.toLocaleString()} B`);
console.log(`  Mesh Wasm Brotli:${meshWasmBrotli.length.toLocaleString()} B`);
console.log(`  Server Wasm raw: ${(serverWasm ? serverWasm.length : 0).toLocaleString()} B${serverWasm ? "" : (liteBuild ? " (omitted by --lite)" : " (full-image fallback)")}`);
console.log(`  Server Wasm Br:  ${serverWasmBrotli ? serverWasmBrotli.length.toLocaleString() : 0} B`);
console.log(`  assets.epk:      ${assets.length.toLocaleString()} B`);
console.log(`  sounds.epk:      ${sounds.length.toLocaleString()} B`);
console.log(`  music.epk:       ${(music ? music.length : 0).toLocaleString()} B${music ? "" : " (omitted by --without-music)"}`);
console.log(`  output HTML:     ${outputBytes.toLocaleString()} B (${(outputBytes / 1_000_000).toFixed(2)} MB)`);
console.log(`[single-html] wrote ${output}`);

if (withoutMusic && !liteBuild) {
  const musicPack = spawnSync(process.execPath, [
    path.join(repo, "wasm-toolchain", "export-music-resource-pack.js"),
    musicSource,
    musicPackOutput
  ], { cwd: repo, stdio: "inherit" });
  if (musicPack.error) fail(musicPack.error.message);
  if (musicPack.status !== 0) fail(`optional music pack export exited with code ${musicPack.status}`);
} else if (liteBuild) {
  console.log("[single-html] Lite mode: optional music pack export skipped");
}

if (withoutMusic && outputBytes > target && !diagnosticBuild && !fastPackage) {
  fail(`lean standalone exceeded the size target by ${(outputBytes - target).toLocaleString()} bytes`);
}
