<template>
  <!-- Classement du catalogue selon le référentiel IGS (pharmacies reprises d'un autre logiciel) -->
  <div class="cxCard">
    <div class="cxCardHead"><h2>Classement du catalogue (référentiel IGS)</h2>
      <span v-if="rep" class="cxPill" :class="rep.applied ? 'ok' : 'info'">{{ rep.applied ? 'Enregistré' : 'Contrôle à blanc' }}</span></div>
    <p class="cxSub">Range les articles dans les catégories du référentiel (rayons de base R1 à R22), avec la rubrique et la famille de produit.
      Seuls les champs vides sont remplis : le classement déjà saisi, le stock, les prix et les ventes ne changent pas.
      Faites d'abord un contrôle à blanc, relisez les articles « à vérifier », puis appliquez (de préférence pharmacie fermée).</p>
    <label class="cxChk"><input v-model="shelves" type="checkbox" @change="rep = null"> Créer aussi les rayons R1 à R22 et y ranger les articles qui n'ont pas de rayon</label>
    <div class="cxModalFoot" style="justify-content:flex-start">
      <button class="cxBtn" :disabled="busy" @click="run(false)"><AppIcon name="search" :size="13" />Contrôle à blanc</button>
      <button class="cxBtn primary" :disabled="busy || !rep || rep.applied" :title="!rep ? 'Faites d\'abord un contrôle à blanc' : ''" @click="run(true)"><AppIcon name="check" :size="13" />Appliquer</button>
      <button v-if="rep" class="cxBtn" @click="exportCsv"><AppIcon name="download" :size="13" />Rapport (Excel)</button>
    </div>
    <template v-if="rep">
      <div class="kp">
        <div><small>Articles</small><b>{{ num(rep.products) }}</b></div>
        <div><small>Déjà classés</small><b>{{ num(rep.alreadyClassified) }}</b></div>
        <div><small>{{ rep.applied ? 'Classés' : 'À classer' }}</small><b>{{ num(rep.examined - rep.unclassified) }}</b></div>
        <div><small>À vérifier</small><b class="o">{{ num(review.length) }}</b></div>
        <div><small>Sans indice</small><b class="r">{{ num(rep.unclassified) }}</b></div>
        <div><small>Catégories / rayons créés</small><b>{{ rep.categoriesCreated }} / {{ rep.shelvesCreated }}</b></div>
      </div>
      <p class="cxSub">Méthodes : <span v-for="(n, m) in rep.byMethod" :key="m" class="cxPill" :class="TO_REVIEW.includes(m) ? 'warn' : m === 'NON_CLASSE' ? 'bad' : 'ok'" style="margin-right:4px">{{ METHOD[m] || m }} {{ num(n) }}</span></p>
      <p class="cxSub">Par catégorie : <span v-for="(n, c) in rep.byCategory" :key="c" style="margin-right:10px"><b>{{ c }}</b> {{ num(n) }}</span></p>
      <div class="cxForm" style="grid-template-columns:1fr 1fr"><div class="field"><label>Afficher</label>
        <select v-model="show"><option value="review">À vérifier et sans indice</option><option value="all">Tous les articles examinés</option></select></div>
        <div class="field"><label>Rechercher</label><input v-model="q" placeholder="nom de l'article"></div></div>
      <div class="cxScroll" style="max-height:420px"><table class="cxTable"><thead><tr><th>Article</th><th>Méthode</th><th>Catégorie</th><th>Famille</th><th>Fiche du référentiel</th><th>Indice</th><th>Champs</th></tr></thead>
        <tbody><tr v-for="l in shown" :key="l.productId"><td><b>{{ l.product }}</b></td>
          <td><span class="cxPill" :class="TO_REVIEW.includes(l.method) ? 'warn' : l.method === 'NON_CLASSE' ? 'bad' : 'ok'">{{ METHOD[l.method] || l.method }}</span></td>
          <td>{{ l.code ? l.code + ' · ' + l.category : '—' }}</td><td>{{ l.family || '' }}</td><td>{{ l.reference || '' }}</td><td>{{ l.detail }}</td><td>{{ l.fields }}</td></tr></tbody></table></div>
      <p v-if="filtered.length > shown.length" class="cxSub">{{ shown.length }} lignes affichées sur {{ filtered.length }} : le rapport Excel contient tout.</p>
    </template>
  </div>
</template>

<script setup>
import { ref, computed } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { capi } from '../../utils/consoleApi.js';
import { exportRows } from '../../utils/excel.js';
import { num } from './fmt.js';

const props = defineProps({ code: { type: String, required: true }, name: { type: String, default: '' } });
const ui = useUi();
const rep = ref(null), busy = ref(false), shelves = ref(true), show = ref('review'), q = ref('');
const TO_REVIEW = ['APPROCHE', 'FORME', 'MARQUE', 'CH_IB'];
const METHOD = { CATEGORIE: 'catégorie déjà choisie', RUBRIQUE: 'rubrique déjà saisie', LIEE: 'fiche liée', CODE: 'code-barres', NOM: 'nom identique',
  CH_IB: 'article CH / IB', APPROCHE: 'nom approché', FORME: 'forme dans le nom', MARQUE: 'nom commercial', NON_CLASSE: 'sans indice' };
const esc = (s) => String(s).replace(/[&<>"']/g, (ch) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[ch]));
const fold = (s) => String(s || '').normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase();
const filtered = computed(() => {
  if (!rep.value) return [];
  const t = fold(q.value);
  return rep.value.lines.filter((l) => (show.value === 'all' || TO_REVIEW.includes(l.method) || l.method === 'NON_CLASSE') && (!t || fold(l.product).includes(t)));
});
const shown = computed(() => filtered.value.slice(0, 500));
const review = computed(() => (rep.value ? rep.value.lines.filter((l) => TO_REVIEW.includes(l.method)) : []));

async function run(apply) {
  if (apply && !(await ui.confirm('Appliquer le classement', `Les catégories, rubriques et familles${shelves.value ? ' (et les rayons)' : ''} vides des articles de <b>${esc(props.name || props.code)}</b> seront remplies d'après le référentiel. Rien d'autre ne change. Continuer ?`, 'Appliquer'))) return;
  busy.value = true;
  const r = await ui.run(apply ? 'Classement en cours…' : 'Contrôle à blanc…', () => capi.post(`/tenants/${props.code}/catalog/classify`, { apply, shelves: shelves.value }));
  busy.value = false;
  if (r) { rep.value = r; if (apply) ui.toast('Classement enregistré.'); }
}
function exportCsv() {
  const r = rep.value;
  exportRows('Classement-catalogue-' + props.code + (r.applied ? '' : '-blanc'), ['Article', 'Méthode', 'Code', 'Catégorie', 'Famille', 'Fiche du référentiel', 'Indice', 'Champs remplis'],
    r.lines.map((l) => [l.product, METHOD[l.method] || l.method, l.code || '', l.category || '', l.family || '', l.reference || '', l.detail || '', l.fields || '']));
}
</script>

<style scoped>
.kp { display: grid; grid-template-columns: repeat(6, 1fr); gap: 8px; margin: 10px 0; }
.kp div { border: 1px solid var(--line, #d6dfe2); border-radius: 8px; padding: 8px 10px; }
.kp small { display: block; font-size: 11px; opacity: .7; } .kp b { font-size: 17px; } .kp b.o { color: #b45309; } .kp b.r { color: #b91c1c; }
@media (max-width: 900px) { .kp { grid-template-columns: repeat(3, 1fr); } }
</style>
