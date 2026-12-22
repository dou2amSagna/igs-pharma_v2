// Factures manuelles : facture, proforma, devis, bon de livraison ou avoir rédigés librement (tableur d'en-tête et de
// lignes). Rien n'est enregistré sur le serveur ni dans le stock ou la caisse : le document est imprimé, téléchargé en
// PDF ou envoyé par WhatsApp ; une copie reste sur ce poste (navigateur) pour pouvoir le reprendre.
import QRCode from 'qrcode';
import { money, fmtDate } from './format.js';
import { numberToWords } from './print.js';
import { INVOICE_CSS, sigImagesHtml, designVars, headLines } from './invoiceDoc.js';
import { designOf, designSettings } from './docDesign.js';

export const FI_TYPES = [
  { k: 'FM', l: 'Facture', t: 'FACTURE', noL: 'Facture n°', f: true, art: 'la présente facture', cli: 'Facturé à', due: 'Échéance' },
  { k: 'PF', l: 'Facture proforma', t: 'FACTURE PROFORMA', noL: 'Proforma n°', f: true, art: 'la présente facture proforma', cli: 'Facturé à', due: 'Valable jusqu\'au' },
  { k: 'DV', l: 'Devis', t: 'DEVIS', noL: 'Devis n°', f: false, art: 'le présent devis', cli: 'Devis pour', due: 'Valable jusqu\'au' },
  { k: 'BL', l: 'Bon de livraison', t: 'BON DE LIVRAISON', noL: 'BL n°', f: false, art: 'le présent bon de livraison', cli: 'Livré à', due: 'Livraison' },
  { k: 'AV', l: 'Avoir', t: 'FACTURE D\'AVOIR', noL: 'Avoir n°', f: true, art: 'la présente facture d\'avoir', cli: 'Au profit de', due: 'Échéance' }
];
/** Réglage de présentation d'un document manuel : proformas et devis d'un côté, factures, BL et avoirs de l'autre. */
export const fiDesign = (type, s) => designOf(s, type === 'PF' || type === 'DV' ? 'quote' : 'invoice');
/** Titre : celui choisi par la pharmacie pour la facture et la proforma ; devis, BL et avoir gardent le leur. */
export const fiTitle = (T, des) => (des.title && (T.k === 'FM' || T.k === 'PF') ? des.title : T.t);
export const fiType = (k) => FI_TYPES.find((x) => x.k === k) || FI_TYPES[0];
export const FI_STATUSES = ['Brouillon', 'Émise', 'Payée', 'Annulée'];

const nz = (v) => { const n = Number(v); return Number.isFinite(n) ? n : 0; };
const clamp = (v, a, b) => Math.min(b, Math.max(a, nz(v)));
const iso = (d) => new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 10);
const inDays = (n) => { const d = new Date(); d.setDate(d.getDate() + n); return iso(d); };
export const newLineId = () => 'l' + Date.now().toString(36) + Math.random().toString(36).slice(2, 5);

/** Montants : ligne = qté × PU − remise % ; remise globale en montant ; TVA en % du total remisé ; acompte. */
export function calcDoc(d) {
  const lineAmt = (l) => (l.title ? 0 : Math.round(nz(l.q) * nz(l.pu) * (1 - clamp(l.r, 0, 100) / 100)));
  const sub = (d.lines || []).reduce((a, l) => a + lineAmt(l), 0);
  const disc = Math.min(sub, Math.max(0, nz(d.disc)));
  const ht = sub - disc;
  const tvaAmt = Math.round(ht * Math.max(0, nz(d.tva)) / 100);
  const total = ht + tvaAmt;
  const paid = Math.max(0, nz(d.paid));
  return { sub, disc, ht, tvaAmt, total, paid, rest: Math.max(0, total - paid), lineAmt };
}

export function amountWords(total, s = {}) {
  let w;
  try { w = numberToWords(Math.round(total)); } catch (e) { w = String(Math.round(total)); }
  const cur = (s.CurrencyCode || 'XOF') === 'XOF' ? 'francs CFA' : (s.CurrencyCode || '');
  return (w.charAt(0).toUpperCase() + w.slice(1) + ' ' + cur).trim();
}
export const wordsSentence = (d, s) => { const T = fiType(d.type); return 'Arrêté' + (T.f ? 'e ' : ' ') + T.art + ' à la somme de : ' + amountWords(calcDoc(d).total, s) + '.'; };

/* ---------- copies locales (ce poste uniquement) ---------- */
const KEY = (tenant) => 'igs.manualInvoices.' + (tenant || 'local');
const MAX_KEPT = 80;
export function loadDocs(tenant) {
  try { const v = JSON.parse(localStorage.getItem(KEY(tenant)) || '[]'); return Array.isArray(v) ? v : []; } catch (e) { return []; }
}
export function storeDocs(tenant, list) {
  try { localStorage.setItem(KEY(tenant), JSON.stringify(list.slice(0, MAX_KEPT))); return true; } catch (e) { return false; }
}

export function nextNumber(type, list) {
  const pre = type + '-' + new Date().getFullYear() + '-';
  const used = list.filter((d) => String(d.no).startsWith(pre)).map((d) => parseInt(String(d.no).slice(pre.length), 10) || 0);
  return pre + String((used.length ? Math.max(...used) : 0) + 1).padStart(4, '0');
}

export function newDoc(type, list, s = {}, from = null) {
  const quote = type === 'DV' || type === 'PF';
  const terms = type === 'BL' || type === 'AV' ? '' : fiDesign(type, s).terms;
  const base = {
    id: 'F' + Date.now().toString(36) + Math.random().toString(36).slice(2, 5),
    type, no: nextNumber(type, list), date: iso(new Date()), due: inDays(quote ? 30 : 15), ref: '', status: 'Brouillon',
    client: { name: '', addr: '', phone: '', ids: '' },
    lines: [{ id: newLineId(), d: '', q: 1, pu: 0, r: 0 }],
    disc: 0, tva: 0, paid: 0,
    notes: terms || (quote ? 'Prix valables jusqu\'à la date indiquée, sous réserve de disponibilité des produits.'
      : type === 'BL' ? 'Marchandises reçues en bon état. Signature et cachet du destinataire :'
        : s.InvoiceTerms || 'Paiement à réception : espèces, Wave, Orange Money, chèque ou virement.'),
    stamp: true, words: true, savedAt: null
  };
  if (!from) return base;
  const copy = JSON.parse(JSON.stringify(from));
  return { ...copy, id: base.id, type, no: base.no, date: base.date, due: base.due, status: 'Brouillon', paid: 0, savedAt: null,
    lines: copy.lines.map((l) => ({ ...l, id: newLineId() })) };
}

/* ---------- HTML (aperçu et impression), même modèle que les factures de vente ---------- */
const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const absUrl = (u) => (u && u.startsWith('/') ? location.origin + u : u);
const n0 = (v) => Math.round(nz(v)).toLocaleString('fr-FR').replace(/[  ]/g, ' ');
const nq = (v) => (Math.round(nz(v) * 1000) / 1000).toLocaleString('fr-FR').replace(/[  ]/g, ' ');

function qrSvgInline(text, px) {
  try {
    const q = QRCode.create(String(text || ''), { errorCorrectionLevel: 'M' }).modules;
    let p = '';
    for (let r = 0; r < q.size; r++) for (let c = 0; c < q.size; c++) if (q.data[r * q.size + c]) p += `M${c} ${r}h1v1h-1z`;
    return `<svg width="${px}" height="${px}" viewBox="0 0 ${q.size} ${q.size}" shape-rendering="crispEdges"><path d="${p}" fill="#000"/></svg>`;
  } catch (e) { return ''; }
}

export function manualHtml(d, s0 = {}) {
  const des = fiDesign(d.type, s0);
  const s = designSettings(s0, des.kind);
  const T = fiType(d.type);
  const C = calcDoc(d);
  const logo = s.LogoImageURL ? absUrl(s.LogoImageURL) : '';
  const tagline = s.InvoiceTagline || ['Pharmacie', s.City].filter(Boolean).join(' · ');
  const ids = [s.TaxID ? 'NINEA ' + s.TaxID : '', s.RCCM ? 'RCCM ' + s.RCCM : ''].filter(Boolean).join(' · ');
  const hasR = d.lines.some((l) => !l.title && nz(l.r));
  const m = (v) => money(v, s);
  let n = 0;
  const rows = d.lines.map((l) => {
    if (l.title) return `<tr class="ttl"><td colspan="${hasR ? 6 : 5}">${esc(l.d)}</td></tr>`;
    n++;
    const lines = String(l.d || '').split('\n');
    return `<tr><td>${String(n).padStart(2, '0')}</td><td>${esc(lines[0])}${lines.slice(1).map((x) => `<small>${esc(x)}</small>`).join('')}</td><td class="n">${nq(l.q)}</td><td class="n">${n0(l.pu)}</td>${hasR ? `<td class="n">${nz(l.r) ? nq(l.r) + ' %' : ''}</td>` : ''}<td class="n">${n0(C.lineAmt(l))}</td></tr>`;
  }).join('');
  const fill = Math.max(0, 6 - d.lines.length);
  const qr = [s.BusinessName, s.Phone ? 'Tél : ' + s.Phone : '', T.l + ' ' + d.no + ' du ' + fmtDate(d.date), 'Total : ' + m(C.total)].filter(Boolean).join('\n');
  const mark = '<span class="ivMark"><svg width="26" height="26" viewBox="0 0 24 24" fill="#fff"><path d="M9 3h6v6h6v6h-6v6H9v-6H3V9h6z"/></svg></span>';
  const cli = d.client || {};
  const body = `<div class="ivx m-${des.model}" style="${designVars(des)}">
<div class="ivTop"><i class="a"></i><i class="b"></i><i class="c"></i></div>
${des.custom && des.show.watermark && s0.LogoImageURL ? `<div class="ivWm"><img src="${esc(absUrl(s0.LogoImageURL))}" alt=""></div>` : ''}
<div class="ivHd"><div class="ivBrand">${logo ? `<img src="${esc(logo)}" alt="logo">` : mark}<div><b>${esc(s.BusinessName)}</b><small>${esc(tagline)}${headLines(des)}</small></div></div>
<div class="ivTitle">${esc(fiTitle(T, des))}</div></div>
<div class="ivMeta"><div>
<div class="k"><span>${esc(T.noL)}</span><b>${esc(d.no)}</b></div><div class="k"><span>Date</span><b>${esc(fmtDate(d.date))}</b></div>
${d.due ? `<div class="k"><span>${esc(T.due)}</span><b>${esc(fmtDate(d.due))}</b></div>` : ''}${d.ref ? `<div class="k"><span>Référence</span><b>${esc(d.ref)}</b></div>` : ''}</div>
<div class="ivCli"><span>${esc(T.cli)}</span><b>${esc(cli.name || '—')}</b>${cli.addr ? `<div>${esc(cli.addr)}</div>` : ''}${cli.phone ? `<div>Tél. ${esc(cli.phone)}</div>` : ''}${cli.ids ? `<div>${esc(cli.ids)}</div>` : ''}</div></div>
<table class="ivT"><thead><tr><th style="width:36px">N°</th><th>Désignation</th><th class="n">Qté</th><th class="n">Prix unitaire</th>${hasR ? '<th class="n">Remise</th>' : ''}<th class="n">Montant</th></tr></thead><tbody>
${rows}${`<tr class="e"><td colspan="${hasR ? 6 : 5}"></td></tr>`.repeat(fill)}</tbody></table>
<div class="ivBot"><div>${d.notes ? `<div class="ivSm"><b>Conditions et notes</b><br>${esc(d.notes).replace(/\n/g, '<br>')}</div>` : ''}
<div class="ivPh">${des.show.qr ? qrSvgInline(qr, 74) : ''}<div class="ivSm"><b>${esc(s.BusinessName)}</b>${s.Address ? '<br>' + esc(s.Address) : ''}${s.Phone ? '<br>Tél. ' + esc(s.Phone) : ''}${s.Email ? '<br>' + esc(s.Email) : ''}${ids ? '<br>' + esc(ids) : ''}</div></div></div>
<div class="ivR">
<div class="r"><span>Sous-total</span><b>${n0(C.sub)}</b></div>
${C.disc ? `<div class="r"><span>Remise</span><b>-${n0(C.disc)}</b></div>` : ''}
${nz(d.tva) ? `<div class="r"><span>${esc(s.TaxName || 'TVA')} ${nq(d.tva)} %</span><b>${n0(C.tvaAmt)}</b></div>` : ''}
<div class="r tot"><span>${d.type === 'AV' ? 'Total de l\'avoir' : nz(d.tva) ? 'Total TTC' : 'Total'}</span><b>${esc(m(C.total))}</b></div>
${C.paid ? `<div class="r"><span>Acompte reçu</span><b>-${n0(C.paid)}</b></div><div class="r"><span><b>Reste à payer</b></span><b>${esc(m(C.rest))}</b></div>` : ''}
${des.show.stamp ? `<div class="ivSig"><div class="ivSigT">Signature et cachet</div>${d.stamp ? sigImagesHtml(s) : '<div style="height:64px"></div>'}<div class="ivSigL">${esc([s.OwnerName, s.SignatureLabel].filter(Boolean).join(', '))}</div></div>` : ''}
</div></div>
${d.words && des.show.words ? `<div class="ivWords">${esc(wordsSentence(d, s))}</div>` : ''}
${d.status === 'Annulée' ? '<div class="ivStamp void">ANNULÉ</div>' : d.status === 'Payée' && d.type !== 'DV' && d.type !== 'PF' ? '<div class="ivStamp paid">PAYÉ</div>' : ''}
<div class="ivGrow"></div>
${s.ReceiptFooterText || s.Website || s.LegalMentions ? `<div class="ivFoot">${esc(s.ReceiptFooterText || '')}${s.ReceiptFooterText && s.Website ? ' · ' : ''}${esc(s.Website || '')}${s.LegalMentions ? '<br>' + esc(s.LegalMentions) : ''}</div>` : ''}
<div class="ivBotBand"><i class="a"></i><i class="b"></i></div></div>`;
  const css = INVOICE_CSS + '.ivT tr.ttl td{background:#e9eef2 !important;font-weight:700;color:var(--c2)}';
  return `<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8"><title>${esc(T.l + ' ' + d.no)}</title><style>${css}</style></head><body>${body}</body></html>`;
}

export const fileName = (d) => (fiType(d.type).l.replace(/[^A-Za-zÀ-ÿ]+/g, '_') + '_' + d.no).replace(/[^\w.-]+/g, '_') + '.pdf';

/** Courte légende du message WhatsApp qui porte le PDF du document (le détail est dans le PDF, pas dans le texte). */
export function waText(d, s = {}) {
  const T = fiType(d.type);
  const C = calcDoc(d);
  return T.l + ' ' + d.no + ' du ' + fmtDate(d.date) + ' · ' + (s.BusinessName || 'Pharmacie') + ' (' + money(C.total, s) + ')'
    + (d.due && (d.type === 'DV' || d.type === 'PF') ? ', valable jusqu\'au ' + fmtDate(d.due) : '');
}
