// Stockage local persistant du poste (IndexedDB) : copie chiffrée, journal, personnes préparées.
// Ne pas vider les données du navigateur d'une caisse hors ligne pendant une coupure : le journal serait perdu.
const DB = 'pharmpos-offline';
let dbp = null;

function open() {
  if (dbp) return dbp;
  dbp = new Promise((resolve, reject) => {
    const req = indexedDB.open(DB, 1);
    req.onupgradeneeded = () => req.result.createObjectStore('kv');
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
  return dbp;
}
async function tx(mode, fn) {
  const db = await open();
  return new Promise((resolve, reject) => {
    const t = db.transaction('kv', mode);
    const out = fn(t.objectStore('kv'));
    t.oncomplete = () => resolve(out && 'result' in out ? out.result : undefined);
    t.onerror = () => reject(t.error);
  });
}
export const idbGet = (k) => tx('readonly', (s) => s.get(k));
export const idbSet = (k, v) => tx('readwrite', (s) => s.put(JSON.parse(JSON.stringify(v)), k));
export const idbDel = (k) => tx('readwrite', (s) => s.delete(k));
