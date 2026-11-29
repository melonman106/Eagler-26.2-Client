// Checks the Mods folder reader in VBV/patch/storage_manager.js in a real (headless) Chromium.
//
// Needs Playwright with Chromium (`npm i playwright` or a preinstalled one); it is not part of the GitHub workflows,
// which run only the plain-JVM checks. Run: node VBV/test/mods_folder_browser_test.js
//
// The "folder" is the browser's private storage (OPFS), handed out by a stand-in for showDirectoryPicker. What this
// does not exercise: the real folder picker, Chrome's permission prompts, and a real folder handle that has been saved
// in IndexedDB and read back (this headless browser crashes on reading an OPFS handle back, so the test keeps a marker
// in IndexedDB and returns the same handle when it is read).
const { chromium } = require('playwright');
const http = require('http'), fs = require('fs'), path = require('path');
const PAGE = '<!doctype html><html><head><meta charset="utf-8"><script src="storage_manager.js"></script></head>\n<body><script type="module">\nwindow.__order=[];\ndocument.addEventListener("DOMContentLoaded",()=>window.__order.push("dcl"));\nwindow.__order.push("module-start");\ntry { if (window.VBVStorage && window.VBVStorage.modsReady) await window.VBVStorage.modsReady(); } catch (e) { window.__err=String(e); }\nwindow.__order.push("module-after-ready");\nwindow.__booted=true;\n</script></body></html>\n';
const STORAGE_JS = path.join(__dirname, '..', 'patch', 'storage_manager.js');
let fails = 0, checks = 0;
function check(ok, what) { checks++; if (!ok) { fails++; console.log('FAIL:', what); } }
const server = http.createServer((req, res) => {
  if (req.url === '/storage_manager.js') { res.setHeader('content-type', 'text/javascript'); return res.end(fs.readFileSync(STORAGE_JS)); }
  if (req.url === '/') { res.setHeader('content-type', 'text/html'); return res.end(PAGE); }
  res.statusCode = 404; res.end();
});
(async () => {
  await new Promise(r => server.listen(0, r));
  const url = 'http://localhost:' + server.address().port + '/';
  const browser = await chromium.launch();
  const ctx = await browser.newContext(); await ctx.newPage(); // keeps the browser window alive between page loads
  const pageErrors = [];
  async function open(init) {
    const page = await ctx.newPage();
    page.on('crash', () => pageErrors.push('the page crashed')); page.on('pageerror', e => pageErrors.push(String(e)));
    page.on('console', m => { if (m.type() === 'error') pageErrors.push('console: ' + m.text()); });
    // the folder picker hands out the browser's private (OPFS) folder
    await page.addInitScript(() => {
      window.showDirectoryPicker = async () => await navigator.storage.getDirectory();
      // This headless browser crashes when an OPFS handle is read back from IndexedDB (a real Chrome folder handle is
      // fine), so the test keeps a marker in IndexedDB and hands the same handle back when it is read.
      navigator.storage.getDirectory().then(h => { window.__opfsRoot = h; });
      const realPut = IDBObjectStore.prototype.put;
      IDBObjectStore.prototype.put = function (value, key) { return realPut.call(this, value instanceof FileSystemHandle ? '__opfs_root__' : value, key); };
      const realGet = IDBObjectStore.prototype.get, resultOf = Object.getOwnPropertyDescriptor(IDBRequest.prototype, 'result').get;
      IDBObjectStore.prototype.get = function (key) {
        const req = realGet.call(this, key);
        Object.defineProperty(req, 'result', { get() { const v = resultOf.call(this); return v === '__opfs_root__' ? window.__opfsRoot : v; } });
        return req;
      };
    });
    if (init) await page.addInitScript(init);
    await page.goto(url);
    await page.waitForFunction(() => window.__booted === true, null, { timeout: 20000 });
    return page;
  }
  const snap = (page) => page.evaluate(() => {
    const s = window.VBVStorage, files = [];
    for (let i = 0; i < s.modsCount(); i++) files.push({ name: s.modsFileName(i), size: s.modsFileSize(i), modified: s.modsFileModified(i), tooBig: s.modsFileTooBig(i), bytes: s.modsFileBytes(i) ? Array.from(new Uint8Array(s.modsFileBytes(i))).slice(0, 8) : null });
    return { state: s.modsState(), folder: s.modsFolderName(), error: s.modsError(), count: s.modsCount(), files, order: window.__order };
  });
  const waitScan = (page) => page.waitForFunction(() => !window.VBVStorage.modsScanning(), null, { timeout: 20000 });

  // 1. a first start with no folder chosen
  let page = await open();
  let s = await snap(page);
  check(s.state === 'off' && s.count === 0, 'no folder chosen: state off, no files: ' + JSON.stringify(s));
  check(JSON.stringify(s.order) === '["module-start","dcl","module-after-ready"]' || s.order.indexOf('module-after-ready') >= 0, 'start-up wait finishes (order ' + s.order + ')');

  // 2. choose the folder (the Mods folder is created for the player)
  const gen0 = await page.evaluate(() => window.VBVStorage.modsGeneration());
  check(await page.evaluate(() => window.VBVStorage.chooseFolder()) === true, 'choosing the folder works');
  await page.waitForFunction(g => window.VBVStorage.modsGeneration() > g && !window.VBVStorage.modsScanning(), gen0, { timeout: 20000 });
  s = await snap(page);
  check(s.state === 'ready' && s.count === 0, 'after choosing: ready and empty: ' + JSON.stringify(s));
  check(await page.evaluate(async () => { const r = await navigator.storage.getDirectory(); try { await r.getDirectoryHandle('Mods'); return true; } catch (e) { return false; } }), 'the Mods folder was created');

  // 3. put files in it
  await page.evaluate(async () => {
    const root = await navigator.storage.getDirectory(), mods = await root.getDirectoryHandle('Mods');
    async function put(name, bytes) { const h = await mods.getFileHandle(name, { create: true }); const w = await h.createWritable(); await w.write(bytes); await w.close(); }
    await put('a.zip', new Uint8Array([80, 75, 3, 4, 9]));
    await put('B.ZIP', new Uint8Array([1, 2, 3]));
    await put('notes.txt', new Uint8Array([1]));
    await put('BIG.zip', new Uint8Array(25 * 1024 * 1024));
    await mods.getDirectoryHandle('inner.zip', { create: true });   // a folder named like a zip: ignored
  });
  await page.evaluate(() => window.VBVStorage.modsScanStart());
  await waitScan(page);
  s = await snap(page);
  const byName = Object.fromEntries(s.files.map(f => [f.name, f]));
  check(s.state === 'ready' && s.count === 3, 'three zips found (txt and folder ignored): ' + JSON.stringify(s.files.map(f => f.name)));
  check(byName['a.zip'] && byName['a.zip'].size === 5 && JSON.stringify(byName['a.zip'].bytes) === '[80,75,3,4,9]', 'a.zip bytes arrive intact');
  check(byName['B.ZIP'] && byName['B.ZIP'].size === 3 && JSON.stringify(byName['B.ZIP'].bytes) === '[1,2,3]', 'B.ZIP counts');
  check(byName['BIG.zip'] && byName['BIG.zip'].tooBig && byName['BIG.zip'].bytes === null && byName['BIG.zip'].size === 25 * 1024 * 1024, 'a file over 24 MB is flagged and not read');
  check(byName['a.zip'] && byName['a.zip'].modified > 1.6e12, 'modified time is in milliseconds');

  // 3b. more files than the game reads is an error, never a partial list (a partial list would look like deleted files)
  await page.evaluate(async () => {
    const root = await navigator.storage.getDirectory(), mods = await root.getDirectoryHandle('Mods');
    for (let i = 0; i < 201; i++) { const h = await mods.getFileHandle('many' + i + '.zip', { create: true }); const w = await h.createWritable(); await w.write(new Uint8Array([1])); await w.close(); }
  });
  await page.evaluate(() => window.VBVStorage.modsScanStart());
  await waitScan(page);
  s = await snap(page);
  check(s.state === 'error' && s.count === 0 && s.error.includes('more than 200'), 'over 200 zips: an error and no partial list: ' + s.state + ' ' + s.count + ' ' + s.error);
  await page.evaluate(async () => {
    const root = await navigator.storage.getDirectory(), mods = await root.getDirectoryHandle('Mods');
    for (let i = 0; i < 201; i++) await mods.removeEntry('many' + i + '.zip');
  });
  await page.evaluate(() => window.VBVStorage.modsScanStart());
  await waitScan(page);
  s = await snap(page);
  check(s.state === 'ready' && s.count === 3, 'back to normal once they are removed: ' + s.state + ' ' + s.count);

  // 4. release frees the bytes but keeps what the game needs to compare
  await page.evaluate(() => window.VBVStorage.modsRelease());
  s = await snap(page);
  check(s.files.every(f => f.bytes === null) && s.count === 3 && s.files.find(f => f.name === 'a.zip').size === 5, 'release drops the bytes only');

  // 5. a new page load: the saved folder is opened and read before the module's await ends
  await page.close();
  page = await open();
  s = await snap(page);
  check(s.state === 'ready' && s.count === 3 && s.files.find(f => f.name === 'a.zip').bytes !== null, 'next start: folder already read when start-up continues: ' + s.state + ' ' + s.count);
  check(s.folder.length >= 0, 'folder name is available');
  await page.close();

  // 6. the browser wants the folder allowed again
  page = await open(() => { FileSystemHandle.prototype.queryPermission = async () => 'prompt'; });
  s = await snap(page);
  check(s.state === 'needs-permission' && s.count === 0, 'permission lost: needs-permission, nothing listed: ' + JSON.stringify(s));
  await page.close();

  // 7. a folder that cannot be listed is an error, not a crash
  page = await open(() => { FileSystemDirectoryHandle.prototype.entries = function () { throw new Error('disk on fire'); }; });
  s = await snap(page);
  check(s.state === 'error' && s.error.includes('disk on fire') && s.count === 0, 'a listing failure is an error state: ' + JSON.stringify(s));
  await page.close();

  // 8. storage that never answers does not hold the game back for long
  const t0 = Date.now();
  page = await open(() => { const real = indexedDB.open.bind(indexedDB); indexedDB.open = function () { return { }; }; });
  const waited = Date.now() - t0;
  check(waited >= 7000 && waited < 15000, 'a stuck storage start waits about 8 seconds, then continues (' + waited + ' ms)');
  s = await snap(page);
  check(s.state === 'off', 'and reports off: ' + s.state);
  await page.close();

  check(pageErrors.length === 0, 'no page errors: ' + JSON.stringify(pageErrors));
  await browser.close(); server.close();
  console.log(checks + ' checks, ' + fails + ' failed');
  process.exit(fails ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
