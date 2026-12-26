<template>
  <!-- Assistant IA : une seule API d'IA, réglée ici, pour toutes les pharmacies -->
  <div class="cxPage">
    <div class="cxTop"><h1>Assistant IA</h1><button class="cxBtn sm" @click="load">Actualiser</button></div>
    <p class="cxSub">Une seule API d'IA pour toutes les pharmacies. Chaque pharmacie ne voit que ses propres données, en lecture seule et selon les droits
      de l'utilisateur ; l'aide du logiciel et les contenus d'IGS Dico ci-dessous sont communs. La clé est chiffrée sur le serveur et n'est jamais réaffichée.</p>
    <div v-if="!ov" class="skel" style="height:200px"></div>
    <template v-else>
      <div v-if="!s.ready" class="cxAlert bad"><AppIcon name="alert" :size="15" />
        <span>{{ !s.keySet ? 'Aucune clé enregistrée : les pharmacies ont seulement les réponses de l\'aide intégrée.' : 'Assistant coupé : les pharmacies ont seulement les réponses de l\'aide intégrée.' }}</span></div>
      <div v-else class="cxAlert ok"><span>Assistant actif : {{ s.providerLabel }} · {{ s.model }}{{ s.visionModel ? ' (documents : ' + s.visionModel + ')' : '' }}.</span></div>
      <div class="cxKpis">
        <div class="cxKpi"><small>Pharmacies servies ce mois-ci</small><b>{{ ov.usage.length }}</b></div>
        <div class="cxKpi"><small>Questions · documents · relectures</small><b>{{ tot.q }} · {{ tot.d }} · {{ tot.r }}</b><span>{{ tot.e }} en échec</span></div>
        <div class="cxKpi"><small>Coût estimé du mois</small><b>{{ usd(tot.cost) }}</b><span>≈ {{ fcfa(tot.cost) }}</span></div>
        <div class="cxKpi"><small>Base de connaissances</small><b>{{ ov.knowledge.help }} · {{ ov.knowledge.dico }}</b><span>aide · IGS Dico</span></div>
      </div>

      <div class="cxCard">
        <h2>API d'IA</h2>
        <label class="cxCheck"><input v-model="f.enabled" type="checkbox"> Activer l'assistant IA pour les pharmacies</label>
        <div class="cxForm" style="margin-top:10px">
          <div class="field"><label>Fournisseur</label>
            <select v-model="f.provider" @change="onProvider"><option v-for="p in ov.providers" :key="p.code" :value="p.code">{{ p.label }}</option></select></div>
          <div class="field"><label>Modèle</label><input v-model="f.model" type="text" :placeholder="prov.model || 'nom du modèle'"></div>
          <div class="field"><label>Modèle pour les documents (facultatif)</label><input v-model="f.visionModel" type="text" placeholder="vide = même modèle"></div>
          <div class="field"><label>Adresse de l'API</label><input v-model="f.baseUrl" type="text" :placeholder="prov.url || 'https://…'"></div>
          <div class="field full"><label>Clé de l'API {{ s.keySet ? '(enregistrée ' + s.keyHint + ')' : '' }}</label>
            <input v-model="key" type="password" autocomplete="new-password" :placeholder="s.keySet ? 'laisser vide pour garder la clé actuelle' : 'clé fournie par le fournisseur'">
            <label v-if="s.keySet" class="cxCheck"><input v-model="clearKey" type="checkbox"> Retirer la clé enregistrée</label></div>
        </div>
        <p class="cxHint">{{ prov.label }} : {{ prov.images ? 'lit les photos' : 'ne lit pas les photos' }}, {{ prov.pdf ? 'lit les PDF tels quels' : 'reçoit le texte des PDF (un PDF scanné ne peut pas être lu)' }}.
          Conseillé : Anthropic, modèle claude-haiku-5-5 (prix bas, photos et PDF, outils, options sans conservation des données).</p>

        <h3>Usages ouverts</h3>
        <div class="feat">
          <label v-for="(l, k) in FEAT" :key="k" class="cxCheck"><input v-model="f.features[k]" type="checkbox"> {{ l }}</label>
        </div>
        <div class="cxForm" style="margin-top:10px">
          <div class="field"><label>Plafond par pharmacie et par mois (0 = sans limite)</label><input v-model.number="f.monthlyLimit" type="number" min="0"></div>
          <div class="field"><label>Prix en entrée ($ par million de jetons)</label><input v-model="f.priceInput" type="number" min="0" step="0.01"></div>
          <div class="field"><label>Prix en sortie ($ par million de jetons)</label><input v-model="f.priceOutput" type="number" min="0" step="0.01"></div>
          <div class="field full"><label>Pharmacies exclues (codes, séparés par des virgules)</label><input v-model="excluded" type="text" placeholder="ex. PH-DEMO, PH-ESSAI"></div>
        </div>
        <p class="cxHint">Le plafond compte les questions et les documents lus. Les prix servent seulement à estimer le coût affiché ici ; les jetons lus dans le cache du fournisseur sont comptés à 10 %.</p>
        <div class="cxRowBtns">
          <button class="cxBtn primary" :disabled="busy" @click="save">Enregistrer</button>
          <button class="cxBtn" :disabled="busy || !s.keySet" @click="test">Tester l'API</button>
        </div>
        <div v-if="result" class="cxAlert" :class="result.ok ? 'ok' : 'bad'" style="margin-top:10px"><span>{{ result.ok ? 'Réponse reçue : ' + result.answer + ' (' + result.detail + ')' : result.message }}</span></div>
        <p v-else-if="s.lastTest" class="cxHint">Dernier essai : {{ s.lastTest.ok ? 'réussi' : 'échec' }} · {{ s.lastTest.detail }} · {{ fd(s.lastTest.at) }}</p>
        <p v-if="s.updatedAt" class="cxHint">Modifié le {{ fd(s.updatedAt) }}{{ s.updatedBy ? ' par ' + s.updatedBy : '' }}</p>
      </div>

      <div class="cxCard">
        <h2>Consommation du mois par pharmacie</h2>
        <div class="cxScroll"><table class="cxTable"><thead><tr><th>Pharmacie</th><th>Questions</th><th>Documents</th><th>Relectures</th><th>Échecs</th><th>Jetons (entrée / sortie)</th><th>Coût estimé</th><th>Dernier usage</th></tr></thead>
          <tbody><tr v-for="u in ov.usage" :key="u.tenantId"><td><b>{{ u.code }}</b> <small>{{ u.name }}</small></td><td>{{ u.questions }}</td><td>{{ u.documents }}</td><td>{{ u.reviews }}</td>
            <td><span :class="{ err: u.errors }">{{ u.errors }}</span></td><td class="cxMono">{{ n(u.inputTokens) }} / {{ n(u.outputTokens) }}</td><td>{{ usd(u.costUsd) }}</td><td>{{ fd(u.lastAt) }}</td></tr>
            <tr v-if="!ov.usage.length"><td colspan="8" class="cxEmpty">Aucun usage ce mois-ci.</td></tr></tbody></table></div>
        <p class="cxHint">Ni les questions ni les réponses ne sont gardées : seulement le nombre de requêtes, les jetons et les contextes retenus.</p>
      </div>

      <div class="cxCard">
        <h2>Base de connaissances commune</h2>
        <p class="cxHint" style="margin-top:0">Aide du logiciel (fournie avec chaque version, complétable ici) et contenus d'IGS Dico (cours, fiches) que l'assistant cite.
          Un texte long est découpé en parties : l'assistant ne reçoit que les passages proches de la question.</p>
        <div class="cxRowBtns" style="margin-top:8px">
          <select v-model="kSource" @change="loadKnowledge"><option value="">Toutes</option><option value="HELP">Aide du logiciel</option><option value="DICO">IGS Dico</option></select>
          <input v-model="kq" type="search" placeholder="rechercher…" style="max-width:240px" @keydown.enter="loadKnowledge">
          <button class="cxBtn sm" @click="loadKnowledge">Chercher</button>
          <button class="cxBtn sm primary" @click="edit(null)">Nouvelle fiche</button>
          <button class="cxBtn sm" :disabled="busy" @click="reseed">Recharger l'aide fournie</button>
        </div>
        <div class="cxScroll" style="margin-top:10px"><table class="cxTable"><thead><tr><th>Source</th><th>Titre</th><th>Page</th><th>Origine</th><th></th></tr></thead>
          <tbody><tr v-for="e in entries" :key="e.id" :class="{ off: !e.active }"><td>{{ e.source === 'HELP' ? 'Aide' : 'IGS Dico' }}</td><td>{{ e.title }}<small v-if="!e.active"> (désactivée)</small></td>
            <td class="cxMono">{{ e.path || '—' }}</td><td>{{ e.origin === 'seed' ? 'fournie' : 'console' }}</td>
            <td><button class="cxLink" @click="edit(e)">Modifier</button> <button class="cxLink" @click="remove(e)">{{ e.origin === 'seed' ? 'Désactiver' : 'Supprimer' }}</button></td></tr>
            <tr v-if="!entries.length"><td colspan="5" class="cxEmpty">Aucune fiche.</td></tr></tbody></table></div>
      </div>

      <div v-if="ke" class="cxCard">
        <h2>{{ ke.slug ? 'Modifier la fiche' : 'Nouvelle fiche' }}</h2>
        <div class="cxForm">
          <div class="field"><label>Source</label><select v-model="ke.source"><option value="HELP">Aide du logiciel</option><option value="DICO">IGS Dico</option></select></div>
          <div class="field"><label>Page (lien interne)</label><input v-model="ke.path" type="text" placeholder="/purchasing?tab=invoices ou /dico/cours"></div>
          <div class="field full"><label>Titre</label><input v-model="ke.title" type="text"></div>
          <div class="field full"><label>Mots-clés (synonymes, termes du métier)</label><input v-model="ke.keywords" type="text"></div>
          <div class="field full"><label>Texte</label><textarea v-model="ke.body" rows="10" placeholder="Paragraphes séparés par une ligne vide"></textarea></div>
        </div>
        <p class="cxHint">Une fiche de l'aide fournie modifiée ici n'est plus remplacée par les mises à jour du logiciel.</p>
        <div class="cxRowBtns"><button class="cxBtn primary" :disabled="busy" @click="saveKnowledge">Enregistrer la fiche</button><button class="cxBtn" @click="ke = null">Annuler</button></div>
      </div>
    </template>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { cj } from '../../utils/consoleApi.js';
import { fd } from './fmt.js';

const ui = useUi();
const FEAT = { chat: 'Questions sur les données de la pharmacie (ventes, stock, péremptions, caisses, dettes)', help: 'Aide à l\'utilisation du logiciel',
  reorder: 'Réapprovisionnement : explication et relecture des propositions de commande', documents: 'Lecture des BL et factures (photo ou PDF)', dico: 'Recherche dans IGS Dico' };
const RATE = 600; // FCFA pour 1 $ (ordre de grandeur, pour l'affichage)
const ov = ref(null), f = ref({ features: {} }), key = ref(''), clearKey = ref(false), excluded = ref(''), busy = ref(false), result = ref(null);
const entries = ref([]), kSource = ref(''), kq = ref(''), ke = ref(null);
const s = computed(() => (ov.value ? ov.value.settings : {}));
const prov = computed(() => (ov.value ? ov.value.providers.find((p) => p.code === f.value.provider) || {} : {}));
const tot = computed(() => (ov.value ? ov.value.usage : []).reduce((a, u) => ({ q: a.q + u.questions, d: a.d + u.documents, r: a.r + u.reviews, e: a.e + u.errors,
  cost: a.cost + Number(u.costUsd || 0) }), { q: 0, d: 0, r: 0, e: 0, cost: 0 }));
const usd = (v) => (Number(v) || 0).toLocaleString('fr-FR', { style: 'currency', currency: 'USD', maximumFractionDigits: Number(v) < 1 ? 4 : 2 });
const fcfa = (v) => Math.round((Number(v) || 0) * RATE).toLocaleString('fr-FR') + ' F';
const n = (v) => (Number(v) || 0).toLocaleString('fr-FR');

async function load() {
  try {
    ov.value = await cj.get('/ai');
    const x = ov.value.settings;
    f.value = { enabled: x.enabled, provider: x.provider, model: x.model || '', visionModel: x.visionModel || '', baseUrl: x.baseUrl || '',
      features: { ...x.features }, monthlyLimit: x.monthlyLimit, priceInput: x.priceInput, priceOutput: x.priceOutput };
    excluded.value = (x.disabledTenants || []).join(', ');
    key.value = ''; clearKey.value = false;
  } catch (e) { ui.error(e); }
  loadKnowledge();
}
function onProvider() {
  const p = prov.value;
  f.value.model = p.model || ''; f.value.baseUrl = ''; f.value.visionModel = '';
  if (p.code === 'ANTHROPIC') { f.value.priceInput = 0.1; f.value.priceOutput = 0.5; }
}
async function save() {
  busy.value = true; result.value = null;
  try {
    await cj.put('/ai', { ...f.value, apiKey: key.value || null, clearKey: clearKey.value,
      disabledTenants: excluded.value.split(/[,;\s]+/).map((c) => c.trim()).filter(Boolean) });
    ui.toast('Réglage de l\'assistant IA enregistré.');
    await load();
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}
async function test() {
  busy.value = true; result.value = null;
  try { result.value = await cj.post('/ai/test', {}); } catch (e) { result.value = { ok: false, message: e.message }; } finally { busy.value = false; load(); }
}
async function loadKnowledge() {
  try { entries.value = await cj.get('/ai/knowledge', { source: kSource.value, q: kq.value }); } catch (e) { ui.error(e); }
}
// une fiche découpée en parties se modifie en entier : on recolle ses parties
function edit(e) {
  if (!e) { ke.value = { source: kSource.value || 'DICO', slug: '', title: '', path: '', keywords: '', body: '' }; return; }
  const base = e.slug.replace(/#\d+$/, '');
  const parts = entries.value.filter((x) => x.slug === base || x.slug.startsWith(base + '#'))
    .sort((a, b) => Number((a.slug.split('#')[1] || 1)) - Number((b.slug.split('#')[1] || 1)));
  ke.value = { source: e.source, slug: base, title: e.title.replace(/ \(\d+\/\d+\)$/, ''), path: e.path || '', keywords: e.keywords || '',
    body: parts.map((p) => p.body).join('\n\n') };
}
async function saveKnowledge() {
  const k = ke.value;
  if (!k.title.trim() || !k.body.trim()) { ui.toast('Titre et texte obligatoires.', true); return; }
  busy.value = true;
  try {
    const r = await cj.post('/ai/knowledge', { source: k.source, slug: k.slug || null, title: k.title, path: k.path || null, keywords: k.keywords || null, body: k.body, active: true });
    ui.toast('Fiche enregistrée' + (r.length > 1 ? ' (' + r.length + ' parties).' : '.'));
    ke.value = null; await loadKnowledge();
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}
async function remove(e) {
  const base = e.slug.replace(/#\d+$/, '');
  const ok = await ui.ask({ title: e.origin === 'seed' ? 'Désactiver la fiche' : 'Supprimer la fiche', message: '« ' + e.title + ' » ne sera plus utilisée par l\'assistant.',
    buttons: [{ label: 'Annuler', value: false }, { label: e.origin === 'seed' ? 'Désactiver' : 'Supprimer', value: true, cls: 'danger' }] });
  if (!ok) return;
  try { await cj.del('/ai/knowledge/' + encodeURIComponent(base)); ui.toast('Fiche retirée.'); await loadKnowledge(); load(); } catch (err) { ui.error(err); }
}
async function reseed() {
  busy.value = true;
  try { const r = await cj.post('/ai/knowledge/reseed', {}); ui.toast(r.entries + ' fiches d\'aide rechargées.'); await load(); } catch (e) { ui.error(e); } finally { busy.value = false; }
}
onMounted(load);
</script>

<style scoped>
.cxCheck { display: flex; gap: 8px; align-items: center; font-size: 13.5px; margin-top: 6px; }
.cxHint { color: #5b6b70; font-size: 12.5px; margin: 10px 0 0; }
h3 { font-size: 14px; margin: 16px 0 4px; }
.feat { display: grid; gap: 2px; }
.err { color: #b42318; font-weight: 700; }
tr.off td { opacity: .55; }
textarea { width: 100%; font: inherit; }
</style>
