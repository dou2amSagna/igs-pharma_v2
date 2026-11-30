<template>
  <PageHead title="Migration des données" sub="Reprendre les données de votre ancien logiciel : envoyez vos exports, l'équipe d'assistance les vérifie et les importe avec vous.">
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>
  <div v-if="!info" class="skel" style="height:320px"></div>
  <template v-else>
    <!-- état -->
    <div class="card mb14"><div class="cardBody stateRow">
      <div><small>État de la migration</small><b><span class="pill" :class="{ Terminée: 'ok', 'En cours': 'lime', Demandée: 'warn' }[info.plan.Status] || ''">{{ info.plan.Status }}</span></b></div>
      <div><small>Ancien logiciel</small><b>{{ info.plan.OldSoftware || '—' }}</b></div>
      <div><small>Date de bascule</small><b>{{ info.plan.Cutover ? fmtDate(info.plan.Cutover) : '—' }}</b></div>
      <div><small>Étapes traitées</small><b>{{ doneCount }} / 10</b><div class="bar"><i :style="{ width: doneCount * 10 + '%' }"></i></div></div>
      <div><small>Accès du support</small><b>{{ info.support.allowed ? (info.support.until === 'always' ? 'Autorisé sans limite' : 'Autorisé jusqu\'au ' + fmtDate(info.support.until)) : 'Non autorisé' }}</b><router-link v-if="info.support.allowed" to="/settings" class="lnk">gérer</router-link></div>
      <div v-if="info.plan.TicketID"><small>Échanges avec l'assistance</small><router-link to="/support" class="btn secondary sm">Ouvrir la conversation</router-link></div>
    </div></div>

    <div class="grid2">
      <!-- formulaire -->
      <div class="card"><div class="cardHead"><h3><AppIcon name="mail" :size="16" /> {{ info.plan.RequestedAt ? 'Compléter la demande' : 'Demander la migration' }}</h3></div><div class="cardBody">
        <p v-if="info.plan.RequestedAt" class="fHint" style="margin-top:0">Demande envoyée le {{ fmtDate(info.plan.RequestedAt) }}. Vous pouvez ajouter des fichiers ou des précisions : ils s'ajoutent à la même conversation.</p>
        <div class="fGrid">
          <div class="field full"><label>Logiciel utilisé jusqu'ici *</label><input v-model="f.oldSoftware" placeholder="nom du logiciel (ou « cahier », « tableur Excel »)"></div>
          <div class="field"><label>Date de bascule souhaitée</label><input v-model="f.cutover" type="date"><small class="fHint">Le jour où vous arrêtez l'ancien logiciel et comptez le stock.</small></div>
          <div class="field"><label>Personne à contacter</label><input v-model="f.contact"></div>
          <div class="field"><label>Téléphone</label><input v-model="f.phone" type="tel"></div>
          <div class="field full"><label>Remarques</label><textarea v-model="f.notes" rows="3" placeholder="ex. les clients assurés sont dans un autre fichier, le stock sera compté le soir…"></textarea></div>
        </div>
        <label class="chk" style="margin-top:6px"><input v-model="f.authorize" type="checkbox"> J'autorise l'équipe d'assistance à accéder aux données de la pharmacie pendant 30 jours pour la migration (retirable dans Paramètres → Accès du support).</label>
        <p class="fHint">Fichiers prêts à envoyer : <b>{{ pendingFiles.length }}</b>{{ pendingFiles.length ? ' (' + pendingFiles.map((x) => x.Name).join(', ') + ')' : ' : ajoutez-les étape par étape à droite.' }}</p>
        <button class="btn primary" :disabled="!f.oldSoftware.trim() || sending" @click="send"><AppIcon name="check" :size="15" />{{ info.plan.RequestedAt ? 'Envoyer le complément' : 'Envoyer la demande' }}</button>
      </div></div>

      <!-- étapes et fichiers -->
      <div class="card"><div class="cardHead"><h3><AppIcon name="upload" :size="16" /> Vos exports, étape par étape</h3></div><div class="cardBody">
        <p class="fHint" style="margin-top:0">Dans l'ancien logiciel, cherchez « Exporter », « Export Excel » ou « Imprimer vers un fichier » dans chaque liste. Excel, CSV ou TSV de préférence (PDF accepté en dernier recours). Les colonnes peuvent garder leurs noms d'origine.</p>
        <div v-for="s in info.steps" :key="s.key" class="stp" :class="{ done: counts(s.key), skip: info.plan.Skipped.includes(s.key) }">
          <div class="stpHead" @click="open = open === s.key ? '' : s.key"><span class="n">{{ s.n }}</span><b>{{ s.label }}</b>
            <span v-if="info.plan.Skipped.includes(s.key)" class="pill">sans objet</span>
            <span v-else-if="imported(s.key)" class="pill ok">importé · {{ info.counts[s.key] }}</span>
            <span v-else-if="filesFor(s.key).length" class="pill warn">{{ filesFor(s.key).length }} fichier(s)</span>
            <AppIcon :name="open === s.key ? 'chevd' : 'chevr'" :size="14" style="margin-left:auto" /></div>
          <div v-if="open === s.key" class="stpBody">
            <p class="fHint" style="margin:0 0 6px">{{ s.desc }}</p>
            <p class="fHint" style="margin:0 0 8px">Colonnes utiles : {{ s.fields.map((x) => x.label + (x.req ? ' *' : '')).join(', ') }}.</p>
            <div v-for="x in filesFor(s.key)" :key="x.FileID" class="fl"><AppIcon name="bill" :size="13" /><span>{{ x.Name }} <small>· {{ sizeOf(x.Size) }} · {{ x.UsedAt ? 'importé' : 'reçu le ' + fmtDate(x.At) }}</small></span>
              <button v-if="!x.UsedAt" class="rowBtn del" title="Retirer" @click="delFile(x)"><AppIcon name="trash" :size="12" /></button></div>
            <div class="rowFlex" style="gap:6px;margin-top:6px"><button class="btn secondary sm" :disabled="uploading" @click="pickFor(s.key)"><AppIcon name="upload" :size="13" />{{ uploading === s.key ? 'Envoi…' : 'Ajouter un fichier' }}</button>
              <button class="btn ghost sm" @click="template(s)">Modèle de colonnes</button></div>
          </div>
        </div>
        <input ref="fileEl" type="file" multiple accept=".xlsx,.xls,.ods,.csv,.tsv,.txt,.pdf,.zip" style="display:none" @change="upload">
      </div></div>
    </div>

    <div class="grid2" style="margin-top:12px">
      <div class="card"><div class="cardHead"><h3><AppIcon name="check" :size="16" /> Liste de bascule</h3></div><div class="cardBody">
        <p class="fHint" style="margin-top:0">Cochée par l'équipe d'assistance au fil de la migration.</p>
        <div v-for="c in info.checklist" :key="c.k" class="ck" :class="{ on: info.plan.Checklist.includes(c.k) }"><AppIcon :name="info.plan.Checklist.includes(c.k) ? 'check' : 'clock'" :size="14" />{{ c.label }}</div>
      </div></div>
      <div class="card"><div class="cardHead"><h3><AppIcon name="list" :size="16" /> Imports réalisés</h3></div><div class="cardBody">
        <p v-if="!info.batches.length" class="fHint" style="margin-top:0">Aucun import pour l'instant.</p>
        <div v-for="(b, i) in info.batches" :key="i" class="ck" :style="{ opacity: b.Undone === 'YES' ? .5 : 1 }"><AppIcon name="upload" :size="13" /><span><b>{{ b.Label }}</b> · {{ b.Inserted }} ligne(s) · {{ fmtDate(b.At) }}{{ b.Undone === 'YES' ? ' · annulé' : '' }}<br><small>{{ b.FileName }}</small></span></div>
      </div></div>
    </div>
  </template>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { fmtDate, fileToBase64 } from '../utils/format.js';
import { exportRows } from '../utils/excel.js';

const ui = useUi();
const info = ref(null), open = ref('catalog'), fileEl = ref(null), target = ref(''), uploading = ref(''), sending = ref(false);
const f = ref({ oldSoftware: '', cutover: '', contact: '', phone: '', notes: '', authorize: true });
const filesFor = (k) => info.value.files.filter((x) => x.Step === k);
const imported = (k) => info.value.batches.some((b) => b.Step === k && b.Undone !== 'YES');
const counts = (k) => imported(k);
const doneCount = computed(() => (info.value ? info.value.steps.filter((s) => imported(s.key) || info.value.plan.Skipped.includes(s.key)).length : 0));
const pendingFiles = computed(() => (info.value ? info.value.files.filter((x) => !x.UsedAt) : []));
const sizeOf = (b) => (b > 1048576 ? (b / 1048576).toFixed(1) + ' Mo' : Math.max(1, Math.round(b / 1024)) + ' Ko');

async function load() {
  try {
    info.value = await api.get('/migration/info');
    const p = info.value.plan;
    f.value = { ...f.value, oldSoftware: f.value.oldSoftware || p.OldSoftware, cutover: f.value.cutover || p.Cutover, contact: f.value.contact || p.Contact, phone: f.value.phone || p.Phone, authorize: !info.value.support.allowed };
  } catch (e) { ui.error(e); }
}
function pickFor(k) { target.value = k; fileEl.value.click(); }
async function upload(e) {
  const files = [...e.target.files]; e.target.value = '';
  for (const file of files) {
    if (file.size > 18 * 1024 * 1024) { ui.toast(`${file.name} : plus de 18 Mo, coupez-le en plusieurs fichiers.`, true); continue; }
    uploading.value = target.value;
    try { const b = await fileToBase64(file); await api.post('/migration/files', { step: target.value, name: file.name, base64: b.base64 }); }
    catch (err) { ui.error(err); }
  }
  uploading.value = ''; load();
}
async function delFile(x) { if (await ui.confirm('Retirer', `Retirer « ${x.Name} » ?`, 'Retirer', true)) { if (await ui.run('…', async () => { await api.del('/migration/files/' + x.FileID); return true; })) load(); } }
function template(s) { exportRows('Modele_' + s.key, s.fields.map((x) => x.label), []); }
async function send() {
  sending.value = true;
  try {
    const r = await ui.run('Envoi…', () => api.post('/migration/request', { ...f.value, fileIds: pendingFiles.value.map((x) => x.FileID) }));
    if (r) { ui.toast('Demande envoyée : l\'assistance vous répond dans Aide et support.'); f.value.notes = ''; load(); }
  } finally { sending.value = false; }
}
onMounted(load);
</script>

<style scoped>
.stateRow { display: grid; grid-template-columns: repeat(auto-fill, minmax(170px, 1fr)); gap: 12px; }
.stateRow small { display: block; color: var(--muted); font-size: 12px; } .stateRow b { font-size: 15px; }
.bar { height: 6px; border-radius: 99px; background: var(--soft); margin-top: 4px; overflow: hidden; } .bar i { display: block; height: 100%; background: var(--brand); }
.lnk { font-size: 12px; margin-left: 6px; }
.grid2 { display: grid; grid-template-columns: 1fr 1.2fr; gap: 12px; align-items: start; } @media (max-width: 1000px) { .grid2 { grid-template-columns: 1fr; } }
.stp { border: 1px solid var(--line); border-radius: 10px; margin-bottom: 6px; } .stp.done { border-color: #a9d8c3; }
.stpHead { display: flex; gap: 8px; align-items: center; padding: 8px 10px; cursor: pointer; } .stpHead .n { width: 24px; height: 24px; border-radius: 50%; background: var(--soft); display: grid; place-items: center; font-weight: 800; font-size: 12px; }
.stp.done .n { background: #11a37f; color: #fff; } .stp.skip { opacity: .6; }
.stpBody { padding: 0 10px 10px 42px; }
.fl { display: flex; gap: 6px; align-items: center; font-size: 13px; padding: 3px 0; } .fl span { flex: 1; } .fl small { color: var(--muted); }
.ck { display: flex; gap: 8px; align-items: flex-start; padding: 5px 0; font-size: 13px; color: var(--muted); } .ck.on { color: inherit; } .ck small { color: var(--muted); }
</style>
