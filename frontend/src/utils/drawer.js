// Tiroir-caisse du poste : réglage gardé sur ce poste (chaque caisse a son propre branchement).
//
// - serial : port série / USB vu par le navigateur (Chrome, Edge : Web Serial). Le tiroir est branché sur
//   l'imprimante de tickets (prise RJ11/RJ12) ; on lui envoie l'impulsion ESC/POS « ESC p m t1 t2 ».
// - agent  : petit programme igs-tiroir installé sur le poste (deploy/tiroir), qui écoute sur 127.0.0.1 et
//   transmet l'impulsion à l'imprimante (Windows, imprimante partagée ou port COM).
// - off    : pas de tiroir.

const KEY = 'igs-drawer';
const DEFAULTS = { mode: 'off', pin: 2, autoCash: true, agentUrl: 'http://127.0.0.1:17777', baudRate: 9600 };

export function drawerConfig() {
  try { return { ...DEFAULTS, ...JSON.parse(localStorage.getItem(KEY) || '{}') }; } catch (e) { return { ...DEFAULTS }; }
}
export function saveDrawerConfig(c) {
  try { localStorage.setItem(KEY, JSON.stringify({ ...drawerConfig(), ...c })); } catch (e) { /* stockage indisponible */ }
}

export const serialSupported = () => typeof navigator !== 'undefined' && 'serial' in navigator;

/** ESC p m t1 t2 : broche 2 (m = 0) ou broche 5 (m = 1), impulsion 50 ms / pause 500 ms. */
export const pulse = (pin) => new Uint8Array([0x1b, 0x70, pin === 5 ? 1 : 0, 25, 250]);

/** Demande au navigateur de choisir le port (geste de l'utilisateur obligatoire). */
export async function choosePort() {
  if (!serialSupported()) throw new Error('Ce navigateur ne gère pas les ports série : utilisez Chrome ou Edge, ou l\'agent igs-tiroir.');
  const port = await navigator.serial.requestPort();
  const i = port.getInfo ? port.getInfo() : {};
  saveDrawerConfig({ mode: 'serial', portHint: [i.usbVendorId, i.usbProductId].filter(Boolean).map((x) => x.toString(16)).join(':') });
  return port;
}

async function knownPort() {
  const ports = await navigator.serial.getPorts();
  if (!ports.length) throw new Error('Aucun port choisi : réglez le tiroir (bouton « Choisir le port »).');
  const hint = drawerConfig().portHint;
  if (hint && ports.length > 1) {
    const p = ports.find((x) => { const i = x.getInfo ? x.getInfo() : {}; return [i.usbVendorId, i.usbProductId].filter(Boolean).map((v) => v.toString(16)).join(':') === hint; });
    if (p) return p;
  }
  return ports[0];
}

async function openSerial(c) {
  if (!serialSupported()) throw new Error('Port série indisponible dans ce navigateur (Chrome ou Edge requis).');
  const port = await knownPort();
  let opened = false;
  try {
    if (!port.writable) { await port.open({ baudRate: Number(c.baudRate) || 9600 }); opened = true; }
    const w = port.writable.getWriter();
    try { await w.write(pulse(Number(c.pin))); } finally { w.releaseLock(); }
  } finally {
    if (opened) await port.close().catch(() => {});
  }
}

async function openAgent(c) {
  const ctl = new AbortController();
  const t = setTimeout(() => ctl.abort(), 4000);
  try {
    const r = await fetch(String(c.agentUrl || DEFAULTS.agentUrl).replace(/\/+$/, '') + '/open?pin=' + (Number(c.pin) === 5 ? 5 : 2), { method: 'POST', signal: ctl.signal });
    if (!r.ok) throw new Error('L\'agent igs-tiroir a répondu ' + r.status + '.');
  } catch (e) {
    if (e.name === 'AbortError' || e instanceof TypeError) throw new Error('Agent igs-tiroir injoignable sur ce poste : est-il lancé ?');
    throw e;
  } finally { clearTimeout(t); }
}

/** Ouvre le tiroir ; lève une erreur lisible si le branchement ne répond pas. */
export async function openDrawer(cfg = null) {
  const c = cfg || drawerConfig();
  if (c.mode === 'serial') return openSerial(c);
  if (c.mode === 'agent') return openAgent(c);
  throw new Error('Aucun tiroir réglé sur ce poste.');
}

/** Après un encaissement en espèces : ouverture automatique si le poste le demande (erreurs silencieuses). */
export function openDrawerForCash() {
  const c = drawerConfig();
  if (c.mode === 'off' || !c.autoCash) return;
  openDrawer(c).catch(() => { /* la vente est enregistrée : le tiroir s'ouvre à la main */ });
}

export const DRAWER_MODES = {
  off: 'Pas de tiroir',
  agent: 'Agent local igs-tiroir (imprimante de tickets)',
  serial: 'Port série / USB du navigateur (Chrome, Edge)'
};
