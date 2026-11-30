<template>
  <div class="cxPage">
    <div class="cxTop"><h1>Annonces</h1><button class="cxBtn primary" @click="edit = blank()">Nouvelle annonce</button></div>
    <p class="cxSub">Bandeau affiché en haut du logiciel des pharmacies (maintenance prévue, nouveauté…). Chaque utilisateur peut le masquer. « Relancer » republie une ancienne annonce : elle s'affiche de nouveau chez tous.</p>
    <div v-if="edit" class="cxCard"><h2>{{ edit.AnnID ? 'Modifier l\'annonce' : 'Nouvelle annonce' }}</h2>
      <div class="cxForm">
        <div class="field full"><label>Titre *</label><input v-model="edit.Title"></div>
        <div class="field full"><label>Message</label><textarea v-model="edit.Body" rows="2"></textarea></div>
        <div class="field"><label>Type</label><select v-model="edit.Kind"><option>Information</option><option>Nouveauté</option><option>Maintenance</option><option>Urgent</option></select></div>
        <div class="field"><label>Destinataires</label><select v-model="edit.Audience"><option value="all">Tous les utilisateurs</option><option value="owners">Propriétaires seulement</option></select></div>
        <div class="field"><label>Début (vide : tout de suite)</label><input v-model="edit.StartsAt" type="datetime-local"></div>
        <div class="field"><label>Fin (vide : jusqu'à suppression)</label><input v-model="edit.EndsAt" type="datetime-local"></div>
        <div class="field full"><label>Pharmacies (aucune cochée : toutes)</label><div class="tg"><label v-for="t in tenants" :key="t.Code" class="cxChk"><input v-model="edit.Target" type="checkbox" :value="t.Code"> {{ t.Name }}</label></div></div>
        <label class="cxChk"><input type="checkbox" :checked="edit.Active !== 'NO'" @change="edit.Active = $event.target.checked ? 'YES' : 'NO'"> Active</label>
      </div>
      <div class="cxModalFoot" style="justify-content:flex-start"><button class="cxBtn primary" @click="save">Publier</button><button class="cxBtn" @click="edit = null">Annuler</button></div>
    </div>
    <div class="cxCard">
      <div class="cxFilters"><input v-model="q" type="search" placeholder="Rechercher : titre, message, pharmacie…"><select v-model="st"><option value="">Tous les états</option><option>En cours</option><option>Programmée</option><option>Terminée</option><option>Désactivée</option></select></div>
      <div class="cxScroll"><table class="cxTable"><thead><tr><th>Annonce</th><th>Destinataires</th><th>Période</th><th class="r">Masquée par</th><th>État</th><th></th></tr></thead>
        <tbody><tr v-for="a in rows" :key="a.AnnID"><td><b>{{ a.Title }}</b><small>{{ a.Kind }} · {{ a.Body }}</small></td>
          <td>{{ a.Target === '*' ? 'Toutes les pharmacies' : a.Target.split(',').map((c) => names[c] || c).join(', ') }}<small v-if="a.Audience === 'owners'">propriétaires seulement</small></td>
          <td>{{ a.StartsAt ? fd(a.StartsAt.replace('T', ' ')) : fd(a.CreatedAt) }}<small>{{ a.EndsAt ? 'jusqu\'au ' + fd(a.EndsAt.replace('T', ' ')) : 'sans fin' }}</small></td>
          <td class="r">{{ a.HiddenBy }}</td><td><span class="cxPill" :class="{ 'En cours': 'ok', Programmée: 'info', Terminée: '', Désactivée: '' }[a.State]">{{ a.State }}</span></td>
          <td><div class="cxRowBtns"><button class="cxLink" @click="edit = { ...a, Target: a.Target === '*' ? [] : a.Target.split(',') }">Modifier</button><button class="cxLink" @click="relaunch(a)">Relancer</button><button class="cxLink bad" @click="del(a)">Supprimer</button></div></td></tr>
          <tr v-if="!rows.length"><td colspan="6" class="cxEmpty">Aucune annonce.</td></tr></tbody></table></div>
    </div>
  </div>
</template>
<script setup>
import { ref, computed, onMounted } from 'vue';
import { useUi } from '../../stores/ui.js';
import { capi } from '../../utils/consoleApi.js';
import { fd } from './fmt.js';
const ui = useUi();
const all = ref([]), tenants = ref([]), edit = ref(null), q = ref(''), st = ref('');
const names = computed(() => Object.fromEntries(tenants.value.map((t) => [t.Code, t.Name])));
const blank = () => ({ Title: '', Body: '', Kind: 'Information', Audience: 'all', StartsAt: '', EndsAt: '', Target: [], Active: 'YES' });
const norm = (x) => String(x || '').normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase();
const rows = computed(() => all.value.filter((a) => (!st.value || a.State === st.value) && (!q.value || norm([a.Title, a.Body, a.Target.split(',').map((c) => names.value[c] || c).join(' ')].join(' ')).includes(norm(q.value)))));
async function load() { try { all.value = (await capi.get('/announcements')).rows; if (!tenants.value.length) tenants.value = (await capi.get('/tenants')).rows; } catch (e) { ui.error(e); } }
async function save() { if (await ui.run('…', () => capi.post('/announcements', edit.value))) { edit.value = null; ui.toast('Annonce enregistrée.'); load(); } }
async function relaunch(a) { if (await ui.run('…', () => capi.post(`/announcements/${a.AnnID}/relaunch`))) { ui.toast('Annonce relancée : elle s\'affiche de nouveau chez tous.'); load(); } }
async function del(a) { if (await ui.confirm('Supprimer', `Supprimer l'annonce « ${a.Title} » ?`, 'Supprimer', true)) { await ui.run('…', () => capi.del('/announcements/' + a.AnnID)); load(); } }
onMounted(load);
</script>
<style scoped>.tg { display: grid; grid-template-columns: repeat(auto-fill, minmax(220px, 1fr)); gap: 4px 12px; }</style>
