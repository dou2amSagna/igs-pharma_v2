/** Images du serveur déjà téléchargées : adresse → URL d'objet. Un média ne change jamais (une nouvelle photo a un nouvel identifiant). */
const cache = new Map();
const MAX = 400;

export function loadMedia(url, download) {
  const hit = cache.get(url);
  if (hit) { cache.delete(url); cache.set(url, hit); return hit; }
  const p = download().then((b) => URL.createObjectURL(b));
  cache.set(url, p);
  p.catch(() => cache.delete(url)); // réessayé au prochain affichage
  if (cache.size > MAX) { const [k, old] = cache.entries().next().value; cache.delete(k); old.then((u) => setTimeout(() => URL.revokeObjectURL(u), 60000), () => {}); }
  return p;
}
