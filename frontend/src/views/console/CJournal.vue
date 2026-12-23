<template>
  <div class="cxPage">
    <div class="cxTop"><h1>Journal d'audit</h1></div>
    <p class="cxSub">Toutes les actions enregistrées : console IGS, pharmacies et tâches automatiques. Le journal ne se modifie pas.</p>
    <div class="cxCard">
      <div class="cxFilters">
        <input v-model="q" type="search" placeholder="Rechercher : auteur, action, pharmacie, détail (adresse IP, e-mail…)" @input="deb">
        <label class="cxChk">Du <input v-model="from" type="date" @change="load"></label><label class="cxChk">Au <input v-model="to" type="date" @change="load"></label>
        <button class="cxBtn" :disabled="!rows.length" @click="exportCsv"><AppIcon name="download" :size="13" />Exporter CSV</button>
      </div>
      <p class="cxSub" style="margin:-4px 0 10px">{{ busy ? 'Chargement…' : rows.length + ' entrée(s)' + (rows.length >= 4000 ? ' (les 4 000 plus récentes : précisez la période)' : '') }}</p>
      <div class="cxScroll"><table class="cxTable"><thead><tr><th>Date et heure</th><th>Auteur</th><th>Action</th><th>Pharmacie</th><th>Détail</th></tr></thead>
        <tbody><tr v-for="l in rows.slice(0, shown)" :key="l.LogID">
          <td style="white-space:nowrap">{{ fdt(l.At) }}</td>
          <td>{{ l.Dev || '—' }}<small>{{ l.Kind }}</small></td>
          <td class="cxMono">{{ l.Action }}<small v-if="l.Target">{{ l.Target }}</small></td>
          <td>{{ l.TenantName || '—' }}</td>
          <td class="cxMono jDetail">{{ l.Detail || '—' }}<small v-if="l.Ip">IP {{ l.Ip }}</small></td></tr>
          <tr v-if="!rows.length && !busy"><td colspan="5" class="cxEmpty">Aucune entrée.</td></tr></tbody></table></div>
      <button v-if="rows.length > shown" class="cxBtn" style="margin-top:10px" @click="shown += 200">Afficher plus ({{ rows.length - shown }} de plus)</button>
    </div>
  </div>
</template>
<script setup>
import { ref, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { capi } from '../../utils/consoleApi.js';
import { fdt, csv } from './fmt.js';
const ui = useUi();
const rows = ref([]), q = ref(''), from = ref(''), to = ref(''), shown = ref(200), busy = ref(false);
let t = null; const deb = () => { clearTimeout(t); t = setTimeout(load, 300); };
// une réponse plus ancienne (période ou recherche changée entre-temps) n'écrase pas la dernière demandée
let seq = 0;
async function load() {
  const n = ++seq;
  busy.value = true;
  try {
    const r = await capi.get('/journal', { q: q.value, from: from.value, to: to.value });
    if (n === seq) { rows.value = r.rows; shown.value = 200; }
  } catch (e) { if (n === seq) ui.error(e); } finally { if (n === seq) busy.value = false; }
}
function exportCsv() {
  csv('journal-audit', ['Date et heure', 'Auteur', 'Origine', 'Action', 'Objet', 'Pharmacie', 'Détail', 'Adresse IP'],
    rows.value.map((l) => [fdt(l.At), l.Dev, l.Kind, l.Action, l.Target, l.TenantName, l.Detail, l.Ip]));
}
onMounted(load);
</script>
<style scoped>
.jDetail { max-width: 380px; word-break: break-word; }
</style>
