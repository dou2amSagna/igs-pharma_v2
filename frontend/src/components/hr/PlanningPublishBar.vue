<template>
  <!-- Publication du planning : le personnel concerné reçoit un mail automatique ; un bouton WhatsApp par salarié -->
  <div class="pubBar card" :class="state">
    <div class="cardBody rowFlex" style="flex-wrap:wrap;gap:10px;align-items:center">
      <AppIcon :name="state === 'ok' ? 'check' : 'alert'" :size="16" />
      <div style="flex:1;min-width:220px">
        <b v-if="!publication">Brouillon : pas encore publié</b>
        <b v-else-if="publication.outdated">Modifié depuis la publication v{{ publication.version }}</b>
        <b v-else>Publié (v{{ publication.version }})</b>
        <div class="fHint" style="margin:2px 0 0">
          <template v-if="!publication">Le personnel ne voit pas encore ce planning. Publiez pour l'envoyer par mail et l'afficher dans Mon espace.</template>
          <template v-else-if="publication.outdated">Le personnel voit encore la version du {{ fmtDate(publication.publishedAt) }}. Republiez : seuls les salariés dont l'horaire a changé sont prévenus.</template>
          <template v-else>Le {{ fmtDate(publication.publishedAt) }}<template v-if="publication.publishedBy"> par {{ publication.publishedBy }}</template>.</template>
        </div>
      </div>
      <button v-if="canWrite" class="btn primary sm" :disabled="dirty" :title="dirty ? 'Enregistrez d\'abord vos modifications' : ''" @click="open = true">
        <AppIcon name="upload" :size="14" />{{ publication ? 'Republier et prévenir' : 'Publier et prévenir le personnel' }}
      </button>
    </div>
  </div>

  <AppModal v-if="open" :title="'Publier le planning ' + label" icon="upload" @close="open = false; result = null">
    <template v-if="!result">
      <p class="fHint" style="margin-top:0">Chaque salarié concerné reçoit un <b>mail</b> avec son planning personnel (et une notification dans l'application s'il a un compte). Vous pourrez aussi le prévenir <b>par WhatsApp</b> en un clic.</p>
      <div class="field"><label>Message joint (facultatif)</label><textarea v-model="message" rows="3" placeholder="Ex. : n'oubliez pas l'inventaire de samedi"></textarea></div>
      <label v-if="publication" class="rowFlex" style="gap:8px;font-size:13px"><input v-model="everyone" type="checkbox"> Prévenir tout le personnel (pas seulement ceux dont l'horaire a changé)</label>
    </template>
    <template v-else>
      <div class="sumChips">
        <div class="sumChip">Version<b>v{{ result.version }}</b></div>
        <div class="sumChip">Prévenus<b>{{ result.changed }} / {{ result.employees }}</b></div>
        <div class="sumChip">Mails envoyés<b>{{ result.emailsQueued }}</b></div>
      </div>
      <p v-if="!result.deliveries.length" class="fHint">Aucun horaire n'a changé : personne n'a été prévenu.</p>
      <div v-for="d in result.deliveries" :key="d.EmployeeID" class="delivery">
        <div style="flex:1"><b>{{ d.Name }}</b><br>
          <small :style="{ color: d.EmailQueued ? 'var(--price)' : 'var(--muted)' }">{{ d.EmailQueued ? '✓ mail envoyé' : 'pas de mail (adresse absente ou refusée)' }}</small>
          <small v-if="d.InApp" style="color:var(--price)"> · ✓ notification</small></div>
        <a v-if="d.WhatsAppURL" :href="d.WhatsAppURL" target="_blank" rel="noopener" class="btn sm wa" @click="sent[d.EmployeeID] = true"><AppIcon name="whatsapp" :size="14" />{{ sent[d.EmployeeID] ? 'Renvoyer' : 'Informer via WhatsApp' }}</a>
        <small v-else class="fHint" style="margin:0">pas de numéro WhatsApp</small>
      </div>
    </template>
    <template #footer>
      <button v-if="!result" class="btn primary" :disabled="busy" @click="publish"><AppIcon name="upload" :size="15" />Publier</button>
      <button v-else class="btn primary" @click="open = false; result = null">Terminé</button>
    </template>
  </AppModal>
</template>

<script setup>
import { ref, reactive, computed } from 'vue';
import AppIcon from '../AppIcon.vue';
import AppModal from '../AppModal.vue';
import { useUi } from '../../stores/ui.js';
import { api } from '../../api.js';
import { fmtDate } from '../../utils/format.js';

const props = defineProps({ from: { type: String, required: true }, to: { type: String, required: true }, label: { type: String, default: '' },
  publication: { type: Object, default: null }, dirty: Boolean, canWrite: Boolean });
const emit = defineEmits(['published']);
const ui = useUi();
const open = ref(false), busy = ref(false), message = ref(''), everyone = ref(false), result = ref(null);
const sent = reactive({});
const state = computed(() => (!props.publication ? 'draft' : props.publication.outdated ? 'outdated' : 'ok'));

async function publish() {
  busy.value = true;
  const r = await ui.run('Publication et envoi des mails...', () => api.post('/hr/planning/publish', { from: props.from, to: props.to, message: message.value, notifyEveryone: everyone.value }));
  busy.value = false;
  if (r) { result.value = r; message.value = ''; ui.toast(`Planning publié (v${r.version}) : ${r.emailsQueued} mail(s) envoyé(s).`); emit('published', r); }
}
</script>

<style scoped>
.pubBar { margin-top: 10px; border-left: 4px solid var(--warnc, #d9a400); }
.pubBar.ok { border-left-color: var(--okc, #2e9b5f); }
.pubBar.outdated { border-left-color: var(--danger, #c0392b); }
.delivery { display: flex; align-items: center; gap: 10px; padding: 8px 0; border-bottom: 1px solid var(--line); }
.wa { background: #25D366; color: #fff; border: 0; text-decoration: none; display: inline-flex; align-items: center; gap: 6px; }
</style>
