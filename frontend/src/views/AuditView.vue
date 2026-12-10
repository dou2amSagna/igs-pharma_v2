<template>
  <PageHead :compact="embedded" title="Journal d'audit" sub="Connexions, ventes, annulations, remboursements, mouvements de stock et modifications." />
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="rows" :columns="cols" export-name="Journal_audit" :per="15" empty-icon="shield">
    <template #cell-Action="{ value }"><span class="pill">{{ value }}</span></template>
  </DataTable>
</template>

<script setup>
import { ref, onMounted } from 'vue';
defineProps({ embedded: Boolean }); // onglet « Journal d'activité » d'Administration
import PageHead from '../components/PageHead.vue';
import DataTable from '../components/DataTable.vue';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { fmtDate, roleLabel } from '../utils/format.js';

const ui = useUi();
const rows = ref(null);
const cols = [
  { key: 'AuditID', label: 'N°', num: true }, { key: 'Timestamp', label: 'Horodatage', format: fmtDate }, { key: 'Username', label: 'Utilisateur' },
  { key: 'Role', label: 'Rôle', format: roleLabel }, { key: 'Action', label: 'Action' }, { key: 'Module', label: 'Module' }, { key: 'RecordID', label: 'Enregistrement' }, { key: 'Details', label: 'Détails' }
];
onMounted(async () => { const r = await ui.run('Chargement...', () => api.get('/modules/audit', { limit: 2000 })); if (r) rows.value = r.rows; });
</script>
