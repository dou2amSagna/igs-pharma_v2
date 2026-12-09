// Génération des PDF (reçu 80 mm ou facture A4) dans le navigateur, avec jsPDF chargé à la demande.
// Le même PDF sert au téléchargement, au partage WhatsApp et à la pièce jointe de l'e-mail.
import { money, num, fmtDate, lineGross, lineDiscount } from './format.js';

// Les polices standard des PDF ne gèrent pas les espaces fines insécables du format français.
const t = (v) => String(v ?? '').replace(/[  ]/g, ' ');

export const DOC_LABEL = { receipt: 'Reçu', invoice: 'Facture' };
export const pdfFileName = (bill, kind) => `${kind === 'invoice' ? 'Facture' : 'Recu'}_${bill.BillNo}.pdf`;

export async function makeBillPdf(bill, items, s, kind) {
  const { jsPDF } = await import('jspdf');
  const doc = kind === 'invoice' ? invoicePdf(jsPDF, bill, items, s) : receiptPdf(jsPDF, bill, items, s);
  const blob = doc.output('blob');
  const base64 = doc.output('datauristring').split(',')[1];
  return { blob, base64, name: pdfFileName(bill, kind) };
}

const rxLine = (b) => (b.RxVerified === 'YES' ? `Ordonnance vérifiée${b.PrescriptionRef ? ' n° ' + b.PrescriptionRef : ''}${b.PrescriberName ? ' - Dr ' + b.PrescriberName : ''}` : '');

/* ---------- reçu thermique 80 mm ---------- */
function receiptPdf(jsPDF, b, items, s) {
  const m = (v) => t(money(v, s));
  const W = 80, L = 4, R = W - 4;
  const extra = [b.DiscountAmount, b.TaxAmount, b.ServiceCharge, b.ChangeDue].filter((v) => num(v)).length;
  const H = 96 + items.length * 9 + extra * 4.5 + (rxLine(b) ? 8 : 0);
  const doc = new jsPDF({ unit: 'mm', format: [W, H] });
  let y = 7;
  const center = (txt, size, bold) => { doc.setFont('helvetica', bold ? 'bold' : 'normal').setFontSize(size); doc.splitTextToSize(t(txt), W - 8).forEach((l) => { doc.text(l, W / 2, y, { align: 'center' }); y += size * 0.42; }); };
  const row = (a, c, bold, size = 8.5) => { doc.setFont('courier', bold ? 'bold' : 'normal').setFontSize(size); doc.text(t(a), L, y); doc.text(t(c), R, y, { align: 'right' }); y += size * 0.45; };
  const line = () => { doc.setLineDashPattern([0.8, 0.8], 0).setLineWidth(0.2).line(L, y - 1.5, R, y - 1.5); y += 2.5; };
  const txt = (s2, size = 8.5) => { doc.setFont('courier', 'normal').setFontSize(size); doc.splitTextToSize(t(s2), R - L).forEach((l) => { doc.text(l, L, y); y += size * 0.42; }); };

  center(s.BusinessName, 12, true);
  if (s.Address) center(s.Address, 7.5);
  if (s.Phone) center(s.Phone, 7.5);
  y += 1; line();
  if (b.Provisional) { center('Ticket provisoire (hors ligne)', 9, true); y += 1; }
  txt('Reçu : ' + b.BillNo);
  txt(fmtDate(b.DateTime) + '  Caissier : ' + b.Cashier);
  if (b.CustomerName && b.CustomerName !== 'Client de passage') txt('Client : ' + b.CustomerName);
  if (rxLine(b)) txt(rxLine(b), 7.5);
  if (num(b.InsurerShare)) txt(`Tiers payant : ${b.InsurerName} · ${b.MemberNo}${b.CoverageRef ? ' · bon ' + b.CoverageRef : ''}`, 7.5);
  line();
  items.forEach((it) => {
    doc.setFont('courier', 'normal').setFontSize(8.5);
    const name = doc.splitTextToSize(t(it.ProductName), 48);
    doc.text(name[0], L, y); doc.text(m(lineGross(it)), R, y, { align: 'right' }); y += 3.6;
    doc.setFontSize(7); doc.text(t(`${it.Qty} x ${m(it.Price)}${lineDiscount(it) ? '  remise -' + m(lineDiscount(it)) : ''}`), L, y); y += 3.8;
  });
  line();
  row('Sous-total', m(b.Subtotal));
  if (num(b.DiscountAmount)) row('Remise', '-' + m(b.DiscountAmount));
  if (num(b.TaxAmount)) row(s.TaxName || 'Taxe', m(b.TaxAmount));
  if (num(b.ServiceCharge)) row('Livraison', m(b.ServiceCharge));
  y += 1; row('TOTAL', m(b.GrandTotal), true, 10.5); y += 0.5;
  if (num(b.InsurerShare)) { row('Part assureur ' + num(b.CoverageRate) + ' %', '-' + m(b.InsurerShare)); row('PART PATIENT', m(b.PatientShare), true, 10); }
  row('Payé (' + b.PaymentMode + ')', m(b.PaidAmount));
  if (num(b.ChangeDue)) row('Monnaie', m(b.ChangeDue));
  line();
  if (s.ReceiptFooterText) center(s.ReceiptFooterText, 7.5);
  if (b.Status === 'Void') center('*** FACTURE ANNULÉE ***', 9, true);
  return doc;
}

/* ---------- facture A4 ---------- */
function invoicePdf(jsPDF, b, items, s) {
  const m = (v) => t(money(v, s));
  const doc = new jsPDF({ unit: 'mm', format: 'a4' });
  const L = 16, R = 194;
  const brand = [27, 71, 93];
  let y = 20;

  doc.setFont('helvetica', 'bold').setFontSize(18).setTextColor(...brand).text(t(s.BusinessName), L, y);
  doc.setFont('helvetica', 'normal').setFontSize(9).setTextColor(90);
  [s.Address, [s.Phone, s.Email].filter(Boolean).join(' | '), s.Website].filter(Boolean).forEach((l, i) => doc.text(t(l), L, y + 6 + i * 4.5));
  doc.setFont('helvetica', 'bold').setFontSize(14).setTextColor(20).text(b.Provisional ? 'FACTURE PROVISOIRE' : 'FACTURE', R, y, { align: 'right' });
  doc.setFont('helvetica', 'normal').setFontSize(9.5).setTextColor(60);
  [t(b.BillNo), t(fmtDate(b.DateTime)), t('Caissier : ' + b.Cashier), b.TableNumber ? t('Comptoir : ' + b.TableNumber) : ''].filter(Boolean)
    .forEach((l, i) => doc.text(l, R, y + 6 + i * 4.5, { align: 'right' }));
  y += 26;
  doc.setDrawColor(...brand).setLineWidth(0.8).line(L, y, R, y);
  y += 8;
  doc.setTextColor(20).setFont('helvetica', 'bold').setFontSize(10).text('Client :', L, y);
  doc.setFont('helvetica', 'normal').text(t((b.CustomerName || 'Client de passage') + (b.Mobile ? ' | ' + b.Mobile : '')), L + 16, y);
  if (rxLine(b)) { y += 5.5; doc.setFontSize(9).setTextColor(60).text(t(rxLine(b)), L, y); }
  if (num(b.InsurerShare)) { y += 5.5; doc.setFontSize(9).setTextColor(60).text(t(`Tiers payant : ${b.InsurerName} · matricule ${b.MemberNo}${b.CoverageRef ? ' · bon n° ' + b.CoverageRef : ''}`), L, y); }
  y += 9;

  const cols = [{ x: L + 2, l: '#' }, { x: L + 10, l: 'Article' }, { x: 132, l: 'Qté', a: 'right' }, { x: 160, l: 'P.U.', a: 'right' }, { x: R - 2, l: 'Montant', a: 'right' }];
  const header = () => {
    doc.setFillColor(234, 240, 239).rect(L, y - 5, R - L, 8, 'F');
    doc.setFont('helvetica', 'bold').setFontSize(8.5).setTextColor(18, 53, 68);
    cols.forEach((c) => doc.text(c.l.toUpperCase(), c.x, y, { align: c.a || 'left' }));
    y += 8;
  };
  header();
  doc.setFont('helvetica', 'normal').setFontSize(9.5).setTextColor(20);
  items.forEach((it, i) => {
    const name = doc.splitTextToSize(t(it.ProductName), 98);
    const sub = it.ExpiryDate ? t(`Exp. ${fmtDate(it.ExpiryDate)}`) : '';
    const disc = lineDiscount(it);
    // la remise de la ligne s'écrit sous le montant : la ligne prend alors au moins deux hauteurs
    const h = Math.max(name.length * 4.5 + (sub ? 4 : 0), disc ? 8.5 : 0) + 3;
    if (y + h > 262) { doc.addPage(); y = 20; header(); doc.setFont('helvetica', 'normal').setFontSize(9.5).setTextColor(20); }
    doc.text(String(i + 1), cols[0].x, y);
    doc.text(name, cols[1].x, y);
    doc.text(t(it.Qty), cols[2].x, y, { align: 'right' });
    doc.text(m(it.Price), cols[3].x, y, { align: 'right' });
    doc.text(m(lineGross(it)), cols[4].x, y, { align: 'right' });
    if (disc) { doc.setFontSize(8).setTextColor(120).text('remise -' + m(disc), cols[4].x, y + 4.5, { align: 'right' }); doc.setFontSize(9.5).setTextColor(20); }
    if (sub) { doc.setFontSize(8).setTextColor(120).text(sub, cols[1].x, y + name.length * 4.5); doc.setFontSize(9.5).setTextColor(20); }
    y += h;
    doc.setDrawColor(228).setLineWidth(0.2).line(L, y - 2.5, R, y - 2.5);
  });

  if (y > 230) { doc.addPage(); y = 24; }
  y += 4;
  const tot = (lab, val, bold) => { doc.setFont('helvetica', bold ? 'bold' : 'normal').setFontSize(bold ? 12 : 10); doc.text(t(lab), 130, y); doc.text(val, R - 2, y, { align: 'right' }); y += bold ? 7 : 5.5; };
  tot('Sous-total', m(b.Subtotal));
  if (num(b.DiscountAmount)) tot('Remise', '-' + m(b.DiscountAmount));
  if (num(b.TaxAmount)) tot(s.TaxName || 'Taxe', m(b.TaxAmount));
  if (num(b.ServiceCharge)) tot('Frais de livraison', m(b.ServiceCharge));
  doc.setDrawColor(...brand).setLineWidth(0.6).line(128, y - 3, R, y - 3); y += 2;
  tot('TOTAL', m(b.GrandTotal), true);
  if (num(b.InsurerShare)) { tot(`Part ${b.InsurerName} (${num(b.CoverageRate)} %)`, '-' + m(b.InsurerShare)); tot('PART PATIENT', m(b.PatientShare), true); }
  tot('Payé (' + b.PaymentMode + ')', m(b.PaidAmount));
  if (num(b.ChangeDue)) tot('Monnaie rendue', m(b.ChangeDue));
  if (num(b.RefundAmount)) tot('Remboursé', '-' + m(b.RefundAmount));
  if (b.Status === 'Void') { y += 4; doc.setFont('helvetica', 'bold').setFontSize(13).setTextColor(176, 87, 60).text('FACTURE ANNULÉE', R - 2, y, { align: 'right' }); }

  doc.setFont('helvetica', 'normal').setFontSize(9).setTextColor(110);
  doc.setDrawColor(190).setLineDashPattern([1, 1], 0).line(L, 276, R, 276);
  doc.text(t(s.ReceiptFooterText || ''), 105, 282, { align: 'center' });
  return doc;
}
