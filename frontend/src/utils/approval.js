// Validation d'un responsable (identifiant + PIN) pour une action que l'utilisateur n'a pas le droit de faire seul :
// prix modifié à la caisse, remise au-delà de la limite, annulation. Le serveur délivre un jeton court, joint à la vente.
import { api } from '../api.js';
import { useUi } from '../stores/ui.js';

export const PERM_LABEL = {
  'price:write': 'modifier les prix',
  'pos:discount': 'accorder des remises',
  'credit:manage': 'vendre à crédit au-delà du crédit accordé (Crédit clients)',
  'pos:void': 'annuler des ventes',
  'rx:validate': 'valider une ordonnance',
  'purchase:delete': 'supprimer un achat (BL)'
};

const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (ch) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[ch]));

/** Droit à valider dans une erreur du serveur (APPROVAL_REQUIRED, ou jeton expiré APPROVAL_INVALID), sinon null. */
export function approvalNeeded(e) {
  if (!e || !['APPROVAL_REQUIRED', 'APPROVAL_INVALID'].includes(e.code)) return null;
  return (e.details && e.details.permission) || null;
}

/**
 * Demande l'identifiant et le PIN d'un responsable qui a le droit `permission`.
 * @param {string} why phrase affichée en tête (texte brut)
 * @returns {Promise<{token: string, by: string}|null>} null si annulé
 */
export async function askApproval(permission, why = '') {
  const ui = useUi();
  for (let attempt = 0; attempt < 3; attempt++) {
    const f = await ui.form({
      title: 'Validation d\'un responsable', icon: 'lock', okLabel: 'Valider',
      message: (why ? esc(why) + '<br>' : '') + 'Un responsable qui a le droit de <b>' + esc(PERM_LABEL[permission] || permission)
        + '</b> saisit son identifiant et son PIN. Son nom est enregistré dans le journal.',
      fields: [
        { key: 'username', label: 'Identifiant du responsable *', required: true, value: '' },
        { key: 'pin', label: 'PIN *', type: 'password', required: true, value: '' }
      ]
    });
    if (!f) return null;
    try {
      const r = await api.post('/auth/approval', { username: f.username, pin: f.pin, permission });
      ui.toast('Validé par ' + r.approverName + '.');
      return { token: r.token, by: r.approverName };
    } catch (e) {
      ui.error(e);
    }
  }
  return null;
}
