<template>
  <PageHead title="Modèles de lettres et demandes" sub="Choisissez un modèle, remplissez les champs, ajustez le texte, puis imprimez ou téléchargez la lettre sur le papier à en-tête, avec cachet et signature.">
    <button class="btn secondary" :disabled="!!busy" @click="out('print')"><AppIcon name="print" :size="15" />Imprimer</button>
    <button class="btn secondary waBtn" :disabled="!!busy" @click="out('share')"><AppIcon name="whatsapp" :size="15" />Partager</button>
    <button v-if="canSign" class="btn secondary" :disabled="!!busy" @click="out('sign')"><AppIcon name="stamp" :size="15" />Signer le PDF</button>
    <button class="btn secondary" :disabled="!!busy" @click="out('pdf')"><AppIcon name="download" :size="15" />{{ busy === 'pdf' ? 'Préparation…' : 'PDF' }}</button>
    <button class="btn primary" :disabled="!!busy" @click="out('docx')"><AppIcon name="download" :size="15" />{{ busy === 'docx' ? 'Préparation…' : 'Word' }}</button>
  </PageHead>
  <div v-if="doc.state.error" class="ofErr">{{ doc.state.error }}</div>
  <div class="ltGrid">
    <div class="card"><div class="cardBody" style="padding:10px">
      <div class="ofTabs" style="margin-bottom:8px"><button :class="{ on: lt.tab === 'tpl' }" @click="lt.tab = 'tpl'">Modèles</button><button :class="{ on: lt.tab === 'hist' }" @click="lt.tab = 'hist'">Mes lettres ({{ d.letters.length }})</button></div>
      <input v-if="lt.tab === 'tpl'" v-model="lt.q" type="text" placeholder="Rechercher un modèle" style="width:100%;margin-bottom:4px">
      <div v-if="lt.tab === 'tpl'" class="ltList"><template v-for="g in groups" :key="g.cat"><h4>{{ g.cat }}</h4><button v-for="t in g.items" :key="t.k" :class="{ on: lt.k === t.k }" @click="pick(t.k)"><span>{{ t.t }}</span><small v-if="t.user">perso</small></button></template><p v-if="!groups.length" class="fHint">Aucun modèle ne correspond.</p></div>
      <div v-else class="ltList"><p v-if="!d.letters.length" class="fHint" style="padding:6px">Les lettres enregistrées apparaissent ici, pour les réimprimer ou les reprendre.</p>
        <button v-for="h in d.letters" :key="h.id" :class="{ on: lt.hid === h.id }" @click="openHist(h)"><span>{{ h.subj || h.title }}<br><small>{{ fmtDate(h.date) }} · {{ h.title }}{{ h.no ? ' · ' + h.no : '' }}{{ h.by ? ' · ' + h.by : '' }}</small></span><span v-if="can" class="btn ghost sm" style="padding:2px 6px" title="Supprimer" @click.stop="delHist(h)">×</span></button></div>
    </div></div>
    <div v-if="T" class="card"><div class="cardBody">
      <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:8px"><div><h3 style="margin:0">{{ T.t }}</h3><small class="fHint" style="margin:0">{{ T.cat }}{{ lt.hid ? ' · lettre enregistrée' : '' }}</small></div><button v-if="T.user && can" class="btn ghost sm" style="color:var(--danger)" @click="delTpl"><AppIcon name="trash" :size="14" />Supprimer le modèle</button></div>
      <div v-if="(T.f || []).length" class="lhSec">Informations</div>
      <div class="fGrid">
        <div v-for="f in (T.f || [])" :key="f.k" class="field" :class="{ full: f.type === 'area' }"><label>{{ f.l }}</label>
          <select v-if="f.type === 'emp'" v-model="lt.v[f.k]" @change="emp(lt.v[f.k])"><option value="">Choisir un employé</option><option v-for="e in employees" :key="e.EmployeeID" :value="e.EmployeeID">{{ e.Name }}{{ e.Position ? ' · ' + e.Position : '' }}</option></select>
          <select v-else-if="f.type === 'civ'" v-model="lt.v[f.k]" @change="gen"><option>Monsieur</option><option>Madame</option></select>
          <textarea v-else-if="f.type === 'area'" v-model="lt.v[f.k]" rows="3" class="ltTo" style="min-height:70px" @input="gen"></textarea>
          <input v-else v-model="lt.v[f.k]" :type="f.type === 'date' ? 'date' : f.type === 'money' ? 'number' : 'text'" :list="f.list ? 'ltl-' + f.list : null" @input="gen"></div>
      </div>
      <p v-if="(T.f || []).some((f) => f.type === 'emp') && !employees.length" class="fHint" style="margin:0 0 8px">Liste du personnel réservée aux profils RH : saisissez le nom et le poste dans le texte.</p>
      <datalist id="ltl-sup"><option v-for="x in supNames" :key="x" :value="x"></option></datalist><datalist id="ltl-ins"><option v-for="x in insNames" :key="x" :value="x"></option></datalist><datalist id="ltl-cli"></datalist>
      <div class="lhSec">En-tête, cachet et signature</div>
      <div class="ltHeads"><button v-for="md in [{ k: '', l: 'Aucun' }].concat(LH_MODELS)" :key="md.k" :class="{ on: lt.model === md.k }" @click="lt.model = md.k; later(); pref()"><img v-if="md.k && thumbs[md.k]" :src="thumbs[md.k]" alt=""><i v-else></i>{{ md.l }}</button></div>
      <div style="display:flex;gap:14px;flex-wrap:wrap;margin-top:8px"><label class="dFld"><input v-model="lt.stamp" type="checkbox" @change="later(); pref()">Cachet</label><label class="dFld"><input v-model="lt.sign" type="checkbox" :disabled="!signSrc" @change="later(); pref()">Signature{{ signSrc ? '' : ' (non enregistrée)' }}</label><label class="dFld"><input v-model="lt.wm" type="checkbox" @change="later(); pref()">Filigrane</label><router-link to="/letterhead" class="fHint" style="margin:0">Couleurs et textes de l'en-tête…</router-link></div>
      <div class="fGrid" style="margin-top:6px"><div class="field"><label>Signataire</label><input v-model="lt.signer" type="text" @input="gen"></div><div class="field"><label>Qualité</label><input v-model="lt.signTitle" type="text" @input="gen"></div></div>
      <div class="lhSec">Texte de la lettre</div>
      <div v-if="T.kind !== 'attest'" class="field"><label>Destinataire</label><textarea v-model="lt.to" class="ltTo" @input="lt.edited = true; later()"></textarea></div>
      <div class="field"><label>{{ T.kind === 'attest' ? 'Titre' : 'Objet' }}</label><input v-model="lt.subj" type="text" @input="lt.edited = true; later()"></div>
      <div class="field"><label>Corps de la lettre</label><textarea v-model="lt.body" class="ltBody" @input="lt.edited = true; later()"></textarea></div>
      <div style="display:flex;gap:6px;flex-wrap:wrap;margin-top:8px">
        <button class="btn secondary sm" :disabled="!lt.edited" @click="lt.edited = false; gen()"><AppIcon name="refresh" :size="14" />Rétablir le texte du modèle</button>
        <template v-if="can"><button class="btn secondary sm" @click="saveTpl"><AppIcon name="plus" :size="14" />Enregistrer comme modèle</button>
          <button class="btn secondary sm" @click="saveHist(false)"><AppIcon name="check" :size="14" />Enregistrer la lettre</button></template>
        <button v-if="canMail" class="btn secondary sm" :disabled="!!busy" @click="saveHist(true)"><AppIcon name="mail" :size="14" />{{ busy === 'mail' ? 'Enregistrement…' : 'Enregistrer au courrier départ' }}</button></div>
      <p class="fHint" style="margin:8px 0 0">Les champs entre crochets […] restent à compléter. Une ligne vide sépare deux paragraphes ; une ligne qui commence par « - » devient une puce.</p>
    </div></div>
    <div class="ltPrev"><img v-for="(p, i) in lt.prev" :key="i" :src="p" :alt="'Page ' + (i + 1)"><small v-if="!lt.prev.length">Préparation de l'aperçu…</small><small v-else class="fHint" style="margin:0">{{ lt.prev.length }} page{{ lt.prev.length > 1 ? 's' : '' }} A4 · aperçu fidèle au PDF</small></div>
  </div>
</template>

<script setup>
import { reactive, ref, computed, onMounted, onBeforeUnmount } from 'vue';
import { useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { api, java } from '../api.js';
import { call } from '../backend/http.js';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { money, todayStr, fmtDate } from '../utils/format.js';
import { useOfficeDoc, download, uid, pdfHandoff } from '../utils/officeDoc.js';
import { LT_TPLS, ltLayout, LH_MODELS, lhLayers, lhDocxBlob, lhDefaults, lhOptions } from '../utils/officeRender.js';
import { signPdf } from '../utils/brand.js';
import '../assets/office.css';

const session = useSession();
const ui = useUi();
const router = useRouter();
const can = computed(() => session.canWrite('admindocs'));
const canSign = can;
const canMail = computed(() => session.canWrite('mailreg'));
// lettres enregistrées, modèles personnels et préférences : partagés par la pharmacie
const doc = useOfficeDoc('letters', () => ({ letters: [], tpls: [], pref: {} }));
const d = doc.data;
let posData = {};
const lhDoc = useOfficeDoc('letterhead', () => lhDefaults(session.settings, posData));
const lh = lhDoc.data;
const lt = reactive({ tab: 'tpl', q: '', k: '', hid: '', v: {}, to: '', subj: '', body: '', edited: false, model: 'classique', stamp: true, sign: false, wm: true, signer: '', signTitle: '', prev: [] });
const busy = ref('');
const thumbs = ref({});
const signSrc = ref('');
const employees = ref([]);
const supNames = ref([]);
const insNames = ref([]);
let timer = null;

const all = computed(() => LT_TPLS.concat((d.tpls || []).map((t) => Object.assign({ user: true, cat: 'Mes modèles' }, t))));
const T = computed(() => all.value.find((t) => t.k === lt.k) || null);
const groups = computed(() => {
  const q = lt.q.trim().toLowerCase(), G = [];
  all.value.filter((t) => !q || (t.t + ' ' + t.cat + ' ' + (t.subj || '')).toLowerCase().includes(q)).forEach((t) => { let g = G.find((x) => x.cat === t.cat); if (!g) G.push(g = { cat: t.cat, items: [] }); g.items.push(t); });
  return G;
});
const longDate = (iso) => { const x = new Date(iso + 'T12:00:00'); return isNaN(x) ? iso : x.toLocaleDateString('fr-FR', { day: 'numeric', month: 'long', year: 'numeric' }); };
const city = () => (session.settings.City || String(session.settings.Address || 'Dakar').split(/\s+-\s+|,/)[0] || 'Dakar').trim();

function pick(k) {
  const t = all.value.find((x) => x.k === k); if (!t) return;
  lt.k = k; lt.hid = ''; lt.edited = false;
  const v = {}; (t.f || []).forEach((f) => { v[f.k] = f.type === 'date' ? todayStr() : f.d !== undefined ? f.d : ''; }); lt.v = v;
  const e = (t.f || []).find((f) => f.type === 'emp');
  if (e && employees.value.length) { v[e.k] = (employees.value.find((x) => x.Status === 'Active') || employees.value[0]).EmployeeID; emp(v[e.k]); } else gen();
}
function emp(id) {
  const e = employees.value.find((x) => x.EmployeeID === id);
  if (e) Object.assign(lt.v, { employe: e.Name, poste: e.Position || '[poste]', embauche: e.HireDate ? fmtDate(e.HireDate) : '[date d\'embauche]', matricule: e.Matricule || e.EmployeeID, contrat: e.ContractType === 'CDI' ? 'à durée indéterminée (CDI)' : e.ContractType ? 'à durée déterminée (' + e.ContractType + ')' : '[type de contrat]' });
  gen();
}
function vals() {
  const v = lt.v, out = { pharmacie: lh.name || session.settings.BusinessName, adresse: lh.address, tel: lh.phone, email: lh.email, horaires: lh.hours, ville: city(), date: longDate(todayStr()), signataire: lt.signer || '[signataire]', qualite: String(lt.signTitle || 'pharmacien').replace(/^(Le|La) /, '').toLowerCase() };
  ((T.value && T.value.f) || []).forEach((f) => { const x = v[f.k]; out[f.k] = f.type === 'date' ? (x ? longDate(x) : '[date]') : f.type === 'money' ? (x !== '' && x != null && !isNaN(+x) ? money(+x, session.settings) : '[montant]') : (x || ''); });
  ['employe', 'poste', 'embauche', 'matricule', 'contrat'].forEach((k) => { if (v[k] !== undefined) out[k] = v[k]; });
  return out;
}
function fill(t) { const V = vals(); return String(t || '').replace(/\{(\w+)\}/g, (m0, k) => (V[k] !== undefined && V[k] !== '' ? V[k] : '[' + k + ']')); }
function gen() { const t = T.value; if (!t) return; if (!lt.edited) { lt.to = fill(t.to || ''); lt.subj = fill(t.subj || ''); lt.body = fill(t.body || ''); } later(); }
function later() { clearTimeout(timer); timer = setTimeout(preview, 250); }
function pref() { if (!can.value) return; d.pref = { model: lt.model, stamp: lt.stamp, sign: lt.sign, wm: lt.wm }; doc.save(); }

async function build() {
  const t = T.value || {}, o = await lhOptions(lh, session.settings, signSrc.value, { model: lt.model || 'classique', wm: lt.wm ? (lh.wm || 'cross') : '', stamp: false, sign: false });
  let L = await lhLayers(o); if (!lt.model) L = { head: null, foot: null, hH: 38, fH: 18, wm: null, stamp: null };
  let sigC = null;
  if (lt.stamp || (lt.sign && signSrc.value)) { const S = await lhLayers(Object.assign({}, o, { stamp: lt.stamp, sign: lt.sign && !!signSrc.value, stampLabel: '' })); sigC = S.stamp && S.stamp.c; }
  const Lt = { kind: t.kind || 'letter', to: lt.to, subj: lt.subj, body: lt.body, place: city() + ', le ' + longDate(todayStr()), signer: lt.signer, signTitle: lt.signTitle, sigC };
  return { L, Lt, o };
}
async function preview() {
  try {
    const { jsPDF } = await import('jspdf');
    const { L, Lt } = await build(), pages = ltLayout(new jsPDF({ unit: 'mm', format: 'a4' }), L, Lt), z = 3, res = [];
    for (const ops of pages) {
      const c = document.createElement('canvas'); c.width = 210 * z; c.height = 297 * z; const g = c.getContext('2d'); g.fillStyle = '#fff'; g.fillRect(0, 0, c.width, c.height);
      if (L.wm) g.drawImage(L.wm.c, L.wm.x * z, L.wm.y * z, L.wm.w * z, L.wm.h * z);
      if (L.head) { g.drawImage(L.head, 0, 0, 210 * z, L.hH * z); g.drawImage(L.foot, 0, (297 - L.fH) * z, 210 * z, L.fH * z); }
      ops.forEach((p) => {
        if (p.img) { g.drawImage(p.img, p.x * z, p.y * z, p.w * z, p.h * z); return; }
        const sz = (p.size || 11) * 0.3528 * z; g.font = (p.bold ? 'bold ' : '') + sz + 'px Arial, Helvetica, sans-serif'; g.fillStyle = '#1d2733'; g.textBaseline = 'alphabetic'; g.textAlign = p.align || 'left';
        if (p.just) { const words = p.t.split(' '), wsum = words.reduce((a, w) => a + g.measureText(w).width, 0), gap = words.length > 1 ? (p.w * z - wsum) / (words.length - 1) : 0; let x = p.x * z; g.textAlign = 'left'; words.forEach((w) => { g.fillText(w, x, p.y * z); x += g.measureText(w).width + gap; }); }
        else g.fillText(p.t, p.x * z, p.y * z);
        if (p.bul) { g.beginPath(); g.arc(p.bul * z + 1.2 * z, p.y * z - 1.3 * z, 0.7 * z, 0, 7); g.fill(); }
        if (p.underline) { const w = g.measureText(p.t).width; g.fillRect(p.x * z - w / 2, p.y * z + 1.2 * z, w, 0.35 * z); }
      });
      res.push(c.toDataURL('image/jpeg', 0.85));
    }
    lt.prev = res;
  } catch (e) { lt.prev = []; ui.toast('Aperçu impossible : ' + e.message, true); }
}
async function makePdf() {
  const { jsPDF } = await import('jspdf');
  const { L, Lt } = await build(), pdf = new jsPDF({ unit: 'mm', format: 'a4' }), pages = ltLayout(pdf, L, Lt), png = (c) => c.toDataURL('image/png');
  const H = L.head && png(L.head), F = L.head && png(L.foot), WM = L.wm && png(L.wm.c), SG = Lt.sigC && png(Lt.sigC);
  pages.forEach((ops, i) => {
    if (i) pdf.addPage();
    if (WM) pdf.addImage(WM, 'PNG', L.wm.x, L.wm.y, L.wm.w, L.wm.h, 'wm', 'FAST');
    if (H) { pdf.addImage(H, 'PNG', 0, 0, 210, L.hH, 'hd', 'FAST'); pdf.addImage(F, 'PNG', 0, 297 - L.fH, 210, L.fH, 'ft', 'FAST'); }
    pdf.setTextColor(29, 39, 51);
    ops.forEach((p) => {
      if (p.img) { pdf.addImage(SG, 'PNG', p.x, p.y, p.w, p.h, 'sg', 'FAST'); return; }
      pdf.setFont('helvetica', p.bold ? 'bold' : 'normal'); pdf.setFontSize(p.size || 11);
      if (p.just) pdf.text(p.t + '\n', p.x, p.y, { align: 'justify', maxWidth: p.w }); else pdf.text(p.t, p.x, p.y, { align: p.align || 'left' });
      if (p.bul) pdf.circle(p.bul + 1.2, p.y - 1.3, 0.7, 'F');
      if (p.underline) { const w = pdf.getTextWidth(p.t); pdf.setLineWidth(0.35); pdf.line(p.x - w / 2, p.y + 1.2, p.x + w / 2, p.y + 1.2); }
    });
    if (pages.length > 1) { pdf.setFont('helvetica', 'normal'); pdf.setFontSize(8); pdf.setTextColor(130); pdf.text((i + 1) + ' / ' + pages.length, 190, 297 - L.fH - 4, { align: 'right' }); }
  });
  // signature IGS Pharma juste au-dessus du pied de page de la pharmacie
  signPdf(pdf, { x: 20, y: 297 - (L.head ? L.fH : 0) - 1.6 });
  pdf.setProperties({ title: (Lt.subj || 'Lettre') + ' · ' + (lh.name || ''), creator: 'IGS Pharma' });
  return pdf;
}
function docxBody(Lt) {
  const esc = (t) => String(t || '').replace(/[<>&]/g, (m0) => ({ '<': '&lt;', '>': '&gt;', '&': '&amp;' }[m0]));
  const run = (t, b, sz) => '<w:r>' + (b || sz ? '<w:rPr>' + (b ? '<w:b/>' : '') + (sz ? '<w:sz w:val="' + sz + '"/><w:szCs w:val="' + sz + '"/>' : '') + '</w:rPr>' : '') + '<w:t xml:space="preserve">' + esc(t) + '</w:t></w:r>';
  const P = (inner, ppr) => '<w:p>' + (ppr ? '<w:pPr>' + ppr + '</w:pPr>' : '') + (inner || '') + '</w:p>';
  let x = '';
  if (Lt.kind !== 'attest') { x += P(run(Lt.place), '<w:jc w:val="right"/>') + P(''); String(Lt.to || '').split('\n').forEach((l) => { x += P(run(l), '<w:spacing w:after="0"/><w:ind w:left="4990"/>'); }); x += P('') + P(Lt.subj ? run('Objet : ', true) + run(Lt.subj, true) : '') + P(''); }
  else x += P('') + P(run(Lt.subj, true, 30).replace('<w:b/>', '<w:b/><w:u w:val="single"/>'), '<w:jc w:val="center"/><w:spacing w:after="360"/>');
  String(Lt.body || '').replace(/\r/g, '').split(/\n/).forEach((p) => { if (!p.trim()) return; const b = /^\s*[-•]\s+/.test(p); x += b ? P(run('•\t' + p.replace(/^\s*[-•]\s+/, '')), '<w:tabs><w:tab w:val="left" w:pos="567"/></w:tabs><w:ind w:left="567" w:hanging="283"/>') : P(run(p), '<w:jc w:val="both"/><w:spacing w:after="160"/>'); });
  x += P(''); if (Lt.kind === 'attest') x += P(run(Lt.place), '<w:jc w:val="right"/>') + P('');
  x += P(run(Lt.signTitle || '', true), '<w:spacing w:after="0"/><w:ind w:left="5670"/><w:jc w:val="center"/>') + (Lt.signer ? P(run(Lt.signer), '<w:spacing w:after="0"/><w:ind w:left="5670"/><w:jc w:val="center"/>') : '') + P('%%SIG%%', '<w:ind w:left="5670"/><w:jc w:val="center"/>');
  return x;
}
function fileName(ext) {
  const s = String(lt.subj || '').replace(/\[[^\]]*\]/g, '').replace(/\(\s*\)/g, '').trim();
  return ((s || (T.value && T.value.t) || 'Lettre').replace(/[\\/:*?"<>|«»]/g, '').replace(/\s+/g, ' ').trim().slice(0, 70) || 'Lettre') + '.' + ext;
}
async function out(how) {
  busy.value = how;
  try {
    if (how === 'docx') { const { L, Lt, o } = await build(); download(lhDocxBlob(L, Object.assign({}, o, { bodyXml: docxBody(Lt), sigC: Lt.sigC })), fileName('docx')); }
    else {
      const blob = (await makePdf()).output('blob');
      if (how === 'pdf') download(blob, fileName('pdf'));
      else if (how === 'share') {
        // PDF joint au message WhatsApp (envoi automatique, partage du fichier ou téléchargement puis WhatsApp)
        const name = fileName('pdf');
        ui.sendPdf({ title: 'Lettre par WhatsApp', make: () => ({ blob, name }), caption: name.replace(/\.pdf$/i, '').replace(/_/g, ' '), ref: 'letter' });
      } else if (how === 'sign') { pdfHandoff.file = new File([blob], fileName('pdf'), { type: 'application/pdf' }); router.push('/pdf-sign'); }
      else {
        const url = URL.createObjectURL(blob), f = document.createElement('iframe'); f.style.cssText = 'position:fixed;width:0;height:0;border:0'; f.src = url; document.body.appendChild(f);
        f.onload = () => { try { f.contentWindow.focus(); f.contentWindow.print(); } catch (e) { ui.toast('Impression bloquée ici : téléchargez le PDF puis imprimez-le.', true); } };
        setTimeout(() => { f.remove(); URL.revokeObjectURL(url); }, 60000);
      }
    }
  } catch (e) { ui.toast('Préparation impossible : ' + e.message, true); }
  busy.value = '';
}
/** Lettre gardée dans « Mes lettres » ; au courrier départ : numéro du registre et PDF joint. */
async function saveHist(toMail) {
  const t = T.value; if (!t) return;
  let no = '';
  if (toMail) {
    busy.value = 'mail';
    try {
      const blob = (await makePdf()).output('blob'), fd = new FormData();
      fd.append('file', new File([blob], fileName('pdf'), { type: 'application/pdf' }), fileName('pdf'));
      const media = await call('POST', '/mail-register/scans', undefined, { form: fd, timeout: 120000 }).catch(() => null);
      const lines = String(lt.to || '').split('\n').map((x) => x.trim()).filter(Boolean);
      const r = await java.post('/mail-register', { direction: 'OUT', mailDate: todayStr(), correspondent: (lines.join(' · ') || 'Destinataire').slice(0, 200), subject: String(lt.subj || t.t).slice(0, 300), reference: null,
        category: t.cat.startsWith('Personnel') ? 'Personnel' : 'Administration', channel: 'Main propre', assignedTo: null, dueDate: null, status: 'DONE', mediaId: media ? media.id : null, notes: 'Modèle : ' + t.t });
      no = r.number || '';
      ui.toast('Enregistrée au courrier départ' + (no ? ' sous le n° ' + no : '') + (media ? ', PDF joint.' : '.'));
    } catch (e) { ui.error(e); busy.value = ''; return; }
    busy.value = '';
  }
  if (!can.value) return;
  const id = lt.hid || uid('L');
  const rec = { id, date: todayStr(), k: t.k, title: t.t, to: lt.to, subj: lt.subj, body: lt.body, v: Object.assign({}, lt.v), model: lt.model, by: (session.user && session.user.name) || '' };
  const okd = await doc.commit((x) => {
    const L = x.letters = x.letters || [], i = L.findIndex((y) => y.id === id);
    if (i >= 0) { rec.date = L[i].date || rec.date; rec.no = no || L[i].no || ''; L.splice(i, 1, rec); } else { rec.no = no; L.unshift(rec); }
    if (L.length > 300) L.length = 300;
  });
  if (okd) { lt.hid = id; if (!toMail) ui.toast('Lettre enregistrée dans « Mes lettres ».'); }
}
function openHist(h) {
  const t = all.value.find((x) => x.k === h.k); lt.k = t ? t.k : lt.k; lt.hid = h.id; lt.v = Object.assign({}, h.v || {});
  lt.to = h.to; lt.subj = h.subj; lt.body = h.body; lt.edited = true; if (h.model !== undefined) lt.model = h.model; later();
}
async function delHist(h) {
  if (!(await ui.confirm('Supprimer la lettre', '« ' + (h.subj || h.title) + ' » sera retirée de « Mes lettres ».', 'Supprimer'))) return;
  await doc.commit((x) => { x.letters = (x.letters || []).filter((y) => y.id !== h.id); });
  if (lt.hid === h.id) lt.hid = '';
}
async function saveTpl() {
  const t = T.value; if (!t) return;
  const name = String((await ui.prompt('Enregistrer comme modèle', 'Le texte actuel devient un modèle réutilisable, rangé dans « Mes modèles ».', t.user ? t.t : t.t + ' (personnalisé)')) || '').trim();
  if (!name) return;
  const nt = { k: t.user ? t.k : uid('u'), t: name.slice(0, 120), kind: t.kind || 'letter', to: lt.to, subj: lt.subj, body: lt.body, f: [] };
  const okd = await doc.commit((x) => { const U = x.tpls = x.tpls || [], i = U.findIndex((y) => y.k === nt.k); if (i >= 0) U.splice(i, 1, nt); else U.push(nt); if (U.length > 100) U.length = 100; });
  if (okd) { lt.k = nt.k; lt.edited = false; ui.toast('Modèle « ' + nt.t + ' » enregistré dans « Mes modèles ».'); }
}
async function delTpl() {
  const t = T.value; if (!t || !t.user) return;
  if (!(await ui.confirm('Supprimer le modèle', 'Le modèle « ' + t.t + ' » sera supprimé pour toute la pharmacie.', 'Supprimer'))) return;
  await doc.commit((x) => { x.tpls = (x.tpls || []).filter((y) => y.k !== t.k); });
  pick('attTravail');
}
async function makeThumbs() {
  const res = {};
  for (const md of LH_MODELS) {
    const o = await lhOptions(lh, session.settings, '', { model: md.k, wm: '', stamp: false, sign: false }), L = await lhLayers(o), c = document.createElement('canvas');
    c.width = 420; c.height = 120; const g = c.getContext('2d'); g.fillStyle = '#fff'; g.fillRect(0, 0, 420, 120); g.drawImage(L.head, 0, 0, 420, L.hH * 2);
    res[md.k] = c.toDataURL('image/jpeg', 0.8);
  }
  thumbs.value = res;
}

onMounted(async () => {
  posData = await java.get('/office/documents/position').then((r) => (r && r.data) || {}).catch(() => ({}));
  const tasks = [doc.load(), lhDoc.load(),
    api.get('/modules/suppliers').then((r) => { supNames.value = (r.rows || []).filter((s) => s.Status === 'Active').map((s) => s.SupplierName); }).catch(() => {}),
    api.get('/modules/insurers').then((r) => { insNames.value = (r.rows || []).map((x) => x.InsurerName || x.Name || x.name).filter(Boolean); }).catch(() => {})];
  if (session.has('hr')) tasks.push(api.get('/hr/employees').then((r) => { employees.value = r.rows || []; }).catch(() => {}));
  if (can.value) tasks.push(java.get('/office/documents/signature').then((r) => { signSrc.value = (r && r.data && r.data.sign && r.data.sign.data) || ''; }).catch(() => {}));
  await Promise.all(tasks);
  const P = d.pref || {};
  Object.assign(lt, { model: P.model !== undefined ? P.model : (lh.model || 'classique'), stamp: P.stamp !== false, sign: !!P.sign && !!signSrc.value, wm: P.wm !== false });
  const t0 = String(lh.title || ''); lt.signer = t0.split(' · ')[0] || ''; lt.signTitle = /titulaire/i.test(session.settings.SignatureLabel || t0) ? 'Le Pharmacien titulaire' : 'Le Pharmacien';
  pick('attTravail');
  makeThumbs();
});
onBeforeUnmount(() => clearTimeout(timer));
</script>
