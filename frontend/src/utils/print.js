// Impression des reçus (80 mm / 100 mm / A4), tickets de dispensation, résumés de caisse et rapports.
import { num, money, fmtDate, statusLabel } from './format.js';
import { saleDocHtml, invoiceHtml, quoteDoc } from './invoiceDoc.js';
import { signHtml } from './brand.js';
import { designOf, designSettings, docHead, applyDesign } from './docDesign.js';
import { useSession } from '../stores/session.js';

const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

export function printHtml(html) {
  let f = document.getElementById('printFrame');
  if (!f) {
    f = document.createElement('iframe');
    f.id = 'printFrame';
    f.title = 'impression';
    f.style.cssText = 'position:fixed;width:0;height:0;border:0;visibility:hidden';
    document.body.appendChild(f);
  }
  const doc = f.contentWindow.document;
  doc.open(); doc.write(signHtml(html)); doc.close();
  setTimeout(() => { f.contentWindow.focus(); f.contentWindow.print(); }, 350);
}

/** Rapport, liste ou autre document A4 : présentation choisie dans Administration › Format des documents. */
export function printDoc(html, s, opts = {}) {
  printHtml(applyDesign(html, s || useSession().settings, opts.kind || 'report', opts));
}

export function receiptCss(size) {
  if (size === 'A4') {
    return '@page{size:A4;margin:16mm}body{font-family:Arial,Helvetica,sans-serif;color:#1a1a1a;font-size:13px;margin:0}' +
      '.wrap{max-width:720px;margin:0 auto}.head{display:flex;justify-content:space-between;align-items:flex-start;border-bottom:3px solid #1B475D;padding-bottom:14px;margin-bottom:18px}' +
      '.head img{max-height:64px;max-width:140px;object-fit:contain}.biz h1{margin:0;font-size:22px;color:#1B475D}.biz p{margin:3px 0 0;color:#555;font-size:12px}' +
      '.meta{text-align:right;font-size:12.5px;color:#444}.meta b{font-size:16px;color:#1a1a1a}' +
      'table{width:100%;border-collapse:collapse;margin:12px 0}th{background:#EAF0EF;color:#123544;text-align:left;padding:8px 10px;font-size:11.5px;text-transform:uppercase;letter-spacing:.4px}' +
      'td{padding:8px 10px;border-bottom:1px solid #e4e4e4}.num{text-align:right}.tot td{border:none;padding:4px 10px}' +
      '.grand td{font-size:16px;font-weight:bold;border-top:2px solid #1B475D;padding-top:9px}.foot{margin-top:26px;text-align:center;color:#666;font-size:12px;border-top:1px dashed #bbb;padding-top:12px}';
  }
  const big = size === '4 inch';
  const fs = big ? '12.5px' : '11.5px';
  return `@page{size:${big ? '101.6mm' : '80mm'} auto;margin:2mm}body{font-family:"Courier New",monospace;width:${big ? '98mm' : '72mm'};margin:0 auto;color:#000;font-size:${fs};padding:${big ? '6px' : '2px'}}` +
    `.c{text-align:center}.biz h1{font-size:${big ? '17px' : '15px'};margin:2px 0;font-family:Arial,sans-serif}.biz p{margin:1px 0;font-size:${big ? '11px' : '10px'}}` +
    `img.logo{max-height:${big ? '52px' : '42px'};max-width:60%;object-fit:contain}` +
    `hr{border:none;border-top:1px dashed #000;margin:5px 0}table{width:100%;border-collapse:collapse}td,th{font-size:${fs};padding:2px 1px;vertical-align:top}` +
    `th{text-align:left;border-bottom:1px solid #000}.num{text-align:right}.grand{font-size:${big ? '15px' : '13.5px'};font-weight:bold}.foot{margin-top:7px;font-size:${big ? '11px' : '10px'}}`;
}

const absUrl = (u) => (u && u.startsWith('/') ? location.origin + u : u);

/** NINEA et RCCM de la pharmacie (Administration › Organisation), sur une ligne. */
export const legalIds = (s) => [s.TaxID ? 'NINEA ' + s.TaxID : '', s.RCCM ? 'RCCM ' + s.RCCM : ''].filter(Boolean).join(' · ');

/** En-tête des rapports, audits et listes : logo, nom, adresse, téléphone, NINEA et RCCM. */
function identityHtml(s, title, subtitle) {
  if (designOf(s, 'report').custom) return docHead(s, 'report', title) + (subtitle ? `<p style="margin:-4px 0 12px">${subtitle}</p>` : '');
  const logo = s.LogoImageURL ? absUrl(s.LogoImageURL) : '';
  const line = [s.Address, s.City, s.Phone].filter(Boolean).map(esc).join(' · ');
  const ids = legalIds(s);
  return '<div style="display:flex;gap:12px;align-items:center;margin-bottom:10px">' +
    (logo ? `<img src="${esc(logo)}" alt="" style="max-height:46px;max-width:110px;object-fit:contain">` : '') +
    `<div><h1>${esc(s.BusinessName || '')}${s.BusinessName ? ' - ' : ''}${esc(title)}</h1>` +
    (line || ids ? `<div style="font-size:10.5px;color:#555">${line}${line && ids ? ' · ' : ''}${esc(ids)}</div>` : '') +
    (subtitle ? `<p style="margin:3px 0 0">${subtitle}</p>` : '') + '</div></div>';
}

/** Signature (posée sur le cachet) : images de la pharmacie, vides = place pour signer à la main. */
function sigImgs(s, w = 150, h = 100) {
  const stamp = s.StampImageURL ? absUrl(s.StampImageURL) : '';
  const sign = s.SignatureImageURL ? absUrl(s.SignatureImageURL) : '';
  if (!stamp && !sign) return '';
  return `<div style="position:relative;display:inline-block;min-width:${w}px;margin-top:4px">` +
    (stamp ? `<img src="${esc(stamp)}" alt="cachet" style="display:block;margin:0 auto;max-width:${w}px;max-height:${h}px;object-fit:contain;transform:rotate(-6deg);opacity:.92">` : '') +
    (sign ? `<img src="${esc(sign)}" alt="signature" style="${stamp ? 'position:absolute;left:50%;top:50%;transform:translate(-50%,-45%);' : 'display:block;margin:0 auto;'}max-width:${w + 10}px;max-height:${Math.round(h * 0.7)}px;object-fit:contain">` : '') + '</div>';
}

/** Reçu (80 / 100 mm) ou facture A4 au format du modèle IGS, avec tampon PAYÉ / REMBOURSÉ / ANNULÉ (utils/invoiceDoc.js). */
export function printReceipt(bill, items, s, sizeOverride, payments) {
  const size = sizeOverride || s.ReceiptPaperSize || '3 inch';
  printHtml(saleDocHtml(size === 'A4' ? 'invoice' : 'receipt', bill, items, s, { size, payments }));
}

export function printTicket(ticket, s) {
  let items = [];
  try { items = JSON.parse(ticket.ItemsJSON || '[]'); } catch (e) { /* ignore */ }
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(ticket.KOTNo)}</title><style>${receiptCss('3 inch')}</style></head><body>` +
    `<div class="c biz"><h1>TICKET DE DISPENSATION</h1><p>${esc(s.BusinessName)}</p></div><hr>` +
    `<p style="margin:2px 0;font-size:13px"><b>${esc(ticket.KOTNo)}</b> | ${esc(fmtDate(ticket.DateTime))}${ticket.TableNumber ? `<br>Comptoir : <b style="font-size:15px">${esc(ticket.TableNumber)}</b>` : ''}${ticket.BillID ? '<br>Facture : ' + esc(ticket.BillID) : ticket.OrderID ? '<br>Commande : ' + esc(ticket.OrderID) : ''}</p><hr>` +
    `<table>${items.map((it) => `<tr><td style="font-size:13px"><b>${esc(it.qty)} x ${esc(it.name)}</b>${it.rx ? ' [Rx]' : ''}${it.notes ? `<br><span style="font-size:10px">* ${esc(it.notes)}</span>` : ''}</td></tr>`).join('')}</table><hr>` +
    (ticket.Notes ? `<p>Note : ${esc(ticket.Notes)}</p><hr>` : '') +
    `<div class="c foot">${esc(ticket.CreatedBy)}</div></body></html>`;
  printHtml(html);
}

export function printShiftSummary(shiftId, username, rows, s, opts = {}) {
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(shiftId)}</title><style>${receiptCss(s.ReceiptPaperSize === 'A4' ? '3 inch' : s.ReceiptPaperSize || '3 inch')}</style></head><body>` +
    `<div class="c biz"><h1>RÉSUMÉ DE CAISSE</h1><p>${esc(s.BusinessName)}</p><p>${esc(shiftId)} | ${esc(username)}</p></div><hr><table>` +
    rows.map((x) => `<tr><td>${esc(x[0])}</td><td class="num">${esc(x[1])}</td></tr>`).join('') +
    `</table><hr>` +
    (opts.sign ? `<table style="margin-top:14px"><tr><td>Signature caissier</td><td class="num">Signature responsable</td></tr><tr><td style="height:46px;border-bottom:1px dashed #000"></td><td style="border-bottom:1px dashed #000"></td></tr></table>` : '') +
    `<div class="c foot">Imprimé le ${new Date().toLocaleString('fr-FR')}</div></body></html>`;
  printHtml(html);
}

/** HTML d'un rapport (aperçu et impression). */
export function reportHtml(title, r, s, labelFor) {
  const lab = labelFor || ((c) => c);
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(title)}</title><style>` +
    '@page{size:A4 landscape;margin:12mm}body{font-family:Arial,sans-serif;font-size:11.5px;color:#222}h1{font-size:17px;margin:0 0 2px;color:#1B475D}p{margin:0 0 12px;color:#555}table{width:100%;border-collapse:collapse}th{background:#EAF0EF;text-align:left;padding:6px 8px;font-size:10.5px;text-transform:uppercase}td{padding:5.5px 8px;border-bottom:1px solid #ddd}</style></head><body>' +
    identityHtml(s, title, `Du ${esc(fmtDate(r.from))} au ${esc(fmtDate(r.to))} | ${(r.summary || []).map((x) => esc(x[0]) + ' : ' + esc(x[1])).join(' | ')}`) +
    `<table><thead><tr>${r.columns.map((c) => `<th>${esc(lab(c))}</th>`).join('')}</tr></thead><tbody>` +
    r.rows.map((row) => `<tr>${r.columns.map((c) => `<td>${esc(c === 'Status' ? statusLabel(row[c]) : row[c])}</td>`).join('')}</tr>`).join('') +
    '</tbody></table>' + stampBlock(s) + '</body></html>';
  return applyDesign(html, s, 'report', { orientation: true });
}
export function printReport(title, r, s, labelFor) { printHtml(reportHtml(title, r, s, labelFor)); }

/** Bordereau de tiers payant (A4) à remettre à l'IPM / l'assurance avec les bons de prise en charge. */
export function printClaim(data, s0) {
  const s = designSettings(s0, 'report');
  const custom = designOf(s0, 'report').custom;
  const { claim, insurer, bills } = data;
  const m = (v) => money(v, s);
  const tot = (k) => bills.reduce((a, b) => a + num(b[k]), 0);
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(claim.ClaimID)}</title><style>` +
    '@page{size:A4;margin:14mm}body{font-family:Arial,sans-serif;font-size:11px;color:#222}h1{font-size:18px;margin:0;color:#1B475D}.hd{display:flex;justify-content:space-between;gap:20px;margin-bottom:14px}.box{border:1px solid #ccc;border-radius:6px;padding:8px 10px;min-width:230px}p{margin:2px 0}table{width:100%;border-collapse:collapse;margin-top:8px}th{background:#EAF0EF;text-align:left;padding:6px;font-size:10px;text-transform:uppercase}td{padding:5px 6px;border-bottom:1px solid #ddd}.num{text-align:right}tfoot td{font-weight:bold;border-top:2px solid #1B475D}.sig{display:flex;justify-content:space-between;margin-top:40px}.sig div{width:45%;border-top:1px solid #999;padding-top:6px;text-align:center;color:#555}</style></head><body>' +
    (custom ? docHead(s0, 'report', 'BORDEREAU DE TIERS PAYANT') : '') +
    `<div class="hd"><div>${custom ? '' : '<h1>BORDEREAU DE TIERS PAYANT</h1>'}<p><b>N° ${esc(claim.ClaimID)}</b> du ${esc(fmtDate(claim.CreatedAt))}</p><p>Période du ${esc(fmtDate(claim.PeriodFrom))} au ${esc(fmtDate(claim.PeriodTo))}</p>` +
    (custom ? '' : `<p style="margin-top:8px"><b>${esc(s.BusinessName)}</b></p><p>${esc(s.Address || '')}</p><p>${esc(s.Phone || '')}</p>${legalIds(s) ? `<p>${esc(legalIds(s))}</p>` : ''}`) + '</div>' +
    `<div class="box"><p><b>${esc(insurer.Name || claim.InsurerName)}</b> (${esc(insurer.Type || '')})</p><p>${esc(insurer.Address || '')}</p><p>${esc(insurer.ContactPerson || '')} ${esc(insurer.Phone || '')}</p><p>${esc(insurer.Email || '')}</p></div></div>` +
    '<table><thead><tr><th>#</th><th>Facture</th><th>Date</th><th>Patient</th><th>Matricule</th><th>N° bon</th><th class="num">Taux</th><th class="num">Total</th><th class="num">Part patient</th><th class="num">Part assureur</th></tr></thead><tbody>' +
    bills.map((b, i) => `<tr><td>${i + 1}</td><td>${esc(b.BillNo)}</td><td>${esc(fmtDate(b.DateTime))}</td><td>${esc(b.CustomerName)}</td><td>${esc(b.MemberNo)}</td><td>${esc(b.CoverageRef)}</td><td class="num">${num(b.CoverageRate)} %</td><td class="num">${m(b.GrandTotal)}</td><td class="num">${m(b.PatientShare)}</td><td class="num">${m(b.InsurerShare)}</td></tr>`).join('') +
    `</tbody><tfoot><tr><td colspan="7">${bills.length} facture(s)</td><td class="num">${m(tot('GrandTotal'))}</td><td class="num">${m(tot('PatientShare'))}</td><td class="num">${m(tot('InsurerShare'))}</td></tr></tfoot></table>` +
    `<p style="margin-top:14px;font-size:13px">Montant à régler par l'assureur : <b>${m(claim.Amount)}</b>${num(claim.PaidAmount) ? ' · déjà réglé ' + m(claim.PaidAmount) : ''}</p>` +
    `<div class="sig"><div>Cachet et signature de la pharmacie${sigImgs(s, 130, 90)}</div><div>Visa de l'assureur</div></div></body></html>`;
  printDoc(html, s);
}

const A4CSS = '@page{size:A4;margin:14mm}body{font-family:Arial,sans-serif;font-size:11.5px;color:#222}h1{font-size:19px;margin:0;color:#1B475D}.hd{display:flex;justify-content:space-between;gap:20px;margin-bottom:14px}p{margin:2px 0}table{width:100%;border-collapse:collapse;margin-top:10px}th{background:#EAF0EF;text-align:left;padding:6px;font-size:10px;text-transform:uppercase}td{padding:5px 6px;border-bottom:1px solid #ddd}.num{text-align:right}.tot td{font-weight:bold}.grand td{font-weight:bold;font-size:13px;border-top:2px solid #1B475D}.note{margin-top:16px;color:#555;font-size:10.5px}';
const head = (s, title, right, kind = 'report') => {
  if (designOf(s, kind).custom) return docHead(s, kind, title, right);
  const logo = s.LogoImageURL ? absUrl(s.LogoImageURL) : '';
  return `<div class="hd"><div>${logo ? `<img src="${esc(logo)}" alt="" style="max-height:44px;max-width:110px;object-fit:contain;display:block;margin-bottom:4px">` : ''}<b style="font-size:15px">${esc(s.BusinessName)}</b><p>${esc(s.Address || '')}</p><p>${esc(s.Phone || '')}</p>${legalIds(s) ? `<p>${esc(legalIds(s))}</p>` : ''}</div><div style="text-align:right"><h1>${esc(title)}</h1>${right}</div></div>`;
};

/**
 * Document A4 libre (bon d'avoir, étiquettes, facture tiers payant, reçu, liste de rayon) : en-tête de la pharmacie,
 * titre à droite (meta : n°, date), corps HTML déjà échappé par l'appelant ; css : styles en plus.
 */
export function printA4(s, title, meta, body, css = '', opts = {}) {
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(title)}</title><style>${A4CSS}${opts.landscape ? '@page{size:A4 landscape}' : ''}${css}</style></head><body>` +
    (opts.noHead ? '' : head(s, title, meta || '', opts.kind)) + body + '</body></html>';
  printDoc(html, s, { kind: opts.kind });
}

/** Facture proforma (devis) A4 : aucun stock ne bouge, valable jusqu'à la date indiquée. */
export function printQuote(q, s) {
  printHtml(invoiceHtml(quoteDoc(q), s));
}

/** Reçu d'acompte (commande client) : l'argent reste au nom du client. */
export function printDepositReceipt(r, s) {
  const m = (v) => money(v, s);
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>Acompte</title><style>${receiptCss(s.ReceiptPaperSize === 'A4' ? '3 inch' : s.ReceiptPaperSize || '3 inch')}</style></head><body>` +
    `<div class="c biz"><h1>${esc(s.BusinessName)}</h1><p>${esc(s.Address || '')}</p></div><hr><div class="c"><b>REÇU D'ACOMPTE</b></div>` +
    `<p>${esc(fmtDate(r.at))}<br>Client : ${esc(r.customer)}${r.custOrderId ? '<br>Commande : ' + esc(r.custOrderId) : ''}</p><hr><table>` +
    `<tr class="grand"><td>Acompte (${esc(r.mode)})</td><td class="num">${m(r.amount)}</td></tr><tr><td>Avoir disponible</td><td class="num">${m(r.balances ? r.balances.avoir : r.amount)}</td></tr></table><hr>` +
    '<div class="c foot">Ce montant sera déduit au retrait de la commande.</div></body></html>';
  printHtml(html);
}

/** Reçu de remboursement d'un crédit client : montant versé, mode, reste dû. */
export function printCreditReceipt(r, s) {
  const m = (v) => money(v, s);
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>Remboursement</title><style>${receiptCss(s.ReceiptPaperSize === 'A4' ? '3 inch' : s.ReceiptPaperSize || '3 inch')}</style></head><body>` +
    `<div class="c biz"><h1>${esc(s.BusinessName)}</h1><p>${esc(s.Address || '')}</p><p>${esc(s.Phone || '')}</p></div><hr><div class="c"><b>REÇU DE REMBOURSEMENT</b></div>` +
    `<p>${esc(fmtDate(r.at))}<br>Client : ${esc(r.customer)}${r.by ? '<br>Encaissé par : ' + esc(r.by) : ''}</p><hr><table>` +
    `<tr><td>Dû avant</td><td class="num">${m(r.before)}</td></tr>` +
    `<tr class="grand"><td>Versé (${esc(r.mode)}${r.reference ? ' · ' + esc(r.reference) : ''})</td><td class="num">${m(r.amount)}</td></tr>` +
    `<tr class="grand"><td>Reste dû</td><td class="num">${m(r.after)}</td></tr></table><hr>` +
    `<div class="c foot">${r.after > 0 ? 'Merci. Le reste peut être réglé en plusieurs fois.' : 'Merci. Votre crédit est entièrement remboursé.'}</div></body></html>`;
  printHtml(html);
}

/** Relevé complet d'un crédit client : plafond, ventes à crédit restant à payer, historique des achats et remboursements. */
export function printCreditStatement(d, s) {
  const m = (v) => money(v, s);
  const sign = (e) => (['PAYMENT', 'CREDIT'].includes(e.Kind) ? '-' : '');
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>Relevé ${esc(d.customer.CustomerName)}</title><style>${A4CSS}</style></head><body>` +
    head(s, 'RELEVÉ DE CRÉDIT', `<p><b>${esc(d.customer.CustomerName)}</b></p>${d.customer.Mobile ? '<p>' + esc(d.customer.Mobile) + '</p>' : ''}<p>Au ${esc(fmtDate(new Date().toISOString()))}</p>`) +
    `<table style="width:55%"><tr><td>Crédit accordé (plafond)</td><td class="num">${d.creditLimit > 0 ? m(d.creditLimit) : 'aucun'}</td></tr>` +
    `<tr class="grand"><td>Reste dû</td><td class="num">${m(d.debt)}</td></tr>${d.avoir ? `<tr><td>Avoir du client</td><td class="num">${m(d.avoir)}</td></tr>` : ''}</table>` +
    (d.open.length ? '<h3 style="margin-top:16px">Ventes à crédit restant à payer</h3><table><thead><tr><th>Date</th><th>Vente</th><th class="num">Montant</th><th class="num">Reste</th></tr></thead><tbody>' +
      d.open.map((o) => `<tr><td>${esc(fmtDate(o.DateTime))}</td><td>${esc(o.SaleNo || o.Notes)}</td><td class="num">${m(o.Amount)}</td><td class="num"><b>${m(o.Remaining)}</b></td></tr>`).join('') + '</tbody></table>' : '') +
    '<h3 style="margin-top:16px">Historique</h3><table><thead><tr><th>Date</th><th>Opération</th><th>Mode</th><th>Détail</th><th class="num">Montant</th><th class="num">Solde</th></tr></thead><tbody>' +
    d.entries.map((e) => `<tr><td>${esc(fmtDate(e.DateTime))}</td><td>${esc(e.KindLabel)}</td><td>${esc(e.PaymentMode)}</td><td>${esc(e.Notes)}</td><td class="num">${sign(e)}${m(e.Amount)}</td><td class="num">${m(e.Balance)}</td></tr>`).join('') +
    '</tbody></table><p class="note">Les remboursements soldent d\'abord les ventes à crédit les plus anciennes.</p></body></html>';
  printDoc(html, s);
}

/** Relevé du mois d'un client (crédit du personnel) : dû au début, achats à crédit, remboursements et retenues, dû à la fin. */
export function printStatement(st, s) {
  const m = (v) => money(v, s);
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>Relevé ${esc(st.month)}</title><style>${A4CSS}</style></head><body>` +
    head(s, 'RELEVÉ DE COMPTE', `<p><b>${esc(st.customer.CustomerName)}</b>${st.customer.IsStaff === 'YES' ? ' (personnel)' : ''}</p><p>Mois : ${esc(st.month)}</p>`) +
    `<p><b>Dû au début du mois :</b> ${m(st.opening)}</p>` +
    '<table><thead><tr><th>Date</th><th>Opération</th><th>Détail</th><th class="num">Montant</th></tr></thead><tbody>' +
    st.entries.map((e) => `<tr><td>${esc(fmtDate(e.DateTime))}</td><td>${esc(e.KindLabel)}</td><td>${esc(e.Notes)}${(e.items || []).length ? '<br><small>' + e.items.map((i) => esc(i.ProductName) + ' x' + num(i.Qty)).join(', ') + '</small>' : ''}</td><td class="num">${['CreditSale', 'OpeningDebt'].includes(e.Kind) ? '' : '-'}${m(e.Amount)}</td></tr>`).join('') +
    `</tbody></table><table style="width:45%;margin-left:55%"><tr class="grand"><td>Dû à la fin du mois</td><td class="num">${m(st.closing)}</td></tr></table></body></html>`;
  printDoc(html, s);
}

export function numberToWords(x) {
  const U = ['zéro', 'un', 'deux', 'trois', 'quatre', 'cinq', 'six', 'sept', 'huit', 'neuf', 'dix', 'onze', 'douze', 'treize', 'quatorze', 'quinze', 'seize'];
  const T = ['', 'dix', 'vingt', 'trente', 'quarante', 'cinquante', 'soixante'];
  const lt100 = (k) => {
    if (k <= 16) return U[k];
    if (k < 20) return 'dix-' + U[k - 10];
    if (k < 70) { const t = Math.floor(k / 10), u = k % 10; return T[t] + (u === 1 ? ' et un' : u ? '-' + U[u] : ''); }
    if (k < 80) return 'soixante' + (k === 71 ? ' et onze' : '-' + lt100(k - 60));
    if (k === 80) return 'quatre-vingts';
    return 'quatre-vingt-' + lt100(k - 80);
  };
  const lt1000 = (k) => {
    const c = Math.floor(k / 100), r = k % 100;
    const head = c === 0 ? '' : c === 1 ? 'cent' : U[c] + (r === 0 ? ' cents' : ' cent');
    return [head, r ? lt100(r) : ''].filter(Boolean).join(' ');
  };
  let v = Math.round(Math.abs(Number(x) || 0));
  if (v === 0) return 'zéro';
  const parts = [];
  const mds = Math.floor(v / 1e9); v %= 1e9;
  const mil = Math.floor(v / 1e6); v %= 1e6;
  const th = Math.floor(v / 1e3); v %= 1e3;
  if (mds) parts.push(lt1000(mds) + (mds > 1 ? ' milliards' : ' milliard'));
  if (mil) parts.push(lt1000(mil) + (mil > 1 ? ' millions' : ' million'));
  if (th) parts.push(th === 1 ? 'mille' : lt1000(th).replace(/cents$/, 'cent') + ' mille');
  if (v) parts.push(lt1000(v));
  return parts.join(' ');
}

const MONTHS_FR = ['janvier', 'février', 'mars', 'avril', 'mai', 'juin', 'juillet', 'août', 'septembre', 'octobre', 'novembre', 'décembre'];
export const periodLabel = (p) => { const [y, m] = String(p || '').split('-'); return m ? MONTHS_FR[Number(m) - 1] + ' ' + y : p; };

/** Bulletin de paie (A4) : gains, cotisations salariales et patronales, impôts, net à payer. */
export function printPayslip(slip, s0, opts = {}) {
  const s = designSettings(s0, 'report');
  const r = slip.result || {};
  const e = r.employee || {};
  const n = (v) => (num(v) ? num(v).toLocaleString('fr-FR', { maximumFractionDigits: 0 }) : '');
  const logo = s.LogoImageURL ? absUrl(s.LogoImageURL) : '';
  const rows = (r.lines || []).map((l) => `<tr><td>${esc(l.code)}</td><td>${esc(l.label)}</td><td class="num">${n(l.base)}</td><td class="num">${esc(l.rate || '')}</td><td class="num">${n(l.gain)}</td><td class="num">${n(l.retenue)}</td><td class="num muted">${n(l.employer)}</td></tr>`).join('');
  const css = receiptCss('A4') + 'table.bp td,table.bp th{padding:5px 7px;font-size:11.5px}.muted{color:#666}.grid{display:grid;grid-template-columns:1fr 1fr;gap:4px 24px;font-size:12px;margin:10px 0 4px}.grid b{color:#123544}.box{border:1px solid #cfd8d6;border-radius:8px;padding:10px 12px;margin:10px 0}.net{background:#1B475D;color:#fff;border-radius:8px;padding:12px 16px;display:flex;justify-content:space-between;font-size:18px;font-weight:bold;margin-top:10px}.sig{display:flex;justify-content:space-between;margin-top:34px;font-size:12px}.sig div{width:45%;border-top:1px solid #999;padding-top:6px;text-align:center}';
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>Bulletin ${esc(e.Name)} ${esc(slip.Period)}</title><style>${css}</style></head><body><div class="wrap">` +
    (designOf(s0, 'report').custom ? docHead(s0, 'report', r.contract === 'Contrat de prestation' ? 'ÉTAT DE PAIEMENT DE PRESTATION' : 'BULLETIN DE PAIE', `<div style="font-size:12px">Période : ${esc(periodLabel(slip.Period))}<br>N° ${esc(slip.SlipID)}${opts.draft ? '<br>Projet (paie non validée)' : ''}</div>`) :
    `<div class="head"><div class="biz">${logo ? `<img src="${esc(logo)}"><br>` : ''}<h1>${esc(s.BusinessName)}</h1><p>${esc(s.Address)}<br>${esc(s.Phone)}${legalIds(s) ? ' · ' + esc(legalIds(s)) : ''}</p></div>` +
    `<div class="meta"><b>${r.contract === 'Contrat de prestation' ? 'ÉTAT DE PAIEMENT DE PRESTATION' : 'BULLETIN DE PAIE'}</b><br>Période : ${esc(periodLabel(slip.Period))}<br>N° ${esc(slip.SlipID)}${opts.draft ? '<br><span style="color:#b45309">Projet (paie non validée)</span>' : ''}</div></div>`) +
    `<div class="box"><div class="grid"><span>Salarié : <b>${esc(e.Name)}</b></span><span>Matricule : <b>${esc(e.Matricule)}</b></span>` +
    `<span>Emploi : ${esc(e.Position)}${e.Category ? ' · catégorie ' + esc(e.Category) : ''}</span><span>Date d'embauche : ${esc(fmtDate(e.HireDate))}</span>` +
    `<span>Contrat : ${esc(e.ContractType)}${e.EmpCategory ? ' · ' + esc(e.EmpCategory) : ''}</span><span>Situation : ${esc(e.MaritalStatus)} · ${num(e.Children)} enfant(s) · ${esc(r.parts)} part(s)</span>` +
    `<span>N° IPRES : ${esc(e.IpresNo || '-')}</span><span>N° CSS : ${esc(e.CssNo || '-')}</span></div></div>` +
    `<table class="bp"><thead><tr><th>Code</th><th>Désignation</th><th class="num">Base</th><th class="num">Taux sal. / pat.</th><th class="num">Gains</th><th class="num">Retenues</th><th class="num">Part patronale</th></tr></thead><tbody>${rows}</tbody>` +
    `<tfoot><tr class="tot"><td></td><td><b>Totaux</b></td><td></td><td></td><td class="num"><b>${n(r.gross)}</b></td><td class="num"><b>${n(num(r.employeeSocial) + num(r.taxes) + num(r.deductions))}</b></td><td class="num"><b>${n(r.employerCharges)}</b></td></tr></tfoot></table>` +
    `<div class="grid"><span>Salaire brut : <b>${n(r.gross)}</b></span><span>Brut imposable : <b>${n(r.taxable)}</b></span><span>Cotisations salariales : <b>${n(r.employeeSocial)}</b></span><span>Impôts (IR, TRIMF) : <b>${n(r.taxes)}</b></span>` +
    `<span>Salaire net : <b>${n(r.net)}</b></span><span>Coût total employeur : <b>${n(r.employerCost)}</b></span><span>Congés acquis ce mois : <b>${esc(String(Math.round(num(r.leaveAcquired) * 100) / 100))} j</b></span><span>Solde de congés : <b>${esc(e.LeaveBalance ?? '-')} j</b></span></div>` +
    `<div class="net"><span>NET À PAYER</span><span>${money(r.netToPay, s)}</span></div><p style="font-size:12px;margin:6px 0 0">Arrêté le présent bulletin à la somme de <b>${esc(numberToWords(r.netToPay))} francs CFA</b>.</p>` +
    `<div class="sig"><div>L'employeur${!opts.draft ? sigImgs(s, 130, 90) : ''}</div><div>Le salarié</div></div>` +
    `<p class="foot">Pour vous aider à faire valoir vos droits, conservez ce bulletin sans limitation de durée.</p></div></body></html>`;
  printDoc(html, s);
}

/** Cachet et signature (factures A4, proformas, bulletins) : image transparente téléversée dans Paramètres. */
export function stampBlock(s0) {
  const s = designSettings(s0, 'report');
  if (designOf(s0, 'report').custom && !designOf(s0, 'report').show.stamp) return '';
  if (!s.StampImageURL && !s.SignatureImageURL && !s.SignatureLabel) return '';
  const who = [s.OwnerName, s.SignatureLabel].filter(Boolean).join(', ');
  return `<div style="display:flex;justify-content:flex-end;margin-top:22px;page-break-inside:avoid"><div style="text-align:center;min-width:200px;font-size:12px;color:#333">${esc(who)}` +
    (sigImgs(s, 170, 120) || '<div style="height:60px"></div>') + '</div></div>';
}

/** Liste A4 simple (stock rayon, réserve, transferts, écarts...) : titre, sous-titre, en-têtes et lignes déjà formatées. */
export function printList(title, subtitle, headers, rows, s = {}, opts = {}) {
  const num = opts.num || [];
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(title)}</title><style>` +
    `@page{size:A4 ${opts.landscape ? 'landscape' : 'portrait'};margin:12mm}body{font-family:Arial,sans-serif;font-size:11.5px;color:#222}h1{font-size:17px;margin:0 0 2px;color:#1B475D}p{margin:0 0 12px;color:#555}` +
    'table{width:100%;border-collapse:collapse}th{background:#EAF0EF;text-align:left;padding:6px 8px;font-size:10.5px;text-transform:uppercase}td{padding:5.5px 8px;border-bottom:1px solid #ddd}.n{text-align:right}.box{display:inline-block;width:46px;height:16px;border:1px solid #999}</style></head><body>' +
    identityHtml(s, title, `${esc(subtitle || '')} | imprimé le ${esc(new Date().toLocaleString('fr-FR'))}`) +
    `<table><thead><tr>${headers.map((h, i) => `<th class="${num.includes(i) ? 'n' : ''}">${esc(h)}</th>`).join('')}</tr></thead><tbody>` +
    rows.map((r) => `<tr>${r.map((v, i) => `<td class="${num.includes(i) ? 'n' : ''}">${v === '[ ]' ? '<span class="box"></span>' : esc(v)}</td>`).join('')}</tr>`).join('') +
    '</tbody></table>' + (opts.stamp ? stampBlock(s) : '') + '</body></html>';
  printDoc(html, s, { orientation: true });
}
