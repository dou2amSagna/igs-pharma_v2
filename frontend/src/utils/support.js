// Informations techniques du poste jointes aux demandes d'assistance, et lien WhatsApp prérempli.
export function diagnostics(session, extra = {}) {
  const n = typeof navigator !== 'undefined' ? navigator : {};
  const lines = [
    `Pharmacie : ${(session.settings && session.settings.BusinessName) || '-'}`,
    `Utilisateur : ${session.user.name || session.user.username} (${session.user.role})`,
    `Page : ${extra.page || (typeof location !== 'undefined' ? location.pathname : '')}`,
    `Navigateur : ${String(n.userAgent || '').replace(/\s*\(KHTML.*$/, '').slice(0, 120)}`,
    `Écran : ${typeof screen !== 'undefined' ? screen.width + '×' + screen.height : '-'} · ${n.onLine === false ? 'hors ligne' : 'en ligne'}`,
    `Date : ${new Date().toLocaleString('fr-FR')}`
  ];
  if (extra.pending) lines.push(`Opérations hors ligne en attente : ${extra.pending}`);
  return lines.join('\n');
}

/** wa.me exige le numéro au format international sans « + » ni espaces. */
export function whatsappLink(number, text) {
  const phone = String(number || '').replace(/[^\d]/g, '');
  return (phone ? 'https://wa.me/' + phone : 'https://wa.me/') + '?text=' + encodeURIComponent(text.slice(0, 3500));
}
