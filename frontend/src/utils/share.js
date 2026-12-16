// Envoi d'un reçu ou d'une facture : WhatsApp (PDF joint, fenêtre WaPdfModal), e-mail (PDF joint), téléchargement.
import { api } from '../api.js';
import { money } from './format.js';
import { makeBillPdf } from './pdf.js';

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

/** Numéro pour WhatsApp (wa.me, API) : chiffres seulement, 00 retiré, indicatif 221 ajouté à un numéro sénégalais à 9 chiffres. */
export function waDigits(raw) {
  let d = String(raw || '').replace(/\D/g, '');
  if (d.startsWith('00')) d = d.slice(2);
  return d.length === 9 ? '221' + d : d;
}

/** Courte légende du message WhatsApp qui porte le PDF d'une vente (le détail est dans le PDF, pas dans le texte). */
export function billCaption(bill, s, kind = 'receipt') {
  return (kind === 'invoice' ? 'Votre facture ' : 'Votre reçu ') + bill.BillNo + ' · ' + (s.BusinessName || 'Pharmacie') + ' (' + money(bill.GrandTotal, s) + ')';
}

/** Le serveur envoie l'e-mail avec le PDF généré ici en pièce jointe. */
export async function emailBill(bill, items, s, kind, email) {
  const pdf = await makeBillPdf(bill, items, s, kind);
  await api.post('/bills/' + encodeURIComponent(bill.BillID) + '/email', { email, kind, number: bill.BillNo, pdfBase64: pdf.base64, fileName: pdf.name });
}
