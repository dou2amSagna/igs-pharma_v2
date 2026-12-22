<template>
  <p class="fHint mb14">Choisissez l'en-tête, les couleurs et le contenu de vos documents. Le réglage enregistré sert à <b>toutes les ventes et à tous les postes</b> : impression, PDF, WhatsApp et e-mail. Le ticket de caisse (80 mm) garde son format.</p>
  <div class="ddKinds" role="tablist" aria-label="Type de document">
    <button v-for="k in DESIGN_KINDS" :key="k.k" role="tab" :aria-selected="kind === k.k" :class="{ on: kind === k.k }" @click="kind = k.k">{{ k.label }}<i v-if="custom[k.k]" title="Personnalisé" /></button>
  </div>
  <p class="fHint" style="margin:8px 0 14px">{{ cur.hint }}</p>
  <div v-if="!doc.state.ready" class="fHint">Chargement...</div>
  <div v-else-if="doc.state.error" class="fHint">Format des documents illisible : {{ doc.state.error }} <button class="btn secondary sm" @click="open">Réessayer</button></div>
  <div v-else class="lhGrid">
    <div class="card"><div class="cardBody">
      <div class="lhSec" style="margin-top:0">Modèle</div>
      <div class="lhModels">
        <button v-for="x in DESIGN_MODELS" :key="x.k" class="lhModel" :class="{ on: d.model === x.k }" :aria-pressed="d.model === x.k" :title="x.hint" @click="d.model = x.k">
          <span class="ddMini" :class="x.k" :style="{ '--a': d.c1, '--b': d.c2 }"><i class="h"></i><i class="l"></i><i class="t"></i><i class="r"></i><i class="r"></i><i class="f"></i></span>{{ x.label }}
        </button>
      </div>
      <div class="lhSec">Couleurs</div>
      <div class="lhSw">
        <button v-for="c in LH_COLORS" :key="c[2]" :title="c[2]" :aria-label="c[2]" :style="{ background: `linear-gradient(135deg, ${c[0]} 50%, ${c[1]} 50%)` }" @click="d.c1 = c[0]; d.c2 = c[1]"></button>
        <label class="ddCol">Principale <input v-model="d.c1" type="color"></label>
        <label class="ddCol">Titres <input v-model="d.c2" type="color"></label>
      </div>
      <div class="lhSec">En-tête</div>
      <div v-if="kind !== 'report'" class="field"><label>Titre du document</label><input v-model="d.title" maxlength="40" :placeholder="kind === 'quote' ? 'FACTURE PROFORMA' : 'FACTURE'"></div>
      <div class="field"><label>Slogan sous le nom</label><input v-model="d.tagline" maxlength="90" :placeholder="kind === 'report' ? '' : ['Pharmacie', st.City].filter(Boolean).join(' · ')"></div>
      <div class="field"><label>Lignes ajoutées à l'en-tête (4 au plus)</label><textarea v-model="d.lines" rows="3" maxlength="300" placeholder="Dr …, pharmacien titulaire&#10;Ouvert 7 j/7"></textarea></div>
      <template v-if="kind !== 'report'">
        <div class="lhSec">Conditions</div>
        <div class="field"><label>Texte des conditions</label><textarea v-model="d.terms" rows="3" maxlength="500" placeholder="Laisser vide pour le texte habituel"></textarea></div>
      </template>
      <div class="field"><label>Bas de page</label><input v-model="d.footer" maxlength="200" :placeholder="kind === 'report' ? '' : st.ReceiptFooterText"></div>
      <div v-if="kind === 'report'" class="field"><label>Orientation des rapports et des listes</label>
        <select v-model="d.orientation"><option value="auto">Automatique</option><option value="portrait">Portrait</option><option value="landscape">Paysage</option></select></div>
      <div class="lhSec">Afficher</div>
      <div class="ddShow"><label v-for="x in DESIGN_SHOW[kind]" :key="x[0]"><input v-model="d.show[x[0]]" type="checkbox"> {{ x[1] }}</label></div>
      <p class="fHint" style="margin:10px 0 0">Logo, cachet et signature : onglet « Factures, cachet et signature ».</p>
      <div class="ddAct">
        <button class="btn primary" :disabled="!dirty || doc.state.saving" @click="save"><AppIcon name="check" :size="15" />Enregistrer</button>
        <button class="btn secondary" @click="copyAll">Même style pour les trois</button>
        <button class="btn secondary" @click="reset">Présentation d'origine</button>
      </div>
      <p class="fHint" style="margin:8px 0 0">{{ dirty ? 'Modifications non enregistrées.' : doc.state.updatedAt ? 'Enregistré le ' + fmtDate(doc.state.updatedAt) + (doc.state.updatedBy ? ' par ' + doc.state.updatedBy : '') + '.' : 'Présentation d\'origine.' }}</p>
    </div></div>
    <div class="ddPrev"><DocPreview :html="html" :width="kind === 'report' && d.orientation !== 'portrait' ? 1060 : 820" max-height="78vh" :title="'Aperçu : ' + cur.label" />
      <p class="fHint" style="text-align:center;margin:6px 0 0">Aperçu avec des données d'exemple.</p></div>
  </div>
</template>

<script setup>
// Format des factures, proformas et rapports (Administration) : un réglage par type de document, gardé sur le serveur
// (office_documents « docdesign ») et lu par tous les postes (settings.DocDesign) ainsi que par les PDF du serveur.
import { ref, reactive, computed, onMounted } from 'vue';
import { onBeforeRouteLeave } from 'vue-router';
import AppIcon from './AppIcon.vue';
import DocPreview from './DocPreview.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { settingsCache } from '../backend/settings.js';
import { useOfficeDoc } from '../utils/officeDoc.js';
import { DESIGN_KINDS, DESIGN_MODELS, DESIGN_SHOW, designDefaults, designOf, cleanDesign } from '../utils/docDesign.js';
import { LH_COLORS } from '../utils/officeRender.js';
import { invoiceHtml } from '../utils/invoiceDoc.js';
import { reportHtml } from '../utils/print.js';
import { fmtDate } from '../utils/format.js';
import '../assets/office.css';

const session = useSession();
const ui = useUi();
const st = computed(() => session.settings || {});
const doc = useOfficeDoc('docdesign');
const kind = ref('invoice');
const cur = computed(() => DESIGN_KINDS.find((x) => x.k === kind.value));
const KEYS = DESIGN_KINDS.map((x) => x.k);

// brouillon : un réglage complet par type ; seuls les types personnalisés sont enregistrés
const draft = reactive({ invoice: designDefaults('invoice'), quote: designDefaults('quote'), report: designDefaults('report') });
const d = computed(() => draft[kind.value]);
const saved = ref('{}');
const pack = () => {
  const out = {};
  KEYS.forEach((k) => { const c = cleanDesign(draft[k]); if (JSON.stringify(c) !== JSON.stringify(cleanDesign(designDefaults(k, st.value)))) out[k] = c; });
  return out;
};
const packed = computed(pack);
const custom = computed(() => Object.fromEntries(KEYS.map((k) => [k, !!packed.value[k]])));
const dirty = computed(() => JSON.stringify(packed.value) !== saved.value);

function fill() {
  const s = { ...st.value, DocDesign: JSON.parse(JSON.stringify(doc.data)) };
  KEYS.forEach((k) => { const { kind: _k, custom: _c, lineList: _l, ...v } = designOf(s, k); draft[k] = JSON.parse(JSON.stringify(v)); });
  saved.value = JSON.stringify(pack());
}
async function open() { await doc.load(); if (!doc.state.error) fill(); }
async function save() {
  const next = pack();
  Object.keys(doc.data).forEach((k) => { delete doc.data[k]; });
  Object.assign(doc.data, JSON.parse(JSON.stringify(next)));
  if (!await doc.saveNow()) { fill(); return; }
  saved.value = JSON.stringify(next);
  settingsCache.get().DocDesign = next;
  session.setSettings({ ...session.settings, DocDesign: next });
  ui.toast('Format enregistré : il sert maintenant à tous vos documents.');
}
function copyAll() {
  const { model, c1, c2, tagline, lines, footer } = d.value;
  KEYS.forEach((k) => { if (k !== kind.value) Object.assign(draft[k], { model, c1, c2, tagline, lines, footer }); });
  ui.toast('Style repris pour les factures, les proformas et les rapports. Enregistrez pour l\'appliquer.');
}
function reset() { draft[kind.value] = designDefaults(kind.value, st.value); }

/* aperçu : documents d'exemple */
const today = new Date().toISOString().slice(0, 10);
const sample = (quote) => ({
  kind: quote ? 'quote' : 'invoice', title: quote ? 'FACTURE PROFORMA' : 'FACTURE', no: quote ? 'PF-0001' : 'V-0001', date: fmtDate(today), until: quote ? fmtDate(today) : '', cashier: 'Exemple',
  cli: { name: 'Client d\'exemple', phone: '', address: '' },
  items: [['Paracétamol 500 mg', 2, 1000, 'Lot A123'], ['Vitamine C 1 g', 1, 2500, 'Lot B456'], ['Sérum physiologique', 3, 1500, 'Lot C789']].map(([name, qty, price, sub]) => ({ name, qty, price, amount: qty * price, disc: 0, sub: quote ? '' : sub })),
  subtotal: 9000, discount: 0, tva: 0, total: 9000, ins: null, pays: quote ? [] : [{ mode: 'Espèces', amount: 9000 }], change: 0, refund: 0, stamp: null, extra: [], reason: '', verify: ''
});
const html = computed(() => {
  const s = { ...st.value, DocDesign: packed.value };
  if (kind.value !== 'report') return invoiceHtml(sample(kind.value === 'quote'), s);
  const rows = ['Antalgiques', 'Vitamines', 'Hygiène', 'Premiers soins'].map((c, i) => ({ Rayon: c, Ventes: 12 - i * 2, Montant: (12 - i * 2) * 1500 }));
  const h = reportHtml('Ventes par rayon', { from: today, to: today, summary: [['Total', rows.reduce((a, r) => a + r.Montant, 0)]], columns: ['Rayon', 'Ventes', 'Montant'], rows }, s);
  return h.replace('</head>', '<style>body{background:#fff;padding:26px;margin:0}</style></head>');
});

onBeforeRouteLeave(async () => !dirty.value || !doc.state.ready || !!doc.state.error || ui.confirm('Quitter sans enregistrer ?', 'Le format modifié n\'est pas enregistré.', 'Quitter', true));
onMounted(open);
</script>

<style scoped>
.ddKinds { display: flex; gap: 6px; flex-wrap: wrap; }
.ddKinds button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 8px 16px; font-weight: 700; cursor: pointer; }
.ddKinds button.on { background: var(--brand); border-color: var(--brand); color: #fff; }
.ddKinds i { display: inline-block; width: 7px; height: 7px; border-radius: 50%; background: currentColor; margin-left: 7px; vertical-align: 2px; }
.ddMini { position: relative; display: block; height: 74px; border-radius: 6px; border: 1px solid var(--line); background: #fff; overflow: hidden; }
.ddMini i { position: absolute; left: 10%; right: 10%; height: 3px; background: #dfe5e9; }
.ddMini .h { top: 0; left: 0; right: 0; height: 8px; background: linear-gradient(100deg, var(--a) 0 30%, var(--b) 30% 55%, var(--a) 55%); }
.ddMini .l { top: 15px; right: 45%; height: 5px; background: var(--a); }
.ddMini .t { top: 32px; height: 7px; background: var(--a); }
.ddMini .r { top: 44px; } .ddMini .r + .r { top: 51px; }
.ddMini .f { bottom: 0; left: 0; right: 0; height: 5px; background: linear-gradient(100deg, var(--a) 0 42%, var(--b) 42%); }
.ddMini.classique .h { top: 25px; left: 10%; right: 10%; height: 2px; background: var(--a); } .ddMini.classique .f { bottom: 6px; left: 10%; right: 10%; height: 2px; background: var(--a); }
.ddMini.moderne .h { height: 24px; background: var(--a); border-bottom: 3px solid var(--b); } .ddMini.moderne .l { top: 8px; background: #fff; } .ddMini.moderne .f { background: var(--a); }
.ddMini.epure .h { top: 25px; left: 10%; right: 10%; height: 1px; background: #cfd8dd; } .ddMini.epure .t { height: 2px; top: 37px; } .ddMini.epure .f { display: none; }
.ddCol { display: inline-flex; align-items: center; gap: 6px; font-size: 12px; font-weight: 600; }
.ddShow { display: grid; grid-template-columns: 1fr 1fr; gap: 7px 12px; font-size: 13px; }
.ddShow label { display: flex; align-items: center; gap: 7px; }
.ddShow input { width: auto; margin: 0; }
.ddAct { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 16px; }
.ddPrev { position: sticky; top: 76px; min-width: 0; }
</style>
