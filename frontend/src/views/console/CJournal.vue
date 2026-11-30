<template>
  <div class="cxPage">
    <div class="cxTop"><h1>Journal de la console</h1></div>
    <div class="cxCard"><h2>Journal de la console</h2>
      <div class="cxFilters">
        <input v-model="q" type="search" placeholder="Rechercher : développeur, action, pharmacie, détail (adresse IP, e-mail…)" @input="deb">
        <label class="cxChk">Du <input v-model="from" type="date" @change="load"></label><label class="cxChk">Au <input v-model="to" type="date" @change="load"></label>
        <button class="cxBtn" @click="exportCsv"><AppIcon name="download" :size="13" />Exporter CSV</button>
      </div>
      <div class="cxScroll"><table class="cxTable"><thead><tr><th>Date</th><th>Développeur</th><th>Action</th><th>Pharmacie</th><th>Détail</th></tr></thead>
        <tbody><tr v-for="l in rows.slice(0, shown)" :key="l.LogID"><td style="white-space:nowrap">{{ fd(l.At) }}</td><td>{{ l.Dev || '—' }}</td><td>{{ l.Action }}</td><td>{{ l.TenantName || '—' }}</td><td class="cxMono">{{ l.Detail }}</td></tr>
          <tr v-if="!rows.length"><td colspan="5" class="cxEmpty">Aucune entrée.</td></tr></tbody></table></div>
      <button v-if="rows.length > shown" class="cxBtn" style="margin-top:10px" @click="shown += 200">Afficher plus ({{ rows.length - shown }} de plus)</button>
    </div>
  </div>
</template>
<script setup>
import { ref, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { capi } from '../../utils/consoleApi.js';
import { fd, csv } from './fmt.js';
const ui = useUi();
const rows = ref([]), q = ref(''), from = ref(''), to = ref(''), shown = ref(200);
let t = null; const deb = () => { clearTimeout(t); t = setTimeout(load, 300); };
async function load() { try { rows.value = (await capi.get('/journal', { q: q.value, from: from.value, to: to.value })).rows; shown.value = 200; } catch (e) { ui.error(e); } }
function exportCsv() { csv('journal-console', ['Date', 'Développeur', 'Action', 'Pharmacie', 'Détail'], rows.value.map((l) => [l.At, l.Dev, l.Action, l.TenantName, l.Detail])); }
onMounted(load);
</script>
