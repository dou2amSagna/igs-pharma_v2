<template>
  <PageHead title="Audit financier" sub="Contrôles automatiques du mois : caisse, ventes, remises, annulations, dépenses, fournisseurs, créances, stock et comptabilité. Chaque anomalie se vérifie et se commente.">
    <input v-model="month" type="month" :max="thisMonth" class="auMonth" aria-label="Mois contrôlé" @change="load">
    <button class="btn secondary" :disabled="!report" @click="printReport"><AppIcon name="print" :size="15" />Rapport d'audit</button>
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>

  <div v-if="!report" class="skel" style="height:420px"></div>
  <template v-else>
    <div class="card auTop">
      <div class="auScore" :class="tone" role="img" :aria-label="'Note ' + report.score + ' sur 100'"><b>{{ report.score }}</b><small>/ 100</small></div>
      <div class="auSum">
        <h3>{{ verdict }} · {{ monthLabel }}</h3>
        <div class="auBar" aria-hidden="true">
          <i class="r" :style="{ flex: counts.bad }"></i><i class="o" :style="{ flex: counts.warn }"></i><i class="b" :style="{ flex: counts.info }"></i><i class="g" :style="{ flex: counts.ok }"></i>
        </div>
        <div class="auLeg">
          <button v-for="s in SEVS" :key="s.k" type="button" :class="{ on: sev === s.k }" :aria-pressed="sev === s.k" @click="sev = sev === s.k ? '' : s.k">
            <i :class="s.c"></i>{{ counts[s.k] }} {{ s.l }}
          </button>
        </div>
      </div>
    </div>

    <div class="tabs" role="tablist">
      <button role="tab" :aria-selected="!cat" :class="{ on: !cat }" @click="cat = ''">Tous</button>
      <button v-for="c in categories" :key="c" role="tab" :aria-selected="cat === c" :class="{ on: cat === c }" @click="cat = c">
        {{ c }}<span v-if="openIn(c)" class="pill bad" style="margin-left:6px">{{ openIn(c) }}</span>
      </button>
    </div>

    <div v-for="c in shown" :key="c.id" class="card auC" :class="c.review ? 'done' : c.severity">
      <div class="auH" role="button" tabindex="0" :aria-expanded="isOpen(c)" @click="toggle(c)" @keydown.enter.prevent="toggle(c)" @keydown.space.prevent="toggle(c)">
        <span class="auIc" aria-hidden="true">{{ c.review ? '✓' : ICON[c.severity] }}</span>
        <div class="auT">
          <b>{{ c.label }}</b>
          <small>{{ c.category }} · {{ c.why }}</small>
          <small v-if="c.review" class="auRev">Vérifié par {{ c.review.by }} le {{ at(c.review.at) }}{{ c.review.note ? ' : ' + c.review.note : '' }}</small>
        </div>
        <div v-if="c.count" class="auN"><b>{{ c.count }}</b><small>{{ m(c.amount) }}</small></div>
        <span v-else class="pill ok">Conforme</span>
        <template v-if="c.count && canWrite">
          <button class="btn sm" :class="c.review ? 'ghost' : 'secondary'" @click.stop="review(c)">{{ c.review ? 'Commentaire' : 'Vérifié' }}</button>
          <button v-if="c.review" class="rowBtn" title="Annuler la vérification" @click.stop="undo(c)"><AppIcon name="x" :size="14" /></button>
        </template>
      </div>
      <div v-if="c.count && isOpen(c)" class="tScroll">
        <table class="dt">
          <caption class="srOnly">{{ c.label }}</caption>
          <thead><tr><th>Pièce</th><th>Détail</th><th class="num">Montant</th><th></th></tr></thead>
          <tbody>
            <tr v-for="(x, i) in c.items" :key="i">
              <td style="white-space:nowrap"><b>{{ x.ref }}</b></td>
              <td>{{ x.label }}</td>
              <td class="num"><b>{{ x.amount ? m(x.amount) : '' }}</b></td>
              <td><button v-if="x.go && canGo(x.go)" class="btn ghost sm" @click="go(x.go)">Voir</button></td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
    <div v-if="!shown.length" class="empty"><div class="eIc"><AppIcon name="check" :size="34" /></div>Aucun contrôle dans ce filtre.</div>
    <p class="fHint">Les contrôles se recalculent à chaque ouverture. « Vérifié » enregistre qui a contrôlé, quand et pourquoi (journal d'audit) ; la note remonte d'autant. Le rapport d'audit s'imprime pour le titulaire ou le cabinet comptable.</p>
  </template>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { java } from '../api.js';
import { useUi } from '../stores/ui.js';
import { useSession } from '../stores/session.js';
import { printList } from '../utils/print.js';
import { NAV } from '../nav.js';

const ui = useUi();
const session = useSession();
const router = useRouter();
const SEVS = [{ k: 'bad', c: 'r', l: 'critique(s)' }, { k: 'warn', c: 'o', l: 'à surveiller' }, { k: 'info', c: 'b', l: 'pour information' }, { k: 'ok', c: 'g', l: 'conforme(s) / vérifié(s)' }];
const ICON = { bad: '!', warn: '!', info: 'i', ok: '✓' };
const SEV_LABEL = { bad: 'Critique', warn: 'À surveiller', info: 'Information', ok: 'Conforme' };
const thisMonth = new Date().toISOString().slice(0, 7);
const month = ref(thisMonth);
const report = ref(null);
const cat = ref('');
const sev = ref('');
const opened = ref({});
const perms = computed(() => (session.permissions && session.permissions.javaPermissions) || []);
const canWrite = computed(() => session.isAdmin || perms.value.includes('finance:write'));
const m = (v) => Number(v || 0).toLocaleString('fr-FR').replace(/[  ]/g, ' ') + ' F';
const at = (v) => (v ? new Date(v).toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' }) : '');
const monthLabel = computed(() => { const [y, mo] = month.value.split('-').map(Number); const s = new Date(y, mo - 1, 1).toLocaleDateString('fr-FR', { month: 'long', year: 'numeric' }); return s.charAt(0).toUpperCase() + s.slice(1); });

/** Sévérité affichée : un contrôle vérifié compte comme conforme. */
const effSev = (c) => (c.review || !c.count ? 'ok' : c.severity);
const checks = computed(() => (report.value ? report.value.checks : []));
const counts = computed(() => {
  const o = { bad: 0, warn: 0, info: 0, ok: 0 };
  checks.value.forEach((c) => { o[effSev(c)]++; });
  return o;
});
const tone = computed(() => (report.value.score >= 80 ? 'g' : report.value.score >= 55 ? 'o' : 'r'));
const verdict = computed(() => (report.value.score >= 80 ? 'Situation saine' : report.value.score >= 55 ? 'Points à surveiller' : 'Anomalies importantes'));
const categories = computed(() => [...new Set(checks.value.map((c) => c.category))]);
const openIn = (c) => checks.value.filter((x) => x.category === c && ['bad', 'warn'].includes(effSev(x))).length;
const ORDER = { bad: 0, warn: 1, info: 2, ok: 3 };
const shown = computed(() => checks.value
  .filter((c) => (!cat.value || c.category === cat.value) && (!sev.value || effSev(c) === sev.value))
  .slice().sort((a, b) => ORDER[effSev(a)] - ORDER[effSev(b)]));
const isOpen = (c) => (c.id in opened.value ? opened.value[c.id] : !c.review && c.severity === 'bad');
const toggle = (c) => { if (c.count) opened.value = { ...opened.value, [c.id]: !isOpen(c) }; };
const canGo = (path) => NAV.some((n) => n.path === path && (!n.module || session.isAdmin || session.has(n.module)));
const go = (path) => router.push('/' + path);

async function load() {
  const r = await ui.run('Contrôles du mois...', () => java.get('/financial-audit', { month: month.value }));
  if (r) report.value = r;
}
async function review(c) {
  const note = await ui.prompt(c.review ? 'Commentaire de vérification' : 'Marquer comme vérifié', 'Commentaire (facultatif) : ce qui a été contrôlé, la suite donnée', c.review ? c.review.note || '' : '');
  if (note === null || note === undefined) return;
  const r = await ui.run('Enregistrement...', () => java.post('/financial-audit/reviews', { month: month.value, checkId: c.id, note: String(note).trim() || null }));
  if (r) { ui.toast('« ' + c.label + ' » vérifié.'); load(); }
}
async function undo(c) {
  const r = await ui.run('Annulation...', () => java.post('/financial-audit/reviews', { month: month.value, checkId: c.id, undo: true }));
  if (r) load();
}
function printReport() {
  const rows = [];
  for (const c of shown.value) {
    rows.push([c.category, c.label, c.review ? 'Vérifié (' + (c.review.by || '') + ')' : SEV_LABEL[effSev(c)], String(c.count || 0), c.count ? m(c.amount) : '']);
    if (c.count) c.items.slice(0, 30).forEach((x) => rows.push(['', '   ' + x.ref + ' · ' + x.label, '', '', x.amount ? m(x.amount) : '']));
  }
  printList('Audit financier · ' + monthLabel.value, 'Note ' + report.value.score + ' / 100 · ' + counts.value.bad + ' critique(s), ' + counts.value.warn + ' à surveiller',
    ['Catégorie', 'Contrôle', 'État', 'Nb', 'Montant'], rows, session.settings || {}, { num: [3, 4], stamp: true });
}
onMounted(load);
</script>

<style scoped>
.auMonth { min-width: 150px; }
.auTop { display: flex; gap: 18px; align-items: center; flex-wrap: wrap; padding: 16px 18px; margin-bottom: 14px; }
.auScore { width: 96px; height: 96px; border-radius: 50%; display: grid; place-content: center; text-align: center; border: 6px solid; }
.auScore b { font-size: 30px; line-height: 1; }
.auScore small { font-size: 11px; color: var(--muted); }
.auScore.g { border-color: var(--ok-ink, #1f8a5b); color: var(--ok-ink, #1f8a5b); }
.auScore.o { border-color: var(--warn-ink, #b7791f); color: var(--warn-ink, #b7791f); }
.auScore.r { border-color: var(--danger, #c0392b); color: var(--danger, #c0392b); }
.auSum { flex: 1; min-width: 240px; }
.auSum h3 { margin: 0 0 8px; }
.auBar { display: flex; height: 10px; border-radius: 999px; overflow: hidden; background: var(--softer); margin-bottom: 8px; }
.auBar i { display: block; }
i.r { background: var(--danger, #c0392b); }
i.o { background: var(--warn-ink, #e0a030); }
i.b { background: var(--brand, #1b475d); opacity: .55; }
i.g { background: var(--ok-ink, #1f8a5b); }
.auLeg { display: flex; flex-wrap: wrap; gap: 6px; }
.auLeg button { display: inline-flex; align-items: center; gap: 6px; border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 999px; padding: 3px 10px; font: inherit; font-size: 12px; font-weight: 600; cursor: pointer; }
.auLeg button.on { border-color: var(--brand); box-shadow: 0 0 0 2px var(--brand) inset; }
.auLeg i { width: 10px; height: 10px; border-radius: 50%; }
.tabs { display: flex; gap: 6px; margin-bottom: 14px; flex-wrap: wrap; }
.tabs button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; }
.tabs button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
.auC { margin-bottom: 10px; border-left: 5px solid var(--line2); }
.auC.bad { border-left-color: var(--danger, #c0392b); }
.auC.warn { border-left-color: var(--warn-ink, #e0a030); }
.auC.info { border-left-color: var(--brand, #1b475d); }
.auC.ok, .auC.done { border-left-color: var(--ok-ink, #1f8a5b); }
.auH { display: flex; align-items: center; gap: 12px; padding: 12px 14px; cursor: pointer; flex-wrap: wrap; }
.auH:focus-visible { outline: 2px solid var(--brand); outline-offset: -2px; }
.auIc { width: 28px; height: 28px; border-radius: 50%; display: grid; place-items: center; font-weight: 800; background: var(--softer); flex: none; }
.auC.bad .auIc { background: var(--danger, #c0392b); color: #fff; }
.auC.warn .auIc { background: var(--warn-ink, #e0a030); color: #fff; }
.auC.done .auIc, .auC.ok .auIc { background: var(--ok-ink, #1f8a5b); color: #fff; }
.auT { flex: 1; min-width: 200px; display: grid; gap: 2px; }
.auT small { color: var(--muted); font-size: 12px; }
.auT .auRev { color: var(--ok-ink, #1f8a5b); }
.auN { text-align: right; display: grid; }
.auN b { font-size: 18px; }
.auN small { color: var(--muted); font-size: 12px; }
.auC .tScroll { padding: 0 14px 12px; }
</style>
