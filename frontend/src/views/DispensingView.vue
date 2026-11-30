<template>
  <PageHead title="File de dispensation" sub="À préparer → En préparation → Prêt → Délivré.">
    <select v-model="show" style="width:auto" @change="load"><option value="active">En cours uniquement</option><option value="all">Inclure les délivrés</option></select>
    <label class="switch" title="Actualisation automatique toutes les 30 s"><input v-model="auto" type="checkbox"><span class="tr"></span>Auto</label>
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>
  <div class="kotGrid">
    <div v-if="!rows" class="skel" style="height:200px;grid-column:1/-1"></div>
    <div v-else-if="!rows.length" class="empty" style="grid-column:1/-1"><div class="eIc"><AppIcon name="kot" :size="34" /></div>Aucun ticket dans cette vue.</div>
    <div v-for="k in rows" :key="k.KOTID" class="kotCard" :style="{ '--kc': KC[k.Status] || 'var(--warnc)' }">
      <div class="kTop"><span class="kNo">{{ k.KOTNo }}</span><StatusPill :status="k.Status" /></div>
      <div style="font-size:12px;color:var(--muted)">{{ fmtDate(k.DateTime) }}<template v-if="k.TableNumber"> | Comptoir <b style="color:var(--ink)">{{ k.TableNumber }}</b></template><template v-if="k.BillID"> | Facture {{ k.BillID }}</template></div>
      <div class="kotItems">
        <div v-for="(it, i) in items(k)" :key="i" class="ki"><span><b>{{ it.qty }}x</b> {{ it.name }}<span v-if="it.rx" class="tag-rx">Rx</span><small v-if="it.notes"> ({{ it.notes }})</small></span></div>
      </div>
      <div class="kotFoot">
        <button v-if="session.canWrite('kot') && FLOW[k.Status]" class="btn primary sm" @click="setStatus(k, FLOW[k.Status])"><AppIcon name="chevr" :size="13" />{{ statusLabel(FLOW[k.Status]) }}</button>
        <button v-if="session.canWrite('kot') && !['Served', 'Cancelled'].includes(k.Status)" class="btn secondary sm" @click="setStatus(k, 'Cancelled')">Annuler</button>
        <button class="btn ghost sm" @click="printTicket(k, session.settings)"><AppIcon name="print" :size="13" />Imprimer</button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, watch, onMounted, onBeforeUnmount } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import StatusPill from '../components/StatusPill.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { fmtDate, statusLabel } from '../utils/format.js';
import { printTicket } from '../utils/print.js';

const FLOW = { Pending: 'Preparing', Preparing: 'Ready', Ready: 'Served' };
const KC = { Pending: 'var(--warnc)', Preparing: 'var(--infoc)', Ready: 'var(--okc)', Served: 'var(--muted)', Cancelled: 'var(--danger)' };
const session = useSession();
const ui = useUi();
const rows = ref(null);
const show = ref('active');
const auto = ref(true);
let timer = null;

const items = (k) => { try { return JSON.parse(k.ItemsJSON || '[]'); } catch (e) { return []; } };
async function load(silent) {
  try { const r = await api.get('/kots', { activeOnly: show.value === 'active' }); rows.value = r.rows; } catch (e) { if (!silent) ui.error(e); }
}
async function setStatus(k, status) {
  const ok = await ui.run('Mise à jour du ticket...', () => api.post('/kots/' + encodeURIComponent(k.KOTID) + '/status', { status }));
  if (ok) load();
}
const startTimer = () => { clearInterval(timer); if (auto.value) timer = setInterval(() => load(true), 30000); };
watch(auto, startTimer);
onMounted(() => { load(); startTimer(); });
onBeforeUnmount(() => clearInterval(timer));
</script>
