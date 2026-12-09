// Fonctions d'affichage partagées par toutes les vues.

export const COUNTER_ORDER_TYPE = 'Comptoir';
export const CASH_MODE = 'Espèces';

export const num = (v) => { const n = Number(v); return Number.isFinite(n) ? n : 0; };
export const r2 = (v) => Math.round(num(v) * 100) / 100;
export const roundTo = (v, d) => { const f = Math.pow(10, d); return Math.round(num(v) * f) / f; };
export const yes = (v) => String(v).toUpperCase() === 'YES';
/**
 * Montant d'une ligne de facture avant remise (Qté × P.U.) : c'est lui qui s'additionne dans le sous-total, la remise
 * (de la ligne et sa part de la remise globale) vient en déduction en bas. LineTotal est déjà remisé.
 */
export const lineGross = (it) => r2(num(it.Qty) * num(it.Price));
/** Remise portée par une ligne de facture (0 si aucune). */
export const lineDiscount = (it) => r2(it.ItemDiscount);

/** Format monétaire selon les paramètres (FCFA : 0 décimale, symbole après : "12 500 FCFA"). */
export function money(v, s = {}) {
  const dec = Math.max(0, Math.min(3, num(s.CurrencyDecimals ?? 2)));
  const sym = s.CurrencySymbol ?? 'FCFA';
  const n = num(v).toLocaleString('fr-FR', { minimumFractionDigits: dec, maximumFractionDigits: dec });
  if (!sym) return n;
  return (s.CurrencyPosition || 'after') === 'before' ? sym + ' ' + n : n + ' ' + sym;
}
export const fmtNum = (v) => num(v).toLocaleString('fr-FR', { maximumFractionDigits: 2 });

const pad = (n) => String(n).padStart(2, '0');
export function todayStr(d = new Date()) { return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`; }
export function addDays(dateStr, n) { const [y, m, d] = dateStr.split('-').map(Number); return todayStr(new Date(y, m - 1, d + n)); }
/** Jours restants avant une date AAAA-MM-JJ (calcul en heure locale, sans décalage UTC). */
export function daysUntil(dateStr) {
  if (!dateStr) return null;
  const [y, m, d] = String(dateStr).slice(0, 10).split('-').map(Number);
  if (!y || !m || !d) return null;
  const now = new Date();
  return Math.round((Date.UTC(y, m - 1, d) - Date.UTC(now.getFullYear(), now.getMonth(), now.getDate())) / 86400000);
}
/**
 * Date de péremption saisie comme sur la boîte : « 12/2027 », « 12/27 », « 31/12/2027 », « 2027-12 », « 2027-12-31 »
 * (séparateurs / - . ou espace). Mois seul : dernier jour du mois (usage en pharmacie). Renvoie AAAA-MM-JJ, ou '' si
 * la saisie est vide ou illisible.
 */
export function parseExpiry(v) {
  const s = String(v == null ? '' : v).trim();
  if (!s) return '';
  const p = s.split(/[\/.\-\s]+/).filter(Boolean).map((x) => x.replace(/\D/g, ''));
  if (p.some((x) => !x)) return '';
  let y; let m; let d = 0;
  const year = (x) => (x.length === 2 ? 2000 + Number(x) : x.length === 4 ? Number(x) : NaN);
  if (p.length === 3 && p[0].length === 4) [y, m, d] = [Number(p[0]), Number(p[1]), Number(p[2])];
  else if (p.length === 3) [d, m, y] = [Number(p[0]), Number(p[1]), year(p[2])];
  else if (p.length === 2 && p[0].length === 4) [y, m] = [Number(p[0]), Number(p[1])];
  else if (p.length === 2) [m, y] = [Number(p[0]), year(p[1])];
  else if (p.length === 1 && /^\d{6}$/.test(p[0])) [m, y] = [Number(p[0].slice(0, 2)), Number(p[0].slice(2))];
  else if (p.length === 1 && /^\d{8}$/.test(p[0])) [d, m, y] = [Number(p[0].slice(0, 2)), Number(p[0].slice(2, 4)), Number(p[0].slice(4))];
  else return '';
  if (!Number.isInteger(y) || y < 2000 || y > 2100 || !(m >= 1 && m <= 12)) return '';
  const last = new Date(y, m, 0).getDate();
  if (!d) d = last;
  if (d < 1 || d > last) return '';
  return `${y}-${pad(m)}-${pad(d)}`;
}
/** État d'une péremption saisie : '' (à renseigner), 'bad' (illisible), 'past' (déjà passée), 'ok'. */
export function expiryState(v) {
  if (!String(v == null ? '' : v).trim()) return '';
  const iso = parseExpiry(v);
  if (!iso) return 'bad';
  return iso < todayStr() ? 'past' : 'ok';
}

export function fmtDate(s) {
  if (!s) return '';
  const [d, t] = String(s).split(' ');
  const [y, m, j] = d.split('-');
  return j ? `${j}/${m}/${y}${t ? ' ' + t.slice(0, 5) : ''}` : s;
}

/* ---------- libellés français des statuts (les valeurs restent en anglais en base) ---------- */
export const STATUS_FR = {
  Active: 'Actif', Inactive: 'Inactif', Paid: 'Payé', Partial: 'Partiel', Unpaid: 'Impayé',
  Completed: 'Terminée', Void: 'Annulée', Refunded: 'Remboursée', 'Partial Refund': 'Remb. partiel',
  Sent: 'Envoyé', 'Written off': 'Passé en perte',
  Held: 'En attente', Open: 'Ouverte', Billed: 'Facturée', Cancelled: 'Annulé', Closed: 'Clôturée',
  Available: 'Libre', Occupied: 'Occupé', 'On Hold': 'Réservé', Billing: 'En facturation',
  Pending: 'À préparer', Preparing: 'En préparation', Ready: 'Prêt', Served: 'Délivré',
  Sale: 'Vente', Refund: 'Remboursement', Purchase: 'Achat', Opening: 'Stock initial', Adjustment: 'Ajustement',
  'Void Restock': 'Retour (annulation)', 'Refund Restock': 'Retour (remboursement)', LOW: 'Bas',
  Entry: 'Entrée', Exit: 'Sortie', Breakage: 'Casse', Expiry: 'Péremption', Inventory: 'Inventaire', Deposit: 'Acompte', CreditPayment: 'Remb. crédit', DepositRefund: 'Argent rendu'
};
const PILL_OK = ['Active', 'Paid', 'Completed', 'Available', 'Served', 'Closed', 'Open', 'Ready', 'Billed'];
const PILL_WARN = ['Held', 'Partial', 'Pending', 'On Hold', 'Preparing', 'Billing', 'LOW', 'Partial Refund'];
const PILL_BAD = ['Inactive', 'Void', 'Refunded', 'Cancelled', 'Unpaid', 'Occupied'];
export const statusLabel = (v) => STATUS_FR[v] || v || '';
export const pillClass = (v) => (PILL_OK.includes(v) ? 'ok' : PILL_WARN.includes(v) ? 'warn' : PILL_BAD.includes(v) ? 'bad' : '');

export const ROLE_FR = { Admin: 'Propriétaire', Manager: 'Responsable', Cashier: 'Caissier', Pharmacist: 'Pharmacien', 'Inventory User': 'Gestionnaire stock', Viewer: 'Lecteur', Accountant: 'Comptable', Staff: 'Personnel (téléphone)' };
export const roleLabel = (r) => ROLE_FR[r] || r;

export const PAYMENT_STATUS = { Paid: 'Payé', Partial: 'Partiel', Unpaid: 'Impayé' };

/** Ajoute l'origine de l'API aux URLs /uploads si le frontend est hébergé ailleurs. */
export const API_ORIGIN = ((import.meta.env && import.meta.env.VITE_API_URL) || '').replace(/\/$/, '');
export const assetUrl = (u) => (u && u.startsWith('/uploads/') ? API_ORIGIN + u : u || '');

export function fileToBase64(file) {
  return new Promise((resolve, reject) => {
    const rd = new FileReader();
    rd.onload = () => resolve({ name: file.name, type: file.type, base64: String(rd.result).split(',')[1], dataUrl: rd.result });
    rd.onerror = reject;
    rd.readAsDataURL(file);
  });
}
