<template>
  <div class="card">
    <div class="cardHead fsHead">
      <h3><AppIcon name="chart" :size="16" /> Résumé financier du mois ou de l'année</h3>
      <div class="fsCtl">
        <div class="seg" role="group" aria-label="Période">
          <button type="button" :class="{ on: kind === 'month' }" @click="kind = 'month'">Mois</button>
          <button type="button" :class="{ on: kind === 'year' }" @click="kind = 'year'">Année</button>
        </div>
        <input v-if="kind === 'month'" v-model="month" type="month" aria-label="Mois" :max="thisMonth">
        <select v-else v-model.number="year" aria-label="Année"><option v-for="y in years" :key="y" :value="y">{{ y }}</option></select>
        <button class="btn secondary sm" :disabled="!st" @click="download"><AppIcon name="download" :size="14" />PDF</button>
        <button class="btn secondary sm" :disabled="!st" @click="print"><AppIcon name="print" :size="14" />Imprimer</button>
      </div>
    </div>
    <div class="cardBody">
      <div v-if="!st" class="skel" style="height:220px"></div>
      <template v-else>
        <div class="kpiGrid">
          <div class="kpi"><span>CA TTC</span><b>{{ m(st.ca.totalTtc) }}</b><small>HT {{ m(st.ca.totalHt) }} · TVA {{ m(st.ca.vat) }}</small></div>
          <div class="kpi"><span>Marge nette</span><b :style="{ color: st.margins.net < 0 ? 'var(--danger)' : 'var(--price)' }">{{ m(st.margins.net) }}</b><small>{{ pc(st.margins.netPct) }} du CA HT · brute {{ pc(st.margins.grossPct) }}</small></div>
          <div class="kpi"><span>Dispensations</span><b>{{ st.dispensations.count }}</b><small>panier moyen {{ m(st.dispensations.averageBasket) }}</small></div>
          <div class="kpi"><span>Trésorerie</span><b :style="{ color: st.treasury < 0 ? 'var(--danger)' : '' }">{{ m(st.treasury) }}</b><small>achats BL {{ m(st.receptions.ttc) }}</small></div>
        </div>
        <p class="fHint">Évolution du CA TTC : {{ evo(st.evolution.previousPct) }} {{ st.period === 'YEAR' ? 'par rapport à l\'année précédente' : 'par rapport au mois précédent' }}<template v-if="st.period === 'MONTH'"> · {{ evo(st.evolution.lastYearPct) }} par rapport au même mois de l'année précédente</template>.</p>
        <div class="waRow">
          <input v-model="waTo" type="tel" placeholder="Numéro WhatsApp (ex. 77 123 45 67)" aria-label="Numéro WhatsApp">
          <button class="btn wa sm" :disabled="!waTo || busy" @click="sendWa"><AppIcon name="whatsapp" :size="14" />Envoyer par WhatsApp</button>
        </div>
        <iframe v-if="pdfUrl" :src="pdfUrl" class="fsPdf" title="Résumé financier (PDF)"></iframe>
      </template>
    </div>
  </div>
</template>

<script setup>
// Résumé financier remis au titulaire : chiffres du serveur, document PDF (2 pages) affiché, imprimé, téléchargé
// ou envoyé par WhatsApp (en pièce jointe, avec WhatsApp Business).
import { ref, computed, watch, onMounted, onBeforeUnmount } from 'vue';
import AppIcon from '../AppIcon.vue';
import { java } from '../../api.js';
import { call } from '../../backend/http.js';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { money } from '../../utils/format.js';
import { makeStatementPdf, periodLabel } from '../../utils/statementPdf.js';

const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const pc = (v) => String(v ?? 0).replace('.', ',') + ' %';
const evo = (v) => (v === null || v === undefined ? 'pas de comparaison' : (v > 0 ? '+' : '') + pc(v));
const now = new Date();
const thisMonth = now.toISOString().slice(0, 7);
// par défaut : le mois écoulé (le résumé se fait au début du mois suivant)
const prev = new Date(now.getFullYear(), now.getMonth() - 1, 1);
const kind = ref('month');
const month = ref(prev.getFullYear() + '-' + String(prev.getMonth() + 1).padStart(2, '0'));
const year = ref(now.getMonth() === 0 ? now.getFullYear() - 1 : now.getFullYear());
const years = computed(() => Array.from({ length: 6 }, (_, i) => now.getFullYear() - i));
const st = ref(null);
const pdf = ref(null);
const pdfUrl = ref('');
const busy = ref(false);
const waTo = ref(session.settings.CloseNotifyPhone || '');

async function load() {
  st.value = null;
  const q = kind.value === 'month' ? { month: month.value } : { year: year.value };
  try {
    st.value = await java.get('/finance/statement', q);
    pdf.value = await makeStatementPdf(st.value, session.settings, session.user.name || session.user.username);
    if (pdfUrl.value) URL.revokeObjectURL(pdfUrl.value);
    pdfUrl.value = URL.createObjectURL(pdf.value.blob);
  } catch (e) { ui.error(e); }
}
function download() {
  const a = document.createElement('a');
  a.href = pdfUrl.value;
  a.download = pdf.value.name;
  a.click();
}
function print() {
  const w = window.open(pdfUrl.value, '_blank');
  if (w) w.addEventListener('load', () => { try { w.print(); } catch (e) { /* le lecteur PDF imprime lui-même */ } });
}
async function sendWa() {
  busy.value = true;
  try {
    const fd = new FormData();
    fd.append('file', new File([pdf.value.blob], pdf.value.name, { type: 'application/pdf' }));
    fd.append('to', waTo.value);
    fd.append('caption', 'Résumé financier · ' + periodLabel(st.value) + ' · ' + (session.settings.BusinessName || ''));
    fd.append('ref', 'statement-' + st.value.label);
    const r = await call('POST', '/whatsapp/document', undefined, { form: fd, timeout: 120000 });
    if (r && r.ok === false) throw new Error(r.error || 'Envoi refusé par WhatsApp');
    ui.toast('Résumé financier envoyé par WhatsApp.');
  } catch (e) {
    // WhatsApp Business non configuré : ouverture de WhatsApp avec un texte, le PDF est téléchargé pour être joint
    const s = st.value;
    const txt = 'Résumé financier · ' + periodLabel(s) + '\nCA TTC : ' + m(s.ca.totalTtc) + '\nMarge nette : ' + m(s.margins.net) + ' (' + pc(s.margins.netPct) + ')\nDispensations : ' + s.dispensations.count + '\nTrésorerie : ' + m(s.treasury);
    const n = String(waTo.value).replace(/\D/g, '');
    download();
    window.open('https://wa.me/' + (n.length === 9 ? '221' + n : n) + '?text=' + encodeURIComponent(txt), '_blank', 'noopener');
    ui.toast((e && e.message ? e.message + ' : ' : '') + 'PDF téléchargé, joignez-le au message WhatsApp ouvert.', true);
  } finally { busy.value = false; }
}
watch([kind, month, year], load);
onMounted(load);
onBeforeUnmount(() => { if (pdfUrl.value) URL.revokeObjectURL(pdfUrl.value); });
</script>

<style scoped>
.fsHead { flex-wrap: wrap; gap: 8px; }
.kpiGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(210px, 1fr)); gap: 10px; margin-bottom: 10px; }
.kpi { display: flex; flex-direction: column; gap: 3px; padding: 12px 14px; border: 1px solid var(--line); border-radius: 12px; background: var(--card); }
.kpi span { font-size: 11.5px; font-weight: 800; letter-spacing: .05em; text-transform: uppercase; color: var(--muted); }
.kpi b { font-size: 20px; line-height: 1.2; }
.kpi small { color: var(--muted); font-size: 12px; }
.fsCtl { display: flex; gap: 6px; align-items: center; flex-wrap: wrap; }
.fsCtl input, .fsCtl select { width: auto; padding: 6px 9px; }
.seg { display: inline-flex; border: 1px solid var(--line2); border-radius: 9px; overflow: hidden; }
.seg button { border: none; background: var(--card); color: var(--ink); padding: 6px 12px; font: inherit; font-weight: 700; font-size: 12.5px; cursor: pointer; }
.seg button.on { background: var(--brand); color: #fff; }
.waRow { display: flex; gap: 6px; margin: 6px 0 12px; max-width: 520px; }
.waRow input { flex: 1; }
.btn.wa { background: #25D366; color: #fff; border-color: #25D366; }
.fsPdf { width: 100%; height: 78vh; border: 1px solid var(--line); border-radius: 12px; background: #fff; }
</style>
