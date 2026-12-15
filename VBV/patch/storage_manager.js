/* VBV_STORAGE_MANAGER_V1 */
(function () {
  "use strict";
  if (window.VBVStorage && window.VBVStorage.version) return;

  const DB_NAME = "vbv-storage-handles-v1";
  const STORE = "handles";
  const KV_STORE = "data";
  const LAYOUT = ["Worlds","WorldMap","Resource Packs","Resource Packs/Global","Resource Packs/Servers","Datapacks","Datapacks/Global","Datapacks/Servers","Server Profiles","Backups","Backups/WorldMap","Backups/Worlds","Screenshots","Cache","Settings","Mods"];
  const cache = new Map(); const pending = new Map();
  let root = null, rootName = "", revision = 0, activeAddress = "", activeProfile = null, writeError = "", dbPromise;
  let savedHandleSeen = false, savedName = "", initPromise = null;
  function openDB(){if(dbPromise)return dbPromise;dbPromise=new Promise((resolve,reject)=>{if(!( "indexedDB" in window))return reject(new Error("IndexedDB is unavailable"));const request=indexedDB.open(DB_NAME,2);request.onupgradeneeded=()=>{const db=request.result;if(!db.objectStoreNames.contains(STORE))db.createObjectStore(STORE);if(!db.objectStoreNames.contains(KV_STORE))db.createObjectStore(KV_STORE);};request.onsuccess=()=>resolve(request.result);request.onerror=()=>reject(request.error||new Error("Could not open storage metadata"));});return dbPromise;}
  async function kvSet(key,value){const db=await openDB();return new Promise((resolve,reject)=>{const tx=db.transaction(KV_STORE,"readwrite");tx.objectStore(KV_STORE).put(String(value),String(key));tx.oncomplete=resolve;tx.onerror=()=>reject(tx.error);});}
  async function kvLoadAll(){const db=await openDB();return new Promise((resolve,reject)=>{const tx=db.transaction(KV_STORE,"readonly"),r=tx.objectStore(KV_STORE).getAll(),k=tx.objectStore(KV_STORE).getAllKeys();tx.oncomplete=()=>resolve((k.result||[]).map((x,i)=>[String(x),String(r.result[i])]));tx.onerror=()=>reject(tx.error);});}
  async function handleGet(key){const db=await openDB();return new Promise((resolve,reject)=>{const r=db.transaction(STORE,"readonly").objectStore(STORE).get(key);r.onsuccess=()=>resolve(r.result||null);r.onerror=()=>reject(r.error);});}
  async function handleSet(key,value){const db=await openDB();return new Promise((resolve,reject)=>{const tx=db.transaction(STORE,"readwrite");tx.objectStore(STORE).put(value,key);tx.oncomplete=resolve;tx.onerror=()=>reject(tx.error);});}
  async function permission(handle,ask){if(!handle)return false;const opts={mode:"readwrite"};let s=await handle.queryPermission(opts);if(s!=="granted"&&ask)s=await handle.requestPermission(opts);return s==="granted";}
  async function dir(path,create){if(!root)throw new Error("Choose an Eaglercraft storage folder first.");let current=root;for(const part of path.split("/").filter(Boolean))current=await current.getDirectoryHandle(part,{create:!!create});return current;}
  async function readFile(path){const slash=path.lastIndexOf("/"),folder=await dir(slash<0?"":path.slice(0,slash),false),handle=await folder.getFileHandle(path.slice(slash+1));return await(await handle.getFile()).text();}
  async function writeFile(path,content){const slash=path.lastIndexOf("/"),folder=await dir(slash<0?"":path.slice(0,slash),true),name=path.slice(slash+1);const handle=await folder.getFileHandle(name,{create:true});const writer=await handle.createWritable();await writer.write(content);await writer.close();}
  async function writeBlob(path,blob){const slash=path.lastIndexOf("/"),folder=await dir(slash<0?"":path.slice(0,slash),true),name=path.slice(slash+1);const handle=await folder.getFileHandle(name,{create:true});const writer=await handle.createWritable();await writer.write(blob);await writer.close();}
  function queueWrite(path,content){pending.set(path,{content});const item=pending.get(path);if(item.timer)clearTimeout(item.timer);item.timer=setTimeout(async()=>{const current=pending.get(path);if(!current)return;pending.delete(path);try{await writeFile(path,current.content);writeError="";}catch(e){writeError=String(e&&e.message||e);}updateStatus();},350);}
  function pathForKey(key){return key==="vbv.server-profiles.v1"?"Server Profiles/profiles.json":key==="vbv.screenshots.v1"?"Screenshots/index.tsv":"Settings/"+encodeURIComponent(key)+".json";}
  function getTextSync(key){return cache.has(key)?String(cache.get(key)):((()=>{try{return localStorage.getItem(key)||"";}catch(_){return "";}})());}
  function setTextSync(key,value){cache.set(key,String(value));revision++;try{localStorage.setItem(key,String(value));}catch(_){}kvSet(key,String(value)).catch(()=>{});if(root)queueWrite(pathForKey(key),String(value));updateStatus();return true;}
  async function kvDelete(key){const db=await openDB();return new Promise((resolve,reject)=>{const tx=db.transaction(KV_STORE,"readwrite");tx.objectStore(KV_STORE).delete(String(key));tx.oncomplete=resolve;tx.onerror=()=>reject(tx.error);});}
  // Removes one saved text from every copy the client keeps: the in-memory cache, localStorage,
  // the IndexedDB mirror and the Settings/ file of a connected folder. The World Map reset uses it.
  function removeText(key){const name=String(key||"");if(!name)return false;cache.delete(name);const path=pathForKey(name);const item=pending.get(path);if(item&&item.timer)clearTimeout(item.timer);pending.delete(path);try{localStorage.removeItem(name);}catch(_){}kvDelete(name).catch(()=>{});if(root){const slash=path.lastIndexOf("/");dir(slash<0?"":path.slice(0,slash),false).then(folder=>folder.removeEntry(path.slice(slash+1))).catch(()=>{});}revision++;updateStatus();return true;}
  function normalizedAddress(address){return String(address||"").trim().toLowerCase();}
  function profileList(){try{return JSON.parse(getTextSync("vbv.server-profiles.v1")||"[]");}catch(_){return [];}}
  function saveProfiles(list){setTextSync("vbv.server-profiles.v1",JSON.stringify(list,null,2));if(activeAddress)activeProfile=profileList().find(p=>normalizedAddress(p.address)===activeAddress)||null;}
  function saveProfile(name,address,renderDistance){const addr=normalizedAddress(address);if(!addr)return false;const list=profileList();let p=list.find(x=>normalizedAddress(x.address)===addr);if(!p)p={id:"server-"+Date.now().toString(36),resourcePacks:[],serverResourcePacks:[],datapacks:[],serverDatapacks:[],settings:{}};p.name=String(name||addr).trim()||addr;p.address=addr;p.settings=p.settings||{};p.settings.renderDistance=Math.max(2,Math.min(128,Number(renderDistance)||16));const i=list.findIndex(x=>x.id===p.id);if(i>=0)list[i]=p;else list.push(p);saveProfiles(list);return true;}
  function getProfilesText(){return profileList().map(p=>[String(p.name||p.address||"Server").replace(/[\\t\\r\\n]/g," "),String(p.address||"").replace(/[\\t\\r\\n]/g," "),String(Math.max(2,Math.min(128,Number(p.settings&&p.settings.renderDistance)||16)))].join("\\t")).join("\\n");}
  function profileRenderDistance(address){const addr=normalizedAddress(address);const p=profileList().find(x=>normalizedAddress(x.address)===addr);return p&&p.settings?Math.max(2,Math.min(128,Number(p.settings.renderDistance)||16)):0;}
  function deleteProfile(address){const addr=normalizedAddress(address);const list=profileList();const next=list.filter(p=>normalizedAddress(p.address)!==addr);if(next.length===list.length)return false;saveProfiles(next);if(activeAddress===addr)activeProfile=null;return true;}
  function updateStatus(){const status={connected:!!root,folder:rootName,revision,activeAddress,activeProfile:activeProfile?.name||"",writeError};window.VBVStorageStatus=status;window.dispatchEvent(new CustomEvent("vbv:storage-status",{detail:status}));}
  function matchServer(address){activeAddress=normalizedAddress(address);activeProfile=profileList().find(p=>normalizedAddress(p.address)===activeAddress)||null;updateStatus();}
  async function ensureLayout(){for(const path of LAYOUT)await dir(path,true);}
  async function loadProfiles(){try{const raw=await readFile("Server Profiles/profiles.json"),parsed=JSON.parse(raw);if(Array.isArray(parsed))cache.set("vbv.server-profiles.v1",JSON.stringify(parsed));}catch(_){} }
  async function connectWithHandle(handle){if(!await permission(handle,true))throw new Error("Folder permission was not granted.");root=handle;rootName=handle.name||"Eaglercraft Storage";await handleSet("root",handle);savedHandleSeen=true;await ensureLayout();await loadProfiles();revision++;updateStatus();startModsScan();return true;}
  async function chooseFolder(){try{return await connectWithHandle(await window.showDirectoryPicker({mode:"readwrite"}));}catch(e){if(e&&e.name!=="AbortError")alert("Could not choose storage folder: "+e.message);return false;}}
  async function reconnect(ask){try{const h=await handleGet("root");if(h&&await permission(h,!!ask)){root=h;rootName=h.name||"Eaglercraft Storage";await ensureLayout();await loadProfiles();revision++;updateStatus();startModsScan();return true;}}catch(e){console.warn("[VBV Storage] reconnect failed",e);}return false;}

  // Minimal NBT reader used only for .litematic metadata. It skips huge BlockStates
  // long arrays, so importing a large schematic does not duplicate it in JS memory.
  function u8(d,p){return d.getUint8(p);} function i8(d,p){return d.getInt8(p);} function i16(d,p){return d.getInt16(p,false);} function i32(d,p){return d.getInt32(p,false);} function i64(d,p){return d.getBigInt64(p,false);} function str(d,p){const n=u16(d,p);return [new TextDecoder().decode(new Uint8Array(d.buffer,p+2,n)),p+2+n];} function u16(d,p){return d.getUint16(p,false);}
  function skipPayload(d,p,type){if(type===1)return p+1;if(type===2)return p+2;if(type===3||type===4)return p+4;if(type===5||type===6)return p+8;if(type===7){const n=i32(d,p);return p+4+n;}if(type===8){const x=str(d,p);return x[1];}if(type===9){const elem=u8(d,p),n=i32(d,p+1);p+=5;for(let i=0;i<n;i++)p=skipPayload(d,p,elem);return p;}if(type===10)return skipCompound(d,p);if(type===11){const n=i32(d,p);return p+4+n*4;}if(type===12){const n=i32(d,p);return p+4+n*8;}throw new Error("Unknown NBT tag "+type);}
  function skipCompound(d,p){while(p<d.byteLength){const type=u8(d,p++);if(type===0)return p;const name=str(d,p);p=name[1];p=skipPayload(d,p,type);}return p;}
  function readCompound(d,p,out,depth){if(depth>8)return skipCompound(d,p);while(p<d.byteLength){const type=u8(d,p++);if(type===0)return p;const name=str(d,p);const key=name[0];p=name[1];if(type===8){const x=str(d,p);p=x[1];if(key==="Name"||key==="Author"||key==="Description")out[key]=x[0];}else if(type===3){const v=i32(d,p);p+=4;if(key==="Width"||key==="Height"||key==="Length")out[key]=v;}else if(type===10){const child={};p=readCompound(d,p,child,depth+1);if(key==="Metadata")Object.assign(out,{metadata:child});else if(key==="Regions")out.regionCount=Object.keys(child).length;else if(key==="BlockStatePalette")out.paletteCount=Object.keys(child).length;}else if(type===9){const elem=u8(d,p),n=i32(d,p+1);p+=5;if(key==="BlockStatePalette"){out.paletteCount=n;p=skipPayloadList(d,p,elem,n);}else{for(let i=0;i<n;i++)p=skipPayload(d,p,elem);}}else p=skipPayload(d,p,type);}return p;}
  function skipPayloadList(d,p,elem,n){for(let i=0;i<n;i++)p=skipPayload(d,p,elem);return p;}
  async function inspectLitematic(file){try{let buf=await file.arrayBuffer();let bytes=new Uint8Array(buf);if(bytes[0]===0x1f&&bytes[1]===0x8b&&"DecompressionStream" in window){const stream=new Blob([bytes]).stream().pipeThrough(new DecompressionStream("gzip"));buf=await new Response(stream).arrayBuffer();}const d=new DataView(buf);const type=u8(d,0);if(type!==10)throw new Error("Not an NBT compound");const root=str(d,1);const out={file:file.name,size:file.size};readCompound(d,root[1],out,0);const m=out.metadata||{};window.VBVLitematicaSummary={name:file.name,size:file.size,author:m.Author||out.Author||"",description:m.Description||"",width:m.Width||0,height:m.Height||0,length:m.Length||0,regions:out.regionCount||0,palette:out.paletteCount||0};}catch(e){window.VBVLitematicaSummary={name:file.name,size:file.size,error:String(e&&e.message||e)};}}

  async function importFile(kind,accept,targetFolder){try{if(!root){const ok=await chooseFolder();if(!ok)return false;}const input=document.createElement("input");input.type="file";input.accept=accept||"*/*";input.multiple=false;const picked=await new Promise(resolve=>{input.onchange=()=>resolve(input.files&&input.files[0]||null);input.click();});if(!picked)return false;const safe=picked.name.replace(/[^A-Za-z0-9._() -]/g,"_");const folder=String(targetFolder||"Cache").replace(/^\/+|\/+$/g,"");await writeBlob(folder+"/"+safe,picked);window.VBVStorageLastImport={kind:String(kind||"file"),name:picked.name,size:picked.size,path:folder+"/"+safe};if(String(kind)==="litematic")inspectLitematic(picked);revision++;updateStatus();return true;}catch(e){writeError=String(e&&e.message||e);updateStatus();alert("Import failed: "+writeError);return false;}}
  // Screenshots: the game hands over an RGBA canvas after an F2 capture. The PNG is written into
  // Screenshots/ in the managed folder, or downloaded when no folder is connected, and the small
  // index lets the native Screenshot Manager list and manage the files later.
  function screenshotIndex(){return String(getTextSync("vbv.screenshots.v1")||"");}
  function screenshotEntries(){return screenshotIndex().split("\n").filter(Boolean).map(function(line){const f=line.split("\t");return{name:f[0]||"",path:f[1]||"",bytes:Number(f[2])||0,width:Number(f[3])||0,height:Number(f[4])||0,at:Number(f[5])||0};});}
  function writeScreenshotEntries(list){setTextSync("vbv.screenshots.v1",list.slice(0,200).map(function(e){return[e.name,e.path,e.bytes,e.width,e.height,e.at].join("\t");}).join("\n"));}
  function addScreenshotEntry(name,path,bytes,width,height,at){const list=screenshotEntries().filter(function(e){return e.path!==path;});list.unshift({name,path,bytes,width,height,at});writeScreenshotEntries(list);revision++;updateStatus();}
  function updateScreenshotBytes(path,bytes){const list=screenshotEntries();let changed=false;for(const entry of list){if(entry.path===path){entry.bytes=Number(bytes)||0;changed=true;}}if(changed)writeScreenshotEntries(list);}
  function markScreenshotDownloaded(name){const list=screenshotEntries();let changed=false;for(const entry of list){if(entry.name===name){entry.path="Downloads/"+name;entry.bytes=0;changed=true;}}if(changed)writeScreenshotEntries(list);}
  function saveScreenshotData(canvas,name,width,height){
    const safe=String(name||"screenshot.png").replace(/[^A-Za-z0-9._ -]/g,"_");
    const at=Date.now();
    const path=(root?"Screenshots/":"Downloads/")+safe;
    function fallbackDownload(){try{const url=canvas.toDataURL("image/png");const el=document.createElement("a");el.style.display="none";el.href=url;el.download=safe;document.body.appendChild(el);el.click();document.body.removeChild(el);}catch(e){writeError=String(e&&e.message||e);updateStatus();}}
    try{
      if(root){
        canvas.toBlob(function(blob){
          if(!blob){fallbackDownload();return;}
          writeBlob(path,blob).then(function(){updateScreenshotBytes(path,blob.size);revision++;updateStatus();}).catch(function(e){writeError=String(e&&e.message||e);updateStatus();markScreenshotDownloaded(safe);fallbackDownload();});
        },"image/png");
      }else fallbackDownload();
    }catch(e){writeError=String(e&&e.message||e);fallbackDownload();}
    addScreenshotEntry(safe,path,0,width,height,at);
    return path;
  }
  async function fetchScreenshotFile(path){if(!root)return null;const slash=String(path).lastIndexOf("/");const folder=await dir(String(path).slice(0,slash),false);const handle=await folder.getFileHandle(String(path).slice(slash+1));return await handle.getFile();}
  async function openScreenshot(path){try{const file=await fetchScreenshotFile(path);if(!file)return false;const url=URL.createObjectURL(file);const el=document.createElement("a");el.href=url;el.target="_blank";el.rel="noopener";el.style.display="none";document.body.appendChild(el);el.click();document.body.removeChild(el);setTimeout(function(){URL.revokeObjectURL(url);},60000);return true;}catch(e){writeError=String(e&&e.message||e);updateStatus();return false;}}
  async function downloadScreenshot(path){try{const file=await fetchScreenshotFile(path);if(!file)return false;const url=URL.createObjectURL(file);const el=document.createElement("a");el.style.display="none";el.href=url;el.download=file.name||"screenshot.png";document.body.appendChild(el);el.click();document.body.removeChild(el);setTimeout(function(){URL.revokeObjectURL(url);},60000);return true;}catch(e){writeError=String(e&&e.message||e);updateStatus();return false;}}
  async function deleteScreenshot(path){const text=String(path||"");if(root&&text.indexOf("Screenshots/")===0){try{const slash=text.lastIndexOf("/");const folder=await dir(text.slice(0,slash),false);await folder.removeEntry(text.slice(slash+1));}catch(e){writeError=String(e&&e.message||e);updateStatus();return false;}}writeScreenshotEntries(screenshotEntries().filter(function(e){return e.path!==path;}));revision++;updateStatus();return true;}

  // World backups. The game copies a world into a small versioned archive, writes it to Worlds/,
  // and hands the bytes here; the file lands in Worlds/<name>.vbvworld. A restore reads it back. The
  // game side is synchronous, so the folder is listed into a cache and a read reports through a job object
  // that the game polls each tick, the same shape the Mods folder uses.
  const WORLD_DIR = "Worlds";
  let worldJob = { state: "idle", kind: "", name: "", size: 0, error: "", bytes: null };
  let worldEntries = [], worldScan = "idle", worldGeneration = 0;
  function worldSafeName(name) {
    let safe = String(name || "world").replace(/[^A-Za-z0-9._() -]/g, "_");
    if (!/\.vbvworld$/i.test(safe)) safe += ".vbvworld";
    return safe;
  }
  function worldJobStart(kind, name) { worldJob = { state: "working", kind: kind, name: String(name || ""), size: 0, error: "", bytes: null }; }
  function worldJobFail(error) { worldJob.state = "error"; worldJob.error = String(error && error.message || error); writeError = worldJob.error; updateStatus(); }
  async function worldFolder(create) { return dir(WORLD_DIR, !!create); }
  function worldRefresh() {
    if (worldScan === "working") return;
    worldScan = "working";
    (async function () {
      const out = [];
      try {
        if (root) {
          const folder = await worldFolder(false);
          for await (const [name, handle] of folder.entries()) {
            if (!handle || handle.kind !== "file" || !/\.vbvworld$/i.test(name)) continue;
            const file = await handle.getFile();
            out.push({ name: name, size: file.size, at: file.lastModified });
          }
        }
      } catch (e) {
        if (!e || e.name !== "NotFoundError") writeError = String(e && e.message || e);
      }
      out.sort(function (a, b) { return b.at - a.at; });
      worldEntries = out;
      worldScan = "ready";
      worldGeneration++;
      revision++;
      updateStatus();
    })();
  }
  function worldList() {
    if (worldScan === "idle") worldRefresh();
    return JSON.stringify(worldEntries);
  }
  async function worldSave(name, view) {
    const safe = worldSafeName(name);
    worldJobStart("save", safe);
    try {
      if (!root) throw new Error("No storage folder is connected. Choose one in Storage first.");
      const folder = await worldFolder(true);
      const handle = await folder.getFileHandle(safe, { create: true });
      const writer = await handle.createWritable();
      await writer.write(new Blob([view]));
      await writer.close();
      worldJob.size = view.byteLength;
      worldJob.state = "done";
      worldRefresh();
      return true;
    } catch (e) { worldJobFail(e); return false; }
  }
  function worldRead(name) {
    const safe = worldSafeName(name);
    worldJobStart("read", safe);
    (async function () {
      try {
        if (!root) throw new Error("No storage folder is connected.");
        const folder = await worldFolder(false);
        const file = await (await folder.getFileHandle(safe)).getFile();
        if (file.size > 256 * 1024 * 1024) throw new Error("This backup is larger than the 256 MB restore limit.");
        worldJob.bytes = new Int8Array(await file.arrayBuffer());
        worldJob.size = file.size;
        worldJob.state = "ready";
      } catch (e) { worldJobFail(e); }
    })();
  }
  async function worldDelete(name) {
    try {
      if (!root) return false;
      const folder = await worldFolder(false);
      await folder.removeEntry(worldSafeName(name));
      worldRefresh();
      return true;
    } catch (e) { worldJobFail(e); return false; }
  }
  function worldState() { return String(worldJob.state || "idle"); }
  function worldError() { return String(worldJob.error || ""); }
  function worldBytes() { return worldJob.bytes || null; }
  function worldClear() { worldJob = { state: "idle", kind: "", name: "", size: 0, error: "", bytes: null }; }
  function worldScanState() { return String(worldScan); }
  function worldListGeneration() { return worldGeneration; }

  // Per-server packs: a profile keeps the pack ids that were selected when the player captured them.
  function profileEntry(address) { const addr = normalizedAddress(address); return addr ? profileList().find(p => normalizedAddress(p.address) === addr) || null : null; }
  function profilePacks(address) {
    const p = profileEntry(address);
    return JSON.stringify({ global: p && Array.isArray(p.resourcePacks) ? p.resourcePacks : [], server: p && Array.isArray(p.serverResourcePacks) ? p.serverResourcePacks : [] });
  }
  function packIdList(json) {
    try { const list = JSON.parse(json); return Array.isArray(list) ? list.filter(x => typeof x === "string" && x).slice(0, 64) : []; } catch (e) { return []; }
  }
  function setProfilePacks(address, globalJson, serverJson) {
    const addr = normalizedAddress(address);
    if (!addr) return false;
    const list = profileList();
    let p = list.find(x => normalizedAddress(x.address) === addr);
    if (!p) { p = { id: "server-" + Date.now().toString(36), name: addr, address: addr, settings: {} }; list.push(p); }
    p.resourcePacks = packIdList(globalJson);
    p.serverResourcePacks = packIdList(serverJson);
    p.datapacks = Array.isArray(p.datapacks) ? p.datapacks : [];
    p.serverDatapacks = Array.isArray(p.serverDatapacks) ? p.serverDatapacks : [];
    saveProfiles(list);
    return true;
  }
  // Resource Packs/Servers/<address>/ holds zips for one server; the folder name is the lower-case address
  // with anything outside a-z0-9._- replaced by _ (so play.example.net:25565 becomes play.example.net_25565).
  const serverPackQueue = [];
  let serverPackScan = "idle";
  function serverPackFolderName(address) { return String(address || "").trim().toLowerCase().replace(/[^a-z0-9._-]/g, "_"); }
  async function runServerPackScan(address) {
    serverPackScan = "working";
    serverPackQueue.length = 0;
    try {
      if (!root) throw new Error("No storage folder is connected.");
      const name = serverPackFolderName(address);
      if (!name) throw new Error("No server address was given.");
      let folder = null;
      try { folder = await dir("Resource Packs/Servers/" + name, false); }
      catch (e) { if (e && e.name === "NotFoundError") { serverPackScan = "ready"; return; } throw e; }
      for await (const [file, handle] of folder.entries()) {
        if (!handle || handle.kind !== "file" || !/\.zip$/i.test(file)) continue;
        const blob = await handle.getFile();
        if (blob.size > 64 * 1024 * 1024) continue;
        serverPackQueue.push({ name: file, bytes: new Int8Array(await blob.arrayBuffer()) });
      }
      serverPackScan = "ready";
    } catch (e) {
      serverPackScan = "error";
      writeError = String(e && e.message || e);
      updateStatus();
    }
  }
  function serverPackScanStart(address) { runServerPackScan(address); }
  function serverPackState() { return String(serverPackScan); }
  function serverPackCount() { return serverPackQueue.length; }
  function serverPackName(i) { const p = serverPackQueue[i]; return p ? String(p.name) : ""; }
  function serverPackBytes(i) { const p = serverPackQueue[i]; return p ? p.bytes : null; }

  // Mods folder. Zips placed in Mods/ of the storage folder are read before the game starts, so a mod can be added,
  // changed or removed while the game is closed. The browser can only read files asynchronously, so the folder is read
  // here (modsReady, awaited by the start-up script) and the game then asks for the result with the synchronous
  // getters below. Nothing here asks for permission: that needs a click, which the Mods screen provides.
  const MODS_DIR = "Mods", MODS_MAX_FILES = 200, MODS_MAX_FILE = 24 * 1024 * 1024, MODS_MAX_TOTAL = 96 * 1024 * 1024;
  let modsSnap = { state: "off", folder: "", error: "", files: [] }, modsRun = null, modsAgain = false, modsDone = 0;
  async function readPermission(handle) { try { return !!handle && (await handle.queryPermission({ mode: "read" })) === "granted"; } catch (_) { return false; } }
  async function scanMods() {
    const snap = { state: "off", folder: rootName || savedName || "", error: "", files: [] };
    try {
      if (!root) { if (savedHandleSeen) snap.state = "needs-permission"; return snap; }
      if (!await readPermission(root)) { snap.state = "needs-permission"; return snap; }
      let folder = null;
      try { folder = await dir(MODS_DIR, false); } catch (e) { if (!e || e.name !== "NotFoundError") throw e; }
      let total = 0;
      if (folder) {
        for await (const [name, handle] of folder.entries()) {
          if (!handle || handle.kind !== "file" || !/\.zip$/i.test(name)) continue;
          // A listing that stops early must not look complete (the game removes the mods of files it no longer sees),
          // so too many files is an error, not a partial list.
          if (snap.files.length >= MODS_MAX_FILES) throw new Error("The Mods folder has more than " + MODS_MAX_FILES + " zip files, which is more than the game reads. Remove some and sync again.");
          const entry = { name, size: 0, modified: 0, tooBig: false, bytes: null };
          try {
            const file = await handle.getFile();
            entry.size = file.size; entry.modified = file.lastModified;
            if (file.size > MODS_MAX_FILE || total + file.size > MODS_MAX_TOTAL) entry.tooBig = true;
            else { entry.bytes = await file.arrayBuffer(); total += file.size; }
          } catch (_) { entry.bytes = null; }
          snap.files.push(entry);
        }
      }
      snap.state = "ready";
    } catch (e) { snap.state = "error"; snap.error = String(e && e.message || e); snap.files = []; }
    return snap;
  }
  function startModsScan() {
    if (modsRun) { modsAgain = true; return modsRun; }
    modsRun = (async function () {
      do {
        modsAgain = false;
        let snap;
        try { snap = await scanMods(); } catch (e) { snap = { state: "error", folder: rootName, error: String(e && e.message || e), files: [] }; }
        modsSnap = snap; modsDone++;
      } while (modsAgain);
      modsRun = null;
    })();
    return modsRun;
  }
  function modsFile(i) { return modsSnap.files[i] || null; }
  // Resolves (never rejects) once the storage folder has been opened and the Mods folder read, or after a few seconds.
  function modsReady() {
    return Promise.race([window.VBVStorage.initialize(), new Promise(function (resolve) { setTimeout(resolve, 8000); })]).then(function () { return true; }, function () { return false; });
  }
  function openUI(){if(window.VBVStorageNativeRequested)window.dispatchEvent(new CustomEvent("vbv:storage-native-open"));}
  window.VBVStorage={version:7,openUI,chooseFolder,reconnect:(()=>reconnect(true)),getTextSync,setTextSync,removeText,revision:()=>revision,refresh:()=>{revision++;updateStatus();},updateServer:matchServer,saveProfile,getProfilesText,profileRenderDistance,deleteProfile,importFile,saveScreenshotData,screenshotsText:screenshotIndex,openScreenshot,downloadScreenshot,deleteScreenshot,status:()=>({connected:!!root,folder:rootName,revision,activeAddress,activeProfile,writeError}),initialize(){if(!initPromise)initPromise=runInitialize();return initPromise;},worldList,worldRefresh,worldScanState,worldListGeneration,worldSave,worldRead,worldDelete,worldState,worldError,worldBytes,worldClear,profilePacks,setProfilePacks,serverPackScan:serverPackScanStart,serverPackState,serverPackCount,serverPackName,serverPackBytes,modsReady,modsScanStart:()=>{startModsScan();},modsScanning:()=>!!modsRun,modsGeneration:()=>modsDone,modsState:()=>String(modsSnap.state||"off"),modsFolderName:()=>String(modsSnap.folder||""),modsError:()=>String(modsSnap.error||""),modsCount:()=>modsSnap.files.length,modsFileName:(i)=>{const f=modsFile(i);return f?String(f.name):"";},modsFileSize:(i)=>{const f=modsFile(i);return f?Number(f.size)||0:0;},modsFileModified:(i)=>{const f=modsFile(i);return f?Number(f.modified)||0:0;},modsFileTooBig:(i)=>{const f=modsFile(i);return !!(f&&f.tooBig);},modsFileBytes:(i)=>{const f=modsFile(i);return f&&f.bytes?f.bytes:null;},modsRelease:()=>{for(const f of modsSnap.files)f.bytes=null;}};
  async function runInitialize(){try{const saved=await kvLoadAll();for(const [k,v] of saved)cache.set(k,v);}catch(_){}try{const h=await handleGet("root");if(h){savedHandleSeen=true;savedName=h.name||"";}if(h&&await permission(h,false)){root=h;rootName=h.name||"Eaglercraft Storage";await ensureLayout();await loadProfiles();revision++;}}catch(_){}updateStatus();try{await startModsScan();}catch(_){}}
  if(document.readyState==="loading")document.addEventListener("DOMContentLoaded",()=>window.VBVStorage.initialize());else window.VBVStorage.initialize();
})();
