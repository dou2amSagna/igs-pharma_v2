<template>
  <!-- Profils types de la plateforme : droits proposés à la création des rôles de chaque nouvelle pharmacie -->
  <div class="cxPage">
    <div class="cxTop"><h1>Profils types</h1></div>
    <p class="cxSub">Les profils types (titulaire, assistant, caissier…) servent de modèle : chaque nouvelle pharmacie reçoit un rôle par profil type, avec ces droits. Modifier un profil type ne change pas les rôles déjà créés dans les pharmacies (onglet « Rôles et profils » de chaque pharmacie).</p>
    <div class="pr">
      <div class="cxCard">
        <button v-for="t in templates" :key="t.code" class="prItem" :class="{ on: cur && cur.code === t.code }" @click="select(t)">
          <b>{{ t.name }}</b><small>{{ t.permissions.length }} droit(s) · {{ t.code }}</small><small v-if="t.description">{{ t.description }}</small>
        </button>
      </div>
      <div class="cxCard">
        <template v-if="cur">
          <div class="cxCardHead"><h2>{{ cur.name }}</h2><button class="cxBtn primary sm" :disabled="!dirty || !canWrite" @click="save">Enregistrer</button></div>
          <p v-if="!canWrite" class="cxSub">Lecture seule : seuls l'administrateur et le configurateur IGS modifient les profils types.</p>
          <PermGrid v-model="sel" :perms="perms" :readonly="!canWrite" />
        </template>
        <p v-else class="cxSub">Choisissez un profil type.</p>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import { useUi } from '../../stores/ui.js';
import { cj } from '../../utils/consoleApi.js';
import PermGrid from './PermGrid.vue';

const props = defineProps({ me: { type: Object, default: null } });
const ui = useUi();
const templates = ref([]), perms = ref([]), cur = ref(null), sel = ref([]);
const canWrite = computed(() => !props.me || ['SUPER_ADMIN', 'CONFIGURATOR'].includes(props.me.roleCode));
const dirty = computed(() => cur.value && [...sel.value].sort().join() !== [...cur.value.permissions].sort().join());
function select(t) { cur.value = t; sel.value = [...t.permissions]; }
async function load(keep) {
  try {
    [templates.value, perms.value] = await Promise.all([cj.get('/role-templates'), cj.get('/permissions')]);
    const x = keep && templates.value.find((t) => t.code === keep);
    if (x) select(x);
  } catch (e) { ui.error(e); }
}
async function save() {
  const r = await ui.run('Enregistrement…', () => cj.put('/role-templates/' + cur.value.code + '/permissions', sel.value));
  if (r) { ui.toast('Profil type enregistré : il s\'appliquera aux prochaines pharmacies créées.'); load(r.code); }
}
onMounted(() => load());
</script>

<style scoped>
.pr { display: grid; grid-template-columns: 280px minmax(0, 1fr); gap: 14px; align-items: start; }
@media (max-width: 860px) { .pr { grid-template-columns: 1fr; } }
.prItem { display: block; width: 100%; text-align: left; border: 1px solid #e4ecee; background: #fff; border-radius: 9px; padding: 8px 10px; margin-bottom: 6px; cursor: pointer; color: inherit; }
.prItem small { display: block; color: #7b8a90; }
.prItem.on { border-color: var(--cx-teal); box-shadow: 0 0 0 2px var(--cx-teal) inset; }
</style>
