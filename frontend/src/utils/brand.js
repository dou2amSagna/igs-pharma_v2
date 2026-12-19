// Signature IGS Pharma en bas de tous les documents produits par l'application (impressions, PDF, exports) :
// « IGS Pharma - une solution de DIXIT Groupe » suivie de la trame du logo DIXIT (à la place du dernier X).
// Le serveur fait de même pour ses PDF (PdfService.sign) : même texte partout.

export const SIGNATURE = 'IGS Pharma - une solution de DIXIT Groupe';
/** Anciennes signatures (exports produits avant le 19/12/2026), reconnues à la réimportation. */
const OLD_SIGNATURES = ['Généré par IGS Pharma · igs-pharma.tech'];

/** Trame du logo DIXIT (symbole « La Trame », PNG 48 px) : dessinée après le texte de la signature. */
export const TRAME_PNG = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAADAAAAAwCAYAAABXAvmHAAAAAXNSR0IArs4c6QAAAARnQU1BAACxjwv8YQUAAAAJcEhZcwAADsMAAA7DAcdvqGQAAATwSURBVGhD5ZnLbxtFHMe3oUVAaNIEEnt3Jk7i3RknURQeQYhEom6ahqKqQqDa3qedlCPX9m5OEAku5cA/wwWpT5JGQTlwBU6cUGlpi0ofi36zHns9XT8z4x74Sr7s/nbm8x3v/OY3s5r2f5Fh2edT2c8mxesqNDFdTCPinhOv9y1k2uXM/Ochpt6tiYXi6+J9mRq3/BFE/NuZ+YuhThxXvN+zkOUEOFcJMfXDqbmLISL+NVUmAB5T7+bU3BbrD+fKoUFKjhjXtRBxK7wxRFz2U2WiAQ/tR31Fg7YVYsv2xPiuZBDvDKbBPfgHeKMqTCTBMwPQLw3+QmZpTXyma6VI4X1EgzuqTIxli6NJ8FMR/J+6WXpXfKatkOlWRMeqTPQKb5DSGZiT8WtNgpvQGKb+fYCO35Ntomd4s7CCaPAQ5kTixIZUybNN7d27o8pEn/B3ISvx7NSUYmGRivJ8I9uoMtE/fKM/TAPWHzbdsyxIzxYziPg3xEZlm5ABH+vnKrJ8XA+GTqFzsXFZJmrwt8T2+4P3ftT186/F45lUmUjPe9OIeHswAZXBc8k2kUoFw4g6S5gGT2DyKYXnkm1C0/JHAbSeSVTCc0k2cRViaiYewTqjFJ5LsolrmqYdAVDDtFfjzymB5+rVBCKltzqYaJJSeK7WJmBlDB5gy81DXCbjjS0sFF82SPHtliYsdz+VDdjObiDwXEkmuAFklT54I/fJcUT8A/hpmjaEZp0l0QQ3gHHhVXimJTyVDM/VMLFVf4UAFLIM30lFGyDvZrVaHRrGpcWR2cqvBi2HmdgrlM467w0cnqs20rcRDf6J4LUhsTzIzG2FE6a3M4IL49sX1r81SPlByvKvwyRupNMXAM+VtgoTaWLPN0a+eW7AiCPiPvvePbV3cHn1yXfO2t5mPv/KiZkAJviLhW+o+FISPKywI9P+79uF9e2fL62GP3xxMty/tBJ++enGN6Mz/h+t4MXWlapTVXl8xs9tLG0MX7FP7x9cXnl8xVnb0YnH/5lmeBLBQ/odyLlTJ/i0VViAVJqygj2Dlh9+deH019ro5olJ09uFuZEED2sJpuXHiHi7MMfEPqWpEzzOlha15eVjAAKwMOKjs5XfxnBpsapVa5MdMlUDHjN4/z6k5Khafb4Ul6JO8IblvMMyFPV+iZfNzem2OhStFd4urAWYeCcRDf5tqlJr6VaqiU7wvDCbnHVSsFCJdT83ASu0pi0fG7c+HoF4ZNqn2EoeMyDdRLfwcYkrdtwETNZ4bKcC8FAmWp2YtYKHEa1VmkfamRALQCUmeoVnhRkJHsGP34N9gPj8QEz0BV/fbZUh5i6LyeePDvyf6B++0WntAOoppFW2Jx6UCRnwsc5uYFJBEJdUiks3IRU+oTBTaiKVs2cQ8XbE/C0LnkumCRhsOFFkgfBBLboY+xIjGZ5Lhgl+Nqpb9kf1QDjtbZz+qoHn6t8E28KGmJafIcsuxmOY4Ny9VlDdUwXP1Y8JKPqm5jZDZDmF+L0m6Zbt6cT+MH6tLfwhTg96NcFWemrb8WsdpQqeq1cTPUk33bOtq8XDw3O1NsHe+b8Naq+Lz3Sl6JtZ0ndiefBcSSaibLMZGsR9/ptYt4KJzbOTKniuuAmWbXKQbdpM2G4FKTY6mPKuq4LnYiao/xMbrKRU2a9gPujUfVO8rkJwOtG0SLXRf3waOcqPU3E0AAAAAElFTkSuQmCC';
/** Même symbole en SVG (impressions HTML, net à toutes les tailles). */
const TRAME_SVG = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="-6.37 -6.37 113.18 113.18" width="10" height="10" style="vertical-align:-1.5px;margin-left:3px"><g transform="scale(0.93) translate(54 54)"><path fill="#1B2559" d="M-34.83,-58.51 L-43.66,-49.67 L3.46,-2.55 L12.3,-11.38 Z M49.67,43.66 L58.51,34.83 L26.23,2.55 L17.39,11.38 Z M-49.67,-43.66 L-58.51,-34.83 L-26.23,-2.55 L-17.39,-11.38 Z M34.83,58.51 L43.66,49.67 L-3.46,2.55 L-12.3,11.38 Z M-58.51,34.83 L-49.67,43.66 L-2.55,-3.46 L-11.38,-12.3 Z M43.66,-49.67 L34.83,-58.51 L2.55,-26.23 L11.38,-17.39 Z M-43.66,49.67 L-34.83,58.51 L-2.55,26.23 L-11.38,17.39 Z M58.51,-34.83 L49.67,-43.66 L2.55,3.46 L11.38,12.3 Z"/><path fill="#B7683B" d="M0,-5.4 L5.4,0 L0,5.4 L-5.4,0 Z"/></g></svg>';

const MARK = 'data-igs-signature';

/** Ligne de signature HTML (petite, grise, centrée), pour les documents imprimés. */
export const signatureHtml = (dark = false) =>
  `<div ${MARK}="1" style="margin-top:10px;padding-top:4px;text-align:center;font:9px/1.3 Arial,Helvetica,sans-serif;` +
  `color:${dark ? '#000' : '#8a94a0'};letter-spacing:.2px;-webkit-print-color-adjust:exact;print-color-adjust:exact">` +
  '<b>IGS Pharma</b> - une solution de <b>DIXIT Groupe</b>' + TRAME_SVG + '</div>';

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
    // texte puis trame (2,4 mm) : la ligne entière est placée selon l'alignement demandé
    const txt = pdfText(SIGNATURE) + ' ';
    const icon = 2.4;
    const w = doc.getTextWidth(txt) + icon;
    const align = opts.x != null ? (opts.align || 'left') : ticket ? 'center' : 'right';
    const ax = opts.x != null ? opts.x : ticket ? W / 2 : W - (opts.right ?? 8);
    const x0 = align === 'left' ? ax : align === 'center' ? ax - w / 2 : ax - w;
    doc.text(txt, x0, y);
    try { doc.addImage(TRAME_PNG, 'PNG', x0 + w - icon, y - icon + 0.35, icon, icon, 'igs-trame'); } catch (e) { /* image refusée : le texte suffit */ }
  }
  doc.setTextColor(0, 0, 0);
  doc.setProperties({ creator: 'IGS Pharma', producer: SIGNATURE });
  doc.__igsSigned = true;
  return doc;
}

/** Hauteur à prévoir en bas d'un ticket pour la signature (mm). */
export const TICKET_SIGNATURE_MM = 4;

/** Ligne de signature des exports (Excel, CSV) : vide puis texte, ignorée à la réimportation. */
export const isSignatureRow = (row) => {
  const cells = (Array.isArray(row) ? row : Object.values(row || {})).map((v) => String(v ?? '').trim()).filter(Boolean);
  return cells.length === 1 && (cells[0] === SIGNATURE || OLD_SIGNATURES.includes(cells[0]));
};
