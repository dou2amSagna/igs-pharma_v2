<template>
  <AppModal v-if="w" :title="w.title || 'Envoyer par WhatsApp'" icon="whatsapp" :z-index="88" @close="close">
    <!-- le document : toujours un PDF joint, jamais ses données recopiées en texte dans le message -->
    <div class="wpDoc" :class="{ ready: !!pdf }">
      <span class="wpIc"><AppIcon :name="pdf ? 'bill' : 'refresh'" :size="18" /></span>
      <span class="wpName"><b>{{ pdf ? pdf.name : 'Préparation du PDF…' }}</b><small v-if="pdf">PDF · {{ sizeTxt }}</small><small v-else-if="makeErr" class="err">{{ makeErr }}</small></span>
      <a v-if="url" class="btn ghost sm" :href="url" target="_blank" rel="noopener"><AppIcon name="eye" :size="14" />Voir</a>
    </div>

    <div class="field" style="margin:12px 0 4px">
      <label :for="uid">Numéro WhatsApp du destinataire</label>
      <input :id="uid" v-model="phone" type="tel" inputmode="tel" autocomplete="off" placeholder="ex. 77 123 45 67">
      <div class="fHint">{{ digits ? 'Envoi au +' + digits : 'Sans numéro, WhatsApp vous laisse choisir le contact.' }} Un numéro à 9 chiffres reçoit l'indicatif 221.</div>
    </div>

    <!-- WhatsApp Business configuré (compte de la pharmacie ou compte IGS) : le serveur joint le PDF et l'envoie -->
    <div v-if="auto" class="wpAuto">
      <p><AppIcon name="check" :size="14" /> Envoi automatique par WhatsApp Business{{ autoSource }} : le PDF part en pièce jointe, sans ouvrir WhatsApp.</p>
      <button class="btn primary waBtn" :disabled="!pdf || !digits || busy" @click="sendAuto"><AppIcon name="whatsapp" :size="15" />{{ sent === 'api' ? 'Renvoyer le PDF' : 'Envoyer le PDF' }}</button>
    </div>

    <div class="wpWays">
      <button type="button" class="wpWay" :disabled="!pdf || !canShare" @click="share">
        <AppIcon name="whatsapp" :size="20" />
        <span><b>Partager le PDF</b><small>Téléphone, tablette, ou ordinateur où WhatsApp est installé : choisissez WhatsApp puis le contact. Le fichier est joint.</small>
          <em v-if="!canShare" class="wpNo">Partage de fichier indisponible sur ce navigateur</em></span>
      </button>
      <button type="button" class="wpWay" :disabled="!pdf" @click="dlOpen">
        <AppIcon name="download" :size="20" />
        <span><b>Télécharger puis ouvrir WhatsApp</b><small>Ordinateur : le PDF est enregistré et la conversation s'ouvre ; glissez le fichier dans la discussion.</small></span>
      </button>
    </div>
    <p v-if="msg" class="wpMsg" :class="{ err: msgErr }" role="status">{{ msg }}</p>
    <template #footer><button class="btn secondary" @click="close">Fermer</button></template>
  </AppModal>
</template>

<script setup>
// Envoi d'un document par WhatsApp avec le PDF en pièce jointe (reçu, facture, proforma, résumé financier, ticket de
// clôture, bon de commande...). Ouvert par ui.sendPdf(...). Le message ne porte qu'une courte légende.
import { ref, computed, watch, onBeforeUnmount } from 'vue';
import AppModal from './AppModal.vue';
import AppIcon from './AppIcon.vue';
import { useUi } from '../stores/ui.js';
import { waDigits, downloadBlob } from '../utils/share.js';
import { java, call } from '../backend/http.js';

const ui = useUi();
const w = computed(() => ui.waPdf);
const uid = 'wp' + Math.random().toString(36).slice(2, 8);
const pdf = ref(null);
const url = ref('');
const makeErr = ref('');
const phone = ref('');
const auto = ref(false);
const source = ref('');
const busy = ref(false);
const sent = ref('');
const msg = ref('');
const msgErr = ref(false);
const digits = computed(() => waDigits(phone.value));
const canShare = ref(false);
const sizeTxt = computed(() => { const n = pdf.value ? pdf.value.blob.size : 0; return n > 1048576 ? (n / 1048576).toFixed(1).replace('.', ',') + ' Mo' : Math.max(1, Math.round(n / 1024)) + ' Ko'; });
const autoSource = computed(() => (source.value === 'platform' ? ' (compte IGS)' : source.value === 'pharmacy' ? ' de la pharmacie' : ''));
const caption = () => String((w.value && w.value.caption) || (pdf.value && pdf.value.name) || '').slice(0, 900);
const fileOf = () => new File([pdf.value.blob], pdf.value.name, { type: 'application/pdf' });
const say = (t, err = false) => { msg.value = t; msgErr.value = err; };

// statut de l'envoi automatique, gardé une minute
let statusCache = null;
async function status() {
  if (statusCache && Date.now() - statusCache.at < 60000) return statusCache.v;
  let v = { automatic: false };
  try { v = (await java.get('/whatsapp/status')) || v; } catch (e) { /* pas de droit ou serveur injoignable : envoi manuel */ }
  statusCache = { at: Date.now(), v };
  return v;
}

watch(w, async (cur) => {
  if (url.value) URL.revokeObjectURL(url.value);
  pdf.value = null;
  url.value = ''; makeErr.value = ''; sent.value = ''; say(''); busy.value = false; auto.value = false; source.value = '';
  if (!cur) return;
  phone.value = cur.phone || '';
  const [made, st] = await Promise.all([
    Promise.resolve().then(() => cur.make()).catch((e) => { makeErr.value = 'PDF impossible : ' + ((e && e.message) || e); return null; }),
    status()
  ]);
  if (w.value !== cur) return;
  auto.value = !!(st && st.automatic);
  source.value = (st && st.source) || '';
  if (!made || !made.blob) return;
  const name = /\.pdf$/i.test(made.name || '') ? made.name : (made.name || 'document') + '.pdf';
  pdf.value = { blob: made.blob, name: name.replace(/[\\/:*?"<>|]+/g, '_') };
  url.value = URL.createObjectURL(made.blob);
  try { canShare.value = !!(navigator.canShare && navigator.canShare({ files: [fileOf()] })); } catch (e) { canShare.value = false; }
  // envoi automatique dès que le PDF est prêt, si le numéro est connu
  if (auto.value && digits.value) sendAuto();
}, { immediate: true });

async function sendAuto() {
  if (!pdf.value || !digits.value || busy.value) return;
  busy.value = true;
  say('Envoi du PDF au +' + digits.value + '…');
  try {
    const fd = new FormData();
    fd.append('file', fileOf(), pdf.value.name);
    fd.append('to', digits.value);
    fd.append('caption', caption());
    if (w.value.ref) fd.append('ref', String(w.value.ref).slice(0, 80));
    const r = await call('POST', '/whatsapp/document', undefined, { form: fd, timeout: 120000 });
    if (r && r.ok === false) throw new Error(r.error || 'Envoi refusé par WhatsApp');
    sent.value = 'api';
    say('✓ PDF envoyé dans WhatsApp au +' + digits.value + '.');
    ui.toast('PDF envoyé par WhatsApp.');
  } catch (e) {
    say(((e && e.message) || 'Envoi automatique impossible') + ' · Utilisez « Partager le PDF » ou « Télécharger puis ouvrir WhatsApp ».', true);
  } finally { busy.value = false; }
}

/** Feuille de partage du système : le PDF est joint, on choisit WhatsApp puis le contact. */
async function share() {
  if (!pdf.value) return;
  try {
    await navigator.share({ files: [fileOf()], title: pdf.value.name, text: caption() });
    sent.value = 'share';
    say('Partagé : vérifiez dans WhatsApp que le PDF est bien parti.');
  } catch (e) {
    if (e && e.name === 'AbortError') return;
    say('Partage refusé par le navigateur (' + ((e && e.name) || 'erreur') + ') : utilisez « Télécharger puis ouvrir WhatsApp ».', true);
  }
}

/** Ordinateur : le PDF est enregistré, puis la conversation s'ouvre avec la seule légende ; on y glisse le fichier. */
function dlOpen() {
  if (!pdf.value) return;
  downloadBlob(pdf.value.blob, pdf.value.name);
  const text = caption() + '\n(PDF ci-joint : ' + pdf.value.name + ')';
  window.open('https://wa.me/' + digits.value + '?text=' + encodeURIComponent(text), '_blank', 'noopener');
  sent.value = 'download';
  say('PDF enregistré dans Téléchargements : glissez « ' + pdf.value.name + ' » dans la conversation WhatsApp qui vient de s\'ouvrir.');
}

function close() { ui.closeWaPdf(sent.value ? { via: sent.value } : null); }
onBeforeUnmount(() => { if (url.value) URL.revokeObjectURL(url.value); });
</script>

<style scoped>
.wpDoc { display: flex; align-items: center; gap: 10px; padding: 10px 12px; border: 1px solid var(--line2); border-radius: 12px; background: var(--softer); }
.wpIc { width: 36px; height: 36px; flex: none; border-radius: 10px; display: grid; place-items: center; background: var(--card); color: var(--muted); }
.wpDoc.ready .wpIc { color: #c0392b; }
.wpName { flex: 1; min-width: 0; display: grid; }
.wpName b { font-size: 13.5px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.wpName small { color: var(--muted); font-size: 11.5px; }
.wpName small.err { color: var(--danger); }
.wpAuto { margin: 10px 0; padding: 10px 12px; border-radius: 12px; background: rgba(37, 211, 102, .1); border: 1px solid rgba(37, 211, 102, .35); }
.wpAuto p { margin: 0 0 8px; font-size: 12.5px; display: flex; gap: 6px; align-items: flex-start; }
.wpWays { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 8px; margin-top: 10px; }
.wpWay { display: flex; gap: 10px; align-items: flex-start; text-align: left; padding: 11px 12px; border: 1.5px solid var(--line2); border-radius: 12px; background: var(--card); color: var(--ink); cursor: pointer; font: inherit; }
.wpWay:hover:not(:disabled) { border-color: #25D366; }
.wpWay:disabled { opacity: .55; cursor: default; }
.wpWay > :first-child { color: #25D366; flex: none; margin-top: 2px; }
.wpWay span { display: grid; gap: 3px; min-width: 0; }
.wpWay b { font-size: 13.5px; }
.wpWay small { color: var(--muted); font-size: 11.5px; line-height: 1.35; }
.wpNo { font-style: normal; font-size: 11px; color: var(--danger); font-weight: 600; }
.wpMsg { margin: 10px 0 0; padding: 8px 10px; border-radius: 10px; background: var(--softer); font-size: 12.5px; }
.wpMsg.err { background: rgba(214, 69, 69, .08); color: var(--danger); }
</style>
