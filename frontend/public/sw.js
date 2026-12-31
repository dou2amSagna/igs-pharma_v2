// Service worker : garde les fichiers de l'application pour qu'elle s'ouvre même sans internet.
// Les appels /api/ et /uploads/ ne passent JAMAIS par lui (les données hors ligne sont gérées par l'application),
// ni IGS Dico (/igs-dico/ : page ouverte dans un cadre, bibliothèque PDF et dictionnaires, toujours par le réseau).
//
// Une version par construction : main.js l'enregistre sous /sw.js?v=<date de construction>. Chaque mise en ligne
// change donc l'adresse, le navigateur l'installe de nouveau et garde TOUTES les pages de la nouvelle version,
// même celles jamais ouvertes (Achat - BL, avoirs clients… utilisables pendant une coupure dès la connexion).
// Avant, le fichier ne changeait jamais : seules les pages déjà ouvertes depuis la dernière mise en ligne étaient gardées.
const VERSION = new URL(self.location.href).searchParams.get('v') || 'dev';
const CACHE = 'igs-app-' + VERSION;
const BASE = ['/', '/index.html', '/manifest.webmanifest', '/logo.png', '/logo-tuile.png', '/favicon.ico', '/icons/icon-192.png', '/icons/icon-512.png'];

// fichier par fichier : un fichier en échec ne fait pas perdre les autres (cache.addAll garde tout ou rien)
// Copie retrouvée sans tenir compte de « Vary » : un fichier compilé (nom avec empreinte) ne change jamais, et le
// navigateur demande la page principale avec un en-tête Origin absent de la copie gardée (page blanche hors ligne sinon)
const MATCH = { ignoreVary: true };
const keep = (cache, urls) => Promise.allSettled(urls.map((u) => cache.add(u)));

self.addEventListener('install', (event) => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE);
    await keep(cache, BASE);
    try {
      // toutes les pages de l'application (y compris celles pas encore ouvertes) d'après le manifeste de Vite
      const manifest = await (await fetch('/.vite/manifest.json', { cache: 'no-store' })).json();
      const files = new Set();
      Object.values(manifest).forEach((e) => {
        files.add('/' + e.file);
        (e.css || []).forEach((f) => files.add('/' + f));
        (e.assets || []).forEach((f) => files.add('/' + f));
      });
      await keep(cache, [...files]);
    } catch (e) { /* mode développement : pas de manifeste */ }
    await self.skipWaiting();
  })());
});

self.addEventListener('activate', (event) => {
  event.waitUntil((async () => {
    // versions précédentes (et ancien cache « pharmpos-app-v3 ») : retirées, la nouvelle est complète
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
    }).catch(async () => (await caches.match('/index.html', MATCH)) || (await caches.match('/', MATCH))));
    return;
  }
  // fichiers (noms avec empreinte) : la copie d'abord, sinon le réseau puis on garde
  event.respondWith(caches.match(req, MATCH).then((hit) => hit || fetch(req).then((res) => {
    if (res.ok && (url.pathname.startsWith('/assets/') || /\.(js|css|woff2?|png|svg|ico)$/.test(url.pathname))) {
      const copy = res.clone();
      caches.open(CACHE).then((c) => c.put(req, copy));
    }
    return res;
  })));
});
