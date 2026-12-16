// Documents utiles (cahier de coupure, facturier numéroté, notes de conseil, relevé des températures, fiches de suivi)
// en PDF vectoriel au nom de la pharmacie. Repris de la version de référence (lib/core.js), sans le rendu canvas de démo :
// l'aperçu affiche le PDF lui-même.
import { jsPDF as JsPDF } from 'jspdf';
import { signPdf } from './brand.js';

// Documents utiles imprimés vierges (ou en partie remplis) au nom de la pharmacie, en PDF vectoriel (jsPDF) :
// cahier de coupure, facturier numéroté, notes de conseil patient, fiches de suivi patient.
// Options : logo, cachet de la pharmacie, logo en filigrane.

// thème des documents : couleur principale, teinte des en-têtes de tableau, style ; réglé par pharmacie (Paramètres DocTheme)
const DOC_THEMES = [
  { key: 'vert', label: 'Vert officine', main: '#17784A' },
  { key: 'bleu', label: 'Bleu santé', main: '#1B5EA0' },
  { key: 'nuit', label: 'Bleu nuit', main: '#1B475D' },
  { key: 'bordeaux', label: 'Bordeaux', main: '#8C223A' },
  { key: 'orange', label: 'Orange', main: '#C86214' },
  { key: 'violet', label: 'Violet', main: '#6640A0' },
  { key: 'nb', label: 'Noir et blanc (économie d\'encre)', main: '#1E1E1E' }
];
const DOC_STYLES = [{ key: 'classic', label: 'Classique' }, { key: 'band', label: 'Bandeau de couleur' }, { key: 'sober', label: 'Sobre (moins d\'encre)' }];
const hex = (h) => { const m = String(h || '').match(/^#?([0-9a-f]{6})$/i); if (!m) return null; const n = parseInt(m[1], 16); return [(n >> 16) & 255, (n >> 8) & 255, n & 255]; };
const mixWhite = (c, k) => c.map((v) => Math.round(v + (255 - v) * k));
let GREEN = [23, 120, 74];
let TINT = [232, 243, 236];
let GRID = [150, 160, 155];
let STYLE = 'classic';
/** Applique le thème { main: '#RRGGBB', style } avant de dessiner (dessin synchrone : pas de mélange entre documents). */
function applyDocTheme(theme) {
  const t = typeof theme === 'string' ? (() => { try { return JSON.parse(theme); } catch (e) { return {}; } })() : theme || {};
  const main = hex(t.main) || hex((DOC_THEMES.find((x) => x.key === t.key) || DOC_THEMES[0]).main);
  STYLE = DOC_STYLES.some((x) => x.key === t.style) ? t.style : 'classic';
  GREEN = main;
  TINT = STYLE === 'sober' ? null : mixWhite(main, 0.89);
  GRID = STYLE === 'sober' ? [175, 175, 175] : mixWhite(main.map((v) => Math.round(v * 0.35 + 110)), 0.15);
  return { main, style: STYLE };
}
const GREY = [90, 90, 90];
// les polices standard des PDF ne connaissent pas les espaces fines insécables
const t = (v) => String(v ?? '').replace(/[  ]/g, ' ');

const DOCS = [
  { key: 'coupure', title: 'Cahier de coupure', desc: 'Feuille A4 : dispensations notées à la main pendant une coupure de courant ou de réseau (22 lignes).', unit: 'feuille', icon: 'list' },
  { key: 'facturier', title: 'Facturier', desc: 'Factures numérotées, 2 par page A4 paysage. Numéros réservés : jamais deux fois le même.', unit: 'facture', icon: 'bill' },
  { key: 'conseil', title: 'Notes de conseil patient', desc: '8 notes par page : produits conseillés, quantités et prix du jour.', unit: 'page', icon: 'rx' },
  { key: 'temp', title: 'Relevé mensuel des températures', desc: 'A4 paysage : frigo, salle, réserve, ambiante, matin et soir, avec courbe du frigo et bilan. Rempli avec les relevés de caisse, ou vierge.', unit: 'mois', icon: 'calendar' },
  { key: 'suivi', title: 'Fiches de suivi patient', desc: '8 fiches par page : tension artérielle, glycémie, conclusion, conseils, orientation.', unit: 'page', icon: 'users' }
];

/** Charge une image (logo, cachet) en PNG pour le PDF, avec son rapport largeur / hauteur. */
async function loadImage(url) {
  if (!url) return null;
  try {
    const img = await new Promise((res, rej) => { const i = new Image(); i.crossOrigin = 'anonymous'; i.onload = () => res(i); i.onerror = rej; i.src = url; });
    const c = document.createElement('canvas');
    const k = Math.min(1, 900 / Math.max(img.naturalWidth, img.naturalHeight));
    c.width = Math.round(img.naturalWidth * k); c.height = Math.round(img.naturalHeight * k);
    c.getContext('2d').drawImage(img, 0, 0, c.width, c.height);
    const data = c.toDataURL('image/png');
    if (typeof window !== 'undefined') (window.__docImgs = window.__docImgs || {})[data] = c; // aperçu sur canvas (démo)
    return { data, ratio: c.width / c.height };
  } catch (e) { return null; }
}

/* ---------- outils de dessin ---------- */
function kit(doc, s, o) {
  const set = (size, bold, color = [0, 0, 0]) => doc.setFont('helvetica', bold ? 'bold' : 'normal').setFontSize(size).setTextColor(...color);
  const txt = (str, x, y, size, bold, color, align) => { set(size, bold, color); doc.text(t(str), x, y, align ? { align } : undefined); };
  const dots = (x1, x2, y) => { doc.setDrawColor(...GRID).setLineWidth(0.15).setLineDashPattern([0.4, 0.8], 0).line(x1, y, x2, y).setLineDashPattern([], 0); };
  const hline = (x1, x2, y, w = 0.2, color = GRID) => doc.setDrawColor(...color).setLineWidth(w).line(x1, y, x2, y);
  const box = (x, y, w, h, fill, lw = 0.2) => { doc.setDrawColor(...GRID).setLineWidth(lw); if (fill) doc.setFillColor(...fill); doc.rect(x, y, w, h, fill ? 'FD' : 'S'); };
  /** Logo de la pharmacie (ou emblème croix verte), dans un carré de côté size. */
  const logo = (x, y, size) => {
    if (!o.logo) return 0;
    if (o.logoImg) { const w = o.logoImg.ratio >= 1 ? size : size * o.logoImg.ratio, h = o.logoImg.ratio >= 1 ? size / o.logoImg.ratio : size; doc.addImage(o.logoImg.data, 'PNG', x + (size - w) / 2, y + (size - h) / 2, w, h); return size; }
    cross(x, y, size); return size;
  };
  const cross = (x, y, size) => { const a = size * 0.3; doc.setFillColor(...GREEN); doc.rect(x + (size - a) / 2, y, a, size, 'F'); doc.rect(x, y + (size - a) / 2, size, a, 'F'); };
  /** Logo en filigrane : grand, très pâle, au centre de la zone. */
  const watermark = (x, y, w, h) => {
    if (!o.watermark) return;
    const size = Math.min(w, h) * 0.62;
    doc.setGState(new doc.GState({ opacity: o.logoImg ? 0.07 : 0.05 }));
    if (o.logoImg) { const ww = o.logoImg.ratio >= 1 ? size : size * o.logoImg.ratio, hh = o.logoImg.ratio >= 1 ? size / o.logoImg.ratio : size; doc.addImage(o.logoImg.data, 'PNG', x + (w - ww) / 2, y + (h - hh) / 2, ww, hh); }
    else cross(x + (w - size) / 2, y + (h - size) / 2, size);
    doc.setGState(new doc.GState({ opacity: 1 }));
  };
  /** Cachet de la pharmacie (image importée dans les réglages), centré sur (cx, cy). */
  const stamp = (cx, cy, size) => {
    if (!o.stamp || !o.stampImg) return;
    const w = o.stampImg.ratio >= 1 ? size : size * o.stampImg.ratio, h = o.stampImg.ratio >= 1 ? size / o.stampImg.ratio : size;
    doc.setGState(new doc.GState({ opacity: 0.9 }));
    doc.addImage(o.stampImg.data, 'PNG', cx - w / 2, cy - h / 2, w, h);
    doc.setGState(new doc.GState({ opacity: 1 }));
  };
  /** En-tête complet : logo, nom, « Pharmacie d'officine », adresse, téléphone. */
  const header = (x, y, logoSize = 22) => {
    const lw = logo(x, y, logoSize), tx = x + (lw ? lw + 4 : 0);
    txt(s.BusinessName || 'Pharmacie', tx, y + 6, 13, true, GREEN);
    txt('Pharmacie d’officine', tx, y + 11, 7.5, false, GREY);
    if (s.Address) txt(s.Address, tx, y + 15, 7.5, false, GREY);
    if (s.Phone) txt('Tél. ' + s.Phone, tx, y + (s.Address ? 19 : 15), 7.5, false, GREY);
  };
  /** En-tête compact des petites fiches : logo, titre, nom, téléphone et adresse. */
  const miniHeader = (x, y, title) => {
    const lw = logo(x, y, 10), tx = x + (lw ? lw + 3 : 0);
    txt(title, tx, y + 3.6, 9.5, true, GREEN);
    txt(s.BusinessName || 'Pharmacie', tx, y + 7.2, 7, true);
    txt([s.Phone ? 'Tél. ' + s.Phone : '', s.Address].filter(Boolean).join(' · '), tx, y + 10.2, 5.6, false, GREY);
  };
  /** Style « bandeau » : bande de couleur en haut (et filet en bas) de la page ou de la fiche. */
  const frame = (x, y, w, h, page) => {
    if (STYLE !== 'band') return;
    doc.setFillColor(...GREEN);
    if (page) { doc.rect(0, 0, w, 5, 'F'); doc.rect(0, h - 2.2, w, 2.2, 'F'); }
    else { doc.rect(x, y, w, 2.4, 'F'); }
  };
  const label = (str, x, y, size = 7.5) => { txt(str, x, y, size, true); set(size, true); return x + doc.getTextWidth(t(str)) + 1.2; };
  return { txt, dots, hline, box, header, miniHeader, label, watermark, stamp, set, frame };
}

/* ---------- cahier de coupure (A4 portrait, 22 lignes) ---------- */
function coupurePage(doc, s, o, K) {
  const L = 14, R = 196;
  K.frame(0, 0, 210, 297, true);
  K.watermark(L, 60, R - L, 200);
  K.header(L, 12);
  K.txt('Cahier de coupure', R, 19, 15, true, GREEN, 'right');
  K.hline(L, R, 38, 0.5, GREEN);
  const d = o.date ? o.date.split('-') : null;
  let x = K.label('Jour :', L, 47, 8.5);
  if (d) K.txt(`${d[2]} / ${d[1]} / ${d[0]}`, x + 2, 47, 9);
  else { K.dots(x, x + 8, 47.6); K.txt('/', x + 9, 47, 8.5); K.dots(x + 11, x + 19, 47.6); K.txt('/', x + 20, 47, 8.5); K.dots(x + 22, x + 34, 47.6); }
  x = K.label('Dispensé par :', 76, 47, 8.5); if (o.by) K.txt(o.by, x + 1, 47, 9); else K.dots(x, 140, 47.6);
  x = K.label('Créneau :', 146, 47, 8.5); if (o.slot) K.txt(o.slot, x + 1, 47, 9); else K.dots(x, R, 47.6);
  const cols = [['N°', 9], ['HEURE', 15], ['PRODUIT ET DOSAGE', 55], ['QTÉ', 12], ['PRIX', 17], ['TOTAL', 18], ['PAIEMENT', 24], ['LISTE I / II :\nPRESCRIPTEUR, PATIENT', 32]];
  const top = 53, hh = 10, rh = 8.8, rows = 22;
  let cx = L;
  cols.forEach(([h, w]) => { K.box(cx, top, w, hh, TINT); h.split('\n').forEach((ln, i, a) => K.txt(ln, cx + 1.5, top + (a.length > 1 ? 4 + i * 3.2 : 6), 6, true)); cx += w; });
  for (let i = 0; i < rows; i++) {
    const y = top + hh + i * rh; cx = L;
    cols.forEach(([, w], c) => { K.box(cx, y, w, rh); if (c === 0) K.txt(String(i + 1), cx + 1.5, y + 5.6, 7); if (c === 6) K.txt('Esp · Wave · OM', cx + 2.5, y + 5.6, 5.6, false, GREY); cx += w; });
  }
  const fy = top + hh + rows * rh + 9;
  x = K.label('Espèces comptées en fin de journée :', L, fy, 8.5); K.dots(x, x + 36, fy + 0.6); K.txt('FCFA', x + 38, fy, 8.5);
  x = K.label('Signature :', 128, fy, 8.5); K.dots(x, R, fy + 0.6);
  K.stamp(176, fy + 4, 26);
  K.txt('À saisir dans IGS Pharma au retour du courant : Dispensations, onglet Cahier de coupure, « Nouvelle feuille », une dispensation par ligne.', L, fy + 15, 6.5, false, GREY);
}

/* ---------- facturier (A4 paysage, 2 factures par page) ---------- */
function invoiceHalf(doc, s, o, K, x0, no, copyLabel) {
  const L = x0 + 10, R = x0 + 138.5;
  K.watermark(L, 60, R - L, 110);
  K.header(L, 9, 20);
  if (copyLabel) K.txt(copyLabel, R, 14, 8, true, GREY, 'right');
  K.hline(L, R, 32, 0.5, GREEN);
  K.box(L, 36, 52, 22); K.box(L + 54, 36, R - L - 54, 22);
  K.txt('FACTURE', L + 3, 42, 11, true, GREEN);
  let x = K.label('N° :', L + 3, 48.5, 7.5); K.txt(no || '', x + 1, 48.5, 8, true);
  x = K.label('Date :', L + 3, 54.5, 7.5); if (o.date) { const d = o.date.split('-'); K.txt(`${d[2]}/${d[1]}/${d[0]}`, x + 1, 54.5, 8); } else K.dots(x, L + 49, 55);
  [['Client :', 42], ['Adresse :', 48.5], ['Téléphone :', 54.5]].forEach(([l, y]) => { const xx = K.label(l, L + 57, y, 7.5); K.dots(xx, R - 3, y + 0.5); });
  const cols = [['QTÉ', 14], ['DÉSIGNATION', 63], ['PRIX UNITAIRE', 26], ['PRIX TOTAL', R - L - 103]];
  const top = 62, hh = 7, rh = 6.9, rows = 13;
  let cx = L;
  cols.forEach(([h, w], i) => { K.box(cx, top, w, hh, TINT); K.txt(h, i === 1 ? cx + 2 : cx + w / 2, top + 4.6, 6.2, true, [0, 0, 0], i === 1 ? undefined : 'center'); cx += w; });
  for (let i = 0; i < rows; i++) { cx = L; cols.forEach(([, w]) => { K.box(cx, top + hh + i * rh, w, rh); cx += w; }); }
  const ty = top + hh + rows * rh;
  K.box(L + 77, ty, 26, 7.5); K.box(L + 103, ty, R - L - 103, 7.5);
  K.txt('TOTAL', L + 79, ty + 5, 8, true, GREEN); K.txt('FCFA', R - 2, ty + 5, 6.5, false, GREY, 'right');
  x = K.label('Arrêtée la présente facture à la somme de :', L, ty + 16, 7.5); K.dots(x, R, ty + 16.5);
  K.dots(L, R - 20, ty + 23.5); K.txt('francs CFA', R, ty + 23, 7, false, GREY, 'right');
  K.label('Le pharmacien :', L + 72, ty + 32, 7.5);
  K.stamp(L + 108, ty + 36, 26);
}
function facturierPage(doc, s, o, K, pair) {
  K.frame(0, 0, 297, 210, true);
  invoiceHalf(doc, s, o, K, 0, pair[0].no, pair[0].label);
  doc.setDrawColor(...GRID).setLineWidth(0.25).setLineDashPattern([1.5, 1.5], 0).line(148.5, 6, 148.5, 204).setLineDashPattern([], 0);
  if (pair[1]) invoiceHalf(doc, s, o, K, 148.5, pair[1].no, pair[1].label);
}

/* ---------- petites fiches (8 par page A4) ---------- */
const CELLS = (() => { const w = 92, h = 66, gx = 6, gy = 4.5, L = 10, T = 8.5; const out = []; for (let r = 0; r < 4; r++) for (let c = 0; c < 2; c++) out.push([L + c * (w + gx), T + r * (h + gy), w, h]); return out; })();
function conseilCell(doc, s, o, K, [x, y, w, h]) {
  K.box(x, y, w, h, null, 0.3);
  K.frame(x, y, w, h);
  K.watermark(x + 2, y + 14, w - 4, h - 18);
  K.miniHeader(x + 3, y + 3, 'NOTE DE CONSEIL PATIENT');
  let xx = K.label('Date :', x + 3, y + 18.5, 7); if (o.date) { const d = o.date.split('-'); K.txt(`${d[2]}/${d[1]}/${d[0]}`, xx + 1, y + 18.5, 7); } else K.dots(xx, x + 32, y + 19);
  xx = K.label('Patient :', x + 36, y + 18.5, 7); K.dots(xx, x + w - 3, y + 19);
  const cols = [['DÉSIGNATION', w - 6 - 34], ['QTÉ', 12], ['PRIX', 22]];
  const top = y + 22, rh = 5.2;
  let cx = x + 3;
  cols.forEach(([hd, cw], i) => { K.box(cx, top, cw, 5, TINT); K.txt(hd, i ? cx + cw / 2 : cx + 1.5, top + 3.4, 5.4, true, [0, 0, 0], i ? 'center' : undefined); cx += cw; });
  for (let i = 0; i < 6; i++) { cx = x + 3; cols.forEach(([, cw]) => { K.box(cx, top + 5 + i * rh, cw, rh); cx += cw; }); }
  const fy = top + 5 + 6 * rh + 5;
  K.txt('Prix du jour, à titre indicatif.', x + 3, fy, 5.6, false, GREY);
  xx = K.label('Total :', x + 44, fy, 7); K.dots(xx, x + w - 12, fy + 0.5); K.txt('FCFA', x + w - 3, fy, 6.5, false, [0, 0, 0], 'right');
  K.stamp(x + w - 16, y + 10, 16);
}
function suiviCell(doc, s, o, K, [x, y, w, h]) {
  K.box(x, y, w, h, null, 0.3);
  K.frame(x, y, w, h);
  K.watermark(x + 2, y + 14, w - 4, h - 18);
  K.miniHeader(x + 3, y + 3, 'FICHE DE SUIVI PATIENT');
  const R = x + w - 3, L = x + 3;
  let yy = y + 18.5, xx;
  xx = K.label('Date :', L, yy, 7); if (o.date) { const d = o.date.split('-'); K.txt(`${d[2]}/${d[1]}/${d[0]}`, xx + 1, yy, 7); } else K.dots(xx, L + 34, yy + 0.5);
  xx = K.label('Pharmacien :', L + 44, yy, 7); if (o.by) K.txt(o.by, xx + 1, yy, 7); else K.dots(xx, R, yy + 0.5);
  yy += 5.6; xx = K.label('Prénom et nom :', L, yy, 7); K.dots(xx, R, yy + 0.5);
  yy += 5.6; xx = K.label('Âge :', L, yy, 7); K.dots(xx, L + 34, yy + 0.5); xx = K.label('Téléphone :', L + 44, yy, 7); K.dots(xx, R, yy + 0.5);
  yy += 5.6; xx = K.label('Tension artérielle :', L, yy, 7); K.dots(xx, xx + 12, yy + 0.5); K.txt('/', xx + 13, yy, 7); K.dots(xx + 15, xx + 27, yy + 0.5); K.txt('mmHg', xx + 29, yy, 6.5, false, GREY);
  yy += 5.6; xx = K.label('Glycémie :', L, yy, 7); K.dots(xx, xx + 14, yy + 0.5); K.txt('g/L', xx + 15, yy, 6.5, false, GREY);
  [['à jeun', xx + 23], ['après repas', xx + 39]].forEach(([l, bx]) => { K.box(bx, yy - 2.6, 2.8, 2.8, null, 0.25); K.txt(l, bx + 3.8, yy, 6.5); });
  ['Conclusion :', 'Conseils :', 'Orientation :'].forEach((l) => { yy += 5.6; const x2 = K.label(l, L, yy, 7); K.dots(x2, R, yy + 0.5); });
  K.stamp(x + w - 16, y + 10, 16);
}

/* ---------- relevé mensuel des températures (A4 paysage) ---------- */
const MONTHS_FR = ['janvier', 'février', 'mars', 'avril', 'mai', 'juin', 'juillet', 'août', 'septembre', 'octobre', 'novembre', 'décembre'];
const WD = ['Di', 'Lu', 'Ma', 'Me', 'Je', 'Ve', 'Sa'];
const RED = [196, 32, 38];
const TZ = [['fridge', 'Frigo'], ['room', 'Salle'], ['reserve', 'Réserve'], ['ambient', 'Ambiante']];
const dg = (v) => (v === null || v === undefined || v === '' ? '' : String(Math.round(Number(v) * 10) / 10).replace('.', ','));
function tempPage(doc, s, o, K) {
  const W = 297, L = 10, data = o.temps || null, month = (data && data.month) || o.month || new Date().toISOString().slice(0, 7);
  const [y, mo] = month.split('-').map(Number);
  const nDays = new Date(Date.UTC(y, mo, 0)).getUTCDate();
  const lim = (data && data.limits) || o.limits || { fridge: [2, 8], room: [null, 25], reserve: [null, 25], ambient: [null, 30] };
  K.frame(0, 0, W, 210, true);
  K.header(L, 9, 20);
  K.txt('RELEVÉ DES TEMPÉRATURES', W - L, 16, 15, true, GREEN, 'right');
  K.txt(`Mois de ${MONTHS_FR[mo - 1]} ${y}`, W - L, 22.5, 10.5, true, [0, 0, 0], 'right');
  K.txt(`Seuils : frigo ${lim.fridge[0]} à ${lim.fridge[1]} °C · salle max. ${lim.room[1]} °C · réserve max. ${lim.reserve[1]} °C · ambiante max. ${lim.ambient[1]} °C`, W - L, 27.5, 7.5, false, GREY, 'right');
  K.hline(L, W - L, 32, 0.5, GREEN);
  K.watermark(L, 50, 175, 125);
  // tableau : jour | 4 zones × (matin, soir) | heures | visa
  const cols = [['Jour', 15]].concat(TZ.flatMap(() => [['Matin', 13.5], ['Soir', 13.5]])).concat([['Heures', 19], ['Visa', 30]]);
  const tw = cols.reduce((a, c) => a + c[1], 0);
  const top = 36, h1 = 5, h2 = 4.4, rh = Math.min(4.3, 136 / nDays);
  K.box(L, top, 15, h1 + h2, TINT); K.txt('Jour', L + 7.5, top + 6, 6.8, true, [0, 0, 0], 'center');
  let cx = L + 15;
  TZ.forEach(([k, l]) => {
    const isF = k === 'fridge';
    K.box(cx, top, 27, h1, isF && TINT ? mixWhite(GREEN, 0.75) : TINT);
    K.txt(l + (isF ? ` (${lim.fridge[0]}-${lim.fridge[1]} °C)` : ` (max ${lim[k][1]} °C)`), cx + 13.5, top + 3.6, 6.6, true, [0, 0, 0], 'center');
    K.box(cx, top + h1, 13.5, h2, TINT); K.txt('Matin', cx + 6.75, top + h1 + 3.1, 5.8, true, GREY, 'center');
    K.box(cx + 13.5, top + h1, 13.5, h2, TINT); K.txt('Soir', cx + 20.25, top + h1 + 3.1, 5.8, true, GREY, 'center');
    cx += 27;
  });
  K.box(cx, top, 19, h1 + h2, TINT); K.txt('Heures', cx + 9.5, top + 5.2, 6.6, true, [0, 0, 0], 'center'); K.txt('matin / soir', cx + 9.5, top + 8.2, 5, false, GREY, 'center');
  K.box(cx + 19, top, 30, h1 + h2, TINT); K.txt('Visa', cx + 34, top + 6, 6.8, true, [0, 0, 0], 'center');
  const fs = Math.min(7.2, rh * 1.75);
  for (let i = 0; i < nDays; i++) {
    const yy = top + h1 + h2 + i * rh, dd = `${month}-${String(i + 1).padStart(2, '0')}`;
    const day = data ? data.days[i] : null, wd = new Date(dd + 'T12:00:00Z').getUTCDay();
    const shade = wd === 0 ? [240, 240, 240] : null;
    let x = L;
    K.box(x, yy, 15, rh, shade); K.txt(`${WD[wd]} ${String(i + 1).padStart(2, '0')}`, x + 1.5, yy + rh * 0.72, fs, wd === 0);
    x += 15;
    TZ.forEach(([k]) => {
      [day && day.morning, day && day.evening].forEach((r) => {
        const bad = r && r.alerts && r.alerts.includes(k);
        K.box(x, yy, 13.5, rh, bad ? [253, 228, 228] : shade);
        if (r && r[k] !== null && r[k] !== undefined) K.txt(dg(r[k]), x + 6.75, yy + rh * 0.72, fs, bad, bad ? RED : [0, 0, 0], 'center');
        x += 13.5;
      });
    });
    K.box(x, yy, 19, rh, shade);
    if (day && (day.morning || day.evening)) K.txt(`${day.morning ? day.morning.time : '–'} / ${day.evening ? day.evening.time : '–'}`, x + 9.5, yy + rh * 0.72, fs * 0.85, false, GREY, 'center');
    x += 19;
    K.box(x, yy, 30, rh, shade);
    if (day) { const who = [...new Set([day.morning, day.evening].filter(Boolean).map((r) => r.by))].join(', '); if (who) { K.set(fs * 0.85, false); K.txt(doc.splitTextToSize(t(who), 28.5)[0], x + 1.2, yy + rh * 0.72, fs * 0.85, false, GREY); } }
  }
  const tb = top + h1 + h2 + nDays * rh;
  K.txt('Valeurs en °C. En rouge : relevé hors des seuils (à noter avec la mesure prise dans le cahier de la chaîne du froid). Dimanche grisé.', L, tb + 4.5, 6.3, false, GREY);
  // panneau de droite : courbe du frigo, bilan, visa
  const px = L + tw + 7, pw = W - L - px;
  K.txt('Courbe du frigo', px, top + 3, 8.5, true, GREEN);
  const gx = px + 7, gy = top + 7, gw = pw - 8, gh = 52;
  const vals = data ? data.days.flatMap((d) => [d.morning, d.evening].filter(Boolean).map((r) => r.fridge)).filter((v) => v !== null && v !== undefined).map(Number) : [];
  const lo = Math.min(0, ...vals.map((v) => Math.floor(v - 1))), hi = Math.max(12, ...vals.map((v) => Math.ceil(v + 1)));
  const Y = (v) => gy + gh - ((v - lo) / (hi - lo)) * gh, X = (d) => gx + ((d - 0.5) / nDays) * gw;
  // zone de conservation (2 à 8 °C)
  doc.setFillColor(...mixWhite(GREEN, 0.86)); doc.rect(gx, Y(lim.fridge[1]), gw, Y(lim.fridge[0]) - Y(lim.fridge[1]), 'F');
  for (let v = lo; v <= hi; v += 2) { K.hline(gx, gx + gw, Y(v), 0.1, [215, 215, 215]); K.txt(String(v), gx - 1.2, Y(v) + 1, 5.4, false, GREY, 'right'); }
  [lim.fridge[0], lim.fridge[1]].forEach((v) => { doc.setDrawColor(...GREEN).setLineWidth(0.25).setLineDashPattern([1, 0.8], 0).line(gx, Y(v), gx + gw, Y(v)).setLineDashPattern([], 0); });
  for (let d = 1; d <= nDays; d += (nDays > 15 ? 5 : 2)) K.txt(String(d), X(d), gy + gh + 3.2, 5.4, false, GREY, 'center');
  K.txt(String(nDays), X(nDays), gy + gh + 3.2, 5.4, false, GREY, 'center');
  doc.setDrawColor(150, 150, 150).setLineWidth(0.2).rect(gx, gy, gw, gh, 'S');
  if (data) {
    const series = [['morning', GREEN, []], ['evening', [70, 70, 70], [1.2, 0.8]]];
    series.forEach(([slot, col, dash]) => {
      const pts = data.days.map((d, i) => (d[slot] && d[slot].fridge !== null && d[slot].fridge !== undefined ? [X(i + 1), Y(Number(d[slot].fridge)), Number(d[slot].fridge)] : null));
      doc.setDrawColor(...col).setLineWidth(0.45).setLineDashPattern(dash, 0);
      for (let i = 1; i < pts.length; i++) if (pts[i] && pts[i - 1]) doc.line(pts[i - 1][0], pts[i - 1][1], pts[i][0], pts[i][1]);
      doc.setLineDashPattern([], 0);
      pts.forEach((p) => {
        if (!p) return;
        const bad = p[2] < lim.fridge[0] || p[2] > lim.fridge[1];
        doc.setFillColor(...(bad ? RED : col)).setDrawColor(255, 255, 255).setLineWidth(0.2);
        if (slot === 'morning') doc.circle(p[0], p[1], 0.85, 'FD'); else doc.rect(p[0] - 0.8, p[1] - 0.8, 1.6, 1.6, 'FD');
      });
    });
  } else K.txt('Tracez la courbe au jour le jour.', gx + gw / 2, gy + gh / 2, 7, false, GREY, 'center');
  // légende
  let ly = gy + gh + 7.5;
  doc.setDrawColor(...GREEN).setLineWidth(0.45).line(gx, ly - 1, gx + 6, ly - 1); doc.setFillColor(...GREEN); doc.circle(gx + 3, ly - 1, 0.85, 'F'); K.txt('Matin', gx + 7.5, ly, 6.3);
  doc.setDrawColor(70, 70, 70).setLineDashPattern([1.2, 0.8], 0).line(gx + 20, ly - 1, gx + 26, ly - 1).setLineDashPattern([], 0); doc.setFillColor(70, 70, 70); doc.rect(gx + 22.2, ly - 1.8, 1.6, 1.6, 'F'); K.txt('Soir', gx + 27.5, ly, 6.3);
  doc.setFillColor(...mixWhite(GREEN, 0.86)); doc.rect(gx + 38, ly - 2.4, 5, 2.8, 'F'); K.txt(`${lim.fridge[0]} à ${lim.fridge[1]} °C`, gx + 44.5, ly, 6.3);
  doc.setFillColor(...RED); doc.circle(gx + 65, ly - 1, 0.85, 'F'); K.txt('hors seuil', gx + 66.8, ly, 6.3);
  // bilan
  ly += 7;
  K.txt('Bilan du mois', px, ly, 8.5, true, GREEN);
  const bc = [['Zone', 21], ['Min', 13], ['Max', 13], ['Moy.', 13], ['Hors seuil', pw - 60]];
  ly += 2.5; let bx = px;
  bc.forEach(([h, w]) => { K.box(bx, ly, w, 5, TINT); K.txt(h, bx + 1.3, ly + 3.5, 6.2, true); bx += w; });
  TZ.forEach(([k, l], i) => {
    const st = data && data.stats ? data.stats[k] : null, yy = ly + 5 + i * 5; bx = px;
    [l, st ? dg(st.min) : '', st ? dg(st.max) : '', st ? dg(st.avg) : '', st ? (st.n ? `${st.out} / ${st.n} relevés` : 'aucun relevé') : ''].forEach((v, j) => {
      K.box(bx, yy, bc[j][1], 5); K.txt(v, bx + 1.3, yy + 3.5, 6.3, j === 0 || (j === 4 && st && st.out > 0), j === 4 && st && st.out > 0 ? RED : [0, 0, 0]); bx += bc[j][1];
    });
  });
  ly += 5 + 4 * 5 + 5;
  if (data) { K.txt(`${data.readings} relevé(s) enregistré(s) dans IGS Pharma${data.daysWithout ? ` · ${data.daysWithout} jour(s) sans relevé` : ''}.`, px, ly, 6.3, false, GREY); ly += 4.5; }
  // visa du pharmacien
  ly += 2;
  let xx = K.label('Vérifié par :', px, ly, 7.5); K.dots(xx, px + pw, ly + 0.6);
  ly += 7; xx = K.label('Date :', px, ly, 7.5); K.dots(xx, px + 30, ly + 0.6);
  xx = K.label('Signature :', px + 34, ly, 7.5); K.dots(xx, px + pw, ly + 0.6);
  K.stamp(px + pw - 16, Math.min(ly + 11, 196), 24);
}

/**
 * Construit le PDF. opts : { kind, pages, numbers (facturier), copies (facturier : 1 original ou 2 original + double),
 *   date, by, slot, logo, stamp, watermark, logoImg, stampImg }. Renvoie le document jsPDF.
 */
async function buildUsefulDoc(opts, s) {
  const jsPDF = JsPDF;
  const o = { logo: true, watermark: true, stamp: false, ...opts };
  applyDocTheme(o.theme);
  const land = o.kind === 'facturier' || o.kind === 'temp';
  const doc = new jsPDF({ unit: 'mm', format: 'a4', orientation: land ? 'landscape' : 'portrait' });
  doc.setProperties({ title: (DOCS.find((d) => d.key === o.kind) || {}).title || 'Document', creator: 'IGS Pharma' });
  const K = kit(doc, s, o);
  const n = Math.max(1, Math.min(200, Math.floor(Number(o.pages) || 1)));
  if (o.kind === 'temp') {
    const months = (o.tempsList && o.tempsList.length ? o.tempsList : [o.temps || null]);
    months.forEach((m, i) => { if (i) doc.addPage('a4', 'landscape'); tempPage(doc, s, { ...o, temps: m }, K); });
  } else if (land) {
    // une facture par numéro ; avec le double, l'original et sa copie côte à côte sur la même page
    const nums = (o.numbers && o.numbers.length ? o.numbers : ['']);
    const slips = Number(o.copies) === 2 ? nums.flatMap((no) => [{ no, label: 'ORIGINAL' }, { no, label: 'DOUBLE' }]) : nums.map((no) => ({ no, label: '' }));
    for (let i = 0; i < slips.length; i += 2) { if (i) doc.addPage('a4', 'landscape'); facturierPage(doc, s, o, K, [slips[i], slips[i + 1]]); }
  } else {
    for (let p = 0; p < n; p++) {
      if (p) doc.addPage('a4', 'portrait');
      if (o.kind === 'coupure') coupurePage(doc, s, o, K);
      else CELLS.forEach((c) => (o.kind === 'suivi' ? suiviCell : conseilCell)(doc, s, o, K, c));
    }
  }
  return signPdf(doc);
}
const docFileName = (kind, o = {}) => ({ coupure: 'Cahier_de_coupure', facturier: 'Facturier', conseil: 'Notes_de_conseil_patient', suivi: 'Fiches_de_suivi_patient', temp: 'Releve_temperatures' + (o.month ? '_' + o.month : '') }[kind] || 'Document') + (o.numbers && o.numbers.length ? `_${o.numbers[0]}_a_${o.numbers[o.numbers.length - 1]}` : '') + '.pdf';

/* ---------- attestations RH (travail, stage, certificat de travail) ---------- */
const ATT_TITLES = { travail: 'ATTESTATION DE TRAVAIL', stage: 'ATTESTATION DE STAGE', certificat: 'CERTIFICAT DE TRAVAIL' };
const dfr = (x) => (x ? String(x).slice(0, 10).split('-').reverse().join('/') : '…………');
/** Phrases de l'attestation, accordées selon le sexe indiqué sur la fiche. */
function attestationText(a) {
  const D = a.Data || a, p = D.person || {}, j = D.job || {}, st = D.stage || {}, er = D.employer || {}, sg = D.signer || {};
  const F = p.gender === 'F', M = p.gender === 'M', g = (f, m, x) => (F ? f : M ? m : x);
  const civ = g('Madame', 'Monsieur', 'M./Mme'), ne = g('née', 'né', 'né(e)');
  const who = `${civ} ${String(p.name || '').toUpperCase()}${p.birthDate ? `, ${ne} le ${dfr(p.birthDate)}${p.birthPlace ? ' à ' + p.birthPlace : ''}` : ''}${p.idNumber ? `, titulaire de la pièce d'identité n° ${p.idNumber}` : ''}`;
  const me = `Je soussigné(e), ${sg.name || er.owner || '……………………'}, ${sg.title || 'pharmacien titulaire'} de ${er.name || 'la pharmacie'}${er.address ? ', ' + er.address : ''}`;
  const job = `${j.position || '…………'}${j.category ? ', catégorie ' + j.category : ''}`;
  const P = [];
  const type = a.Type || D.type;
  if (type === 'stage') {
    P.push(`${me}, atteste que ${who}${st.school ? `, ${g('étudiante', 'étudiant', 'étudiant(e)')} à ${st.school}${st.level ? ' (' + st.level + ')' : ''}` : ''}, a effectué un stage dans notre officine du ${dfr(j.startDate)} au ${dfr(j.endDate)}${j.department ? ', au sein du service ' + j.department : ''}${st.tutor ? ', sous la responsabilité de ' + st.tutor : ''}.`);
    if (st.missions) P.push(`Au cours de ce stage, ${g('elle', 'il', 'il/elle')} a participé aux activités suivantes : ${st.missions}.`.replace(/\.\.$/, '.'));
    if (st.appraisal) P.push(`Appréciation : ${st.appraisal}`);
    P.push(`La présente attestation lui est délivrée ${D.purpose ? 'pour ' + D.purpose : 'pour servir et valoir ce que de droit'}.`);
  } else if (type === 'certificat') {
    P.push(`${me}, certifie que ${who}, a été ${g('employée', 'employé', 'employé(e)')} dans notre établissement du ${dfr(j.startDate)} au ${dfr(j.endDate)}, en qualité de ${job}.`);
    P.push('En foi de quoi, le présent certificat lui est délivré pour servir et valoir ce que de droit.');
  } else {
    const still = D.stillEmployed !== false && !j.endDate;
    P.push(`${me}, atteste que ${who}, ${still ? `est ${g('employée', 'employé', 'employé(e)')} dans notre établissement depuis le ${dfr(j.startDate)}` : `a été ${g('employée', 'employé', 'employé(e)')} dans notre établissement du ${dfr(j.startDate)} au ${dfr(j.endDate)}`}, en qualité de ${job}${j.contractType && !/prestation/i.test(j.contractType) ? `, sous contrat ${j.contractType}` : ''}${p.matricule ? ' (matricule ' + p.matricule + ')' : ''}.`);
    P.push(`La présente attestation lui est délivrée à sa demande${D.purpose ? ' pour ' + D.purpose : ''}, pour servir et valoir ce que de droit.`);
  }
  return P;
}
/** PDF A4 de l'attestation, avec logo, cachet et logo en filigrane au choix. */
async function buildAttestation(a, opts, s) {
  const jsPDF = JsPDF;
  const o = { logo: true, watermark: true, stamp: true, ...opts };
  applyDocTheme(o.theme);
  const doc = new jsPDF({ unit: 'mm', format: 'a4', orientation: 'portrait' });
  const D = a.Data || a, er = D.employer || {}, sg = D.signer || {}, type = a.Type || D.type;
  doc.setProperties({ title: (ATT_TITLES[type] || 'Attestation') + ' ' + (a.No || ''), creator: 'IGS Pharma' });
  const K = kit(doc, { ...s, BusinessName: er.name || s.BusinessName, Address: er.address || s.Address, Phone: er.phone || s.Phone }, o);
  const L = 22, R = 188;
  const n = Math.max(1, Math.min(20, Math.floor(Number(o.copies)) || 1));
  for (let c = 0; c < n; c++) {
  if (c) doc.addPage('a4', 'portrait');
  K.frame(0, 0, 210, 297, true);
  K.watermark(L, 70, R - L, 170);
  K.header(L, 14);
  const ids = [er.ninea ? 'NINEA ' + er.ninea : '', er.rccm ? 'RCCM ' + er.rccm : ''].filter(Boolean);
  ids.forEach((x, i) => K.txt(x, R, 20 + i * 4, 7.5, false, GREY, 'right'));
  K.hline(L, R, 40, 0.5, GREEN);
  if (a.No) K.txt('N° ' + a.No, R, 47, 9, true, GREY, 'right');
  if (a.Status === 'Annulée') { doc.setGState(new doc.GState({ opacity: 0.18 })); K.txt('ANNULÉE', 105, 160, 70, true, [176, 74, 90], 'center'); doc.setGState(new doc.GState({ opacity: 1 })); }
  K.txt(ATT_TITLES[type] || 'ATTESTATION', 105, 66, 19, true, GREEN, 'center');
  if (type === 'certificat') K.txt('Article 140 du Code du travail', 105, 72, 9, false, GREY, 'center');
  let y = type === 'certificat' ? 88 : 84;
  doc.setFont('times', 'normal').setFontSize(12.5).setTextColor(17, 17, 17);
  attestationText(a).forEach((para) => {
    const lines = doc.splitTextToSize(t(para), R - L);
    lines.forEach((ln) => { doc.text(ln, L, y); y += 6.4; });
    y += 4;
  });
  y += 4;
  doc.setFont('times', 'normal').setFontSize(12.5).setTextColor(17, 17, 17);
  doc.text(t(`Fait à ${er.city || 'Dakar'}, le ${dfr(D.issuedOn)}.`), R, y, { align: 'right' });
  y += 12;
  K.txt(sg.title ? sg.title.charAt(0).toUpperCase() + sg.title.slice(1) : 'Le Pharmacien titulaire', 150, y, 10.5, true, [0, 0, 0], 'center');
  K.txt(sg.name || er.owner || '', 150, y + 5.5, 10, false, [0, 0, 0], 'center');
  K.txt('(cachet et signature)', 150, y + 10.5, 7.5, false, GREY, 'center');
  K.stamp(150, y + 30, 34);
  K.hline(L, R, 276, 0.3, GREEN);
  K.txt(`${ATT_TITLES[type] ? ATT_TITLES[type].charAt(0) + ATT_TITLES[type].slice(1).toLowerCase() : 'Attestation'}${a.No ? ' n° ' + a.No : ''} : authenticité vérifiable auprès de ${er.name || 'la pharmacie'}${er.phone ? ' (' + er.phone + ')' : ''}.`, 105, 281, 7, false, GREY, 'center');
  if (type === 'certificat') K.txt('Certificat exempt de droits de timbre et d\'enregistrement (art. 140).', 105, 285, 7, false, GREY, 'center');
  }
  return signPdf(doc);
}
const attestationFileName = (a) => `${{ travail: 'Attestation_de_travail', stage: 'Attestation_de_stage', certificat: 'Certificat_de_travail' }[a.Type] || 'Attestation'}_${String((a.Data && a.Data.person && a.Data.person.name) || '').replace(/[^\p{L}\p{N}]+/gu, '_')}${a.No ? '_' + a.No : ''}.pdf`;

/* ---------- résumé financier du mois ou de l'année (A4 portrait, + détail mensuel pour l'année) ---------- */
const fF = (v) => `${Math.round(Number(v) || 0).toLocaleString('fr-FR').replace(/[  ]/g, ' ')} F`;
const fP = (v) => `${String(Math.round((Number(v) || 0) * 100) / 100).replace('.', ',')} %`;
const fD = (d) => String(d || '').split('-').reverse().join('/');
const evoTxt = (a, b) => (b > 0 ? `${a >= b ? '+' : ''}${String(Math.round(((a - b) / b) * 1000) / 10).replace('.', ',')} %` : '—');
// ---- courbes (une seule échelle par graphique, légende dès 2 séries, quadrillage discret) ----
const fShort = (v) => { const a = Math.abs(v); return a >= 1e6 ? `${String(Math.round(v / 1e5) / 10).replace('.', ',')} M` : a >= 1e3 ? `${Math.round(v / 1e3)} k` : String(Math.round(v)); };
function niceStep(range, n) { const raw = range / n || 1, p = Math.pow(10, Math.floor(Math.log10(raw))); return [1, 2, 2.5, 5, 10].map((k) => k * p).find((v) => v >= raw); }
function lineChart(doc, K, c) {
  const { x, y, w, h } = c, n = c.labels.length, GRY = [110, 110, 110];
  K.txt(c.title, x, y, 8.3, true, GREEN);
  if (c.sub) K.txt(c.sub, x, y + 3.8, 6.2, false, GREY);
  // légende (2 séries ou plus)
  if (c.series.length > 1) {
    let lx = x + w;
    [...c.series].reverse().forEach((sr) => {
      const tw = doc.setFont('helvetica', 'normal').setFontSize(6.3).getTextWidth(t(sr.name));
      lx -= tw; K.txt(sr.name, lx, y, 6.3, false, [60, 60, 60]);
      lx -= 8; doc.setDrawColor(...sr.color).setLineWidth(sr.width || 0.5).setLineDashPattern(sr.dash || [], 0).line(lx, y - 1.1, lx + 6, y - 1.1).setLineDashPattern([], 0);
      if (sr.mk) mark(doc, sr.mk, lx + 3, y - 1.1, sr.color, 0.75);
      lx -= 4;
    });
  }
  const gx = x + 13, gy = y + (c.sub ? 7 : 4.5), gw = w - 14, gh = h - (c.sub ? 13 : 10.5);
  const vals = c.series.flatMap((sr) => sr.vals).filter((v) => v !== null && v !== undefined && Number.isFinite(v));
  let lo = Math.min(0, ...vals), hi = Math.max(c.minTop || 1, ...vals);
  if (c.band) hi = Math.max(hi, c.band[1]);
  const step = niceStep(hi - lo, 4);
  lo = Math.floor(lo / step) * step; hi = Math.ceil(hi / step) * step;
  const Y = (v) => gy + gh - ((v - lo) / (hi - lo || 1)) * gh, X = (i) => gx + (n === 1 ? gw / 2 : (i / (n - 1)) * gw);
  for (let v = lo; v <= hi + step / 2; v += step) { K.hline(gx, gx + gw, Y(v), 0.12, [222, 222, 222]); K.txt((c.fmtY || fShort)(v), gx - 1.5, Y(v) + 1, 5.6, false, GREY, 'right'); }
  if (lo < 0) K.hline(gx, gx + gw, Y(0), 0.25, [150, 150, 150]);
  K.hline(gx, gx + gw, gy + gh, 0.3, [140, 140, 140]);
  // étiquettes de l'axe horizontal (une sur k pour rester lisible)
  const every = c.every || (n > 20 ? 5 : n > 12 ? 2 : 1);
  c.labels.forEach((l, i) => { if (i % every === 0 || i === n - 1) K.txt(l, X(i), gy + gh + 3.6, 5.6, false, GREY, 'center'); });
  // référence (moyenne) en pointillé fin, étiquetée
  if (c.ref !== undefined && c.ref !== null) {
    doc.setDrawColor(...GRY).setLineWidth(0.2).setLineDashPattern([0.6, 0.8], 0).line(gx, Y(c.ref), gx + gw, Y(c.ref)).setLineDashPattern([], 0);
    K.txt(`${c.refLabel || 'moyenne'} ${(c.fmtV || fShort)(c.ref)}`, gx + gw - 0.5, Y(c.ref) - 1, 5.6, false, GRY, 'right');
  }
  // séries : les secondaires d'abord, la principale par-dessus
  [...c.series].reverse().forEach((sr) => {
    doc.setDrawColor(...sr.color).setLineWidth(sr.width || 0.5).setLineDashPattern(sr.dash || [], 0);
    for (let i = 1; i < n; i++) { const a = sr.vals[i - 1], b = sr.vals[i]; if (a !== null && a !== undefined && b !== null && b !== undefined) doc.line(X(i - 1), Y(a), X(i), Y(b)); }
    doc.setLineDashPattern([], 0);
    if (sr.mk) sr.vals.forEach((v, i) => { if (v !== null && v !== undefined && (n <= 16 || sr.main)) mark(doc, sr.mk, X(i), Y(v), sr.color, n > 16 ? 0.55 : 0.75); });
  });
  // dernière valeur de la série principale, écrite au bout de la courbe
  const main = c.series[0], li = main.vals.map((v, i) => (v === null || v === undefined ? -1 : i)).filter((i) => i >= 0).pop();
  if (c.endLabel !== false && li !== undefined && li >= 0) K.txt((c.fmtV || fShort)(main.vals[li]), Math.min(X(li) + 1.5, gx + gw), Y(main.vals[li]) - 1.6, 6, true, main.color, X(li) > gx + gw - 8 ? 'right' : undefined);
}
function mark(doc, kind, x, y, col, r) {
  doc.setFillColor(...col).setDrawColor(255, 255, 255).setLineWidth(0.2);
  if (kind === 's') doc.rect(x - r, y - r, r * 2, r * 2, 'FD'); else doc.circle(x, y, r, 'FD');
}
const cumul = (a) => { let s = 0; return a.map((v) => (v === null || v === undefined ? null : (s += v))); };
const avgOf = (a) => { const v = a.filter((x) => x !== null && x !== undefined); return v.length ? v.reduce((p, q) => p + q, 0) / v.length : null; };
function finSummaryPages(doc, s, o, K, r) {
  const L = 12, R = 198, W = R - L;
  const BLUE = GREEN, RED2 = [196, 32, 38];
  const pageTop = () => {
    K.frame(0, 0, 210, 297, true);
    K.watermark(L, 70, W, 180);
    K.header(L, 9, 20);
    K.txt('RÉSUMÉ FINANCIER', R, 15, 15, true, GREEN, 'right');
    K.txt(r.period.kind === 'year' ? `Année ${r.period.key}` : r.period.kind === 'month' ? `Mois de ${r.period.label}` : r.period.label, R, 21.5, 10.5, true, [0, 0, 0], 'right');
    K.txt(`Du ${fD(r.from)} au ${fD(r.partial ? r.partial.until : r.to)}${r.partial ? ' (période en cours)' : ''}`, R, 26.5, 8, false, GREY, 'right');
    K.hline(L, R, 31, 0.5, GREEN);
  };
  const band = (y, title) => { doc.setFillColor(...(TINT || [238, 238, 238])); doc.rect(L, y, W, 6, 'F'); K.txt(title, L + W / 2, y + 4.2, 8, true, GREEN, 'center'); return y + 9.5; };
  // grille « libellé : valeur », n colonnes
  const grid = (y, rows, n = 4, opts = {}) => {
    const cw = W / n;
    rows.forEach((it, i) => {
      const cx = L + (i % n) * cw, cy = y + Math.floor(i / n) * 6;
      K.txt(it[0] + ' :', cx + 1.5, cy, 7.3, true);
      K.txt(fF(it[1]), cx + cw - 3, cy, 7.3, true, it[2] || (opts.neg && it[1] ? RED2 : [0, 0, 0]), 'right');
    });
    return y + Math.ceil(rows.length / n) * 6;
  };
  const footer = (pg, of) => {
    K.txt(`Édité le ${fD(String(r.generatedAt).slice(0, 10))} à ${String(r.generatedAt).slice(11, 16)} · IGS Pharma`, L, 290, 6.5, false, GREY);
    K.txt(`${pg}/${of}`, R, 290, 6.5, false, GREY, 'right');
  };
  const pages = r.months ? 3 : r.daily ? 2 : 1;
  pageTop();
  let y = 36;
  // CA global
  y = band(y, 'CA GLOBAL');
  const cols = [['CA TOTAL HT', r.ca.ht], ['CA EXONÉRÉ', r.ca.exempt], ['CA TAXABLE HT', r.ca.taxableHt], ['TVA', r.ca.tva], ['CA TOTAL TTC', r.ca.ttc], ['CA COMPTANT', r.ca.cash], ['CA DIFFÉRÉ', r.ca.deferred]];
  const cw = W / 7;
  cols.forEach(([l, v], i) => {
    const x = L + i * cw, hl = i === 4;
    K.box(x, y, cw, 6, hl && TINT ? mixWhite(GREEN, 0.7) : TINT); K.txt(l, x + cw / 2, y + 4, 6.4, true, [0, 0, 0], 'center');
    K.box(x, y + 6, cw, 7); K.txt(fF(v), x + cw / 2, y + 11, 7.8, true, hl ? GREEN : [0, 0, 0], 'center');
  });
  y += 19;
  const kv = (x, yy, l, v, color, w = 62) => { K.txt(l, x, yy, 7.3, true); K.txt(v, x + w, yy, 7.3, true, color || [0, 0, 0], 'right'); };
  kv(L + 1.5, y, 'Valeur achat des dispensations :', fF(r.margin.cogs));
  kv(L + 68, y, 'Marge brute :', fF(r.margin.gross), BLUE, 44); K.txt(fP(r.margin.grossPct), L + 125, y, 7.3, true, BLUE, 'right');
  kv(L + 132, y, 'Marge nette :', fF(r.margin.net), BLUE, 40); K.txt(fP(r.margin.netPct), R - 1, y, 7.3, true, BLUE, 'right');
  y += 6.5;
  kv(L + 1.5, y, 'Dispensations comptant :', String(r.counts.cash)); kv(L + 68, y, 'Dispensations assurance :', String(r.counts.insurance), null, 57); kv(L + 132, y, 'Dispensations à crédit :', String(r.counts.credit), null, 53);
  y += 6.5;
  kv(L + 1.5, y, 'Panier moyen :', fF(r.counts.basket)); kv(L + 68, y, 'Total des remises :', r.discounts ? '-' + fF(r.discounts) : fF(0), r.discounts ? RED2 : null, 57); kv(L + 132, y, 'Nombre de dispensations :', String(r.counts.bills), null, 53);
  if (r.compare) {
    y += 6.5;
    const parts = [];
    if (r.compare.previous) parts.push(`${evoTxt(r.ca.ttc, r.compare.previous.ttc)} vs ${r.compare.previous.label} (${fF(r.compare.previous.ttc)})`);
    if (r.compare.lastYear) parts.push(`${evoTxt(r.ca.ttc, r.compare.lastYear.ttc)} vs ${r.compare.lastYear.label} (${fF(r.compare.lastYear.ttc)})`);
    K.txt('Évolution du CA TTC : ' + parts.join(' · '), L + 1.5, y, 7, false, GREY);
  }
  if (r.margin.linesWithoutCost) { y += 5; K.txt(`⚠ ${r.margin.linesWithoutCost} ligne(s) vendue(s) sans prix d'achat : marges surestimées.`.replace('⚠ ', '! '), L + 1.5, y, 6.6, false, RED2); }
  y += 6;
  // modes de règlement
  y = band(y, 'CA PAR MODE DE RÈGLEMENT');
  y = grid(y, r.byMode.map((m) => [m.mode, m.amount])) + 1;
  // règlements différés
  y = band(y, 'RÈGLEMENTS DIFFÉRÉS (crédits clients et organismes payés)');
  y = grid(y, r.settlements.map((m) => [m.mode === 'Organismes (tiers payant)' ? 'Organismes' : m.mode, m.amount]));
  kv(L + 1.5, y, 'Total des règlements :', fF(r.settlementsTotal), BLUE);
  kv(L + 100, y, 'Trésorerie :', fF(r.treasury), BLUE, 60);
  y += 3;
  K.txt('Trésorerie = CA comptant + règlements différés + autres encaissements − décaissements − fournisseurs payés', L + 1.5, y + 2.6, 5.8, false, GREY);
  y += 7;
  // décaissements
  y = band(y, 'DÉCAISSEMENTS');
  y = grid(y, r.outflows.map((m) => [m.mode, m.amount ? -m.amount : 0]), 4, { neg: true });
  kv(L + 1.5, y, 'Total décaissements :', r.outflowsTotal ? '-' + fF(r.outflowsTotal) : fF(0), r.outflowsTotal ? RED2 : null);
  if (r.expByCat && r.expByCat.length) { const tx = 'dont ' + r.expByCat.slice(0, 6).map((c) => `${c.cat} ${fF(c.amount)}`).join(' · '); K.txt(doc.splitTextToSize(t(tx), 118)[0], L + 72, y, 6.4, false, GREY); }
  y += 7;
  // encaissements
  y = band(y, 'ENCAISSEMENTS (hors dispensations : recettes diverses, acomptes clients)');
  y = grid(y, r.inflows.map((m) => [m.mode, m.amount]));
  kv(L + 1.5, y, 'Total autres encaissements :', fF(r.inflowsTotal), BLUE);
  y += 7;
  // réceptions
  y = band(y, 'RÉCEPTIONS DE COMMANDE');
  const rc = [['', 34], ['TOTAL HT', 38], ['TOTAL TVA', 38], ['TOTAL TTC', 38]];
  let x = L + 18;
  rc.forEach(([h, w], i) => { if (i) { K.box(x, y, w, 6, TINT); K.txt(h, x + w / 2, y + 4.1, 6.8, true, [0, 0, 0], 'center'); } x += w; });
  [['Réceptions :', r.receptions.rec], ['Réclamations :', r.receptions.claims], ['Total BL :', r.receptions.net]].forEach(([l, v], i) => {
    const yy = y + 6 + i * 6; x = L + 18;
    K.box(x, yy, 34, 6); K.txt(l, x + 1.5, yy + 4.1, 7, true);
    x += 34;
    ['ht', 'tva', 'ttc'].forEach((k) => { K.box(x, yy, 38, 6); K.txt(fF(v[k]), x + 38 / 2, yy + 4.1, 7.2, i === 2, i === 1 && v[k] ? RED2 : [0, 0, 0], 'center'); x += 38; });
  });
  y += 6 + 18 + 6;
  kv(L + 30, y, 'Nombre de réceptions :', String(r.receptions.count), null, 50);
  kv(L + 100, y, 'Réglé aux fournisseurs :', fF(r.receptions.supplierPaid), null, 60);
  // visa
  y = Math.max(y + 12, 262);
  let xx = K.label('Arrêté par :', L, y, 7.5); K.dots(xx, L + 80, y + 0.6);
  xx = K.label('Signature :', L + 100, y, 7.5); K.dots(xx, R, y + 0.6);
  K.stamp(R - 22, y + 10, 26);
  footer(1, pages);
  const S1 = GREEN, S2 = [80, 80, 80], S3 = [165, 165, 165];
  // ===== page 2 (mois) : courbes jour par jour =====
  if (r.daily && !r.months) {
    doc.addPage('a4', 'portrait');
    pageTop();
    y = band(36, `COURBES DU MOIS : ${r.period.label.toUpperCase()}`);
    const d = r.daily, nD = Math.max(d.cur.length, d.previous.length, d.lastYear.length);
    const labels = Array.from({ length: nD }, (_, i) => String(i + 1));
    const pad = (a, f) => Array.from({ length: nD }, (_, i) => (a[i] ? f(a[i]) : null));
    const cur = pad(d.cur, (x) => x.ttc), prv = pad(d.previous, (x) => x.ttc), lyv = pad(d.lastYear, (x) => x.ttc);
    const sCur = { name: r.period.label, vals: cur, color: S1, mk: 'o', main: true, width: 0.6 };
    const sPrv = { name: d.previousLabel, vals: prv, color: S2, dash: [1.4, 0.9], width: 0.4 };
    const sLy = { name: d.lastYearLabel, vals: lyv, color: S3, dash: [0.5, 0.7], width: 0.4 };
    lineChart(doc, K, { x: L, y: y + 1, w: W, h: 62, title: 'CA TTC jour par jour', sub: 'comparé au mois précédent et au même mois de l\'année précédente', labels, series: [sCur, sPrv, sLy], ref: avgOf(cur), refLabel: 'moyenne/jour', endLabel: false });
    y += 70;
    lineChart(doc, K, { x: L, y: y + 1, w: W, h: 62, title: 'CA TTC cumulé depuis le 1er du mois', sub: 'où en est le mois par rapport aux mêmes jours des périodes de comparaison', labels, series: [{ ...sCur, vals: cumul(cur) }, { ...sPrv, vals: cumul(prv) }, { ...sLy, vals: cumul(lyv) }] });
    y += 70;
    const half = (W - 8) / 2;
    const net = pad(d.cur, (x) => x.net), bills = pad(d.cur, (x) => x.bills);
    lineChart(doc, K, { x: L, y: y + 1, w: half, h: 60, title: 'Marge nette jour par jour', sub: 'CA HT − valeur d\'achat des produits vendus', labels, series: [{ name: 'Marge nette', vals: net, color: S1, mk: 'o', main: true, width: 0.6 }], ref: avgOf(net), refLabel: 'moy.', endLabel: false, every: 5 });
    lineChart(doc, K, { x: L + half + 8, y: y + 1, w: half, h: 60, title: 'Nombre de dispensations par jour', sub: `panier moyen du mois : ${fF(r.counts.basket)}`, labels, series: [{ name: 'Dispensations', vals: bills, color: S1, mk: 'o', main: true, width: 0.6 }], fmtY: (v) => String(Math.round(v)), fmtV: (v) => String(Math.round(v)), ref: avgOf(bills), refLabel: 'moy.', minTop: 5, endLabel: false, every: 5 });
    y += 68;
    K.txt('Jours sans dispensation à 0 ; jours à venir (mois en cours) sans point. Le trait plein est le mois du résumé.', L, y, 6.2, false, GREY);
    footer(2, pages);
    return;
  }
  if (!r.months) return;
  // ===== page 2 (année) : courbes mois par mois =====
  doc.addPage('a4', 'portrait');
  pageTop();
  y = band(36, `COURBES DE L'ANNÉE ${r.period.key}`);
  {
    const MA = ['janv.', 'févr.', 'mars', 'avr.', 'mai', 'juin', 'juil.', 'août', 'sept.', 'oct.', 'nov.', 'déc.'];
    const ms = r.months, cur = ms.map((m) => (m.open ? null : m.ttc)), lyv = ms.map((m) => m.lastYear || 0), yN = r.period.key, yP = String(Number(yN) - 1);
    const sN = { name: yN, vals: cur, color: S1, mk: 'o', main: true, width: 0.6 }, sP = { name: yP, vals: lyv, color: S2, dash: [1.4, 0.9], mk: 's', width: 0.4 };
    lineChart(doc, K, { x: L, y: y + 1, w: W, h: 62, title: 'CA TTC mois par mois', sub: `${yN} comparé à ${yP}`, labels: MA, series: [sN, sP], ref: avgOf(cur.filter((v) => v)), refLabel: 'moyenne/mois', endLabel: false });
    y += 70;
    lineChart(doc, K, { x: L, y: y + 1, w: W, h: 62, title: 'CA TTC cumulé depuis janvier', sub: `total ${yN} : ${fF(r.ca.ttc)} · ${r.compare.lastYear.label} : ${fF(r.compare.lastYear.ttc)} (${evoTxt(r.ca.ttc, r.compare.lastYear.ttc)})`, labels: MA, series: [{ ...sN, vals: cumul(cur) }, { ...sP, vals: cumul(lyv) }] });
    y += 70;
    const half = (W - 8) / 2;
    const pc = ms.map((m) => (m.open || !m.ttc ? null : m.netPct)), lpc = ms.map((m) => (m.lastYear ? m.lyNetPct : null));
    lineChart(doc, K, { x: L, y: y + 1, w: half, h: 60, title: 'Marge nette en % du CA TTC', labels: MA, series: [{ ...sN, vals: pc }, { ...sP, vals: lpc }], fmtY: (v) => `${Math.round(v)} %`, fmtV: (v) => fP(v), every: 2, endLabel: false });
    lineChart(doc, K, { x: L + half + 8, y: y + 1, w: half, h: 60, title: 'Dispensations et achats (TTC)', labels: MA, series: [{ name: 'CA TTC', vals: cur, color: S1, mk: 'o', main: true, width: 0.6 }, { name: 'Achats BL', vals: ms.map((m) => (m.open ? null : m.purchases)), color: S2, dash: [1.4, 0.9], mk: 's', width: 0.4 }], every: 2, endLabel: false });
    y += 68;
    if (r.bestMonth) K.txt(`Meilleur mois : ${r.bestMonth.label} (${fF(r.bestMonth.ttc)}). Le trait plein est l'année du résumé, le pointillé l'année précédente${ms.some((m) => m.open && !m.future) ? ' ; le mois en cours n\'est pas tracé (incomplet)' : ''}.`, L, y, 6.2, false, GREY);
  }
  footer(2, pages);
  // ===== page 3 (année) : détail mensuel =====
  doc.addPage('a4', 'portrait');
  pageTop();
  y = 36;
  y = band(y, `DÉTAIL MOIS PAR MOIS ${r.period.key}`);
  const yP = String(Number(r.period.key) - 1);
  const mc = [['Mois', 19], ['CA TTC', 21], ['CA TTC ' + yP, 21], ['Évol.', 13], ['CA HT', 19], ['TVA', 13], ['Achat dispensations', 19], ['Marge nette', 19], ['Marge %', 12], ['Dispensations', 11], ['Achats BL', 19]];
  const tw = mc.reduce((a, c) => a + c[1], 0), x0 = L + (W - tw) / 2;
  x = x0; mc.forEach(([h, w]) => { K.box(x, y, w, 7, TINT); K.txt(h, x + w / 2, y + 4.6, 6, true, [0, 0, 0], 'center'); x += w; });
  const lyTot = r.months.reduce((a, m) => a + (m.lastYear || 0), 0);
  const rowsM = r.months.map((m) => [m.label.charAt(0).toUpperCase() + m.label.slice(1), m.future ? '' : fF(m.ttc), fF(m.lastYear || 0), m.future ? '' : evoTxt(m.ttc, m.lastYear || 0), m.future ? '' : fF(m.ht), m.future ? '' : fF(m.tva), m.future ? '' : fF(m.cogs), m.future ? '' : fF(m.net), m.ttc ? fP(m.netPct) : '', m.bills ? String(m.bills) : '', m.future ? '' : fF(m.purchases)]);
  rowsM.push(['TOTAL', fF(r.ca.ttc), fF(lyTot), evoTxt(r.ca.ttc, lyTot), fF(r.ca.ht), fF(r.ca.tva), fF(r.margin.cogs), fF(r.margin.net), fP(r.margin.netPct), String(r.counts.bills), fF(r.receptions.net.ttc)]);
  const best = r.bestMonth ? r.bestMonth.month : '';
  rowsM.forEach((row, i) => {
    const yy = y + 7 + i * 7, total = i === rowsM.length - 1, isBest = !total && r.months[i].month === best; x = x0;
    row.forEach((v, j) => {
      K.box(x, yy, mc[j][1], 7, total ? TINT : (isBest && j === 1 ? mixWhite(GREEN, 0.85) : null));
      const neg = j === 3 && String(v).startsWith('-');
      K.txt(v, j ? x + mc[j][1] - 1.3 : x + 1.5, yy + 4.6, 6.3, total || j === 0 || (isBest && j === 1), neg ? [196, 32, 38] : j === 2 ? GREY : [0, 0, 0], j ? 'right' : undefined);
      x += mc[j][1];
    });
  });
  y += 7 + rowsM.length * 7 + 6;
  if (r.bestMonth) { K.txt(`Meilleur mois : ${r.bestMonth.label} (${fF(r.bestMonth.ttc)}), surligné.`, L, y, 6.8, true, GREEN); y += 5; }
  K.txt('Marge nette = CA HT − valeur d\'achat des produits vendus ; marges en % du CA TTC (comme le résumé du mois). Achats BL = réceptions TTC − réclamations.', L, y, 6.2, false, GREY);
  y += 4.5;
  K.txt('Évol. = CA TTC du mois comparé au même mois de l\'année précédente.', L, y, 6.2, false, GREY);
  y = Math.max(y + 14, 250);
  let xa = K.label('Arrêté par :', L, y, 7.5); K.dots(xa, L + 80, y + 0.6);
  xa = K.label('Signature :', L + 100, y, 7.5); K.dots(xa, R, y + 0.6);
  K.stamp(R - 22, y + 10, 26);
  footer(3, pages);
}
/** Résumé financier en PDF : r = réponse de GET /finance/summary ; opts : logo, stamp, watermark, logoImg, stampImg, theme. */
async function buildFinancialSummary(r, opts, s) {
  const jsPDF = JsPDF;
  const o = { logo: true, watermark: true, stamp: true, ...opts };
  applyDocTheme(o.theme);
  const doc = new jsPDF({ unit: 'mm', format: 'a4', orientation: 'portrait' });
  doc.setProperties({ title: `Résumé financier ${r.period.label}`, creator: 'IGS Pharma' });
  finSummaryPages(doc, s, o, kit(doc, s, o), r);
  return signPdf(doc);
}
const finSummaryFileName = (r) => `Resume_financier_${r.period.kind === 'year' ? r.period.key : r.period.key.replace('-', '_')}.pdf`;


export { DOCS, DOC_THEMES, buildUsefulDoc, docFileName, buildAttestation, attestationFileName, loadImage };
