<template>
  <PageHead title="Papier à en-tête de la pharmacie" sub="Choisissez un modèle, vos couleurs, le logo, le filigrane et le cachet, puis téléchargez l'en-tête A4 en Word (pour écrire vos courriers) ou en PDF (pour imprimer).">
    <button class="btn secondary" :disabled="!!busy" @click="print"><AppIcon name="print" :size="15" />Imprimer</button>
    <button class="btn secondary" :disabled="!!busy" @click="pdf"><AppIcon name="download" :size="15" />{{ busy === 'pdf' ? 'Préparation…' : 'PDF' }}</button>
    <button class="btn primary" :disabled="!!busy" @click="docx"><AppIcon name="download" :size="15" />{{ busy === 'docx' ? 'Préparation…' : 'Word (.docx)' }}</button>
  </PageHead>
  <div v-if="doc.state.error" class="ofErr">{{ doc.state.error }}</div>
  <div class="lhGrid">
    <div class="card"><div class="cardBody">
      <p v-if="!can" class="fHint" style="margin:0 0 8px">Lecture seule : seuls le titulaire et les pharmaciens modifient le papier à en-tête. Vous pouvez l'imprimer et le télécharger.</p>
      <fieldset :disabled="!can" style="border:0;padding:0;margin:0;min-width:0">
        <div class="lhSec" style="margin-top:0">Modèle</div>
        <div class="lhModels"><button v-for="md in LH_MODELS" :key="md.k" type="button" class="lhModel" :class="{ on: lh.model === md.k }" @click="lh.model = md.k; changed()"><img v-if="thumbs[md.k]" :src="thumbs[md.k]" alt=""><span>{{ md.l }}</span></button></div>
        <div class="lhSec">Couleurs</div>
        <div class="lhSw"><button v-for="p in LH_COLORS" :key="p[0] + p[1]" type="button" :title="p[2]" :style="{ background: 'linear-gradient(135deg,' + p[0] + ' 50%,' + p[1] + ' 50%)' }" @click="lh.c1 = p[0]; lh.c2 = p[1]; changed()"></button>
          <label class="dFld" title="Couleur principale"><input v-model="lh.c1" type="color" @change="changed"></label><label class="dFld" title="Couleur secondaire"><input v-model="lh.c2" type="color" @change="changed"></label></div>
        <div class="lhSec">Textes</div>
        <div class="fGrid">
          <div class="field full"><label>Nom de la pharmacie</label><input v-model="lh.name" type="text" @change="changed"></div>
          <div class="field full"><label>Pharmacien</label><input v-model="lh.title" type="text" placeholder="Dr … · Docteur en pharmacie" @change="changed"></div>
          <div class="field full"><label>Slogan</label><input v-model="lh.tagline" type="text" @change="changed"></div>
          <div class="field full"><label>Adresse</label><input v-model="lh.address" type="text" @change="changed"></div>
          <div class="field"><label>Téléphone</label><input v-model="lh.phone" type="text" @change="changed"></div>
          <div class="field"><label>WhatsApp</label><input v-model="lh.wa" type="text" @change="changed"></div>
          <div class="field"><label>E-mail</label><input v-model="lh.email" type="text" @change="changed"></div>
          <div class="field"><label>Horaires</label><input v-model="lh.hours" type="text" @change="changed"></div>
          <div class="field full"><label>NINEA / RCCM / autorisation</label><input v-model="lh.ids" type="text" @change="changed"></div>
        </div>
        <div class="lhSec">Logo</div>
        <label class="dFld"><input v-model="lh.logo" type="checkbox" @change="changed">Afficher le logo</label>
        <small class="fHint" style="display:block;margin:4px 0 0">{{ session.settings.LogoImageURL ? 'Logo de la pharmacie (Paramètres › Identité).' : 'Aucun logo dans Paramètres › Identité : une croix de pharmacie est dessinée.' }}</small>
        <div class="lhSec">Filigrane</div>
        <div class="fGrid">
          <div class="field"><label>Motif</label><select v-model="lh.wm" @change="changed"><option value="">Aucun</option><option value="logo">Logo</option><option value="cross">Croix de pharmacie</option><option value="text">Texte en diagonale</option></select></div>
          <div v-if="lh.wm === 'text'" class="field"><label>Texte</label><input v-model="lh.wmText" type="text" @change="changed"></div>
          <div v-if="lh.wm" class="field"><label>Intensité · {{ lh.wmOp }} %</label><input v-model.number="lh.wmOp" type="range" min="3" max="25" @change="changed"></div>
          <div v-if="lh.wm" class="field"><label>Taille · {{ lh.wmSize }} mm</label><input v-model.number="lh.wmSize" type="range" min="60" max="180" step="5" @change="changed"></div>
        </div>
        <div class="lhSec">Cachet et signature</div>
        <label class="dFld"><input v-model="lh.stamp" type="checkbox" @change="changed">Cachet de la pharmacie en bas à droite{{ session.settings.StampImageURL ? '' : ' (aucun cachet dans Paramètres)' }}</label>
        <label class="dFld" style="margin-top:4px"><input v-model="lh.sign" type="checkbox" :disabled="!signSrc" @change="changed">Signature {{ signSrc ? '' : '(aucune signature enregistrée : Cachet et signature PDF › Signer à la main)' }}</label>
        <div v-if="lh.stamp || lh.sign" class="field" style="margin-top:6px"><label>Mention au-dessus</label><input v-model="lh.stampLabel" type="text" placeholder="ex. Le Pharmacien titulaire" @change="changed"></div>
        <div class="lhSec">Contenu de la page</div>
        <label class="dFld"><input v-model="lh.body" type="checkbox" @change="changed">Lieu et date, destinataire et « Objet : » prêts à remplir</label>
      </fieldset>
      <p class="fHint" style="margin:10px 0 0">Word : l'en-tête, le pied de page, le filigrane et le cachet se répètent sur chaque page ; vous écrivez librement dans la zone de texte. Le même papier sert aux Modèles de lettres.<span v-if="doc.savedAt.value"> Enregistré à {{ doc.savedAt.value }}.</span></p>
    </div></div>
    <div class="lhPrev"><img v-if="prev" :src="prev" alt="Aperçu A4"><small v-else>Préparation de l'aperçu…</small><small class="fHint" style="margin:0">Aperçu A4 · 210 × 297 mm · rendu en 300 dpi pour l'impression</small></div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { java } from '../api.js';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { useOfficeDoc, download } from '../utils/officeDoc.js';
import { LH_MODELS, LH_COLORS, LH_K, lhLayers, lhDocxBlob, lhPage, lhDefaults, lhOptions } from '../utils/officeRender.js';
import { signPdf, SIGNATURE } from '../utils/brand.js';
import '../assets/office.css';

const session = useSession();
const ui = useUi();
const can = computed(() => session.canWrite('admindocs'));
let posData = {};
const doc = useOfficeDoc('letterhead', () => lhDefaults(session.settings, posData));
const lh = doc.data;
const thumbs = ref({});
const prev = ref('');
const busy = ref('');
const signSrc = ref('');
let timer = null;

const opts = (over) => lhOptions(lh, session.settings, lh.sign ? signSrc.value : '', over);
function later(ms) { clearTimeout(timer); timer = setTimeout(preview, ms || 120); }
function changed() { if (can.value) doc.save(); later(120); }
async function preview() {
  try { const o = await opts(), L = await lhLayers(o); prev.value = lhPage(L, o, 4, true).toDataURL('image/jpeg', 0.88); }
  catch (e) { ui.toast('Aperçu impossible : ' + e.message, true); }
}
async function makeThumbs() {
  const T = {};
  for (const md of LH_MODELS) {
    const o = await opts({ model: md.k, wm: '', stamp: false, sign: false }), L = await lhLayers(o), c = document.createElement('canvas');
    c.width = 420; c.height = 120; const g = c.getContext('2d'); g.fillStyle = '#fff'; g.fillRect(0, 0, 420, 120); g.drawImage(L.head, 0, 0, 420, L.hH * 2);
    T[md.k] = c.toDataURL('image/jpeg', 0.8);
  }
  thumbs.value = T;
}
const fileName = (ext) => 'En-tête ' + String(lh.name || 'pharmacie').replace(/[^\w\sÀ-ÿ-]/g, '').trim() + '.' + ext;
async function pdf() {
  busy.value = 'pdf';
  try {
    const { jsPDF } = await import('jspdf');
    const o = await opts(), L = await lhLayers(o), p = new jsPDF({ unit: 'mm', format: 'a4', orientation: 'portrait' }), png = (c) => c.toDataURL('image/png');
    if (L.wm) p.addImage(png(L.wm.c), 'PNG', L.wm.x, L.wm.y, L.wm.w, L.wm.h, 'wm', 'FAST');
    p.addImage(png(L.head), 'PNG', 0, 0, 210, L.hH, 'hd', 'FAST'); p.addImage(png(L.foot), 'PNG', 0, 297 - L.fH, 210, L.fH, 'ft', 'FAST');
    if (L.stamp) p.addImage(png(L.stamp.c), 'PNG', L.stamp.x, L.stamp.y, L.stamp.w, L.stamp.h, 'st', 'FAST');
    if (o.body) {
      const y0 = L.hH + 14; p.setFont('helvetica', 'normal'); p.setFontSize(11); p.setTextColor(34);
      p.text(o.city + ', le ' + o.dateLong, 188, y0, { align: 'right' }); p.text('À l\'attention de :', 107, y0 + 12);
      p.setFont('helvetica', 'bold'); p.text('Objet :', 22, y0 + 30); p.setFont('helvetica', 'normal'); p.text('Madame, Monsieur,', 22, y0 + 42);
    }
    signPdf(p, { x: 20, y: 297 - L.fH - 1.6 });
    p.setProperties({ title: 'Papier à en-tête · ' + o.name, creator: 'IGS Pharma' });
    download(p.output('blob'), fileName('pdf'));
  } catch (e) { ui.toast('PDF impossible : ' + e.message, true); }
  busy.value = '';
}
async function docx() {
  busy.value = 'docx';
  try { const o = await opts(), L = await lhLayers(o); download(lhDocxBlob(L, o), fileName('docx')); }
  catch (e) { ui.toast('Word impossible : ' + e.message, true); }
  busy.value = '';
}
async function print() {
  busy.value = 'print';
  try {
    const o = await opts(), L = await lhLayers(o), im = lhPage(L, o, LH_K, true).toDataURL('image/png');
    const f = document.createElement('iframe'); f.style.cssText = 'position:fixed;width:0;height:0;border:0'; document.body.appendChild(f);
    f.contentDocument.write('<!DOCTYPE html><html><head><meta charset="utf-8"><title>Papier à en-tête</title><style>@page{size:A4 portrait;margin:0}html,body{margin:0}img{display:block;width:210mm;height:297mm}.sg{position:absolute;left:20mm;top:' + (297 - L.fH - 3.6).toFixed(1) + 'mm;font:6.5pt Arial,Helvetica,sans-serif;color:#8a94a0}*{-webkit-print-color-adjust:exact;print-color-adjust:exact}</style></head><body><img src="' + im + '"><div class="sg">' + SIGNATURE + '</div></body></html>');
    f.contentDocument.close();
    await new Promise((ok) => setTimeout(ok, 300));
    f.contentWindow.focus(); f.contentWindow.print();
    setTimeout(() => f.remove(), 5000);
  } catch (e) { ui.toast('Impression impossible : ' + e.message, true); }
  busy.value = '';
}

onMounted(async () => {
  posData = await java.get('/office/documents/position').then((r) => (r && r.data) || {}).catch(() => ({}));
  const tasks = [doc.load()];
  // signature manuscrite : lisible par le titulaire et les pharmaciens seulement
  if (can.value) tasks.push(java.get('/office/documents/signature').then((r) => { signSrc.value = (r && r.data && r.data.sign && r.data.sign.data) || ''; }).catch(() => {}));
  await Promise.all(tasks);
  later(10); makeThumbs();
});
onBeforeUnmount(() => clearTimeout(timer));
</script>
