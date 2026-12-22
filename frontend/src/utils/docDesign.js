// Format des documents de la pharmacie (Administration › Format des documents) : modèle d'en-tête, couleurs, textes et
// éléments affichés, réglés une fois par le titulaire et repris par toutes les factures, proformas et rapports.
// Le serveur garde le même réglage (office_documents, kind « docdesign ») et l'applique à ses propres PDF.

export const DESIGN_KINDS = [
  { k: 'invoice', label: 'Factures', hint: 'Factures de vente, factures manuelles, avoirs, bons de livraison et factures tiers payant.' },
  { k: 'quote', label: 'Proformas', hint: 'Factures proforma et devis.' },
  { k: 'report', label: 'Rapports', hint: 'Rapports, listes, relevés, bordereaux, bons de commande, plannings et bulletins.' }
];
export const DESIGN_MODELS = [
  { k: 'igs', label: 'Bandeaux', hint: 'Bandes de couleur en haut et en bas' },
  { k: 'classique', label: 'Classique', hint: 'En-tête souligné d\'un trait épais' },
  { k: 'moderne', label: 'Moderne', hint: 'En-tête sur fond de couleur' },
  { k: 'epure', label: 'Épuré', hint: 'Sans fond de couleur, économise l\'encre' }
];
/** Éléments à afficher ou non, par type de document. */
export const DESIGN_SHOW = {
  invoice: [['logo', 'Logo'], ['watermark', 'Filigrane'], ['qr', 'QR code'], ['stamp', 'Signature et cachet'], ['words', 'Somme en lettres'], ['lots', 'Lots et péremptions']],
  quote: [['logo', 'Logo'], ['watermark', 'Filigrane'], ['qr', 'QR code'], ['stamp', 'Signature et cachet'], ['words', 'Somme en lettres']],
  report: [['logo', 'Logo'], ['stamp', 'Signature et cachet']]
};
const HEX = /^#[0-9a-f]{6}$/i;
const NAVY = '#1B475D';

/** Réglage d'un type de document jamais personnalisé : présentation d'origine de l'application. */
export function designDefaults(kind, s = {}) {
  const report = kind === 'report';
  return {
    model: report ? 'epure' : 'igs', c1: report ? NAVY : HEX.test(s.DocumentColor || '') ? s.DocumentColor : '#14B8A6', c2: report ? NAVY : '#1B3A5C',
    title: '', tagline: '', lines: '', terms: '', footer: '', orientation: 'auto',
    show: { logo: true, watermark: true, qr: true, stamp: true, words: true, lots: true }
  };
}

/** Réglage appliqué à un type de document ('invoice', 'quote' ou 'report') ; custom = réglé par la pharmacie. */
export function designOf(s, kind) {
  const base = designDefaults(kind, s || {});
  const d = s && s.DocDesign && s.DocDesign[kind];
  if (!d || typeof d !== 'object') return { ...base, kind, custom: false, lineList: [] };
  return {
    ...base, ...d, kind, custom: true,
    model: DESIGN_MODELS.some((x) => x.k === d.model) ? d.model : base.model,
    c1: HEX.test(d.c1 || '') ? d.c1 : base.c1, c2: HEX.test(d.c2 || '') ? d.c2 : base.c2,
    show: { ...base.show, ...(d.show || {}) },
    lineList: String(d.lines || '').split('\n').map((x) => x.trim()).filter(Boolean).slice(0, 4)
  };
}

const rgb = (h) => { const v = parseInt(h.slice(1), 16); return [(v >> 16) & 255, (v >> 8) & 255, v & 255]; };
/** Couleur du texte posé sur un fond : blanc, ou foncé si le fond est clair. */
export function inkOn(h) {
  const [r, g, b] = rgb(h).map((x) => { const c = x / 255; return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4; });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b > 0.5 ? '#1D2733' : '#FFFFFF';
}
/** Teinte claire (fond des titres de colonnes). */
const tint = (h, k = 0.89) => '#' + rgb(h).map((x) => Math.round(x + (255 - x) * k).toString(16).padStart(2, '0')).join('');

/** Paramètres vus par un document : logo, cachet et bas de page selon le réglage du type. */
export function designSettings(s, kind) {
  const d = designOf(s, kind);
  if (!d.custom) return s;
  return {
    ...s,
    ...(d.show.logo ? {} : { LogoImageURL: '' }),
    ...(d.show.stamp ? {} : { StampImageURL: '', SignatureImageURL: '' }),
    ...(d.tagline ? { InvoiceTagline: d.tagline } : {}), ...(d.terms ? { InvoiceTerms: d.terms } : {}), ...(d.footer ? { ReceiptFooterText: d.footer } : {})
  };
}

const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const absUrl = (u) => (u && u.startsWith('/') ? location.origin + u : u);

/**
 * En-tête d'un document imprimé (rapport, relevé, facture tiers payant) : pharmacie à gauche, titre à droite.
 * right : HTML déjà échappé (numéro, période…).
 */
export function docHead(s0, kind, title, right = '') {
  const des = designOf(s0, kind);
  // couleurs écrites en rgb() : applyDesign ne remplace que les couleurs d'origine (écrites en hexadécimal)
  const css = (h) => `rgb(${rgb(h).join(',')})`;
  const d = { ...des, c1: css(des.c1), c2: css(des.c2) };
  const s = designSettings(s0, kind);
  const ids = [s.TaxID ? 'NINEA ' + s.TaxID : '', s.RCCM ? 'RCCM ' + s.RCCM : ''].filter(Boolean).join(' · ');
  const logo = s.LogoImageURL ? absUrl(s.LogoImageURL) : '';
  const lines = [d.tagline, ...d.lineList, [s.Address, s.City].filter(Boolean).join(', '), s.Phone ? 'Tél. ' + s.Phone : '', ids].filter(Boolean);
  const on = d.model === 'moderne' ? inkOn(des.c1) : '';
  const box = { igs: `border-bottom:1px solid #d5dce1;padding-bottom:9px`, classique: `border-bottom:3px solid ${d.c1};padding-bottom:9px`,
    moderne: `background:${d.c1};border-bottom:4px solid ${d.c2};padding:12px 14px;border-radius:4px 4px 0 0`, epure: '' }[d.model];
  const p = (l) => `<div style="font-size:10.5px;line-height:1.4;color:${on || '#555'}">${esc(l)}</div>`;
  return '<div data-dochead="1" style="margin-bottom:14px;-webkit-print-color-adjust:exact;print-color-adjust:exact">'
    + (d.model === 'igs' ? `<div style="height:11px;margin-bottom:12px;background:linear-gradient(100deg,${d.c1} 0 30%,${d.c2} 30.2% 56%,${d.c1} 56.2% 100%)"></div>` : '')
    + `<div style="display:flex;justify-content:space-between;align-items:flex-start;gap:20px;${box}"><div style="display:flex;gap:11px;align-items:center">`
    + (logo ? `<img src="${esc(logo)}" alt="" style="max-height:48px;max-width:110px;object-fit:contain${on ? ';background:#fff;border-radius:6px;padding:3px' : ''}">` : '')
    + `<div><b style="font-size:15px;color:${on || d.c1}">${esc(s.BusinessName || '')}</b>${lines.map(p).join('')}</div></div>`
    + `<div style="text-align:right;color:${on || '#222'}"><div style="font-size:18px;font-weight:800;color:${on || d.c2}">${esc(title)}</div>${right}</div></div></div>`;
}

/**
 * Applique le réglage à un document HTML bâti avec la couleur d'origine : couleurs, titres de colonnes, bas de page et
 * orientation (listes). Document jamais personnalisé : rendu inchangé.
 */
export function applyDesign(html, s, kind = 'report', { orientation = false } = {}) {
  const d = designOf(s, kind);
  if (!d.custom) return html;
  const solid = d.model === 'igs' || d.model === 'moderne';
  let css = solid ? `th{background:${d.c1} !important;color:${inkOn(d.c1)} !important}`
    : d.model === 'classique' ? `th{background:${tint(d.c1)} !important;color:${d.c2} !important}`
      : `th{background:none !important;color:${d.c1} !important;border-bottom:1.5px solid ${d.c1} !important}`;
  css += '*{-webkit-print-color-adjust:exact;print-color-adjust:exact}';
  if (orientation && (d.orientation === 'portrait' || d.orientation === 'landscape')) css += `@page{size:A4 ${d.orientation}}`;
  let h = String(html).replace(/#1B475D/gi, d.c1).replace(/#EAF0EF/gi, tint(d.c1)).replace(/#123544/gi, d.c2);
  const style = `<style>${css}</style>`;
  h = h.includes('</head>') ? h.replace('</head>', () => style + '</head>') : style + h;
  if (d.footer) {
    const foot = `<div style="margin-top:14px;text-align:center;font-size:10px;color:#666">${esc(d.footer)}</div>`;
    const i = h.lastIndexOf('</body>');
    h = i >= 0 ? h.slice(0, i) + foot + h.slice(i) : h + foot;
  }
  return h;
}

/** Contenu enregistré : seulement les champs connus, textes bornés. */
export function cleanDesign(d) {
  const cut = (v, n) => String(v || '').trim().slice(0, n);
  return { model: d.model, c1: d.c1, c2: d.c2, title: cut(d.title, 40), tagline: cut(d.tagline, 90), lines: cut(d.lines, 300), terms: cut(d.terms, 500), footer: cut(d.footer, 200), orientation: d.orientation || 'auto', show: { ...d.show } };
}
