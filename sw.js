/* Sprint 12 — static application shell only. Never cache user, auth, API, or storage data. */
'use strict';
const CACHE = 'kinetic-car-sprint-12-shell-v2';
const SHELL = [
  './', './index.html', './manifest.webmanifest', './icon-192.png',
  './icon-512.png', './apple-touch-icon-180.png'
];
self.addEventListener('install', event => {
  event.waitUntil(caches.open(CACHE).then(cache => cache.addAll(SHELL)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', event => {
  event.waitUntil(caches.keys().then(keys => Promise.all(keys.filter(key =>
    key.startsWith('kinetic-car-sprint-') && key !== CACHE
  ).map(key => caches.delete(key)))).then(() => self.clients.claim()));
});
self.addEventListener('fetch', event => {
  const request = event.request;
  const url = new URL(request.url);
  if (request.method !== 'GET' || url.origin !== self.location.origin) return;
  if (url.pathname.includes('/auth/') || url.pathname.includes('/rest/') || url.pathname.includes('/storage/')) return;
  const allowed = new Set(SHELL.map(path => new URL(path, self.registration.scope).pathname));
  if (!allowed.has(url.pathname)) return;
  event.respondWith(caches.match(request).then(cached => cached || fetch(request).then(response => {
    if (response && response.ok && response.type === 'basic') {
      const copy = response.clone();
      caches.open(CACHE).then(cache => cache.put(request, copy));
    }
    return response;
  })));
});
