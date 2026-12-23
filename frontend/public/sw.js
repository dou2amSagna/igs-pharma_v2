// Service worker : garde les fichiers de l'application pour qu'elle s'ouvre même sans internet.
// Les appels /api/ et /uploads/ ne passent JAMAIS par lui (les données hors ligne sont gérées par l'application),
// ni IGS Dico (/igs-dico/ : page ouverte dans un cadre, bibliothèque PDF et dictionnaires, toujours par le réseau).
const CACHE = 'pharmpos-app-v3';

self.addEventListener('install', (event) => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE);
    await cache.addAll(['/', '/index.html', '/manifest.webmanifest', '/logo.png', '/logo-tuile.png', '/favicon.ico', '/icons/icon-192.png', '/icons/icon-512.png']).catch(() => {});
    try {
      // toutes les pages de l'application (y compris celles pas encore ouvertes) d'après le manifeste de Vite
      const manifest = await (await fetch('/.vite/manifest.json', { cache: 'no-store' })).json();
      const files = new Set();
      Object.values(manifest).forEach((e) => {
        files.add('/' + e.file);
        (e.css || []).forEach((f) => files.add('/' + f));
        (e.assets || []).forEach((f) => files.add('/' + f));
      });
      await cache.addAll([...files]);
    } catch (e) { /* mode développement : pas de manifeste */ }
    await self.skipWaiting();
  })());
});

self.addEventListener('activate', (event) => {
  event.waitUntil((async () => {
    for (const k of await caches.keys()) if (k !== CACHE) await caches.delete(k);
    await self.clients.claim();
  })());
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== location.origin || url.pathname.startsWith('/api/') || url.pathname.startsWith('/uploads/') || url.pathname.startsWith('/igs-dico/')) return;
  if (req.mode === 'navigate') {
    // page : réseau d'abord (nouvelle version), sinon la copie gardée
    event.respondWith(fetch(req).then((res) => {
      const copy = res.clone();
      caches.open(CACHE).then((c) => c.put('/index.html', copy));
      return res;
    }).catch(async () => (await caches.match('/index.html')) || (await caches.match('/'))));
    return;
  }
  // fichiers (noms avec empreinte) : la copie d'abord, sinon le réseau puis on garde
  event.respondWith(caches.match(req).then((hit) => hit || fetch(req).then((res) => {
    if (res.ok && (url.pathname.startsWith('/assets/') || /\.(js|css|woff2?|png|svg|ico)$/.test(url.pathname))) {
      const copy = res.clone();
      caches.open(CACHE).then((c) => c.put(req, copy));
    }
    return res;
  })));
});
