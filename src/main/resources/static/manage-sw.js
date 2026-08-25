// Minimal service worker — required for PWA installability
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', () => self.clients.claim());
// No caching — always fetch fresh from network
self.addEventListener('fetch', e => e.respondWith(fetch(e.request)));
