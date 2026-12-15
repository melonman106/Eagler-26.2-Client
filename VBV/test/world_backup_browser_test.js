#!/usr/bin/env node
"use strict";
/*
 * Checks the world-backup and per-server-pack parts of storage_manager.js against a fake
 * File System Access folder. The browser API is replaced, so this runs in plain Node:
 *
 *   node VBV/test/world_backup_browser_test.js
 *
 * It covers the path the game uses (save a backup, list it, read it back, delete it) and the
 * profile pack store, which is what a server join reads.
 */
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

let checks = 0;
function check(what, ok) {
  checks++;
  if (!ok) throw new Error("FAILED: " + what);
}

class FakeFile {
  constructor(name, bytes) {
    this.kind = "file";
    this.name = name;
    this.bytes = bytes || new Uint8Array(0);
    this.modified = Date.now();
  }
  async getFile() {
    const bytes = this.bytes;
    return {
      name: this.name,
      size: bytes.byteLength,
      lastModified: this.modified,
      async arrayBuffer() { return bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength); },
      async text() { return new TextDecoder().decode(bytes); }
    };
  }
  async createWritable() {
    const file = this;
    let buffer = new Uint8Array(0);
    return {
      async write(value) { buffer = await toBytes(value); },
      async close() { file.bytes = buffer; file.modified = Date.now(); }
    };
  }
}

async function toBytes(value) {
  if (typeof value === "string") return new TextEncoder().encode(value);
  if (value && typeof value.arrayBuffer === "function") return new Uint8Array(await value.arrayBuffer());
  if (value && value.buffer) return new Uint8Array(value.buffer.slice(value.byteOffset || 0, (value.byteOffset || 0) + value.byteLength));
  return new Uint8Array(0);
}

class FakeDir {
  constructor(name) {
    this.kind = "directory";
    this.name = name;
    this.children = new Map();
  }
  async queryPermission() { return "granted"; }
  async requestPermission() { return "granted"; }
  async getDirectoryHandle(name, options) {
    const found = this.children.get(name);
    if (found) return found;
    if (!options || !options.create) {
      const error = new Error("not found: " + name);
      error.name = "NotFoundError";
      throw error;
    }
    const dir = new FakeDir(name);
    this.children.set(name, dir);
    return dir;
  }
  async getFileHandle(name, options) {
    const found = this.children.get(name);
    if (found) return found;
    if (!options || !options.create) {
      const error = new Error("not found: " + name);
      error.name = "NotFoundError";
      throw error;
    }
    const file = new FakeFile(name);
    this.children.set(name, file);
    return file;
  }
  async removeEntry(name) {
    if (!this.children.delete(name)) {
      const error = new Error("not found: " + name);
      error.name = "NotFoundError";
      throw error;
    }
  }
  async *entries() {
    for (const [name, child] of this.children) yield [name, child];
  }
}

/** The smallest IndexedDB the bridge uses: one record store per name, callbacks on a timer. */
function fakeIndexedDB() {
  const stores = { handles: new Map(), data: new Map() };
  function result(value) {
    return { result: value, onsuccess: null, onerror: null };
  }
  function deliver(callback) { if (callback) setTimeout(callback, 0); }
  return {
    open() {
      const request = { result: null, onsuccess: null, onerror: null, onupgradeneeded: null };
      setTimeout(() => {
        const db = {
          objectStoreNames: { contains: name => Object.prototype.hasOwnProperty.call(stores, name) },
          createObjectStore(name) { if (!stores[name]) stores[name] = new Map(); },
          transaction(name) {
            const store = stores[name] || (stores[name] = new Map());
            const tx = { oncomplete: null, onerror: null };
            const api = {
              put(value, key) { store.set(key, value); deliver(() => tx.oncomplete && tx.oncomplete()); return result(undefined); },
              get(key) { const r = result(store.has(key) ? store.get(key) : null); deliver(() => r.onsuccess && r.onsuccess()); return r; },
              getAll() { const r = result([...store.values()]); deliver(() => r.onsuccess && r.onsuccess()); return r; },
              getAllKeys() { const r = result([...store.keys()]); deliver(() => r.onsuccess && r.onsuccess()); return r; },
              delete(key) { store.delete(key); deliver(() => tx.oncomplete && tx.oncomplete()); return result(undefined); }
            };
            tx.objectStore = () => api;
            return tx;
          }
        };
        request.result = db;
        if (request.onupgradeneeded) request.onupgradeneeded();
        if (request.onsuccess) request.onsuccess();
      }, 0);
      return request;
    }
  };
}

function loadManager(root) {
  const storage = new Map();
  const idb = fakeIndexedDB();
  const window = { location: { search: "" }, indexedDB: idb };
  window.showDirectoryPicker = async () => root;
  window.dispatchEvent = () => {};
  const sandbox = {
    window,
    document: { readyState: "complete", addEventListener() {}, createElement() { return {}; } },
    localStorage: {
      getItem: key => (storage.has(key) ? storage.get(key) : null),
      setItem: (key, value) => { storage.set(key, String(value)); },
      removeItem: key => { storage.delete(key); }
    },
    indexedDB: idb,
    Blob,
    Int8Array,
    TextDecoder,
    TextEncoder,
    CustomEvent: class { constructor(type, init) { this.type = type; this.detail = init && init.detail; } },
    setTimeout,
    clearTimeout,
    console,
    alert: message => { throw new Error("unexpected alert: " + message); }
  };
  sandbox.globalThis = sandbox;
  const code = fs.readFileSync(path.join(__dirname, "..", "patch", "storage_manager.js"), "utf8");
  vm.runInNewContext(code, sandbox, { filename: "storage_manager.js" });
  return window.VBVStorage;
}

(async function main() {
  const root = new FakeDir("Eaglercraft");
  const api = loadManager(root);
  check("the bridge is versioned 7", api.version === 7);
  check("the folder opens", (await api.chooseFolder()) === true);

  check("the Worlds folder is created with the layout", root.children.has("Worlds"));

  api.worldRefresh();
  await settle();
  check("an empty folder lists no backups", JSON.parse(api.worldList()).length === 0);

  const archive = Uint8Array.from([0x56, 0x42, 0x56, 0x57, 0x4f, 0x52, 0x4c, 0x44, 1, 2, 3]);
  check("a backup is written", (await api.worldSave("My World.vbvworld", archive)) === true);
  check("the save reports done", api.worldState() === "done");

  api.worldRefresh();
  await settle();
  const listed = JSON.parse(api.worldList());
  check("the backup is listed", listed.length === 1 && listed[0].name === "My World.vbvworld");
  check("the listed size is the archive size", listed[0].size === archive.length);

  api.worldRead("My World.vbvworld");
  await settle();
  check("the read finishes", api.worldState() === "ready");
  const back = api.worldBytes();
  check("the bytes come back in order", back && back.length === archive.length && back[0] === 0x56 && back[10] === 3);
  api.worldClear();
  check("clear resets the job", api.worldState() === "idle");

  api.worldRead("Missing.vbvworld");
  await settle();
  check("a missing file reports an error", api.worldState() === "error");
  check("the error is readable", /not found/i.test(api.worldError()));

  const unsafe = await api.worldSave("../../evil name", archive);
  check("an unsafe name is flattened", unsafe === true);
  check("the flattened file is in Worlds", root.children.get("Worlds").children.has(".._.._evil name.vbvworld"));
  check("the parent folder was not touched", !root.children.has(".._") && !root.children.has("evil name"));

  api.setProfilePacks("Play.Example.net:25565", JSON.stringify(["file/pack.zip", "vanilla"]), "[]");
  const packs = JSON.parse(api.profilePacks("play.example.net:25565"));
  check("the profile keeps the pack ids", packs.global.length === 2 && packs.global[0] === "file/pack.zip");
  check("a saved profile is created once", JSON.parse(api.getTextSync("vbv.server-profiles.v1")).length === 1);
  api.setProfilePacks("play.example.net:25565", JSON.stringify(["file/other.zip"]), JSON.stringify(["server.zip"]));
  const again = JSON.parse(api.profilePacks("play.example.net:25565"));
  check("a new capture replaces the old list", again.global.length === 1 && again.global[0] === "file/other.zip");
  check("the server list is kept separately", again.server[0] === "server.zip");
  check("the profile list did not grow", JSON.parse(api.getTextSync("vbv.server-profiles.v1")).length === 1);

  const servers = root.children.get("Resource Packs").children.get("Servers");
  const forServer = await servers.getDirectoryHandle("play.example.net_25565", { create: true });
  await forServer.getFileHandle("PvP.zip", { create: true });
  await forServer.getFileHandle("notes.txt", { create: true });
  api.serverPackScan("play.example.net:25565");
  await settle();
  check("the server folder scan finishes", api.serverPackState() === "ready");
  check("only zips are queued", api.serverPackCount() === 1);
  check("the queued pack keeps its name", api.serverPackName(0) === "PvP.zip");
  check("the queued pack has bytes", api.serverPackBytes(0) && api.serverPackBytes(0).length === 0);

  check("a backup is deleted", (await api.worldDelete("My World.vbvworld")) === true);
  api.worldRefresh();
  await settle();
  check("the deleted backup is gone", JSON.parse(api.worldList()).length === 1);

  console.log(checks + " world backup browser checks passed");
})().catch(error => {
  console.error(error && error.stack || error);
  process.exit(1);
});

/** Waits for the bridge's promise work (there is no event loop of its own here). */
function settle() {
  return new Promise(resolve => setTimeout(resolve, 30));
}
