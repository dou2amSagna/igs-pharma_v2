// Documents de l'officine enregistrés sur le serveur (position, papier à en-tête, lettres, signature, Pharma ML) :
// un objet JSON par sujet et par pharmacie, avec une version pour ne jamais écraser la modification d'un autre poste.
import { reactive, ref } from 'vue';
import { java } from '../api.js';
import { useUi } from '../stores/ui.js';

/**
 * doc.data : contenu (réactif) ; doc.ready : chargé ; save() : enregistrement différé (300 ms) ;
 * saveNow() : immédiat. Modification faite entre-temps ailleurs : rechargement et message.
 */
export function useOfficeDoc(kind, defaults = () => ({})) {
  const ui = useUi();
  const data = reactive(defaults());
  const state = reactive({ ready: false, version: 0, updatedAt: null, updatedBy: '', saving: false, error: '' });
  const savedAt = ref('');
  let timer = null;
  let queued = false;

  function fill(r) {
    Object.keys(data).forEach((k) => { delete data[k]; });
    Object.assign(data, defaults(), (r && r.data) || {});
    state.version = (r && r.version) || 0;
    state.updatedAt = r && r.updatedAt;
    state.updatedBy = (r && r.updatedBy) || '';
  }
  async function load() {
    try { fill(await java.get('/office/documents/' + kind)); state.error = ''; } catch (e) { state.error = e.message || String(e); }
    state.ready = true;
  }
  async function saveNow() {
    clearTimeout(timer);
    if (state.saving) { queued = true; return false; }
    state.saving = true;
    try {
      const r = await java.put('/office/documents/' + kind, { data: JSON.parse(JSON.stringify(data)), version: state.version });
      state.version = r.version; state.updatedAt = r.updatedAt; state.updatedBy = r.updatedBy || '';
      savedAt.value = new Date().toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' });
      return true;
    } catch (e) {
      if (e && (e.code === 'CONCURRENT_MODIFICATION' || e.status === 409)) { ui.toast(e.message || 'Modifié entre-temps sur un autre poste : la page est rechargée.', true); await load(); }
      else ui.error(e);
      return false;
    } finally {
      state.saving = false;
      if (queued) { queued = false; saveNow(); }
    }
  }
  function save() { clearTimeout(timer); timer = setTimeout(saveNow, 300); }
  /**
   * Changement à ne jamais perdre (commande transmise, journal) : appliqué puis enregistré ; si un autre poste a
   * enregistré entre-temps, le document est relu et le même changement réappliqué avant un nouvel essai.
   */
  async function commit(mutator) {
    clearTimeout(timer);
    for (let attempt = 0; attempt < 3; attempt++) {
      mutator(data);
      try {
        const r = await java.put('/office/documents/' + kind, { data: JSON.parse(JSON.stringify(data)), version: state.version });
        state.version = r.version; state.updatedAt = r.updatedAt; state.updatedBy = r.updatedBy || '';
        savedAt.value = new Date().toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' });
        return true;
      } catch (e) {
        if (!(e && (e.code === 'CONCURRENT_MODIFICATION' || e.status === 409))) { ui.error(e); return false; }
        fill(await java.get('/office/documents/' + kind));
      }
    }
    ui.toast('Enregistrement impossible : le document change sans cesse sur un autre poste. Réessayez.', true);
    return false;
  }
  return { data, state, savedAt, load, save, saveNow, commit };
}

/** Image choisie par l'utilisateur, réduite (côté le plus long = max px) en JPEG ou PNG (transparence gardée). */
export function readImage(file, max = 900, type = 'image/jpeg', quality = 0.78) {
  return new Promise((ok, ko) => {
    if (!file) { ko(new Error('Aucun fichier')); return; }
    const rd = new FileReader();
    rd.onerror = () => ko(new Error('Fichier illisible'));
    rd.onload = () => {
      const im = new Image();
      im.onerror = () => ko(new Error('Image illisible'));
      im.onload = () => {
        const k = Math.min(1, max / Math.max(im.naturalWidth, im.naturalHeight));
        const c = document.createElement('canvas');
        c.width = Math.max(1, Math.round(im.naturalWidth * k)); c.height = Math.max(1, Math.round(im.naturalHeight * k));
        c.getContext('2d').drawImage(im, 0, 0, c.width, c.height);
        ok(c.toDataURL(type, quality));
      };
      im.src = rd.result;
    };
    rd.readAsDataURL(file);
  });
}

export const escHtml = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
/** Numéro au format international pour wa.me (9 chiffres sénégalais : préfixe 221). */
export const waNum = (x) => { const n = String(x || '').replace(/\D/g, ''); return n.length === 9 ? '221' + n : n; };
export const uid = (p = '') => p + Date.now().toString(36) + Math.random().toString(36).slice(2, 6);

/** Fichier téléchargé par le navigateur. */
export function download(blob, name) {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(blob);
  a.download = name;
  document.body.appendChild(a);
  a.click();
  setTimeout(() => { URL.revokeObjectURL(a.href); a.remove(); }, 1000);
}

/** Passage d'un PDF d'un écran à l'autre (scanner, modèles de lettres → cachet et signature), sans stockage. */
export const pdfHandoff = { file: null };
