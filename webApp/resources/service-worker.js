'use strict';
const CACHE = 'stash-shell-v17';
const SHELL = ['./', 'index.html', 'styles.css', 'storage.js', 'manifest.webmanifest', 'icon-192.png', 'icon-512.png', 'import-map-loader.js', 'vendors/@js-joda/core/dist/js-joda.esm.js', 'webApp.mjs', 'webApp.import-object.mjs', 'webApp.js-builtins.mjs', 'webApp.wasm', 'skiko.mjs', 'skiko.wasm'];
self.addEventListener('install', event => event.waitUntil(caches.open(CACHE).then(cache => cache.addAll(SHELL))));
self.addEventListener('activate', event => event.waitUntil(caches.keys().then(keys => Promise.all(keys.filter(key => key.startsWith('stash-shell-') && key !== CACHE).map(key => caches.delete(key))))));
self.addEventListener('fetch', event => {
  const url = new URL(event.request.url);
  if (event.request.method !== 'GET' || url.origin !== self.location.origin) return;
  const scope = new URL(self.registration.scope);
  const shellNavigation = event.request.mode === 'navigate' &&
    (url.pathname === scope.pathname || url.pathname === new URL('index.html', scope).pathname);
  event.respondWith(caches.match(shellNavigation ? new URL('index.html', scope).href : event.request)
    .then(cached => cached || fetch(event.request)));
});
