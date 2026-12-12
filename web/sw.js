// Offline support. Each deploy stamps a new BUILD, so the phone fetches the new
// files once and drops the old ones. The speech model isn't cached here: the
// speech engine stores it on the phone itself (IndexedDB) after the first download.
const BUILD = '__BUILD__';
const CACHE = 'prompter-' + BUILD;
const SHELL = [
  './', 'index.html', 'manifest.webmanifest', 'css/app.css',
  'js/app.js', 'js/store.js', 'js/prompt.js', 'js/audio.js', 'js/audio-worklet.js', 'js/speech.js',
  'js/review.js', 'js/trim.js',
  'js/core/text.js', 'js/core/follower.js', 'js/core/trim.js', 'js/core/scroll.js',
  'vendor/mediabunny.min.mjs',
  'icons/icon-180.png', 'icons/icon-192.png', 'icons/icon-512.png',
];
const LAZY = ['vendor/vosk.js']; // big; cached the first time it's used

self.addEventListener('install', (e) => {
  e.waitUntil(caches.open(CACHE).then((c) => c.addAll(SHELL.map((u) => new Request(u, { cache: 'reload' })))).then(() => self.skipWaiting()));
});

self.addEventListener('activate', (e) => {
  e.waitUntil((async () => {
    for (const k of await caches.keys()) if (k !== CACHE && k.startsWith('prompter-')) await caches.delete(k);
    await self.clients.claim();
  })());
});

self.addEventListener('fetch', (e) => {
  const url = new URL(e.request.url);
  if (e.request.method !== 'GET' || url.origin !== location.origin) return;
  if (url.pathname.includes('/models/')) return; // handled by the speech engine
  const isPage = e.request.mode === 'navigate';
  e.respondWith((async () => {
    const cache = await caches.open(CACHE);
    if (isPage) {
      // the page itself: network first so updates show up, cache when offline
      try {
        const res = await fetch(e.request);
        if (res.ok) cache.put('index.html', res.clone());
        return res;
      } catch {
        return (await cache.match('index.html')) || Response.error();
      }
    }
    const hit = await cache.match(e.request, { ignoreSearch: true });
    if (hit) return hit;
    const res = await fetch(e.request);
    if (res.ok && LAZY.some((p) => url.pathname.endsWith(p))) cache.put(e.request, res.clone());
    return res;
  })());
});
