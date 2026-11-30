<template>
  <div class="cxCard"><h2>Points de restauration</h2>
    <p class="cxSub">Copie de toutes les données de la pharmacie (catalogue, stock, ventes, commandes, inventaires, finances, réglages), gardée sur le serveur et téléchargeable. Une restauration remplace toutes ces données par celles du point choisi : les données du moment sont d'abord gardées comme point « avant restauration ». Les comptes utilisateurs ne changent pas.</p>
    <div class="row">
      <input v-model="note" placeholder="Note (facultatif), ex. avant correction des stocks">
      <button class="cxBtn primary" @click="create">Créer un point de restauration</button>
      <button class="cxBtn" :disabled="!support.allowed || code === 'main'" @click="fileEl.click()">Restaurer depuis un fichier…</button>
      <input ref="fileEl" type="file" accept=".sqlite,.db" style="display:none" @change="fromFile">
    </div>
    <div v-if="code === 'main'" class="cxAlert">La base d'origine du serveur se restaure sur le serveur lui-même (voir le README), jamais depuis la console.</div>
    <div class="cxScroll"><table class="cxTable"><thead><tr><th>Date</th><th>Type</th><th>Contenu</th><th class="r">Taille</th><th></th></tr></thead>
      <tbody>
        <tr v-for="p in rows" :key="p.PointID"><td>{{ fd(p.At) }}<small>{{ p.CreatedBy }}</small></td>
          <td><span class="cxPill" :class="KIND[p.Kind] || ''">{{ p.Kind }}</span><small v-if="p.Note">{{ p.Note }}</small></td>
          <td>{{ summary(p.Summary) }}</td><td class="r">{{ size(p.Size) }}</td>
          <td><div class="cxRowBtns"><button class="cxBtn sm" title="Télécharger" @click="download(p)"><AppIcon name="download" :size="13" /></button>
            <button class="cxBtn sm" :disabled="!support.allowed || code === 'main'" @click="restore(p)">Restaurer</button>
            <button class="cxBtn sm danger" title="Supprimer" @click="del(p)"><AppIcon name="trash" :size="13" /></button></div></td></tr>
        <tr v-if="!rows.length"><td colspan="5" class="cxEmpty">Aucun point de restauration.</td></tr>
      </tbody></table></div>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { capi, cdownload } from '../../utils/consoleApi.js';
import { fileToBase64 } from '../../utils/format.js';
import { fd, size } from './fmt.js';

const props = defineProps({ code: { type: String, required: true }, support: { type: Object, default: () => ({}) } });
const emit = defineEmits(['changed']);
const ui = useUi();
const KIND = { Manuel: 'info', 'Avant migration': 'warn', 'Avant restauration': '', Fichier: 'demo' };
const rows = ref([]), note = ref(''), fileEl = ref(null);
const summary = (s) => { if (!s || s.medicaments === undefined) return '—'; return `${s.medicaments} médicaments · ${s.lots} lots · ${s.ventes} ventes · ${s.commandes} commandes · ${s.inventaires} inventaires · ${s.operations} opérations`; };
async function load() { try { rows.value = (await capi.get(`/tenants/${props.code}/points`)).rows; } catch (e) { ui.error(e); } }
async function create() { if (await ui.run('Copie des données…', () => capi.post(`/tenants/${props.code}/points`, { note: note.value }))) { note.value = ''; ui.toast('Point de restauration créé.'); load(); } }
async function restore(p) {
  if (!(await ui.confirm('Restaurer', `Remplacer toutes les données de la pharmacie par celles du ${fd(p.At)}${p.Note ? ' (' + p.Note + ')' : ''} ? Ce qui a été fait depuis sera gardé dans un point « avant restauration ».`, 'Restaurer', true))) return;
  if (await ui.run('Restauration…', () => capi.post(`/tenants/${props.code}/points/${p.PointID}/restore`))) { ui.toast('Pharmacie restaurée.'); load(); emit('changed'); }
}
async function del(p) { if (await ui.confirm('Supprimer', `Supprimer le point du ${fd(p.At)} ?`, 'Supprimer', true)) { if (await ui.run('…', async () => { await capi.del(`/tenants/${props.code}/points/${p.PointID}`); return true; })) load(); } }
const download = (p) => ui.run('Téléchargement…', () => cdownload(`/tenants/${props.code}/points/${p.PointID}/file`, props.code + '.sqlite'));
async function fromFile(e) {
  const f = e.target.files[0]; e.target.value = ''; if (!f) return;
  if (!(await ui.confirm('Restaurer depuis un fichier', `Remplacer toutes les données de la pharmacie par « ${f.name} » ? Les données du moment sont d'abord gardées.`, 'Restaurer', true))) return;
  const b = await fileToBase64(f);
  if (await ui.run('Restauration…', () => capi.post(`/tenants/${props.code}/restore-file`, { base64: b.base64, name: f.name }))) { ui.toast('Pharmacie restaurée depuis le fichier.'); load(); emit('changed'); }
}
onMounted(load);
</script>

<style scoped>
.row { display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 12px; } .row input { flex: 1; min-width: 220px; }
</style>
