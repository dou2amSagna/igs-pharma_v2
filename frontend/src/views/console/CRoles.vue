<template>
  <!-- Rôles (profils) d'une pharmacie : droits, plafonds, création depuis un profil type -->
  <div class="rl">
    <div class="cxCard rlList">
      <div class="cxCardHead"><h2>Rôles et profils</h2><button class="cxBtn primary sm" @click="openNew"><AppIcon name="plus" :size="14" />Nouveau rôle</button></div>
      <div v-if="!roles" class="skel" style="height:160px"></div>
      <button v-for="r in roles || []" :key="r.id" class="rlItem" :class="{ on: cur && cur.id === r.id }" @click="select(r)">
        <b>{{ r.name }}</b><small>{{ r.permissions.length }} droit(s){{ r.systemRole ? ' · système' : '' }}{{ r.templateCode ? ' · modèle ' + r.templateCode : '' }}</small>
      </button>
    </div>

    <div v-if="cur" class="cxCard rlEdit">
      <div class="cxCardHead"><h2>{{ cur.name }} <small class="cxMono">{{ cur.code }}</small></h2>
        <div class="cxRowBtns"><button v-if="!cur.systemRole" class="cxBtn danger sm" @click="remove">Supprimer</button>
          <button class="cxBtn primary sm" :disabled="!dirty" @click="savePerms">Enregistrer les droits</button></div></div>
      <div class="cxForm" style="margin-bottom:12px">
        <!-- remise : libre pour tous les vendeurs depuis V39 (le titulaire est prévenu de chaque remise), plus de plafond par profil -->
        <div class="field"><label title="Vente à crédit au-delà du crédit accordé au client, sans PIN d'un responsable">Crédit client maximal au-delà du plafond du client (FCFA)</label><input v-model="lim.maxCreditAmount" type="number" min="0" placeholder="sans plafond"></div>
        <div class="field"><label>Ventes hors ligne maximales (FCFA)</label><input v-model="lim.maxOfflineAmount" type="number" min="0" placeholder="sans plafond"></div>
        <div class="field" style="align-self:end"><button class="cxBtn sm" @click="saveLimits">Enregistrer les plafonds</button></div>
      </div>
      <PermGrid v-model="sel" :perms="perms" />
    </div>
    <div v-else class="cxCard rlEdit"><p class="cxSub">Choisissez un rôle pour voir et modifier ses droits et ses plafonds. Les comptes reçoivent les droits de leurs rôles ; des droits individuels se règlent dans l'onglet Utilisateurs.</p></div>
  </div>

  <div v-if="nr" class="cxModalBack" @mousedown.self="nr = null"><div class="cxModal">
    <h2>Nouveau rôle</h2>
    <div class="cxForm">
      <div class="field"><label>Nom *</label><input v-model="nr.name" placeholder="ex. Préparateur" @input="autoCode"></div>
      <div class="field"><label>Code *</label><input v-model="nr.code" placeholder="PREPARATEUR"></div>
      <div class="field full"><label>Partir d'un profil type</label><select v-model="nr.templateCode"><option value="">Aucun (droits à cocher)</option>
        <option v-for="t in templates" :key="t.code" :value="t.code">{{ t.name }} ({{ t.permissions.length }} droits)</option></select></div>
    </div>
    <div class="cxModalFoot"><button class="cxBtn" @click="nr = null">Annuler</button><button class="cxBtn primary" @click="create">Créer</button></div>
  </div></div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { cj } from '../../utils/consoleApi.js';
import PermGrid from './PermGrid.vue';

const props = defineProps({ tenantId: { type: String, required: true } });
const ui = useUi();
const base = computed(() => '/tenants/' + props.tenantId);
const roles = ref(null), perms = ref([]), templates = ref([]), cur = ref(null), sel = ref([]), lim = ref({}), nr = ref(null);
const dirty = computed(() => cur.value && [...sel.value].sort().join() !== [...cur.value.permissions].sort().join());

async function load(keep) {
  try {
    const [r, p, t] = await Promise.all([cj.get(base.value + '/roles'), perms.value.length ? perms.value : cj.get('/permissions'), templates.value.length ? templates.value : cj.get('/role-templates')]);
    roles.value = r; perms.value = p; templates.value = t;
    if (keep) { const x = r.find((y) => y.id === keep); if (x) select(x); }
  } catch (e) { ui.error(e); }
}
function select(r) {
  cur.value = r; sel.value = [...r.permissions];
  lim.value = { maxDiscountPct: r.maxDiscountPct ?? '', maxCreditAmount: r.maxCreditAmount ?? '', maxOfflineAmount: r.maxOfflineAmount ?? '' };
}
const n = (v) => (v === '' || v === null || v === undefined ? null : Number(v));
async function savePerms() {
  const r = await ui.run('Enregistrement…', () => cj.put(base.value + '/roles/' + cur.value.id + '/permissions', sel.value));
  if (r) { ui.toast('Droits du rôle enregistrés : ils s\'appliquent aux comptes à leur prochaine connexion.'); load(r.id); }
}
async function saveLimits() {
  const r = await ui.run('Enregistrement…', () => cj.put(base.value + '/roles/' + cur.value.id + '/limits', { maxDiscountPct: n(lim.value.maxDiscountPct), maxCreditAmount: n(lim.value.maxCreditAmount), maxOfflineAmount: n(lim.value.maxOfflineAmount) }));
  if (r) { ui.toast('Plafonds enregistrés.'); load(r.id); }
}
async function remove() {
  if (!(await ui.confirm('Supprimer le rôle', `Supprimer « ${cur.value.name} » ? Impossible s'il est encore attribué à des comptes.`, 'Supprimer', true))) return;
  if (await ui.run('…', async () => { await cj.del(base.value + '/roles/' + cur.value.id); return true; })) { cur.value = null; load(); }
}
function openNew() { nr.value = { name: '', code: '', templateCode: '' }; }
function autoCode() { nr.value.code = nr.value.name.normalize('NFD').replace(/[̀-ͯ]/g, '').toUpperCase().replace(/[^A-Z0-9]+/g, '_').replace(/^_|_$/g, '').slice(0, 40); }
async function create() {
  const x = nr.value;
  if (!x.name || !x.code) { ui.toast('Nom et code obligatoires.', true); return; }
  const tpl = templates.value.find((t) => t.code === x.templateCode);
  const r = await ui.run('Création…', () => cj.post(base.value + '/roles', { code: x.code, name: x.name, templateCode: x.templateCode || null, permissions: tpl ? tpl.permissions : [] }));
  if (r) { nr.value = null; load(r.id); }
}
onMounted(() => load());
</script>

<style scoped>
.rl { display: grid; grid-template-columns: 260px minmax(0, 1fr); gap: 14px; align-items: start; }
@media (max-width: 860px) { .rl { grid-template-columns: 1fr; } }
.rlItem { display: block; width: 100%; text-align: left; border: 1px solid #e4ecee; background: #fff; border-radius: 9px; padding: 8px 10px; margin-bottom: 6px; cursor: pointer; color: inherit; }
.rlItem small { display: block; color: #7b8a90; }
.rlItem.on { border-color: var(--cx-teal); box-shadow: 0 0 0 2px var(--cx-teal) inset; }
</style>
