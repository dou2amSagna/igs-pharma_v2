// Interface globale : notifications, écran de chargement, boîtes de dialogue (remplacent alert/confirm/prompt).
import { defineStore } from 'pinia';
import { markRaw } from 'vue';

export const useUi = defineStore('ui', {
  state: () => ({
    toastMsg: '', toastErr: false, toastOn: false, _tm: null,
    loadingOn: false, loadingTxt: 'Traitement...', _loadCount: 0,
    dialog: null, // { kind: 'ask'|'prompt', title, message, buttons, fields, resolve }
    waPdf: null // envoi d'un PDF par WhatsApp (fenêtre WaPdfModal) : { title, make, phone, caption, ref, resolve }
  }),
  actions: {
    toast(msg, isErr = false) {
      this.toastMsg = msg; this.toastErr = !!isErr; this.toastOn = true;
      clearTimeout(this._tm);
      this._tm = setTimeout(() => { this.toastOn = false; }, isErr ? 4500 : 3200);
    },
    error(e) { this.toast((e && e.message) || String(e), true); },
    loading(on, txt) {
      this._loadCount = Math.max(0, this._loadCount + (on ? 1 : -1));
      if (txt) this.loadingTxt = txt;
      this.loadingOn = this._loadCount > 0;
    },
    /** Exécute une action asynchrone avec loader + message d'erreur automatique. Renvoie undefined en cas d'échec. */
    async run(txt, fn) {
      this.loading(true, txt);
      try { return await fn(); } catch (e) { this.error(e); return undefined; } finally { this.loading(false); }
    },
    /** Boîte de choix : buttons = [{ label, value, cls }] → Promise<value|null> */
    ask({ title, message, buttons, icon = 'alert' }) {
      return new Promise((resolve) => { this.dialog = { kind: 'ask', title, message, buttons, icon, resolve }; });
    },
    confirm(title, message, okLabel = 'Confirmer', danger = false) {
      return this.ask({ title, message, buttons: [{ label: 'Annuler', value: false, cls: 'secondary' }, { label: okLabel, value: true, cls: danger ? 'danger' : 'primary' }] }).then((v) => v === true);
    },
    /** Formulaire rapide : fields = [{ key, label, type, value, options, placeholder, required }] → Promise<objet|null> */
    form({ title, message = '', fields, okLabel = 'Valider', icon = 'edit' }) {
      return new Promise((resolve) => {
        this.dialog = { kind: 'form', title, message, okLabel, icon, fields: fields.map((f) => ({ type: 'text', ...f, value: f.value ?? '' })), resolve };
      });
    },
    /** Un seul champ → Promise<string|null> */
    prompt(title, label, value = '', opts = {}) {
      return this.form({ title, fields: [{ key: 'v', label, value, ...opts }], okLabel: opts.okLabel || 'Valider' }).then((r) => (r ? r.v : null));
    },
    closeDialog(value) {
      const d = this.dialog;
      this.dialog = null;
      if (d) d.resolve(value);
    },
    /**
     * Envoi d'un document par WhatsApp, le PDF JOINT au message (jamais les données du document en texte) :
     * envoi automatique par WhatsApp Business s'il est configuré, sinon partage du fichier (téléphone, tablette,
     * WhatsApp installé) ou téléchargement puis ouverture de la conversation.
     * opts : { title, make: () => Promise<{ blob, name }>, phone, caption (courte légende), ref }
     * → Promise<{ via: 'api' | 'share' | 'download' } | null>
     */
    sendPdf(opts) {
      if (this.waPdf) this.waPdf.resolve(null);
      return new Promise((resolve) => { this.waPdf = markRaw({ ...opts, resolve }); });
    },
    closeWaPdf(result) {
      const w = this.waPdf;
      this.waPdf = null;
      if (w) w.resolve(result || null);
    }
  }
});
