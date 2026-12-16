// Signature IGS Pharma en bas de tous les documents produits par l'application (impressions, PDF, exports).
// Le serveur fait de même pour ses PDF (PdfService.sign) : même texte partout.

export const SIGNATURE = 'Généré par IGS Pharma · igs-pharma.tech';

const MARK = 'data-igs-signature';

/** Ligne de signature HTML (petite, grise, centrée), pour les documents imprimés. */
export const signatureHtml = (dark = false) =>
  `<div ${MARK}="1" style="margin-top:10px;padding-top:4px;text-align:center;font:9px/1.3 Arial,Helvetica,sans-serif;` +
  `color:${dark ? '#000' : '#8a94a0'};letter-spacing:.2px;-webkit-print-color-adjust:exact;print-color-adjust:exact">` +
  'Généré par <b>IGS Pharma</b> · igs-pharma.tech</div>';

/** Ajoute la signature avant </body> (une seule fois). Les tickets thermiques gardent un texte noir, lisible à l'impression. */
export function signHtml(html) {
  const h = String(html ?? '');
  if (h.includes(MARK)) return h;
  const thermal = /size:\s*(80mm|101\.6mm|58mm)/i.test(h);
  const sig = signatureHtml(thermal);
  const i = h.toLowerCase().lastIndexOf('</body>');
  return i >= 0 ? h.slice(0, i) + sig + h.slice(i) : h + sig;
}

// Les polices standard des PDF ne gèrent pas les espaces fines insécables.
const pdfText = (v) => String(v ?? '').replace(/[  ]/g, ' ');

/**
 * Signature en bas de chaque page d'un PDF jsPDF : à droite sur les pages A4, centrée sur les tickets.
 * À appeler juste avant doc.output(...). opts.y : hauteur imposée (mm depuis le haut) ; opts.x + opts.align pour la placer
 * ailleurs (au-dessus d'un pied de page dessiné, par exemple).
 */
export function signPdf(doc, opts = {}) {
  if (!doc || doc.__igsSigned) return doc;
  const n = doc.getNumberOfPages();
  for (let i = 1; i <= n; i++) {
    doc.setPage(i);
    const W = doc.internal.pageSize.getWidth(), H = doc.internal.pageSize.getHeight();
    const ticket = W < 120;
    doc.setFont('helvetica', 'normal').setFontSize(6.5);
    if (ticket) doc.setTextColor(0, 0, 0); else doc.setTextColor(138, 148, 160);
    const y = opts.y ?? (ticket ? H - 3 : H - 3.5);
    if (opts.x != null) doc.text(pdfText(SIGNATURE), opts.x, y, { align: opts.align || 'left' });
    else if (ticket) doc.text(pdfText(SIGNATURE), W / 2, y, { align: 'center' });
    else doc.text(pdfText(SIGNATURE), W - (opts.right ?? 8), y, { align: 'right' });
  }
  doc.setTextColor(0, 0, 0);
  doc.setProperties({ creator: 'IGS Pharma', producer: 'IGS Pharma · igs-pharma.tech' });
  doc.__igsSigned = true;
  return doc;
}

/** Hauteur à prévoir en bas d'un ticket pour la signature (mm). */
export const TICKET_SIGNATURE_MM = 4;

/** Ligne de signature des exports (Excel, CSV) : vide puis texte, ignorée à la réimportation. */
export const isSignatureRow = (row) => {
  const cells = (Array.isArray(row) ? row : Object.values(row || {})).map((v) => String(v ?? '').trim()).filter(Boolean);
  return cells.length === 1 && cells[0] === SIGNATURE;
};
