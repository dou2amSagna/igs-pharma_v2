// Génération des PDF (reçu 80 mm ou facture A4) dans le navigateur, avec jsPDF chargé à la demande.
// Le même PDF sert au téléchargement, au partage WhatsApp et à la pièce jointe de l'e-mail.
import QRCode from 'qrcode';
import { money, num, fmtDate, lineGross, lineDiscount } from './format.js';
import { billDoc, billStamp, quoteDoc } from './invoiceDoc.js';
import { numberToWords } from './print.js';
import { signPdf, TICKET_SIGNATURE_MM } from './brand.js';
import { designOf, designSettings, inkOn } from './docDesign.js';

// Les polices standard des PDF ne gèrent pas les espaces fines insécables du format français.
const t = (v) => String(v ?? '').replace(/[  ]/g, ' ');

export const DOC_LABEL = { receipt: 'Reçu', invoice: 'Facture' };
export const pdfFileName = (bill, kind) => `${kind === 'invoice' ? 'Facture' : 'Recu'}_${bill.BillNo}.pdf`;

/** Facture proforma (devis de la caisse) au même modèle A4 que la facture. */
export async function makeQuotePdf(q, s) {
  const { jsPDF } = await import('jspdf');
  const imgs = await docImgs(s, 'quote');
  const doc = signPdf(invoicePdf(jsPDF, {}, [], s, imgs, quoteDoc(q)));
  return { blob: doc.output('blob'), name: ('Proforma_' + q.QuoteID).replace(/[^\w.-]+/g, '_') + '.pdf' };
}

export async function makeBillPdf(bill, items, s, kind) {
  const { jsPDF } = await import('jspdf');
  const imgs = kind === 'invoice' ? await docImgs(s, 'invoice') : {};
  const doc = signPdf(kind === 'invoice' ? invoicePdf(jsPDF, bill, items, s, imgs) : receiptPdf(jsPDF, bill, items, s));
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
  const H = 96 + items.length * 9 + extra * 4.5 + (rxLine(b) ? 8 : 0) + (billStamp(b) ? 16 : 0) + (num(b.RefundAmount) ? 4.5 : 0) + TICKET_SIGNATURE_MM;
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
  if (num(b.RefundAmount)) row('Remboursé', '-' + m(b.RefundAmount));
  const st = billStamp(b);
  if (st) {
    y += 3;
    doc.setLineDashPattern([], 0).setLineWidth(0.7).rect(12, y - 5, W - 24, 10).setLineWidth(0.25).rect(13.2, y - 3.8, W - 26.4, 7.6);
    doc.setFont('helvetica', 'bold').setFontSize(14).text(t(st.text), W / 2, y + 1.8, { align: 'center' });
    y += 10;
  }
  line();
  if (s.ReceiptFooterText) center(s.ReceiptFooterText, 7.5);
  return doc;
}

/* ---------- facture A4 (modèle IGS : bandeaux, « Facturé à », tableau numéroté, QR, cachet, somme en lettres) ---------- */
const hex = (h, d) => { const m = /^#?([0-9a-f]{6})$/i.exec(String(h || '')); const v = parseInt(m ? m[1] : d, 16); return [(v >> 16) & 255, (v >> 8) & 255, v & 255]; };
const n0 = (v) => t(Math.round(num(v)).toLocaleString('fr-FR'));

/** Image du logo ou du cachet en data URL (ignorée si elle ne se charge pas). */
export async function imgData(url) {
  if (!url) return null;
  try {
    const r = await fetch(url.startsWith('/') ? location.origin + url : url);
    if (!r.ok) return null;
    const blob = await r.blob();
    const data = await new Promise((ok, ko) => { const f = new FileReader(); f.onload = () => ok(f.result); f.onerror = ko; f.readAsDataURL(blob); });
    const dim = await new Promise((ok) => { const i = new Image(); i.onload = () => ok({ w: i.naturalWidth, h: i.naturalHeight }); i.onerror = () => ok(null); i.src = data; });
    return dim ? { data, ...dim, fmt: /png/i.test(blob.type) ? 'PNG' : 'JPEG' } : null;
  } catch (e) {
    return null;
  }
}
const fit = (img, w, h) => { const k = Math.min(w / img.w, h / img.h); return [img.w * k, img.h * k]; };
/** Case « Signature et cachet » : cachet incliné, signature posée dessus ; renvoie la hauteur utilisée (0 = rien). */
function sigStamp(doc, imgs, cx, top) {
  let h = 0;
  if (imgs.stamp) { const [w, hh] = fit(imgs.stamp, 34, 24); doc.addImage(imgs.stamp.data, imgs.stamp.fmt, cx - w / 2, top, w, hh, undefined, undefined, 8); h = hh; }
  if (imgs.sign) { const [w, hh] = fit(imgs.sign, 38, 18); doc.addImage(imgs.sign.data, imgs.sign.fmt, cx - w / 2, top + Math.max(0, (h - hh) / 2), w, hh); h = Math.max(h, hh); }
  return h;
}

function poly(doc, pts, style = 'F') {
  const [x0, y0] = pts[0];
  doc.lines(pts.slice(1).map((p, i) => [p[0] - pts[i][0], p[1] - pts[i][1]]), x0, y0, [1, 1], style, true);
}

function stampPdf(doc, st, cx, cy, extra) {
  const col = st.cls === 'paid' ? [30, 122, 70] : st.cls === 'refund' ? [31, 95, 168] : [198, 40, 40];
  const ang = -14 * Math.PI / 180;
  doc.setFont('helvetica', 'bold').setFontSize(26);
  const w = doc.getTextWidth(t(st.text)) + 12; const h = extra ? 19 : 14;
  const rot = (x, y) => [cx + x * Math.cos(ang) - y * Math.sin(ang), cy + x * Math.sin(ang) + y * Math.cos(ang)];
  const box = (k) => [rot(-w / 2 - k, -h / 2 - k), rot(w / 2 + k, -h / 2 - k), rot(w / 2 + k, h / 2 + k), rot(-w / 2 - k, h / 2 + k)];
  const gs = doc.GState ? new doc.GState({ opacity: 0.6 }) : null;
  if (gs) { doc.saveGraphicsState(); doc.setGState(gs); }
  doc.setDrawColor(...col).setLineWidth(0.9).setLineDashPattern([], 0);
  poly(doc, box(0), 'S'); doc.setLineWidth(0.35); poly(doc, box(1.4), 'S');
  doc.setTextColor(...col);
  const tw = doc.getTextWidth(t(st.text));
  const [tx, ty] = rot(-tw / 2, extra ? 0.5 : 3.2);
  doc.text(t(st.text), tx, ty, { angle: 14 });
  if (extra) { doc.setFontSize(8.5); const ew = doc.getTextWidth(t(extra)); const [ex, ey] = rot(-ew / 2, 6.5); doc.text(t(extra), ex, ey, { angle: 14 }); }
  if (gs) doc.restoreGraphicsState();
}

function qrPdf(doc, text, x, y, size) {
  try {
    const q = QRCode.create(String(text || ''), { errorCorrectionLevel: 'M' }).modules;
    const k = size / q.size;
    doc.setFillColor(0, 0, 0);
    for (let r = 0; r < q.size; r++) for (let c = 0; c < q.size; c++) if (q.data[r * q.size + c]) doc.rect(x + c * k, y + r * k, k + 0.02, k + 0.02, 'F');
  } catch (e) { /* QR facultatif */ }
}

/** Logo, cachet et signature d'une facture ou d'une proforma, selon le réglage de la pharmacie (mark : filigrane). */
async function docImgs(s0, kind) {
  const s = designSettings(s0, kind);
  const [logo, mark, stamp, sign] = await Promise.all([s.LogoImageURL, s0.LogoImageURL, s.StampImageURL, s.SignatureImageURL].map(imgData));
  return { logo, mark, stamp, sign };
}

/** Logo en filigrane au milieu de la page (dessiné en premier). */
function watermark(doc, img) {
  if (!img || !doc.GState) return;
  const [w, h] = fit(img, 110, 110);
  doc.saveGraphicsState(); doc.setGState(new doc.GState({ opacity: 0.06 }));
  doc.addImage(img.data, img.fmt, 105 - w / 2, 148 - h / 2, w, h);
  doc.restoreGraphicsState();
}

/** Bandes de la page et barres de couleur, selon le modèle choisi (Administration › Format des documents). */
export function pdfTheme(doc, des) {
  const W = 210, L = 14, R = 196;
  const C1 = hex(des.c1, '14B8A6'), C2 = hex(des.c2, '1B3A5C'), INK = hex(inkOn(des.c1), 'FFFFFF');
  const bandsTop = () => {
    if (des.model === 'igs') {
      doc.setFillColor(...C2).rect(0, 0, W, 5, 'F');
      doc.setFillColor(...C1); poly(doc, [[W * 0.54 + 9, 0], [W, 0], [W, 10], [W * 0.54, 10]]); poly(doc, [[0, 0], [W * 0.3, 0], [W * 0.3 - 7, 8], [0, 8]]);
    } else if (des.model === 'moderne') doc.setFillColor(...C1).rect(0, 0, W, 6, 'F');
  };
  const bandsBottom = () => {
    if (des.model === 'igs') {
      doc.setFillColor(...C2).rect(0, 293, W, 4, 'F');
      doc.setFillColor(...C1); poly(doc, [[0, 289], [W * 0.42 - 7, 289], [W * 0.42, 297], [0, 297]]);
    } else if (des.model === 'moderne') doc.setFillColor(...C1).rect(0, 294, W, 3, 'F');
    else if (des.model === 'classique') doc.setFillColor(...C1).rect(L, 289, R - L, 0.8, 'F');
  };
  /** Barre des titres de colonnes ou du total ; renvoie la couleur du texte à poser dessus. */
  const bar = (x, y, w, h, both = false) => {
    if (des.model !== 'epure') { doc.setFillColor(...C1).rect(x, y, w, h, 'F'); return INK; }
    doc.setLineDashPattern([], 0).setDrawColor(...C1).setLineWidth(0.5).line(x, y + h, x + w, y + h);
    if (both) doc.line(x, y, x + w, y);
    return C1;
  };
  return { C1, C2, INK, bandsTop, bandsBottom, bar };
}

/** En-tête de la première page : logo (ou croix), nom, slogan et lignes libres, titre à droite. Renvoie la hauteur du texte suivant. */
export function pdfHead(doc, des, s, imgs, title) {
  const { C1, C2, INK, bandsTop } = pdfTheme(doc, des);
  const L = 14, R = 196, W = 210, y = 18;
  const color = des.model === 'moderne';
  const extra = des.lineList;
  const bottom = Math.max(y + 15, y + 11 + extra.length * 3.7);
  if (color) { doc.setFillColor(...C1).rect(0, 0, W, bottom + 2, 'F'); doc.setFillColor(...C2).rect(0, bottom + 2, W, 1.4, 'F'); } else bandsTop();
  let bx = L;
  if (imgs.logo) {
    const [w, h] = fit(imgs.logo, 30, 16);
    if (color) doc.setFillColor(255, 255, 255).roundedRect(L - 1.5, y - 3.5, w + 3, h + 3, 1.5, 1.5, 'F');
    doc.addImage(imgs.logo.data, imgs.logo.fmt, L, y - 2, w, h); bx = L + w + 4;
  } else {
    const [bg, fg] = color ? [[255, 255, 255], C1] : [C1, INK];
    doc.setFillColor(...bg).roundedRect(L, y - 2, 14, 14, 3, 3, 'F'); doc.setFillColor(...fg).rect(L + 5.6, y + 1, 2.8, 8, 'F').rect(L + 3, y + 3.6, 8, 2.8, 'F'); bx = L + 18;
  }
  const grey = color ? INK : [107, 119, 133];
  doc.setFont('helvetica', 'bold').setFontSize(title.length > 16 ? 14 : 17);
  const tw = doc.getTextWidth(t(title));
  doc.setTextColor(...(color ? INK : C2)).text(t(title), R, y + 6, { align: 'right' });
  // nom long : réduit pour ne jamais passer sous le titre
  const room = R - tw - 5 - bx;
  let size = 15; doc.setFontSize(size);
  while (size > 8.5 && doc.getTextWidth(t(s.BusinessName)) > room) { size -= 0.5; doc.setFontSize(size); }
  doc.setTextColor(...(color ? INK : C1)).text(t(s.BusinessName), bx, y + 4);
  doc.setFont('helvetica', 'normal').setFontSize(8.5).setTextColor(...grey).text(t(s.InvoiceTagline || ['Pharmacie', s.City].filter(Boolean).join(' · ')), bx, y + 9);
  doc.setFontSize(8); extra.forEach((l, i) => doc.text(doc.splitTextToSize(t(l), R - bx)[0], bx, y + 12.8 + i * 3.7));
  if (des.model === 'classique') doc.setFillColor(...C1).rect(L, bottom + 0.5, R - L, 0.9, 'F');
  if (des.model === 'epure') doc.setDrawColor(213, 220, 225).setLineWidth(0.3).line(L, bottom + 0.5, R, bottom + 0.5);
  return bottom + (des.model === 'igs' ? 5 : color ? 12 : 8);
}

function invoicePdf(jsPDF, b, items, s0, imgs = {}, doc0 = null) {
  const D = doc0 || billDoc(b, items);
  const quote = D.kind === 'quote';
  const des = designOf(s0, quote ? 'quote' : 'invoice');
  const s = designSettings(s0, des.kind);
  const m = (v) => t(money(v, s));
  const doc = new jsPDF({ unit: 'mm', format: 'a4' });
  const W = 210, L = 14, R = 196;
  if (des.custom && des.show.watermark) watermark(doc, imgs.mark || imgs.logo);
  const { C1, C2, bandsTop, bandsBottom, bar } = pdfTheme(doc, des);
  let y = pdfHead(doc, des, s, imgs, des.title && /^FACTURE( PROFORMA)?$/.test(D.title) ? des.title : D.title);
  // références et client
  const meta = [[quote ? 'Proforma n°' : 'Facture n°', D.no], ['Date', D.date], D.until ? ['Valable jusqu\'au', D.until] : null, D.cashier ? ['Caissier', D.cashier] : null].filter(Boolean);
  doc.setFontSize(9.5);
  meta.forEach(([k, v], i) => { doc.setFont('helvetica', 'normal').setTextColor(107, 119, 133).text(t(k), L, y + i * 5.2); doc.setFont('helvetica', 'bold').setTextColor(29, 39, 51).text(t(v), L + 28, y + i * 5.2); });
  const cx = 110; const cliLines = [D.cli.phone ? 'Tél. ' + D.cli.phone : '', D.cli.address].filter(Boolean);
  const ch = 11 + cliLines.length * 4.5;
  doc.setFillColor(246, 249, 250).rect(cx, y - 4.5, R - cx, ch, 'F'); doc.setFillColor(...C1).rect(cx, y - 4.5, 1, ch, 'F');
  doc.setFont('helvetica', 'normal').setFontSize(7.5).setTextColor(107, 119, 133).text('FACTURÉ À', cx + 4, y - 0.5);
  doc.setFont('helvetica', 'bold').setFontSize(11).setTextColor(29, 39, 51).text(t(D.cli.name || (quote ? 'Client de passage' : 'Client fidèle')), cx + 4, y + 4.5);
  doc.setFont('helvetica', 'normal').setFontSize(9); cliLines.forEach((l, i) => doc.text(t(l), cx + 4, y + 9 + i * 4.5));
  y += Math.max(meta.length * 5.2, ch - 4) + 3;
  const notes = [...(D.extra || [])];
  if (D.refund && D.stamp?.cls !== 'refund') notes.push('Retour d’articles : ' + money(D.refund, s) + ' remboursé(s) au client.');
  doc.setFont('helvetica', 'normal').setFontSize(8.5).setTextColor(85, 96, 108);
  notes.forEach((x) => { doc.text(t(x), L, y); y += 4.2; });
  y += 2;
  // tableau
  const cols = [{ x: L + 2, l: 'N°' }, { x: L + 13, l: 'Désignation' }, { x: 142, l: 'Prix unitaire', a: 'right' }, { x: 160, l: 'Qté', a: 'right' }, { x: R - 2, l: 'Total', a: 'right' }];
  const header = () => {
    const ink = bar(L, y - 4.8, R - L, 7.5);
    doc.setFont('helvetica', 'bold').setFontSize(8.5).setTextColor(...ink);
    cols.forEach((c) => doc.text(t(c.l), c.x, y, { align: c.a || 'left' }));
    y += 7;
  };
  header();
  const sub = (it) => (des.show.lots ? it.sub : '');
  const rows = D.items.length ? D.items : [];
  rows.forEach((it, i) => {
    doc.setFont('helvetica', 'normal').setFontSize(9);
    const name = doc.splitTextToSize(t(it.name), 92);
    const h = name.length * 4.2 + (sub(it) || it.disc ? 3.6 : 0) + 2.6;
    if (y + h > 250) { bandsBottom(); doc.addPage(); bandsTop(); y = 20; header(); doc.setFont('helvetica', 'normal').setFontSize(9); }
    if (i % 2) doc.setFillColor(246, 249, 250).rect(L, y - 4.2, R - L, h, 'F');
    doc.setTextColor(29, 39, 51);
    doc.text(String(i + 1).padStart(2, '0'), cols[0].x, y); doc.text(name, cols[1].x, y);
    doc.text(n0(it.price), cols[2].x, y, { align: 'right' }); doc.text(t(it.qty), cols[3].x, y, { align: 'right' }); doc.text(n0(it.amount), cols[4].x, y, { align: 'right' });
    doc.setFontSize(7.5).setTextColor(123, 135, 148);
    if (sub(it)) doc.text(t(it.sub), cols[1].x, y + name.length * 4.2 - 0.6);
    if (it.disc) doc.text('remise -' + n0(it.disc), cols[4].x, y + 3.6, { align: 'right' });
    y += h;
    doc.setDrawColor(237, 240, 242).setLineWidth(0.2).line(L, y - 4.2, R, y - 4.2);
  });
  for (let k = rows.length; k < 6; k++) { if (k % 2) doc.setFillColor(246, 249, 250).rect(L, y - 4.2, R - L, 6, 'F'); y += 6; doc.setDrawColor(237, 240, 242).line(L, y - 4.2, R, y - 4.2); }
  if (y > 205) { bandsBottom(); doc.addPage(); bandsTop(); y = 22; }
  y += 4;
  const top = y;
  // gauche : remerciements, conditions, QR et coordonnées
  doc.setFont('helvetica', 'bold').setFontSize(11).setTextColor(...C2).text('Merci pour votre confiance', L, y);
  doc.setFontSize(8).setTextColor(29, 39, 51).text('Conditions', L, y + 6);
  doc.setFont('helvetica', 'normal').setTextColor(85, 96, 108);
  const terms = doc.splitTextToSize(t(s.InvoiceTerms || 'Les médicaments délivrés ne sont ni repris ni échangés, sauf erreur de délivrance. Conservez cette facture pour votre assurance ou votre mutuelle.'), 92);
  doc.text(terms, L, y + 10);
  const qy = y + 12 + terms.length * 3.5;
  if (des.show.qr) qrPdf(doc, D.verify || [s.BusinessName, s.Address ? 'Adresse : ' + s.Address : '', s.Phone ? 'Tél : ' + s.Phone : '', (quote ? 'Proforma ' : 'Facture ') + D.no + ' du ' + D.date, 'Total : ' + money(D.total, s)].filter(Boolean).join('\n'), L, qy, 22);
  const qx = des.show.qr ? 26 : 0;
  const ids = [s.TaxID ? 'NINEA ' + s.TaxID : '', s.RCCM ? 'RCCM ' + s.RCCM : ''].filter(Boolean).join(' · ');
  doc.setFont('helvetica', 'bold').setFontSize(8).setTextColor(29, 39, 51).text(t(s.BusinessName), L + qx, qy + 3);
  doc.setFont('helvetica', 'normal').setTextColor(85, 96, 108);
  [s.Address, s.Phone ? 'Tél. ' + s.Phone : '', s.Email, ids].filter(Boolean).forEach((l, i) => doc.text(doc.splitTextToSize(t(l), 66)[0], L + qx, qy + 7 + i * 3.8));
  // droite : totaux, règlement, signature et cachet
  const X = 118; let ry = top;
  const tr = (k, v, o = {}) => {
    doc.setFont('helvetica', o.bold ? 'bold' : 'normal').setFontSize(o.small ? 8 : 9.5).setTextColor(...(o.color || (o.small ? [85, 96, 108] : [29, 39, 51])));
    doc.text(t(k), X + (o.small ? 4 : 1), ry); doc.text(t(v), R - 1, ry, { align: 'right' }); ry += o.small ? 4 : 5.4;
  };
  tr('Sous-total', n0(D.subtotal), { bold: false });
  if (D.discount) tr('Remise', '-' + n0(D.discount));
  tr(s.TaxName || 'TVA', D.tva ? n0(D.tva) : 'Exonéré');
  const totInk = bar(X, ry - 4.4, R - X, 7.6, true);
  doc.setFont('helvetica', 'bold').setFontSize(11).setTextColor(...totInk).text('Total', X + 2, ry + 0.6); doc.text(m(D.total), R - 2, ry + 0.6, { align: 'right' }); ry += 8.5;
  if (D.ins) { tr('Part ' + D.ins.name + ' (' + D.ins.rate + ' %)', '-' + n0(D.ins.share)); tr('Part patient', m(D.ins.patient), { bold: true }); }
  if (D.pays.length) { tr(D.pays.length > 1 ? 'Règlement fractionné' : 'Payé', D.pays.length > 1 ? n0(D.pays.reduce((a, p) => a + p.amount, 0)) : ''); D.pays.forEach((p) => tr(p.mode, n0(p.amount), { small: true })); }
  if (D.change) tr('Monnaie rendue', n0(D.change), { small: true });
  if (D.refund) tr('Remboursé', '-' + n0(D.refund), { color: [176, 87, 60] });
  ry += 3;
  if (des.show.stamp) {
    doc.setFont('helvetica', 'bold').setFontSize(10).setTextColor(...C2).text('Signature et cachet', (X + R) / 2, ry, { align: 'center' });
    doc.setDrawColor(...C1).setLineWidth(0.6).line((X + R) / 2 - 18, ry + 1.3, (X + R) / 2 + 18, ry + 1.3);
    { const h = sigStamp(doc, imgs, (X + R) / 2, ry + 3); ry += h ? h + 5 : 18; }
    doc.setFont('helvetica', 'normal').setFontSize(8).setTextColor(85, 96, 108).text(t([s.OwnerName, s.SignatureLabel].filter(Boolean).join(', ')), (X + R) / 2, ry, { align: 'center' });
  }
  y = Math.max(ry + 6, qy + 27);
  // somme en lettres
  let words = '';
  try { const w = numberToWords(Math.round(num(D.total))); words = w.charAt(0).toUpperCase() + w.slice(1); } catch (e) { words = n0(D.total); }
  const cur = (s.CurrencyCode || 'XOF') === 'XOF' ? 'francs CFA' : (s.CurrencyCode || '');
  const wl = doc.splitTextToSize(t('Arrêtée la présente ' + (quote ? 'facture proforma' : 'facture') + ' à la somme de : ' + words + ' ' + cur), R - L - 6);
  if (des.show.words) {
    doc.setDrawColor(201, 210, 216).setLineWidth(0.3).setLineDashPattern([1.2, 1], 0).rect(L, y - 4, R - L, wl.length * 4 + 3.5);
    doc.setLineDashPattern([], 0).setFont('helvetica', 'normal').setFontSize(8.5).setTextColor(29, 39, 51).text(wl, L + 3, y + 0.2);
  }
  if (D.stamp) stampPdf(doc, D.stamp, 150, top > 75 ? top - 16 : Math.min(top + 6, 250), D.stamp.cls === 'void' ? String(D.reason || '').slice(0, 36) : D.stamp.cls === 'refund' && D.refund ? money(D.refund, s) : '');
  // pied
  const foot = [s.ReceiptFooterText, s.Website].filter(Boolean).join(' · ');
  doc.setFont('helvetica', 'normal').setFontSize(8).setTextColor(85, 96, 108);
  if (foot) doc.text(t(foot), W / 2, 282, { align: 'center' });
  if (s.LegalMentions) doc.text(doc.splitTextToSize(t(s.LegalMentions), 170)[0], W / 2, 286, { align: 'center' });
  bandsBottom();
  return doc;
}

/* ---------- facture manuelle A4 (facture, proforma, devis, BL, avoir) : même modèle, lignes de titre, remise par ligne ---------- */
export async function makeManualPdf(d, s0) {
  const { jsPDF } = await import('jspdf');
  const { fiType, fiDesign, fiTitle, calcDoc, wordsSentence, fileName } = await import('./manualInvoice.js');
  const des = fiDesign(d.type, s0);
  const s = designSettings(s0, des.kind);
  const imgs = { logo: await imgData(s.LogoImageURL), mark: await imgData(s0.LogoImageURL), stamp: d.stamp ? await imgData(s.StampImageURL) : null, sign: d.stamp ? await imgData(s.SignatureImageURL) : null };
  const T = fiType(d.type);
  const C = calcDoc(d);
  const m = (v) => t(money(v, s));
  const nq = (v) => t((Math.round(num(v) * 1000) / 1000).toLocaleString('fr-FR'));
  const doc = new jsPDF({ unit: 'mm', format: 'a4' });
  const W = 210, L = 14, R = 196;
  if (des.custom && des.show.watermark) watermark(doc, imgs.mark || imgs.logo);
  const { C1, C2, bandsTop, bandsBottom, bar } = pdfTheme(doc, des);
  let y = pdfHead(doc, des, s, imgs, fiTitle(T, des));
  const meta = [[T.noL, d.no], ['Date', fmtDate(d.date)], d.due ? [T.due, fmtDate(d.due)] : null, d.ref ? ['Référence', d.ref] : null].filter(Boolean);
  doc.setFontSize(9.5);
  meta.forEach(([k, v], i) => { doc.setFont('helvetica', 'normal').setTextColor(107, 119, 133).text(t(k), L, y + i * 5.2); doc.setFont('helvetica', 'bold').setTextColor(29, 39, 51).text(doc.splitTextToSize(t(v), 58)[0], L + 30, y + i * 5.2); });
  const cli = d.client || {};
  const cx = 110;
  doc.setFont('helvetica', 'normal').setFontSize(9);
  const cliLines = [cli.addr, cli.phone ? 'Tél. ' + cli.phone : '', cli.ids].filter(Boolean).flatMap((l) => doc.splitTextToSize(t(l), R - cx - 8));
  const ch = 11 + cliLines.length * 4.5;
  doc.setFillColor(246, 249, 250).rect(cx, y - 4.5, R - cx, ch, 'F'); doc.setFillColor(...C1).rect(cx, y - 4.5, 1, ch, 'F');
  doc.setFont('helvetica', 'normal').setFontSize(7.5).setTextColor(107, 119, 133).text(t(T.cli.toUpperCase()), cx + 4, y - 0.5);
  doc.setFont('helvetica', 'bold').setFontSize(11).setTextColor(29, 39, 51).text(doc.splitTextToSize(t(cli.name || '—'), R - cx - 8)[0], cx + 4, y + 4.5);
  doc.setFont('helvetica', 'normal').setFontSize(9); cliLines.forEach((l, i) => doc.text(l, cx + 4, y + 9 + i * 4.5));
  y += Math.max(meta.length * 5.2, ch - 4) + 5;
  // tableau : N°, désignation, qté, PU, (remise), montant
  const hasR = d.lines.some((l) => !l.title && num(l.r));
  const cols = hasR
    ? [{ x: L + 2, l: 'N°' }, { x: L + 12, l: 'Désignation' }, { x: 128, l: 'Qté', a: 'right' }, { x: 152, l: 'Prix unitaire', a: 'right' }, { x: 167, l: 'Remise', a: 'right' }, { x: R - 2, l: 'Montant', a: 'right' }]
    : [{ x: L + 2, l: 'N°' }, { x: L + 12, l: 'Désignation' }, { x: 138, l: 'Qté', a: 'right' }, { x: 164, l: 'Prix unitaire', a: 'right' }, { x: R - 2, l: 'Montant', a: 'right' }];
  const nameW = (hasR ? 128 - 12 : 138 - 12) - L - 12;
  const header = () => {
    const ink = bar(L, y - 4.8, R - L, 7.5);
    doc.setFont('helvetica', 'bold').setFontSize(8.5).setTextColor(...ink);
    cols.forEach((c) => doc.text(t(c.l), c.x, y, { align: c.a || 'left' }));
    y += 7;
  };
  const newPage = () => { bandsBottom(); doc.addPage(); bandsTop(); y = 20; header(); };
  header();
  let n = 0;
  d.lines.forEach((l) => {
    if (l.title) {
      doc.setFont('helvetica', 'bold').setFontSize(9.5);
      const tl = doc.splitTextToSize(t(l.d), R - L - 6);
      const h = tl.length * 4.4 + 2.6;
      if (y + h > 250) newPage();
      doc.setFillColor(233, 238, 242).rect(L, y - 4.2, R - L, h, 'F');
      doc.setTextColor(...C2).text(tl, L + 3, y);
      y += h;
      return;
    }
    n++;
    doc.setFont('helvetica', 'normal').setFontSize(9);
    const name = String(l.d || '').split('\n').flatMap((x) => doc.splitTextToSize(t(x), nameW));
    const h = Math.max(1, name.length) * 4.2 + 2.6;
    if (y + h > 250) { newPage(); doc.setFont('helvetica', 'normal').setFontSize(9); }
    if (n % 2 === 0) doc.setFillColor(246, 249, 250).rect(L, y - 4.2, R - L, h, 'F');
    doc.setTextColor(29, 39, 51);
    doc.text(String(n).padStart(2, '0'), cols[0].x, y); doc.text(name.length ? name : [''], cols[1].x, y);
    const v = hasR ? [nq(l.q), n0(l.pu), num(l.r) ? nq(l.r) + ' %' : '', n0(C.lineAmt(l))] : [nq(l.q), n0(l.pu), n0(C.lineAmt(l))];
    v.forEach((x, i) => doc.text(x, cols[i + 2].x, y, { align: 'right' }));
    y += h;
    doc.setDrawColor(237, 240, 242).setLineWidth(0.2).line(L, y - 4.2, R, y - 4.2);
  });
  for (let k = d.lines.length; k < 5; k++) { y += 6; doc.setDrawColor(237, 240, 242).line(L, y - 4.2, R, y - 4.2); }
  if (y > 200) { bandsBottom(); doc.addPage(); bandsTop(); y = 22; }
  y += 4;
  const top = y;
  // gauche : notes et coordonnées
  let ly = y;
  if (d.notes) {
    doc.setFont('helvetica', 'bold').setFontSize(8.5).setTextColor(29, 39, 51).text('Conditions et notes', L, ly);
    doc.setFont('helvetica', 'normal').setFontSize(8).setTextColor(85, 96, 108);
    const nl = String(d.notes).split('\n').flatMap((x) => doc.splitTextToSize(t(x), 96)).slice(0, 12);
    doc.text(nl, L, ly + 4.5);
    ly += 7 + nl.length * 3.5;
  }
  if (des.show.qr) qrPdf(doc, [s.BusinessName, s.Phone ? 'Tél : ' + s.Phone : '', T.l + ' ' + d.no + ' du ' + fmtDate(d.date), 'Total : ' + money(C.total, s)].filter(Boolean).join('\n'), L, ly, 22);
  const qx = des.show.qr ? 26 : 0;
  const ids = [s.TaxID ? 'NINEA ' + s.TaxID : '', s.RCCM ? 'RCCM ' + s.RCCM : ''].filter(Boolean).join(' · ');
  doc.setFont('helvetica', 'bold').setFontSize(8).setTextColor(29, 39, 51).text(t(s.BusinessName), L + qx, ly + 3);
  doc.setFont('helvetica', 'normal').setTextColor(85, 96, 108);
  [s.Address, s.Phone ? 'Tél. ' + s.Phone : '', s.Email, ids].filter(Boolean).forEach((l, i) => doc.text(doc.splitTextToSize(t(l), 66)[0], L + qx, ly + 7 + i * 3.8));
  ly += 27;
  // droite : totaux, signature et cachet
  const X = 118; let ry = top;
  const tr = (k, v, o = {}) => {
    doc.setFont('helvetica', o.bold ? 'bold' : 'normal').setFontSize(9.5).setTextColor(29, 39, 51);
    doc.text(t(k), X + 1, ry); doc.text(t(v), R - 1, ry, { align: 'right' }); ry += 5.4;
  };
  tr('Sous-total', n0(C.sub));
  if (C.disc) tr('Remise', '-' + n0(C.disc));
  if (num(d.tva)) tr((s.TaxName || 'TVA') + ' ' + nq(d.tva) + ' %', n0(C.tvaAmt));
  const totInk = bar(X, ry - 4.4, R - X, 7.6, true);
  doc.setFont('helvetica', 'bold').setFontSize(11).setTextColor(...totInk).text(d.type === 'AV' ? 'Total de l\'avoir' : num(d.tva) ? 'Total TTC' : 'Total', X + 2, ry + 0.6); doc.text(m(C.total), R - 2, ry + 0.6, { align: 'right' }); ry += 8.5;
  if (C.paid) { tr('Acompte reçu', '-' + n0(C.paid)); tr('Reste à payer', m(C.rest), { bold: true }); }
  ry += 3;
  if (des.show.stamp) {
    doc.setFont('helvetica', 'bold').setFontSize(10).setTextColor(...C2).text('Signature et cachet', (X + R) / 2, ry, { align: 'center' });
    doc.setDrawColor(...C1).setLineWidth(0.6).line((X + R) / 2 - 18, ry + 1.3, (X + R) / 2 + 18, ry + 1.3);
    { const h = sigStamp(doc, imgs, (X + R) / 2, ry + 3); ry += h ? h + 5 : 18; }
    doc.setFont('helvetica', 'normal').setFontSize(8).setTextColor(85, 96, 108).text(t([s.OwnerName, s.SignatureLabel].filter(Boolean).join(', ')), (X + R) / 2, ry, { align: 'center' });
  }
  y = Math.max(ry + 6, ly + 2);
  if (d.words && des.show.words) {
    if (y > 268) { bandsBottom(); doc.addPage(); bandsTop(); y = 22; }
    const wl = doc.splitTextToSize(t(wordsSentence(d, s)), R - L - 6);
    doc.setDrawColor(201, 210, 216).setLineWidth(0.3).setLineDashPattern([1.2, 1], 0).rect(L, y - 4, R - L, wl.length * 4 + 3.5);
    doc.setLineDashPattern([], 0).setFont('helvetica', 'normal').setFontSize(8.5).setTextColor(29, 39, 51).text(wl, L + 3, y + 0.2);
  }
  if (d.status === 'Annulée') stampPdf(doc, { cls: 'void', text: 'ANNULÉ' }, 150, Math.min(top + 6, 250));
  else if (d.status === 'Payée' && d.type !== 'DV' && d.type !== 'PF') stampPdf(doc, { cls: 'paid', text: 'PAYÉ' }, 150, Math.min(top + 6, 250));
  const foot = [s.ReceiptFooterText, s.Website].filter(Boolean).join(' · ');
  doc.setFont('helvetica', 'normal').setFontSize(8).setTextColor(85, 96, 108);
  if (foot) doc.text(t(foot), W / 2, 282, { align: 'center' });
  if (s.LegalMentions) doc.text(doc.splitTextToSize(t(s.LegalMentions), 170)[0], W / 2, 286, { align: 'center' });
  bandsBottom();
  const pages = doc.getNumberOfPages();
  if (pages > 1) for (let i = 1; i <= pages; i++) { doc.setPage(i); doc.setFont('helvetica', 'normal').setFontSize(7.5).setTextColor(130); doc.text(t(d.no + ' · page ' + i + ' / ' + pages), R, 287, { align: 'right' }); }
  signPdf(doc);
  doc.setProperties({ title: T.l + ' ' + d.no, creator: 'IGS Pharma' });
  return { blob: doc.output('blob'), name: fileName(d) };
}

/* ---------- ticket 80 mm « libellé : valeur » : résumé et ticket de clôture de caisse (même contenu que l'impression) ---------- */
export async function makeShiftTicketPdf(sum, s, opts = {}) {
  const { jsPDF } = await import('jspdf');
  const W = 80, L = 4, R = W - 4, LW = 40, VW = 32;
  const probe = new jsPDF({ unit: 'mm', format: [W, 100] });
  probe.setFont('helvetica', 'normal').setFontSize(8);
  const lay = (sum.rows || []).map(([k, v]) => {
    const a = probe.splitTextToSize(t(k), LW), b = probe.splitTextToSize(t(v ?? ''), VW);
    return { a, b, h: Math.max(a.length, b.length) * 3.4 + 1.4 };
  });
  const H = 36 + lay.reduce((x, r) => x + r.h, 0) + (sum.closed ? 26 : 0) + 8 + TICKET_SIGNATURE_MM;
  const doc = new jsPDF({ unit: 'mm', format: [W, Math.max(H, 90)] });
  let y = 8;
  const center = (txt, size, bold) => { doc.setFont('helvetica', bold ? 'bold' : 'normal').setFontSize(size); doc.splitTextToSize(t(txt), W - 8).forEach((l) => { doc.text(l, W / 2, y, { align: 'center' }); y += size * 0.42; }); };
  const line = () => { doc.setLineDashPattern([0.8, 0.8], 0).setLineWidth(0.2).line(L, y - 1.5, R, y - 1.5); y += 2.5; };
  center(opts.title || (sum.closed ? 'TICKET DE CLÔTURE' : 'RÉSUMÉ DE CAISSE'), 11, true); y += 0.6;
  center(s.BusinessName || 'Pharmacie', 9, true);
  if (s.Address) center(s.Address, 7);
  center((sum.id || '') + ' | ' + (sum.user || ''), 8);
  y += 1; line();
  doc.setFont('helvetica', 'normal').setFontSize(8).setTextColor(29, 39, 51);
  lay.forEach((r) => { doc.text(r.a, L, y); doc.setFont('helvetica', 'bold'); doc.text(r.b, R, y, { align: 'right' }); doc.setFont('helvetica', 'normal'); y += r.h; });
  line();
  if (sum.closed) {
    y += 2; doc.setFontSize(7.5).text('Signature caissier', L, y); doc.text('Signature responsable', R, y, { align: 'right' });
    y += 15; doc.setLineDashPattern([0.8, 0.8], 0).line(L, y, L + 30, y).line(R - 30, y, R, y); y += 6;
  }
  center('Édité le ' + new Date().toLocaleString('fr-FR'), 7);
  signPdf(doc);
  return { blob: doc.output('blob'), name: ((sum.closed ? 'Cloture_' : 'Resume_caisse_') + (sum.id || '')).replace(/[^\w.-]+/g, '_') + '.pdf' };
}
