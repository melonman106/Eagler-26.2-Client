// Cross-origin isolation and file cache for the static Eaglercraft website.
//
// GitHub Pages cannot set COOP/COEP headers, so every same-origin response gets them here. The
// worker also keeps the site files in Cache Storage, so the big Wasm, EPK and runtime files load
// from disk on later visits instead of the network. The cache is named after vbv-build.txt: a new
// build starts a new cache and the old caches are deleted. The page (index.html), vbv-build.txt and
// vbv-version.txt go to the network first, with the cached copy as the offline fallback, so a new
// build is seen on the first reload.
const CACHE_PREFIX = "vbv-site-";
const BUILD_STAMP = "vbv-build.txt";

let cacheName = null;
let cachePromise = null;

self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", event => event.waitUntil(self.clients.claim()));

self.addEventListener("fetch", event => {
  const request = event.request;
  if (request.method !== "GET") return;
  const url = new URL(request.url);
  if (url.origin !== self.location.origin) return;
  // Range requests and the worker script itself are left to the browser.
  if (request.headers.has("range") || url.pathname.endsWith("/vbv-sw.js")) return;
  event.respondWith(handle(event, request, url));
});

function withIsolationHeaders(response) {
  if (response.status === 0 || response.status === 304 || response.type === "opaque") return response;
  if (response.headers.get("Cross-Origin-Opener-Policy") === "same-origin"
      && response.headers.get("Cross-Origin-Embedder-Policy") === "require-corp") {
    return response;
  }
  const headers = new Headers(response.headers);
  headers.set("Cross-Origin-Opener-Policy", "same-origin");
  headers.set("Cross-Origin-Embedder-Policy", "require-corp");
  return new Response(response.body, { status: response.status, statusText: response.statusText, headers });
}

function isStorable(response) {
  return response.status === 200 && response.type !== "opaque" && response.type !== "error"
    && !response.headers.has("content-range");
}

// Reads the build stamp with no HTTP cache, so a newly published build is found at once.
async function readBuildName() {
  try {
    const response = await fetch(BUILD_STAMP, { cache: "no-store" });
    if (!response.ok) return null;
    const stamp = (await response.text()).trim();
    return stamp ? stamp.replace(/[^A-Za-z0-9._+-]/g, "_").slice(0, 80) : "default";
  } catch (error) {
    return null;
  }
}

async function openCache(refresh) {
  if (refresh || !cachePromise) {
    const build = await readBuildName();
    let name;
    if (build) {
      name = CACHE_PREFIX + build;
    } else {
      // Offline start: reuse a cache this site already has, so its files still load.
      let existing = [];
      try {
        existing = (await caches.keys()).filter(key => key.startsWith(CACHE_PREFIX));
      } catch (error) { }
      name = cacheName || existing[0] || CACHE_PREFIX + "default";
    }
    if (name !== cacheName) {
      cacheName = name;
      cachePromise = caches.open(name);
    }
    if (build) {
      // Retry on every visit: a delete that failed once must not leave an old build behind.
      try {
        const keys = await caches.keys();
        await Promise.all(keys
          .filter(key => key.startsWith(CACHE_PREFIX) && key !== name)
          .map(key => caches.delete(key)));
      } catch (error) { }
    }
  }
  return cachePromise;
}

// Only the current build's cache is read. Another build's cache is never a fallback for a file:
// mixing builds would pair a new page with an old Wasm file.
async function matchCache(request) {
  const cache = await openCache(false);
  return cache ? cache.match(request) : undefined;
}

// Keep a copy for the next visit without holding back the response. A full disk or a private
// window quota error just means this file is fetched again next time.
function storeCopy(event, cache, request, response) {
  if (!cache || !isStorable(response)) return;
  const copy = withIsolationHeaders(response.clone());
  event.waitUntil(cache.put(request, copy).catch(() => {}));
}

async function networkFirst(event, request, refreshBuild) {
  let response;
  try {
    response = await fetch(request, { cache: "no-cache" });
  } catch (error) {
    const cached = await matchCache(request);
    if (cached) return withIsolationHeaders(cached);
    throw error;
  }
  const cache = await openCache(refreshBuild);
  storeCopy(event, cache, request, response);
  return withIsolationHeaders(response);
}

async function cacheFirst(event, request) {
  const cached = await matchCache(request);
  if (cached) return withIsolationHeaders(cached);
  // no-cache revalidates with the server, so a file still in the browser's HTTP cache from the
  // previous build is not copied into the new build's cache.
  const response = await fetch(request, { cache: "no-cache" });
  const cache = await openCache(false);
  storeCopy(event, cache, request, response);
  return withIsolationHeaders(response);
}

async function handle(event, request, url) {
  // The page's own no-store/reload requests (build stamp checks) must reach the network.
  if (request.cache === "no-store" || request.cache === "reload") {
    return withIsolationHeaders(await fetch(request));
  }
  const path = url.pathname;
  if (request.mode === "navigate" || path.endsWith("/") || path.endsWith("/index.html")) {
    return networkFirst(event, request, true);
  }
  if (path.endsWith("/" + BUILD_STAMP) || path.endsWith("/vbv-version.txt")) {
    return networkFirst(event, request, false);
  }
  return cacheFirst(event, request);
}
