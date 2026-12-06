<template>
  <AppModal title="Rayons de la pharmacie" icon="layers" size="lg" @close="$emit('close')">
    <p class="fHint" style="margin-top:0">Un rayon est l'emplacement noté sur chaque fiche ; plusieurs médicaments peuvent le partager. Les flèches rangent les rayons dans l'ordre du parcours, que suivent les listes d'inventaire. Un rayon en cours d'inventaire est verrouillé.</p>
    <div class="rowFlex" style="margin-bottom:10px;gap:8px">
      <input v-model="q" type="text" placeholder="Rechercher un rayon..." style="max-width:240px">
      <span class="spacer"></span>
      <button v-if="canW" class="btn primary sm" @click="add"><AppIcon name="plus" :size="14" />Ajouter un rayon</button>
    </div>
    <div v-if="!rows" class="skel" style="height:200px"></div>
    <div v-else class="tScroll"><table class="dt">
      <thead><tr><th></th><th>Rayon</th><th>Type</th><th class="num">Médicaments</th><th class="num">Boîtes</th><th class="num">Valeur</th><th>Dernier inventaire</th><th></th></tr></thead>
      <tbody><tr v-for="(z, i) in shown" :key="z.Name">
        <td style="white-space:nowrap"><template v-if="canW && !q"><button class="rowBtn" :disabled="i === 0" @click="move(i, -1)">▲</button><button class="rowBtn" :disabled="i === rows.length - 1" @click="move(i, 1)">▼</button></template></td>
        <td><b>{{ z.Name }}</b><span v-if="z.Locked === 'YES'" title="En cours d'inventaire"> 🔒</span></td>
        <td><span class="pill" :class="z.Kind === 'Réserve' ? 'warn' : 'ok'">{{ z.Kind }}</span></td>
        <td class="num">{{ z.Products }}</td><td class="num">{{ fmtNum(z.Boxes) }}</td><td class="num">{{ m(z.Value) }}</td><td>{{ z.LastInventory ? fmtDate(z.LastInventory) : '-' }}</td>
        <td style="white-space:nowrap"><template v-if="canW && z.Locked !== 'YES'">
          <button class="rowBtn" title="Renommer / type" @click="edit(z)"><AppIcon name="edit" :size="14" /></button>
          <button class="rowBtn" title="Fusionner dans un autre rayon" @click="merge(z)"><AppIcon name="split" :size="14" /></button>
          <button v-if="!z.Products" class="rowBtn del" title="Supprimer" @click="remove(z)"><AppIcon name="trash" :size="14" /></button></template></td>
      </tr></tbody>
    </table></div>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import AppModal from './AppModal.vue';
import AppIcon from './AppIcon.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, fmtNum, fmtDate } from '../utils/format.js';

defineEmits(['close']);
const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const canW = computed(() => session.canWrite('inventory'));
const rows = ref(null);
const q = ref('');
const shown = computed(() => (rows.value || []).filter((z) => !q.value || z.Name.toLowerCase().includes(q.value.toLowerCase())));

async function load() { const r = await ui.run('Chargement...', () => api.get('/zones')); if (r) rows.value = r.rows; }
async function save(body, msg) { const ok = await ui.run('Enregistrement...', async () => { await api.post('/zones', body); return true; }); if (ok) { ui.toast(msg); load(); } }
async function add() {
  const f = await ui.form({ title: 'Nouveau rayon', icon: 'layers', okLabel: 'Ajouter', fields: [{ key: 'name', label: 'Nom (ex. B2-03, Réserve, Frigo)', type: 'text', value: '' }, { key: 'kind', label: 'Type', type: 'select', options: ['Vente', 'Réserve'], value: 'Vente' }] });
  if (f && f.name) save({ name: f.name, kind: f.kind }, 'Rayon ajouté.');
}
async function edit(z) {
  const f = await ui.form({ title: 'Rayon ' + z.Name, icon: 'edit', okLabel: 'Enregistrer', message: 'Renommer : toutes les fiches de ce rayon suivent.', fields: [{ key: 'name', label: 'Nom', type: 'text', value: z.Name }, { key: 'kind', label: 'Type', type: 'select', options: ['Vente', 'Réserve'], value: z.Kind }] });
  if (f && f.name) save({ zoneId: z.ZoneID, oldName: z.Name, name: f.name, kind: f.kind }, 'Rayon enregistré.');
}
async function merge(z) {
  const others = rows.value.filter((x) => x.Name !== z.Name).map((x) => x.Name);
  const f = await ui.form({ title: 'Fusionner ' + z.Name, icon: 'split', okLabel: 'Fusionner', message: `Les produits de <b>${z.Name}</b> passent dans le rayon choisi, puis ${z.Name} disparaît.`, fields: [{ key: 'into', label: 'Rayon qui reste', type: 'select', options: others, value: others[0] }] });
  if (!f) return;
  const ok = await ui.run('Fusion...', async () => { await api.post('/zones/merge', { from: z.Name, into: f.into }); return true; });
  if (ok) { ui.toast('Rayons fusionnés.'); load(); }
}
async function remove(z) {
  if (!(await ui.confirm('Supprimer', `Supprimer le rayon vide <b>${z.Name}</b> ?`, 'Supprimer', true))) return;
  const ok = await ui.run('Suppression...', async () => { await api.del('/zones/' + encodeURIComponent(z.Name)); return true; });
  if (ok) load();
}
async function move(i, d) {
  const list = rows.value.slice();
  const [x] = list.splice(i, 1);
  list.splice(i + d, 0, x);
  rows.value = list;
  await ui.run('Ordre...', () => api.post('/zones/order', { names: list.map((z) => z.Name) }));
}
onMounted(load);
</script>
