// Minimal service worker so phones offer "Install app". Always goes to the network (the panel is live data).
self.addEventListener('install', e => self.skipWaiting());
self.addEventListener('activate', e => self.clients.claim());
self.addEventListener('fetch', e => {});
