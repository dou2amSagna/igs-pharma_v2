<template>
  <AppModal title="Catégories de produits" icon="layers" size="lg" @close="$emit('close')">
    <div class="tScroll">
      <table class="dt">
        <thead><tr><th>Icône</th><th>Nom</th><th class="num">Ordre</th><th>Statut</th><th></th></tr></thead>
        <tbody>
          <tr v-for="c in rows" :key="c.CategoryID">
            <td><span style="color:var(--price)"><AppIcon :name="ICONS[c.Icon] ? c.Icon : 'pill'" :size="19" /></span></td>
            <td><b>{{ c.CategoryName }}</b></td><td class="num">{{ c.SortOrder }}</td><td><StatusPill :status="c.Status" /></td>
            <td><button class="rowBtn" @click="edit(c)"><AppIcon name="edit" :size="13" /></button></td>
          </tr>
        </tbody>
      </table>
    </div>
    <div style="border-top:1px dashed var(--line2);margin-top:13px;padding-top:13px">
      <div class="fGrid" style="grid-template-columns:2fr 1.4fr 1fr 1fr auto;align-items:end">
        <div class="field" style="margin:0"><label>{{ f.CategoryID ? 'Modifier ' + f.CategoryID : 'Nouvelle catégorie' }}</label><input v-model="f.CategoryName" type="text"></div>
        <div class="field" style="margin:0"><label>Icône</label><select v-model="f.Icon"><option v-for="i in CATEGORY_ICONS" :key="i" :value="i">{{ i }}</option></select></div>
        <div class="field" style="margin:0"><label>Ordre</label><input v-model.number="f.SortOrder" type="number"></div>
        <div class="field" style="margin:0"><label>Statut</label><select v-model="f.Status"><option value="Active">Actif</option><option value="Inactive">Inactif</option></select></div>
        <button class="btn primary" @click="save"><AppIcon name="check" :size="14" />Enregistrer</button>
      </div>
    </div>
  </AppModal>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue';
import AppModal from './AppModal.vue';
import AppIcon from './AppIcon.vue';
import StatusPill from './StatusPill.vue';
import { ICONS, CATEGORY_ICONS } from '../utils/icons.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';

defineEmits(['close']);
const ui = useUi();
const pos = usePos();
const rows = ref([]);
const blank = () => ({ CategoryID: '', CategoryName: '', Icon: 'pill', SortOrder: rows.value.length + 1, Status: 'Active' });
const f = reactive(blank());

async function load() { const r = await ui.run('Chargement...', () => api.get('/modules/categories')); if (r) rows.value = r.rows; Object.assign(f, blank()); }
function edit(c) { Object.assign(f, { CategoryID: c.CategoryID, CategoryName: c.CategoryName, Icon: ICONS[c.Icon] ? c.Icon : 'pill', SortOrder: c.SortOrder, Status: c.Status }); }
async function save() {
  if (!f.CategoryName.trim()) { ui.toast('Le nom est obligatoire.', true); return; }
  const ok = await ui.run('Enregistrement...', () => api.post('/modules/categories', { ...f }));
  if (ok) { ui.toast('Catégorie enregistrée.'); pos.invalidate(); load(); }
}
onMounted(load);
</script>
