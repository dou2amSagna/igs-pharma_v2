// Envoi d'un reçu ou d'une facture : WhatsApp (PDF partagé quand le téléphone le permet), e-mail (PDF joint), téléchargement.
import { api } from '../api.js';
import { money, lineGross, lineDiscount } from './format.js';
import { makeBillPdf, DOC_LABEL } from './pdf.js';

export function billText(bill, items, s, kind = 'receipt') {
  const m = (v) => money(v, s);
  const lines = ['*' + (s.BusinessName || 'Pharmacie') + '*'];
  if (kind === 'invoice' && s.Address) lines.push(s.Address);
  lines.push(`${DOC_LABEL[kind]} ${bill.BillNo} | ${bill.DateTime}`, '');
  if (kind === 'invoice') lines.push('Client : ' + (bill.CustomerName || 'Client de passage'), '');
  // montant de la ligne avant remise (Qté × P.U.) ; la remise est déduite une seule fois, après le sous-total
  (items || []).forEach((it) => lines.push(`${it.ProductName} x${it.Qty} = ${m(lineGross(it))}${lineDiscount(it) ? ' (remise -' + m(lineDiscount(it)) + ')' : ''}`));
  lines.push('');
  if (Number(bill.DiscountAmount)) lines.push('Sous-total : ' + m(bill.Subtotal), 'Remise : -' + m(bill.DiscountAmount));
  if (Number(bill.TaxAmount)) lines.push((s.TaxName || 'Taxe') + ' : ' + m(bill.TaxAmount));
  lines.push('*Total : ' + m(bill.GrandTotal) + '*');
  if (Number(bill.InsurerShare)) lines.push(`Part ${bill.InsurerName} (${Number(bill.CoverageRate)} %) : -${m(bill.InsurerShare)}`, '*Part patient : ' + m(bill.PatientShare) + '*');
  lines.push('Payé par ' + bill.PaymentMode);
  lines.push('', s.ReceiptFooterText || 'Merci !');
  return lines.join('\n');
}

export function downloadBlob(blob, name) {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(blob);
  a.download = name;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(a.href), 3000);
}

export async function downloadBillPdf(bill, items, s, kind) {
  const pdf = await makeBillPdf(bill, items, s, kind);
  downloadBlob(pdf.blob, pdf.name);
  return pdf.name;
}

/**
 * Sur téléphone (Android / iOS), ouvre la feuille de partage avec le PDF joint : on choisit WhatsApp puis le contact.
 * Sur ordinateur, le partage de fichiers n'existe pas : le PDF est téléchargé et WhatsApp s'ouvre avec le récapitulatif,
 * il reste à glisser le PDF dans la conversation.
 * Renvoie 'shared', 'fallback' ou 'cancelled'.
 */
export async function shareWhatsApp(bill, items, s, kind, phone) {
  const text = billText(bill, items, s, kind);
  const pdf = await makeBillPdf(bill, items, s, kind);
  const file = new File([pdf.blob], pdf.name, { type: 'application/pdf' });
  if (navigator.canShare && navigator.canShare({ files: [file] })) {
    try {
      await navigator.share({ files: [file], title: `${DOC_LABEL[kind]} ${bill.BillNo}`, text });
      return 'shared';
    } catch (e) {
      if (e && e.name === 'AbortError') return 'cancelled';
    }
  }
  downloadBlob(pdf.blob, pdf.name);
  const digits = String(phone || '').replace(/[^0-9]/g, '');
  window.open('https://wa.me/' + digits + '?text=' + encodeURIComponent(text), '_blank', 'noopener');
  return 'fallback';
}

/** Le serveur envoie l'e-mail avec le PDF généré ici en pièce jointe. */
export async function emailBill(bill, items, s, kind, email) {
  const pdf = await makeBillPdf(bill, items, s, kind);
  await api.post('/bills/' + encodeURIComponent(bill.BillID) + '/email', { email, kind, pdfBase64: pdf.base64, fileName: pdf.name });
}
