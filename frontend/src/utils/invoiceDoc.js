// Documents remis au client, au format du modèle IGS : facture A4 et facture proforma (bandeaux de couleur, « Facturé à »,
// tableau numéroté, QR code, signature et cachet, somme en lettres) et reçu 80 / 100 mm. Le même HTML sert à l'aperçu
// (iframe) et à l'impression ; un tampon PAYÉ, REMBOURSÉ ou ANNULÉ est apposé selon l'état de la vente.
import QRCode from 'qrcode';
import { num, money, fmtDate, lineGross, lineDiscount } from './format.js';
import { numberToWords } from './print.js';
import { designOf, designSettings, inkOn } from './docDesign.js';

const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const absUrl = (u) => (u && u.startsWith('/') ? location.origin + u : u);

/** Case « Signature et cachet » : cachet (incliné) et signature posée dessus ; vide = place laissée pour signer à la main. */
export function sigImagesHtml(s) {
  const stamp = s.StampImageURL ? absUrl(s.StampImageURL) : '';
  const sign = s.SignatureImageURL ? absUrl(s.SignatureImageURL) : '';
  if (!stamp && !sign) return '<div style="height:64px"></div>';
  return '<div class="ivSigImgs">' + (stamp ? `<img src="${esc(stamp)}" alt="cachet">` : '')
    + (sign ? `<img class="ivSign${stamp ? ' on' : ''}" src="${esc(sign)}" alt="signature">` : '') + '</div>';
}
const n0 = (v) => Math.round(num(v)).toLocaleString('fr-FR').replace(/ | /g, ' ');
const isCredit = (mode) => /crédit client|tiers payant/i.test(String(mode || ''));

/** QR code en SVG (synchrone) : module noir sur fond blanc, marge de 2 modules. */
export function qrSvg(text, px = 84) {
  try {
    const q = QRCode.create(String(text || ''), { errorCorrectionLevel: 'M' }).modules;
    const n = q.size;
    let d = '';
    for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) if (q.data[y * n + x]) d += `M${x + 2} ${y + 2}h1v1h-1z`;
    return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${n + 4} ${n + 4}" width="${px}" height="${px}" shape-rendering="crispEdges"><rect width="100%" height="100%" fill="#fff"/><path d="${d}" fill="#000"/></svg>`;
  } catch (e) {
    return '';
  }
}

/** État de la vente pour le tampon : ANNULÉ (vente annulée), REMBOURSÉ (tout rendu), PAYÉ (réglée en entier, sans tiers payant). */
export function billStamp(bill) {
  if (!bill) return null;
  if (bill.Status === 'Void') return { text: 'ANNULÉ', cls: 'void' };
  if (bill.Status === 'Refunded') return { text: 'REMBOURSÉ', cls: 'refund' };
  if (bill.Provisional) return null;
  if (num(bill.InsurerShare) > 0 || isCredit(bill.PaymentMode)) return null;
  const paid = num(bill.PaidAmount) - num(bill.ChangeDue);
  return paid + 0.5 >= num(bill.GrandTotal) ? { text: 'PAYÉ', cls: 'paid' } : null;
}

/** Vente sans client du fichier ni nom saisi : la facture porte « Client fidèle » (le reçu n'affiche pas de client). */
export const isWalkIn = (bill) => !bill.CustomerID && (!bill.CustomerName || bill.CustomerName === 'Client de passage' || bill.CustomerName === 'Client fidèle');
export const invoiceCustomer = (bill) => (isWalkIn(bill) ? 'Client fidèle' : bill.CustomerName);

/** Vente (format Bills / BillItems) -> données de la facture. */
export function billDoc(bill, items, payments) {
  const pays = (payments && payments.length ? payments.filter((p) => num(p.Amount)).map((p) => ({ mode: p.PaymentMode, amount: num(p.Amount) }))
    : bill.PaymentMode ? [{ mode: bill.PaymentMode + (bill.PaymentDetail ? ' : ' + bill.PaymentDetail : ''), amount: num(bill.PaidAmount) }] : []);
  const extra = [];
  if (bill.RxVerified === 'YES') extra.push('Ordonnance vérifiée' + (bill.PrescriptionRef ? ' n° ' + bill.PrescriptionRef : '') + (bill.PrescriberName ? ' · Dr ' + bill.PrescriberName : ''));
  if (num(bill.InsurerShare)) extra.push('Tiers payant : ' + (bill.InsurerName || '') + (bill.MemberNo ? ' · matricule ' + bill.MemberNo : '') + (bill.CoverageRef ? ' · bon n° ' + bill.CoverageRef : ''));
  if (bill.Provisional) extra.push('Facture provisoire (vente hors ligne) : le numéro définitif est attribué au retour du réseau.');
  return {
    kind: 'invoice', title: bill.Provisional ? 'FACTURE PROVISOIRE' : 'FACTURE', no: bill.BillNo, date: fmtDate(bill.DateTime), cashier: bill.Cashier,
    cli: { name: invoiceCustomer(bill), phone: bill.Mobile, address: bill.CustomerAddress || '' },
    items: (items || []).map((it) => ({
      name: it.ProductName + (it.SaleUnit === 'unit' && it.UnitName ? ' (' + it.UnitName + ')' : ''), qty: num(it.Qty), price: num(it.Price),
      amount: lineGross(it), disc: lineDiscount(it), sub: [it.BatchNo ? 'Lot ' + it.BatchNo : '', it.ExpiryDate ? 'Exp. ' + fmtDate(it.ExpiryDate) : ''].filter(Boolean).join(' · ')
    })),
    subtotal: num(bill.Subtotal), discount: num(bill.DiscountAmount), tva: num(bill.TaxAmount), total: num(bill.GrandTotal),
    ins: num(bill.InsurerShare) ? { name: bill.InsurerName || 'Assureur', rate: num(bill.CoverageRate), share: num(bill.InsurerShare), patient: num(bill.PatientShare) } : null,
    pays, change: num(bill.ChangeDue), refund: num(bill.RefundAmount), stamp: billStamp(bill), extra,
    reason: bill.Status === 'Void' ? bill.VoidRefundReason : '', verify: bill.VerificationURL || ''
  };
}

/** Devis (format Quotes) -> données de la facture proforma. */
export function quoteDoc(q) {
  const items = (q.items || []).map((it) => ({ name: it.name + (it.unit && it.unit !== 'box' ? ' (au détail)' : ''), qty: num(it.qty), price: num(it.price), amount: num(it.lineTotal) + num(it.itemDiscount), disc: num(it.itemDiscount), sub: '' }));
  return {
    kind: 'quote', title: 'FACTURE PROFORMA', no: q.QuoteID, date: fmtDate(q.DateTime), until: q.ValidUntil ? fmtDate(q.ValidUntil) : '', cashier: q.CreatedBy || q.Cashier || '',
    cli: { name: q.CustomerName, phone: q.Mobile, address: '' }, items,
    subtotal: num(q.Subtotal) || items.reduce((a, x) => a + x.amount, 0), discount: num(q.DiscountAmount), tva: num(q.TaxAmount), total: num(q.GrandTotal),
    ins: num(q.InsurerShare) ? { name: q.InsurerName || 'Assureur', rate: num(q.CoverageRate), share: num(q.InsurerShare), patient: num(q.PatientShare) } : null,
    pays: [], change: 0, refund: 0, stamp: null, reason: '', verify: '',
    extra: ['Devis : aucun produit n\'a été délivré. Prix garantis jusqu\'à la date de validité, sous réserve de disponibilité.']
  };
}

export const INVOICE_CSS = `
@page{size:A4;margin:10mm}
*{box-sizing:border-box;-webkit-print-color-adjust:exact;print-color-adjust:exact}
body{margin:0;background:#fff}
.ivx{position:relative;overflow:hidden;background:#fff;color:#1d2733;padding:0 26px;font:12px/1.45 Arial,Helvetica,sans-serif;max-width:760px;margin:0 auto;min-height:1060px;display:flex;flex-direction:column}
.ivx>*{position:relative;z-index:1}
.ivTop{position:relative;height:34px;margin:0 -26px 14px}
.ivTop i,.ivBotBand i{position:absolute;display:block}
.ivTop .a{top:0;left:0;right:0;height:14px;background:var(--c2)}
.ivTop .b{top:0;right:0;width:46%;height:28px;background:var(--c1);clip-path:polygon(9% 0,100% 0,100% 100%,0 100%)}
.ivTop .c{top:0;left:0;width:30%;height:22px;background:var(--c1);clip-path:polygon(0 0,100% 0,88% 100%,0 100%);opacity:.9}
.ivBotBand{position:relative;height:26px;margin:16px -26px 0}
.ivBotBand .a{bottom:0;left:0;right:0;height:12px;background:var(--c2)}
.ivBotBand .b{bottom:0;left:0;width:42%;height:24px;background:var(--c1);clip-path:polygon(0 0,92% 0,100% 100%,0 100%)}
.ivx>.ivWm{position:absolute;left:50%;top:50%;transform:translate(-50%,-50%);opacity:.06;pointer-events:none;z-index:0;font:900 170px/1 Arial;color:var(--c1);white-space:nowrap}
.ivx>.ivWm img{width:420px}
.ivHd{display:flex;justify-content:space-between;align-items:center;gap:12px}
.ivBrand{display:flex;align-items:center;gap:10px}
.ivBrand img{max-height:58px;max-width:120px;object-fit:contain}
.ivBrand b{display:block;font-size:19px;color:var(--c1);letter-spacing:.3px}
.ivBrand small{color:#6b7785}
.ivMark{width:46px;height:46px;border-radius:12px;background:var(--c1);display:grid;place-items:center;flex:none}
.ivTitle{font-size:22px;font-weight:800;color:var(--c2);letter-spacing:1px;text-align:right}
.ivMeta{display:grid;grid-template-columns:1fr 1fr;gap:14px;margin:14px 0 8px}
.ivMeta .k{display:grid;grid-template-columns:120px 1fr;gap:6px}
.ivMeta .k span{color:#6b7785}
.ivCli{border-left:3px solid var(--c1);padding:4px 10px;background:#f6f9fa}
.ivCli span{display:block;color:#6b7785;font-size:11px;text-transform:uppercase;letter-spacing:.5px}
.ivCli b{font-size:14px}
.ivNote{color:#55606c;font-size:11px;margin:4px 0}
.ivT{width:100%;border-collapse:collapse;margin:10px 0}
.ivT th{background:var(--c1);color:var(--on);text-align:left;padding:7px 8px;font-size:11px}
.ivT td{padding:6px 8px;border-bottom:1px solid #edf0f2;vertical-align:top}
.ivT tbody tr:nth-child(even) td{background:#f6f9fa}
.ivT .n{text-align:right;white-space:nowrap}
.ivT .e td{height:24px}
.ivT small{display:block;color:#7b8794;font-size:10px}
.ivBot{display:grid;grid-template-columns:1.2fr 1fr;gap:18px}
.ivThx{display:block;font-size:14px;margin:4px 0 8px;color:var(--c2)}
.ivSm{font-size:10.5px;color:#55606c;margin-bottom:8px}
.ivSm b{color:#1d2733}
.ivPh{display:flex;gap:10px;align-items:center}
.ivPh svg{flex:none}
.ivPh .ivSm{margin:0}
.ivR .r{display:flex;justify-content:space-between;gap:10px;padding:3px 4px}
.ivR .r.sm{font-size:11px;color:#55606c;padding:1px 4px 1px 14px}
.ivR .tot{background:var(--c1);color:var(--on);font-size:14px;padding:6px 8px;margin:4px 0;border-radius:2px}
.ivR .neg b{color:#B0573C}
.ivSig{text-align:center;margin-top:10px;position:relative;min-height:100px}
.ivSigT{font-weight:800;color:var(--c2);font-size:13px;border-bottom:2px solid var(--c1);display:inline-block;padding-bottom:2px}
.ivSig img{display:block;margin:4px auto 0;max-width:130px;max-height:100px;object-fit:contain;transform:rotate(-8deg);opacity:.9}
.ivSigImgs{position:relative;display:inline-block;min-width:140px}
.ivSig img.ivSign{max-width:150px;max-height:70px;transform:none;opacity:1}
.ivSig img.ivSign.on{position:absolute;left:50%;top:50%;margin:0;transform:translate(-50%,-45%)}
.ivSigL{font-size:11px;color:#55606c;margin-top:2px}
.ivWords{font-size:11px;margin-top:10px;padding:6px 8px;border:1px dashed #c9d2d8;border-radius:4px}
.ivFoot{text-align:center;font-size:10.5px;color:#55606c;margin-top:8px}
.ivGrow{flex:1}
.ivStamp{position:absolute;right:90px;top:330px;transform:rotate(-14deg);border:4px double currentColor;font:900 34px/1 Arial;padding:8px 18px;border-radius:10px;opacity:.6;z-index:3;letter-spacing:2px;text-align:center}
.ivStamp small{display:block;font:700 11px/1.3 Arial;letter-spacing:0;margin-top:3px}
.ivStamp.paid{color:#1E7A46}.ivStamp.refund{color:#1f5fa8}.ivStamp.void{color:#c62828}
.m-classique .ivTop,.m-moderne .ivTop,.m-epure .ivTop,.m-epure .ivBotBand{height:0;margin-bottom:0;overflow:hidden}
.m-classique,.m-epure{padding-top:26px}.m-epure{padding-bottom:20px}
.m-classique .ivHd{border-bottom:3px solid var(--c1);padding-bottom:12px}
.m-classique .ivBotBand .b,.m-moderne .ivBotBand .b{display:none}
.m-classique .ivBotBand .a{left:26px;right:26px;bottom:14px;height:3px;background:var(--c1)}
.m-moderne .ivHd{margin:0 -26px 0;padding:24px 26px 20px;background:var(--c1);border-bottom:5px solid var(--c2)}
.m-moderne .ivHd .ivBrand b,.m-moderne .ivHd .ivBrand small,.m-moderne .ivHd .ivTitle{color:var(--on)}
.m-moderne .ivHd .ivBrand img{background:#fff;border-radius:8px;padding:4px}
.m-moderne .ivHd .ivMark{background:rgba(0,0,0,.18)}
.m-moderne .ivBotBand .a{height:10px;background:var(--c1)}
.m-epure .ivHd{border-bottom:1px solid #d5dce1;padding-bottom:12px}
.m-epure .ivT th{background:none;color:var(--c1);border-bottom:2px solid var(--c1)}
.m-epure .ivT tbody tr:nth-child(even) td,.m-epure .ivCli{background:none}
.m-epure .ivR .tot{background:none;color:var(--c1);border-top:2px solid var(--c1);border-bottom:2px solid var(--c1);border-radius:0}
@media screen{body{padding:14px 0;background:#e9edf0}.ivx{box-shadow:0 2px 14px rgba(0,0,0,.12);border-radius:4px}}
`;

/** Couleurs du document (variables CSS) et lignes ajoutées sous le slogan. */
export const designVars = (d) => `--c1:${d.c1};--c2:${d.c2};--on:${inkOn(d.c1)}`;
export const headLines = (d) => d.lineList.map((l) => '<br>' + esc(l)).join('');

/** Facture ou proforma A4 au format choisi dans Administration › Format des documents (document HTML complet). */
export function invoiceHtml(D, s0, { title } = {}) {
  const des = designOf(s0, D.kind === 'quote' ? 'quote' : 'invoice');
  const s = designSettings(s0, des.kind);
  const docTitle = des.title && /^FACTURE( PROFORMA)?$/.test(D.title) ? des.title : D.title;
  const m = (v) => money(v, s);
  const logo = s.LogoImageURL ? absUrl(s.LogoImageURL) : '';
  const initials = String(s.BusinessName || '').split(/\s+/).filter(Boolean).map((w) => w[0]).join('').slice(0, 3).toUpperCase();
  const isQuote = D.kind === 'quote';
  const tagline = s.InvoiceTagline || ['Pharmacie', s.City].filter(Boolean).join(' · ');
  const terms = s.InvoiceTerms || (isQuote ? 'Prix valables jusqu\'à la date indiquée, sous réserve de disponibilité des produits.'
    : 'Les médicaments délivrés ne sont ni repris ni échangés, sauf erreur de délivrance. Conservez cette facture pour votre assurance ou votre mutuelle.');
  const ids = [s.TaxID ? 'NINEA ' + s.TaxID : '', s.RCCM ? 'RCCM ' + s.RCCM : ''].filter(Boolean).join(' · ');
  const qrText = D.verify || [s.BusinessName, s.Address ? 'Adresse : ' + s.Address : '', s.Phone ? 'Tél : ' + s.Phone : '', (isQuote ? 'Proforma ' : 'Facture ') + D.no + ' du ' + D.date, 'Total : ' + m(D.total)].filter(Boolean).join('\n');
  const fill = Math.max(0, 6 - D.items.length);
  const paidSum = D.pays.reduce((a, p) => a + p.amount, 0);
  const extra = [...(D.extra || [])];
  if (D.kind === 'invoice' && num(D.refund) && D.stamp?.cls !== 'refund') extra.push('Retour d\'articles : ' + m(D.refund) + ' remboursé(s) au client.');
  const cur = (s.CurrencyCode || 'XOF') === 'XOF' ? 'francs CFA' : (s.CurrencyCode || '');
  let words = '';
  try { const w = numberToWords(Math.round(num(D.total))); words = w.charAt(0).toUpperCase() + w.slice(1); } catch (e) { words = n0(D.total); }
  const mark = '<span class="ivMark"><svg width="26" height="26" viewBox="0 0 24 24" fill="#fff"><path d="M9 3h6v6h6v6h-6v6H9v-6H3V9h6z"/></svg></span>';
  const body = `<div class="ivx m-${des.model}" style="${designVars(des)}">
<div class="ivTop"><i class="a"></i><i class="b"></i><i class="c"></i></div>
${des.show.watermark ? `<div class="ivWm">${s0.LogoImageURL ? `<img src="${esc(absUrl(s0.LogoImageURL))}" alt="">` : esc(initials)}</div>` : ''}
<div class="ivHd"><div class="ivBrand">${logo ? `<img src="${esc(logo)}" alt="logo">` : mark}<div><b>${esc(s.BusinessName)}</b><small>${esc(tagline)}${headLines(des)}</small></div></div>
<div class="ivTitle">${esc(docTitle)}</div></div>
<div class="ivMeta"><div>
<div class="k"><span>${isQuote ? 'Proforma n°' : 'Facture n°'}</span><b>${esc(D.no)}</b></div><div class="k"><span>Date</span><b>${esc(D.date)}</b></div>
${D.until ? `<div class="k"><span>Valable jusqu'au</span><b>${esc(D.until)}</b></div>` : ''}${D.cashier ? `<div class="k"><span>${isQuote ? 'Établi par' : 'Caissier'}</span><b>${esc(D.cashier)}</b></div>` : ''}</div>
<div class="ivCli"><span>Facturé à</span><b>${esc(D.cli.name || (D.kind === 'quote' ? 'Client de passage' : 'Client fidèle'))}</b>${D.cli.phone ? `<div>Tél. ${esc(D.cli.phone)}</div>` : ''}${D.cli.address ? `<div>${esc(D.cli.address)}</div>` : ''}</div></div>
${extra.length ? `<div class="ivNote">${extra.map((x) => `<div>${esc(x)}</div>`).join('')}</div>` : ''}
<table class="ivT"><thead><tr><th style="width:36px">N°</th><th>Désignation</th><th class="n">Prix unitaire</th><th class="n">Qté</th><th class="n">Total</th></tr></thead><tbody>
${D.items.map((it, i) => `<tr><td>${String(i + 1).padStart(2, '0')}</td><td>${esc(it.name)}${it.sub && des.show.lots ? `<small>${esc(it.sub)}</small>` : ''}</td><td class="n">${n0(it.price)}</td><td class="n">${esc(it.qty)}</td><td class="n">${n0(it.amount)}${it.disc ? `<small>remise -${n0(it.disc)}</small>` : ''}</td></tr>`).join('')}
${'<tr class="e"><td colspan="5"></td></tr>'.repeat(fill)}</tbody></table>
<div class="ivBot"><div><b class="ivThx">Merci pour votre confiance</b>
<div class="ivSm"><b>Conditions</b><br>${esc(terms)}</div>
<div class="ivPh">${des.show.qr ? qrSvg(qrText, 78) : ''}<div class="ivSm"><b>${esc(s.BusinessName)}</b>${s.Address ? '<br>' + esc(s.Address) : ''}${s.Phone ? '<br>Tél. ' + esc(s.Phone) : ''}${s.Email ? '<br>' + esc(s.Email) : ''}${ids ? '<br>' + esc(ids) : ''}</div></div></div>
<div class="ivR">
<div class="r"><span>Sous-total</span><b>${n0(D.subtotal)}</b></div>
${D.discount ? `<div class="r"><span>Remise</span><b>-${n0(D.discount)}</b></div>` : ''}
<div class="r"><span>${esc(s.TaxName || 'TVA')}</span><b>${D.tva ? n0(D.tva) : 'Exonéré'}</b></div>
<div class="r tot"><span>Total</span><b>${m(D.total)}</b></div>
${D.ins ? `<div class="r"><span>Part ${esc(D.ins.name)} (${D.ins.rate} %)</span><b>-${n0(D.ins.share)}</b></div><div class="r"><span><b>Part patient</b></span><b>${m(D.ins.patient)}</b></div>` : ''}
${D.pays.length ? `<div class="r" style="margin-top:4px"><span>${D.pays.length > 1 ? 'Règlement fractionné' : 'Payé'}</span><b>${D.pays.length > 1 ? n0(paidSum) : ''}</b></div>${D.pays.map((p) => `<div class="r sm"><span>${esc(p.mode)}</span><b>${n0(p.amount)}</b></div>`).join('')}` : ''}
${D.change ? `<div class="r sm"><span>Monnaie rendue</span><b>${n0(D.change)}</b></div>` : ''}
${D.refund ? `<div class="r neg"><span>Remboursé</span><b>-${n0(D.refund)}</b></div>` : ''}
${des.show.stamp ? `<div class="ivSig"><div class="ivSigT">Signature et cachet</div>${sigImagesHtml(s)}<div class="ivSigL">${esc(s.OwnerName || s.SignatureLabel || '')}${s.OwnerName && s.SignatureLabel ? ', ' + esc(s.SignatureLabel.toLowerCase()) : ''}</div></div>` : ''}
</div></div>
${des.show.words ? `<div class="ivWords">Arrêtée la présente ${isQuote ? 'facture proforma' : 'facture'} à la somme de : <b>${esc(words)} ${esc(cur)}</b></div>` : ''}
${D.stamp ? `<div class="ivStamp ${D.stamp.cls}">${esc(D.stamp.text)}${D.stamp.cls === 'void' && D.reason ? `<small>${esc(D.reason.slice(0, 40))}</small>` : D.stamp.cls === 'refund' && D.refund ? `<small>${esc(m(D.refund))}</small>` : ''}</div>` : ''}
<div class="ivGrow"></div>
${s.ReceiptFooterText || s.Website || s.LegalMentions ? `<div class="ivFoot">${esc(s.ReceiptFooterText || '')}${s.ReceiptFooterText && s.Website ? ' · ' : ''}${esc(s.Website || '')}${s.LegalMentions ? '<br>' + esc(s.LegalMentions) : ''}</div>` : ''}
<div class="ivBotBand"><i class="a"></i><i class="b"></i></div></div>`;
  return `<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8"><title>${esc(title || docTitle + ' ' + D.no)}</title><style>${INVOICE_CSS}</style></head><body>${body}</body></html>`;
}

/* ---------------------------------------------------------------- reçu (ticket) */

function ticketCss(size) {
  const big = size === '4 inch';
  const fs = big ? '12.5px' : '11.5px';
  return `@page{size:${big ? '101.6mm' : '80mm'} auto;margin:2mm}*{-webkit-print-color-adjust:exact;print-color-adjust:exact}` +
    `body{font-family:"Courier New",monospace;width:${big ? '98mm' : '72mm'};margin:0 auto;color:#000;font-size:${fs};padding:${big ? '6px' : '2px'};position:relative;background:#fff}` +
    `.c{text-align:center}.biz h1{font-size:${big ? '17px' : '15px'};margin:2px 0;font-family:Arial,sans-serif}.biz p{margin:1px 0;font-size:${big ? '11px' : '10px'}}` +
    `img.logo{max-height:${big ? '52px' : '42px'};max-width:60%;object-fit:contain}` +
    `hr{border:none;border-top:1px dashed #000;margin:5px 0}table{width:100%;border-collapse:collapse}td,th{font-size:${fs};padding:2px 1px;vertical-align:top}` +
    `th{text-align:left;border-bottom:1px solid #000}.num{text-align:right}.grand{font-size:${big ? '15px' : '13.5px'};font-weight:bold}.foot{margin-top:7px;font-size:${big ? '11px' : '10px'}}` +
    '.tStamp{text-align:center;font:900 17px/1.1 Arial;letter-spacing:2px;border:3px double #000;padding:5px 4px;margin:8px 10px 2px}.tStamp small{display:block;font:700 10px/1.3 Arial;letter-spacing:0}' +
    '@media screen{html{background:#e9edf0}body{margin:14px auto;padding:10px 8px 16px;box-shadow:0 2px 12px rgba(0,0,0,.14)}}';
}

/** Reçu 80 mm (3 inch) ou 100 mm (4 inch), avec la mention PAYÉ / REMBOURSÉ / ANNULÉ en pied. */
export function receiptHtml(bill, items, s, size = '3 inch') {
  const m = (v) => money(v, s);
  const showTax = String(s.ShowTaxBreakup).toUpperCase() === 'YES';
  const logo = s.LogoImageURL ? absUrl(s.LogoImageURL) : '';
  const prov = bill.Provisional ? '<div style="text-align:center;font-weight:bold;border:1px dashed #000;padding:3px;margin:4px 0">Ticket provisoire (hors ligne)<br><span style="font-weight:normal;font-size:10px">Numéro définitif attribué au retour du réseau</span></div>' : '';
  const tp = num(bill.InsurerShare) ? `Tiers payant : ${esc(bill.InsurerName)} · matricule ${esc(bill.MemberNo)}${bill.CoverageRef ? ' · bon n° ' + esc(bill.CoverageRef) : ''}` : '';
  const rx = bill.RxVerified === 'YES' ? `Ordonnance vérifiée${bill.PrescriptionRef ? ' n° ' + esc(bill.PrescriptionRef) : ''}${bill.PrescriberName ? ' - Dr ' + esc(bill.PrescriberName) : ''}` : '';
  const st = billStamp(bill);
  const rows = (items || []).map((it) => `<tr><td>${esc(it.ProductName)}<br><span style="font-size:9.5px">${it.Qty} x ${m(it.Price)}${showTax && num(it.TaxRate) ? ' | T' + num(it.TaxRate) + '%' : ''}${lineDiscount(it) ? ' | remise -' + m(lineDiscount(it)) : ''}</span></td><td class="num">${m(lineGross(it))}</td></tr>`).join('');
  return `<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8"><title>${esc(bill.BillNo)}</title><style>${ticketCss(size)}</style></head><body>` +
    `<div class="c biz">${logo ? `<img class="logo" src="${esc(logo)}"><br>` : ''}<h1>${esc(s.BusinessName)}</h1><p>${esc(s.Address)}</p><p>${esc(s.Phone)}</p></div><hr>` + prov +
    `<p style="margin:2px 0">Reçu : <b>${esc(bill.BillNo)}</b><br>${esc(fmtDate(bill.DateTime))}<br>Caissier : ${esc(bill.Cashier)}${bill.TableNumber ? ' | Comptoir : ' + esc(bill.TableNumber) : ''}` +
    `${bill.CustomerName && bill.CustomerName !== 'Client de passage' ? '<br>Client : ' + esc(bill.CustomerName) : ''}${rx ? '<br>' + rx : ''}${tp ? '<br>' + tp : ''}</p><hr>` +
    `<table><thead><tr><th>Article</th><th class="num">Montant</th></tr></thead><tbody>${rows}</tbody></table><hr>` +
    `<table><tr><td>Sous-total</td><td class="num">${m(bill.Subtotal)}</td></tr>` +
    (num(bill.DiscountAmount) ? `<tr><td>Remise</td><td class="num">-${m(bill.DiscountAmount)}</td></tr>` : '') +
    (showTax && num(bill.TaxAmount) ? `<tr><td>${esc(s.TaxName || 'Taxe')}</td><td class="num">${m(bill.TaxAmount)}</td></tr>` : '') +
    (num(bill.ServiceCharge) ? `<tr><td>Livraison</td><td class="num">${m(bill.ServiceCharge)}</td></tr>` : '') +
    `<tr class="grand"><td>TOTAL</td><td class="num">${m(bill.GrandTotal)}</td></tr>` +
    (num(bill.InsurerShare) ? `<tr><td>Part assureur ${num(bill.CoverageRate)} %</td><td class="num">-${m(bill.InsurerShare)}</td></tr><tr class="grand"><td>PART PATIENT</td><td class="num">${m(bill.PatientShare)}</td></tr>` : '') +
    `<tr><td>Payé (${esc(bill.PaymentMode)})</td><td class="num">${m(bill.PaidAmount)}</td></tr>` +
    (bill.PaymentDetail ? `<tr><td colspan="2" style="font-size:9.5px">${esc(bill.PaymentDetail)}</td></tr>` : '') +
    (num(bill.ChangeDue) ? `<tr><td>Monnaie</td><td class="num">${m(bill.ChangeDue)}</td></tr>` : '') +
    (num(bill.RefundAmount) ? `<tr><td>Remboursé</td><td class="num">-${m(bill.RefundAmount)}</td></tr>` : '') + '</table>' +
    (st ? `<div class="tStamp">${esc(st.text)}${st.cls === 'void' && bill.VoidRefundReason ? `<small>${esc(String(bill.VoidRefundReason).slice(0, 40))}</small>` : ''}</div>` : '') + '<hr>' +
    `<div class="c foot">${esc(s.ReceiptFooterText)}<br>${esc(s.Website)}</div></body></html>`;
}

/** HTML du document d'une vente : reçu (taille du ticket) ou facture A4. */
export function saleDocHtml(kind, bill, items, s, { size, payments } = {}) {
  return kind === 'invoice' ? invoiceHtml(billDoc(bill, items, payments), s) : receiptHtml(bill, items, s, size || (s.ReceiptPaperSize === '4 inch' ? '4 inch' : '3 inch'));
}
