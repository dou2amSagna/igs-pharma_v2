<template>
  <PageHead title="Listes" sub="Valeurs des menus déroulants utilisés dans l'application.">
    <button v-if="session.canWrite('lists')" class="btn primary" @click="edit = { ListType: type, SortOrder: 0, Status: 'Active' }"><AppIcon name="plus" :size="15" />Ajouter une valeur</button>
  </PageHead>
  <div class="filters">
    <div class="field"><label>Type de liste</label>
      <select v-model="type"><option value="">Tous les types</option><option v-for="t in types" :key="t" :value="t">{{ t }}</option></select></div>
  </div>
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="filtered" :columns="cols" export-name="Listes" empty-icon="list">
    <template #cell-ListType="{ value }"><b>{{ value }}</b></template>
    <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
    <template #actions="{ row }">
      <button v-if="session.canWrite('lists')" class="rowBtn" title="Modifier" @click="edit = { ...row }"><AppIcon name="edit" :size="14" /></button>
      <button v-if="session.isAdmin" class="rowBtn del" title="Supprimer" @click="remove(row)"><AppIcon name="trash" :size="14" /></button>
    </template>
  </DataTable>
  <p class="fHint" style="margin-top:10px">Attention : les valeurs « Comptoir » (Order Type) et « Espèces » (Payment Mode) sont utilisées par la logique de caisse. Ne les renommez pas.</p>

  <AppModal v-if="edit" :title="(edit.ListID ? 'Modifier' : 'Nouvelle') + ' valeur'" icon="list" @close="edit = null">
    <div class="fGrid">
      <div class="field"><label>Type de liste *</label><ComboBox v-model="edit.ListType" :options="types" placeholder="Choisir ou saisir un nouveau type..." /></div>
      <div class="field"><label>Valeur *</label><input v-model="edit.ListValue" type="text"></div>
      <div class="field"><label>Ordre</label><input v-model.number="edit.SortOrder" type="number"></div>
      <div class="field"><label>Statut</label><select v-model="edit.Status"><option value="Active">Actif</option><option value="Inactive">Inactif</option></select></div>
    </div>
    <template #footer><button class="btn primary" @click="save"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import ComboBox from '../components/ComboBox.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';

const session = useSession();
const ui = useUi();
const rows = ref(null);
const type = ref('');
const edit = ref(null);
const cols = [{ key: 'ListID', label: 'ID' }, { key: 'ListType', label: 'Type' }, { key: 'ListValue', label: 'Valeur' }, { key: 'SortOrder', label: 'Ordre', num: true }, { key: 'Status', label: 'Statut' }];
const types = computed(() => [...new Set((rows.value || []).map((r) => r.ListType))].sort());
const filtered = computed(() => (rows.value || []).filter((r) => !type.value || r.ListType === type.value));
async function load() {
  const r = await ui.run('Chargement...', () => api.get('/lists'));
  if (r) { rows.value = r.rows; session.lists = r.grouped; session.listsLoaded = true; }
}
async function save() {
  if (!String(edit.value.ListType || '').trim() || !String(edit.value.ListValue || '').trim()) { ui.toast('Le type et la valeur sont obligatoires.', true); return; }
  const ok = await ui.run('Enregistrement...', () => api.post('/lists', edit.value));
  if (ok) { ui.toast('Valeur enregistrée.'); edit.value = null; load(); }
}
async function remove(x) {
  if (!(await ui.confirm('Supprimer la valeur', `Supprimer « ${x.ListValue} » de ${x.ListType} ?`, 'Supprimer', true))) return;
  const ok = await ui.run('Suppression...', () => api.del('/lists/' + encodeURIComponent(x.ListID)));
  if (ok) load();
}
onMounted(load);
</script>
