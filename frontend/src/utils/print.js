// Impression des reçus (80 mm / 100 mm / A4), tickets de dispensation, résumés de caisse et rapports.
import { num, money, fmtDate, statusLabel, lineGross, lineDiscount } from './format.js';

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
  doc.open(); doc.write(html); doc.close();
  setTimeout(() => { f.contentWindow.focus(); f.contentWindow.print(); }, 350);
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

export function printReceipt(bill, items, s, sizeOverride) {
  const size = sizeOverride || s.ReceiptPaperSize || '3 inch';
  const m = (v) => money(v, s);
  const showTax = String(s.ShowTaxBreakup).toUpperCase() === 'YES';
  const logo = s.LogoImageURL ? absUrl(s.LogoImageURL) : '';
  const prov = bill.Provisional ? '<div style="text-align:center;font-weight:bold;border:1px dashed #000;padding:3px;margin:4px 0">Ticket provisoire (hors ligne)<br><span style="font-weight:normal;font-size:10px">Numéro définitif attribué au retour du réseau</span></div>' : '';
  const tp = num(bill.InsurerShare) ? `Tiers payant : ${esc(bill.InsurerName)} · matricule ${esc(bill.MemberNo)}${bill.CoverageRef ? ' · bon n° ' + esc(bill.CoverageRef) : ''}` : '';
  const rx = bill.RxVerified === 'YES' ? `Ordonnance vérifiée${bill.PrescriptionRef ? ' n° ' + esc(bill.PrescriptionRef) : ''}${bill.PrescriberName ? ' - Dr ' + esc(bill.PrescriberName) : ''}` : '';
  let html;
  if (size === 'A4') {
    const rows = (items || []).map((it, i) => `<tr><td>${i + 1}</td><td>${esc(it.ProductName)}${it.ExpiryDate ? `<br><small style="color:#777">Exp. ${esc(fmtDate(it.ExpiryDate))}</small>` : ''}</td><td class="num">${it.Qty}</td><td class="num">${m(it.Price)}</td>${showTax ? `<td class="num">${num(it.TaxRate)}%</td>` : ''}<td class="num">${m(lineGross(it))}${lineDiscount(it) ? `<br><small style="color:#777">remise -${m(lineDiscount(it))}</small>` : ''}</td></tr>`).join('');
    html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(bill.BillNo)}</title><style>${receiptCss('A4')}</style></head><body><div class="wrap">` +
      `<div class="head"><div class="biz">${logo ? `<img src="${esc(logo)}"><br>` : ''}<h1>${esc(s.BusinessName)}</h1><p>${esc(s.Address)}<br>${esc(s.Phone)}${s.Email ? ' | ' + esc(s.Email) : ''}</p></div>` +
      `<div class="meta"><b>FACTURE ${esc(bill.BillNo)}</b><br>${esc(fmtDate(bill.DateTime))}<br>Caissier : ${esc(bill.Cashier)}${bill.TableNumber ? '<br>Comptoir : ' + esc(bill.TableNumber) : ''}<br>${esc(bill.OrderType || '')}</div></div>` +
      prov + `<p><b>Client :</b> ${esc(bill.CustomerName || 'Client de passage')}${bill.Mobile ? ' | ' + esc(bill.Mobile) : ''}</p>${rx ? `<p>${rx}</p>` : ''}${tp ? `<p>${tp}</p>` : ''}` +
      `<table><thead><tr><th>#</th><th>Article</th><th class="num">Qté</th><th class="num">P.U.</th>${showTax ? '<th class="num">Taxe</th>' : ''}<th class="num">Montant</th></tr></thead><tbody>${rows}</tbody></table>` +
      `<table style="width:46%;margin-left:auto"><tr class="tot"><td>Sous-total</td><td class="num">${m(bill.Subtotal)}</td></tr>` +
      (num(bill.DiscountAmount) ? `<tr class="tot"><td>Remise</td><td class="num">-${m(bill.DiscountAmount)}</td></tr>` : '') +
      (showTax && num(bill.TaxAmount) ? `<tr class="tot"><td>${esc(s.TaxName || 'Taxe')}</td><td class="num">${m(bill.TaxAmount)}</td></tr>` : '') +
      (num(bill.ServiceCharge) ? `<tr class="tot"><td>Frais de livraison</td><td class="num">${m(bill.ServiceCharge)}</td></tr>` : '') +
      `<tr class="grand"><td>TOTAL</td><td class="num">${m(bill.GrandTotal)}</td></tr>` +
      (num(bill.InsurerShare) ? `<tr class="tot"><td>Part ${esc(bill.InsurerName)} (${num(bill.CoverageRate)} %)</td><td class="num">-${m(bill.InsurerShare)}</td></tr><tr class="grand"><td>PART PATIENT</td><td class="num">${m(bill.PatientShare)}</td></tr>` : '') +
      `<tr class="tot"><td>Payé (${esc(bill.PaymentMode)})</td><td class="num">${m(bill.PaidAmount)}</td></tr>` +
      (num(bill.ChangeDue) ? `<tr class="tot"><td>Monnaie rendue</td><td class="num">${m(bill.ChangeDue)}</td></tr>` : '') + '</table>' +
      stampBlock(s) + `<div class="foot">${esc(s.ReceiptFooterText)}<br>${esc(s.Website)}${s.TaxID ? '<br>NINEA ' + esc(s.TaxID) : ''}${s.RCCM ? ' · RCCM ' + esc(s.RCCM) : ''}</div></div></body></html>`;
  } else {
    const rows = (items || []).map((it) => `<tr><td>${esc(it.ProductName)}<br><span style="font-size:9.5px">${it.Qty} x ${m(it.Price)}${showTax && num(it.TaxRate) ? ' | T' + num(it.TaxRate) + '%' : ''}${lineDiscount(it) ? ' | remise -' + m(lineDiscount(it)) : ''}</span></td><td class="num">${m(lineGross(it))}</td></tr>`).join('');
    html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(bill.BillNo)}</title><style>${receiptCss(size)}</style></head><body>` +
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
      (num(bill.ChangeDue) ? `<tr><td>Monnaie</td><td class="num">${m(bill.ChangeDue)}</td></tr>` : '') + '</table><hr>' +
      `<div class="c foot">${esc(s.ReceiptFooterText)}<br>${esc(s.Website)}</div></body></html>`;
  }
  printHtml(html);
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

export function printReport(title, r, s, labelFor) {
  const lab = labelFor || ((c) => c);
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(title)}</title><style>` +
    '@page{size:A4 landscape;margin:12mm}body{font-family:Arial,sans-serif;font-size:11.5px;color:#222}h1{font-size:17px;margin:0 0 2px;color:#1B475D}p{margin:0 0 12px;color:#555}table{width:100%;border-collapse:collapse}th{background:#EAF0EF;text-align:left;padding:6px 8px;font-size:10.5px;text-transform:uppercase}td{padding:5.5px 8px;border-bottom:1px solid #ddd}</style></head><body>' +
    `<h1>${esc(s.BusinessName)} - ${esc(title)}</h1><p>Du ${esc(fmtDate(r.from))} au ${esc(fmtDate(r.to))} | ${(r.summary || []).map((x) => esc(x[0]) + ' : ' + esc(x[1])).join(' | ')}</p>` +
    `<table><thead><tr>${r.columns.map((c) => `<th>${esc(lab(c))}</th>`).join('')}</tr></thead><tbody>` +
    r.rows.map((row) => `<tr>${r.columns.map((c) => `<td>${esc(c === 'Status' ? statusLabel(row[c]) : row[c])}</td>`).join('')}</tr>`).join('') +
    '</tbody></table></body></html>';
  printHtml(html);
}

/** Bordereau de tiers payant (A4) à remettre à l'IPM / l'assurance avec les bons de prise en charge. */
export function printClaim(data, s) {
  const { claim, insurer, bills } = data;
  const m = (v) => money(v, s);
  const tot = (k) => bills.reduce((a, b) => a + num(b[k]), 0);
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(claim.ClaimID)}</title><style>` +
    '@page{size:A4;margin:14mm}body{font-family:Arial,sans-serif;font-size:11px;color:#222}h1{font-size:18px;margin:0;color:#1B475D}.hd{display:flex;justify-content:space-between;gap:20px;margin-bottom:14px}.box{border:1px solid #ccc;border-radius:6px;padding:8px 10px;min-width:230px}p{margin:2px 0}table{width:100%;border-collapse:collapse;margin-top:8px}th{background:#EAF0EF;text-align:left;padding:6px;font-size:10px;text-transform:uppercase}td{padding:5px 6px;border-bottom:1px solid #ddd}.num{text-align:right}tfoot td{font-weight:bold;border-top:2px solid #1B475D}.sig{display:flex;justify-content:space-between;margin-top:40px}.sig div{width:45%;border-top:1px solid #999;padding-top:6px;text-align:center;color:#555}</style></head><body>' +
    `<div class="hd"><div><h1>BORDEREAU DE TIERS PAYANT</h1><p><b>N° ${esc(claim.ClaimID)}</b> du ${esc(fmtDate(claim.CreatedAt))}</p><p>Période du ${esc(fmtDate(claim.PeriodFrom))} au ${esc(fmtDate(claim.PeriodTo))}</p>` +
    `<p style="margin-top:8px"><b>${esc(s.BusinessName)}</b></p><p>${esc(s.Address || '')}</p><p>${esc(s.Phone || '')}</p></div>` +
    `<div class="box"><p><b>${esc(insurer.Name || claim.InsurerName)}</b> (${esc(insurer.Type || '')})</p><p>${esc(insurer.Address || '')}</p><p>${esc(insurer.ContactPerson || '')} ${esc(insurer.Phone || '')}</p><p>${esc(insurer.Email || '')}</p></div></div>` +
    '<table><thead><tr><th>#</th><th>Facture</th><th>Date</th><th>Patient</th><th>Matricule</th><th>N° bon</th><th class="num">Taux</th><th class="num">Total</th><th class="num">Part patient</th><th class="num">Part assureur</th></tr></thead><tbody>' +
    bills.map((b, i) => `<tr><td>${i + 1}</td><td>${esc(b.BillNo)}</td><td>${esc(fmtDate(b.DateTime))}</td><td>${esc(b.CustomerName)}</td><td>${esc(b.MemberNo)}</td><td>${esc(b.CoverageRef)}</td><td class="num">${num(b.CoverageRate)} %</td><td class="num">${m(b.GrandTotal)}</td><td class="num">${m(b.PatientShare)}</td><td class="num">${m(b.InsurerShare)}</td></tr>`).join('') +
    `</tbody><tfoot><tr><td colspan="7">${bills.length} facture(s)</td><td class="num">${m(tot('GrandTotal'))}</td><td class="num">${m(tot('PatientShare'))}</td><td class="num">${m(tot('InsurerShare'))}</td></tr></tfoot></table>` +
    `<p style="margin-top:14px;font-size:13px">Montant à régler par l'assureur : <b>${m(claim.Amount)}</b>${num(claim.PaidAmount) ? ' · déjà réglé ' + m(claim.PaidAmount) : ''}</p>` +
    '<div class="sig"><div>Cachet et signature de la pharmacie</div><div>Visa de l\'assureur</div></div></body></html>';
  printHtml(html);
}

const A4CSS = '@page{size:A4;margin:14mm}body{font-family:Arial,sans-serif;font-size:11.5px;color:#222}h1{font-size:19px;margin:0;color:#1B475D}.hd{display:flex;justify-content:space-between;gap:20px;margin-bottom:14px}p{margin:2px 0}table{width:100%;border-collapse:collapse;margin-top:10px}th{background:#EAF0EF;text-align:left;padding:6px;font-size:10px;text-transform:uppercase}td{padding:5px 6px;border-bottom:1px solid #ddd}.num{text-align:right}.tot td{font-weight:bold}.grand td{font-weight:bold;font-size:13px;border-top:2px solid #1B475D}.note{margin-top:16px;color:#555;font-size:10.5px}';
const head = (s, title, right) => `<div class="hd"><div><b style="font-size:15px">${esc(s.BusinessName)}</b><p>${esc(s.Address || '')}</p><p>${esc(s.Phone || '')}</p></div><div style="text-align:right"><h1>${title}</h1>${right}</div></div>`;

/** Facture proforma (devis) A4 : aucun stock ne bouge, valable jusqu'à la date indiquée. */
export function printQuote(q, s) {
  const m = (v) => money(v, s);
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(q.QuoteID)}</title><style>${A4CSS}</style></head><body>` +
    head(s, 'FACTURE PROFORMA', `<p><b>N° ${esc(q.QuoteID)}</b></p><p>du ${esc(fmtDate(q.DateTime))}</p><p>valable jusqu'au ${esc(fmtDate(q.ValidUntil))}</p>`) +
    `<p><b>Client :</b> ${esc(q.CustomerName || 'Client de passage')}${q.Mobile ? ' | ' + esc(q.Mobile) : ''}</p>` +
    '<table><thead><tr><th>#</th><th>Désignation</th><th class="num">Qté</th><th class="num">P.U.</th><th class="num">Remise</th><th class="num">Montant</th></tr></thead><tbody>' +
    (q.items || []).map((it, i) => `<tr><td>${i + 1}</td><td>${esc(it.name)}${it.unit && it.unit !== 'box' ? ' (au détail)' : ''}</td><td class="num">${num(it.qty)}</td><td class="num">${m(it.price)}</td><td class="num">${num(it.itemDiscount) ? m(it.itemDiscount) : ''}</td><td class="num">${m(it.lineTotal)}</td></tr>`).join('') +
    `</tbody></table><table style="width:45%;margin-left:55%"><tr class="tot"><td>Sous-total</td><td class="num">${m(q.Subtotal)}</td></tr>` +
    (num(q.DiscountAmount) ? `<tr><td>Remise</td><td class="num">-${m(q.DiscountAmount)}</td></tr>` : '') +
    (num(q.TaxAmount) ? `<tr><td>${esc(s.TaxName || 'Taxe')}</td><td class="num">${m(q.TaxAmount)}</td></tr>` : '') +
    `<tr class="grand"><td>TOTAL</td><td class="num">${m(q.GrandTotal)}</td></tr>` +
    (num(q.InsurerShare) ? `<tr><td>Part ${esc(q.InsurerName)} (${num(q.CoverageRate)} %)</td><td class="num">-${m(q.InsurerShare)}</td></tr><tr class="grand"><td>PART PATIENT</td><td class="num">${m(q.PatientShare)}</td></tr>` : '') +
    '</table>' + stampBlock(s) + '<p class="note">Document sans valeur de facture : les prix sont garantis jusqu\'à la date de validité, sous réserve de disponibilité.</p></body></html>';
  printHtml(html);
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

/** Relevé du mois d'un client (crédit du personnel) : dû au début, achats à crédit, remboursements et retenues, dû à la fin. */
export function printStatement(st, s) {
  const m = (v) => money(v, s);
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>Relevé ${esc(st.month)}</title><style>${A4CSS}</style></head><body>` +
    head(s, 'RELEVÉ DE COMPTE', `<p><b>${esc(st.customer.CustomerName)}</b>${st.customer.IsStaff === 'YES' ? ' (personnel)' : ''}</p><p>Mois : ${esc(st.month)}</p>`) +
    `<p><b>Dû au début du mois :</b> ${m(st.opening)}</p>` +
    '<table><thead><tr><th>Date</th><th>Opération</th><th>Détail</th><th class="num">Montant</th></tr></thead><tbody>' +
    st.entries.map((e) => `<tr><td>${esc(fmtDate(e.DateTime))}</td><td>${esc(e.KindLabel)}</td><td>${esc(e.Notes)}${(e.items || []).length ? '<br><small>' + e.items.map((i) => esc(i.ProductName) + ' x' + num(i.Qty)).join(', ') + '</small>' : ''}</td><td class="num">${['CreditSale', 'OpeningDebt'].includes(e.Kind) ? '' : '-'}${m(e.Amount)}</td></tr>`).join('') +
    `</tbody></table><table style="width:45%;margin-left:55%"><tr class="grand"><td>Dû à la fin du mois</td><td class="num">${m(st.closing)}</td></tr></table></body></html>`;
  printHtml(html);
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
export function printPayslip(slip, s, opts = {}) {
  const r = slip.result || {};
  const e = r.employee || {};
  const n = (v) => (num(v) ? num(v).toLocaleString('fr-FR', { maximumFractionDigits: 0 }) : '');
  const logo = s.LogoImageURL ? absUrl(s.LogoImageURL) : '';
  const rows = (r.lines || []).map((l) => `<tr><td>${esc(l.code)}</td><td>${esc(l.label)}</td><td class="num">${n(l.base)}</td><td class="num">${esc(l.rate || '')}</td><td class="num">${n(l.gain)}</td><td class="num">${n(l.retenue)}</td><td class="num muted">${n(l.employer)}</td></tr>`).join('');
  const css = receiptCss('A4') + 'table.bp td,table.bp th{padding:5px 7px;font-size:11.5px}.muted{color:#666}.grid{display:grid;grid-template-columns:1fr 1fr;gap:4px 24px;font-size:12px;margin:10px 0 4px}.grid b{color:#123544}.box{border:1px solid #cfd8d6;border-radius:8px;padding:10px 12px;margin:10px 0}.net{background:#1B475D;color:#fff;border-radius:8px;padding:12px 16px;display:flex;justify-content:space-between;font-size:18px;font-weight:bold;margin-top:10px}.sig{display:flex;justify-content:space-between;margin-top:34px;font-size:12px}.sig div{width:45%;border-top:1px solid #999;padding-top:6px;text-align:center}';
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>Bulletin ${esc(e.Name)} ${esc(slip.Period)}</title><style>${css}</style></head><body><div class="wrap">` +
    `<div class="head"><div class="biz">${logo ? `<img src="${esc(logo)}"><br>` : ''}<h1>${esc(s.BusinessName)}</h1><p>${esc(s.Address)}<br>${esc(s.Phone)}${s.TaxID ? ' · NINEA ' + esc(s.TaxID) : ''}</p></div>` +
    `<div class="meta"><b>${r.contract === 'Contrat de prestation' ? 'ÉTAT DE PAIEMENT DE PRESTATION' : 'BULLETIN DE PAIE'}</b><br>Période : ${esc(periodLabel(slip.Period))}<br>N° ${esc(slip.SlipID)}${opts.draft ? '<br><span style="color:#b45309">Projet (paie non validée)</span>' : ''}</div></div>` +
    `<div class="box"><div class="grid"><span>Salarié : <b>${esc(e.Name)}</b></span><span>Matricule : <b>${esc(e.Matricule)}</b></span>` +
    `<span>Emploi : ${esc(e.Position)}${e.Category ? ' · catégorie ' + esc(e.Category) : ''}</span><span>Date d'embauche : ${esc(fmtDate(e.HireDate))}</span>` +
    `<span>Contrat : ${esc(e.ContractType)}${e.EmpCategory ? ' · ' + esc(e.EmpCategory) : ''}</span><span>Situation : ${esc(e.MaritalStatus)} · ${num(e.Children)} enfant(s) · ${esc(r.parts)} part(s)</span>` +
    `<span>N° IPRES : ${esc(e.IpresNo || '-')}</span><span>N° CSS : ${esc(e.CssNo || '-')}</span></div></div>` +
    `<table class="bp"><thead><tr><th>Code</th><th>Désignation</th><th class="num">Base</th><th class="num">Taux sal. / pat.</th><th class="num">Gains</th><th class="num">Retenues</th><th class="num">Part patronale</th></tr></thead><tbody>${rows}</tbody>` +
    `<tfoot><tr class="tot"><td></td><td><b>Totaux</b></td><td></td><td></td><td class="num"><b>${n(r.gross)}</b></td><td class="num"><b>${n(num(r.employeeSocial) + num(r.taxes) + num(r.deductions))}</b></td><td class="num"><b>${n(r.employerCharges)}</b></td></tr></tfoot></table>` +
    `<div class="grid"><span>Salaire brut : <b>${n(r.gross)}</b></span><span>Brut imposable : <b>${n(r.taxable)}</b></span><span>Cotisations salariales : <b>${n(r.employeeSocial)}</b></span><span>Impôts (IR, TRIMF) : <b>${n(r.taxes)}</b></span>` +
    `<span>Salaire net : <b>${n(r.net)}</b></span><span>Coût total employeur : <b>${n(r.employerCost)}</b></span><span>Congés acquis ce mois : <b>${esc(String(Math.round(num(r.leaveAcquired) * 100) / 100))} j</b></span><span>Solde de congés : <b>${esc(e.LeaveBalance ?? '-')} j</b></span></div>` +
    `<div class="net"><span>NET À PAYER</span><span>${money(r.netToPay, s)}</span></div><p style="font-size:12px;margin:6px 0 0">Arrêté le présent bulletin à la somme de <b>${esc(numberToWords(r.netToPay))} francs CFA</b>.</p>` +
    `<div class="sig"><div>L'employeur${s.StampImageURL && !opts.draft ? `<br><img src="${esc(absUrl(s.StampImageURL))}" style="max-width:130px;max-height:90px;object-fit:contain;transform:rotate(-6deg);opacity:.9">` : ''}</div><div>Le salarié</div></div>` +
    `<p class="foot">Pour vous aider à faire valoir vos droits, conservez ce bulletin sans limitation de durée.</p></div></body></html>`;
  printHtml(html);
}

/** Cachet et signature (factures A4, proformas, bulletins) : image transparente téléversée dans Paramètres. */
export function stampBlock(s) {
  if (!s.StampImageURL && !s.SignatureLabel) return '';
  return `<div style="display:flex;justify-content:flex-end;margin-top:22px"><div style="text-align:center;min-width:200px;font-size:12px;color:#333">${esc(s.SignatureLabel || '')}` +
    (s.StampImageURL ? `<br><img src="${esc(absUrl(s.StampImageURL))}" style="max-width:170px;max-height:120px;object-fit:contain;transform:rotate(-6deg);opacity:.92;margin-top:4px">` : '<div style="height:60px"></div>') + '</div></div>';
}

/** Liste A4 simple (stock rayon, réserve, transferts, écarts...) : titre, sous-titre, en-têtes et lignes déjà formatées. */
export function printList(title, subtitle, headers, rows, s = {}, opts = {}) {
  const num = opts.num || [];
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(title)}</title><style>` +
    `@page{size:A4 ${opts.landscape ? 'landscape' : 'portrait'};margin:12mm}body{font-family:Arial,sans-serif;font-size:11.5px;color:#222}h1{font-size:17px;margin:0 0 2px;color:#1B475D}p{margin:0 0 12px;color:#555}` +
    'table{width:100%;border-collapse:collapse}th{background:#EAF0EF;text-align:left;padding:6px 8px;font-size:10.5px;text-transform:uppercase}td{padding:5.5px 8px;border-bottom:1px solid #ddd}.n{text-align:right}.box{display:inline-block;width:46px;height:16px;border:1px solid #999}</style></head><body>' +
    `<h1>${esc(s.BusinessName || '')}${s.BusinessName ? ' - ' : ''}${esc(title)}</h1><p>${esc(subtitle || '')} | imprimé le ${esc(new Date().toLocaleString('fr-FR'))}</p>` +
    `<table><thead><tr>${headers.map((h, i) => `<th class="${num.includes(i) ? 'n' : ''}">${esc(h)}</th>`).join('')}</tr></thead><tbody>` +
    rows.map((r) => `<tr>${r.map((v, i) => `<td class="${num.includes(i) ? 'n' : ''}">${v === '[ ]' ? '<span class="box"></span>' : esc(v)}</td>`).join('')}</tr>`).join('') +
    '</tbody></table></body></html>';
  printHtml(html);
}
