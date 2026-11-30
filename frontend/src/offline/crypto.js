// Chiffrement côté navigateur (WebCrypto) pour la caisse hors ligne.
// - Les clés de chaque personne sont chiffrées par son code PIN (PBKDF2 310 000 tours → AES-GCM).
// - La copie des données et le journal sont chiffrés avec la clé de données du poste (AES-GCM).
// - Chaque opération du journal est signée (HMAC-SHA256) avec la clé de signature de la personne.
// WebCrypto exige une page sécurisée : https, ou http://localhost sur le poste de caisse.
const enc = new TextEncoder();
const dec = new TextDecoder();
const subtle = () => {
  if (!globalThis.crypto || !crypto.subtle) throw new Error('Caisse hors ligne indisponible : ouvrez l\'application en https ou via http://localhost sur ce poste.');
  return crypto.subtle;
};

export function toB64(buf) {
  const b = new Uint8Array(buf);
  let s = '';
  for (let i = 0; i < b.length; i += 0x8000) s += String.fromCharCode.apply(null, b.subarray(i, i + 0x8000)); // par blocs : copie de plusieurs Mo
  return btoa(s);
}
export const fromB64 = (s) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0));
const rand = (n) => crypto.getRandomValues(new Uint8Array(n));

export async function pinKey(pin, saltB64) {
  const base = await subtle().importKey('raw', enc.encode(String(pin)), 'PBKDF2', false, ['deriveKey']);
  return subtle().deriveKey({ name: 'PBKDF2', salt: fromB64(saltB64), iterations: 310000, hash: 'SHA-256' }, base, { name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
}
export const newSalt = () => toB64(rand(16));

export async function aesKey(rawB64) {
  return subtle().importKey('raw', fromB64(rawB64), { name: 'AES-GCM' }, false, ['encrypt', 'decrypt']);
}
export async function hmacKey(rawB64) {
  return subtle().importKey('raw', fromB64(rawB64), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
}

export async function encryptJson(key, obj) {
  const iv = rand(12);
  const ct = await subtle().encrypt({ name: 'AES-GCM', iv }, key, enc.encode(JSON.stringify(obj)));
  return { iv: toB64(iv), ct: toB64(ct) };
}
/** Lève une erreur si la clé est mauvaise (PIN faux) ou si les données ont été modifiées. */
export async function decryptJson(key, box) {
  const pt = await subtle().decrypt({ name: 'AES-GCM', iv: fromB64(box.iv) }, key, fromB64(box.ct));
  return JSON.parse(dec.decode(pt));
}

export async function sign(key, text) {
  return toB64(await subtle().sign('HMAC', key, enc.encode(text)));
}
