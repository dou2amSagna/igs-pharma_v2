<template>
  <PageHead title="Scanner de documents" sub="Photographiez un document (ordonnance, facture fournisseur, courrier, contrat…) : la page est redressée, le fond nettoyé, et le tout réuni en un PDF.">
    <template v-if="sc.pages.length">
      <button v-if="canSign" class="btn secondary" :disabled="!!sc.busy" @click="out('sign')"><AppIcon name="stamp" :size="15" />Cachet et signature</button>
      <button class="btn secondary waBtn" :disabled="!!sc.busy" @click="out('share')"><AppIcon name="whatsapp" :size="15" />Partager</button>
      <button class="btn primary" :disabled="!!sc.busy" @click="out('pdf')"><AppIcon name="download" :size="15" />{{ sc.busy === 'pdf' ? 'Préparation…' : 'Télécharger le PDF' }}</button>
    </template>
  </PageHead>
  <div class="scGrid">
    <div class="card"><div class="cardBody">
      <div v-if="!sc.pages.length" class="scDrop" @dragover.prevent @drop.prevent="drop"><AppIcon name="camera" :size="40" /><b style="font-size:17px">Aucune page pour l'instant</b>
        <small class="fHint" style="margin:0">Sur téléphone ou tablette, « Photographier » ouvre l'appareil photo. Sur ordinateur, importez des photos (ou glissez-les ici).</small>
        <div style="display:flex;gap:8px;flex-wrap:wrap;justify-content:center"><label class="btn primary" style="cursor:pointer"><AppIcon name="camera" :size="15" />Photographier<input type="file" accept="image/*" capture="environment" hidden @change="add"></label><label class="btn secondary" style="cursor:pointer"><AppIcon name="upload" :size="15" />Importer des photos<input type="file" accept="image/*" multiple hidden @change="add"></label></div></div>
      <div v-else-if="cur" class="scEdWrap">
        <div class="scChips"><button v-for="f in SC_FILTERS" :key="f.k" :class="{ on: cur.filter === f.k }" @click="set('filter', f.k)">{{ f.l }}</button></div>
        <div v-if="sc.mode === 'edit'" class="scEd"><img :src="cur.src" alt=""><svg viewBox="0 0 1000 1000" preserveAspectRatio="none"><polygon :points="cur.q.map((c) => c[0] * 1000 + ',' + c[1] * 1000).join(' ')" /></svg><i v-for="(c, k) in cur.q" :key="k" class="scH" :style="{ left: (c[0] * 100) + '%', top: (c[1] * 100) + '%' }" @pointerdown.prevent="drag($event, k)"></i></div>
        <div v-else class="scView"><img :src="cur.out || cur.src" alt=""><i v-if="cur.busy" class="scSpin"></i></div>
        <div v-if="sc.mode === 'edit'" class="scChips"><button @click="auto">Détecter les bords</button><button @click="full">Page entière</button><button class="primary" @click="sc.mode = 'view'; run(cur)">Valider le cadrage</button></div>
        <div v-else class="scChips"><button @click="sc.mode = 'edit'">✂ Ajuster les bords</button><button title="Tourner à gauche" @click="rot(-1)">↺ Tourner</button><button title="Tourner à droite" @click="rot(1)">↻</button></div>
      </div>
    </div></div>
    <div style="display:flex;flex-direction:column;gap:12px">
      <div class="card"><div class="cardBody">
        <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:8px"><b>{{ sc.pages.length }} page{{ sc.pages.length > 1 ? 's' : '' }}</b><button v-if="sc.pages.length" class="btn ghost sm" style="color:var(--danger)" @click="clearAll">Tout effacer</button></div>
        <div class="scThumbs"><div v-for="(p, i) in sc.pages" :key="p.id" class="scTh" :class="{ on: sc.sel === i }" @click="sc.sel = i; sc.mode = 'view'"><img :src="p.out || p.src" :alt="'Page ' + (i + 1)"><b>{{ i + 1 }}</b><i v-if="p.busy" class="scSpin"></i>
          <span class="scThB"><button :disabled="!i" title="Avancer" @click.stop="move(i, -1)">‹</button><button :disabled="i === sc.pages.length - 1" title="Reculer" @click.stop="move(i, 1)">›</button><button title="Supprimer la page" @click.stop="del(i)">×</button></span></div></div>
        <div style="display:flex;gap:6px;flex-wrap:wrap;margin-top:10px"><label class="btn secondary sm" style="cursor:pointer"><AppIcon name="camera" :size="14" />Photographier<input type="file" accept="image/*" capture="environment" hidden @change="add"></label><label class="btn secondary sm" style="cursor:pointer"><AppIcon name="plus" :size="14" />Importer<input type="file" accept="image/*" multiple hidden @change="add"></label></div>
      </div></div>
      <div v-if="sc.pages.length" class="card"><div class="cardBody">
        <div class="field"><label>Nom du PDF</label><input v-model="sc.name" type="text"></div>
        <div class="field"><label>Format des pages</label><select v-model="sc.fmt"><option value="a4">A4 (pour imprimer ou envoyer)</option><option value="doc">Taille du document photographié</option></select></div>
        <label class="dFld"><input v-model="sc.hq" type="checkbox" @change="runAll">Haute qualité (fichier plus lourd)</label>
        <p class="fHint" style="margin:8px 0 0">Conseil : posez le document à plat sur un fond plus sombre, bien éclairé, et photographiez-le de face. Les pages restent sur ce poste : rien n'est envoyé au serveur.</p>
      </div></div>
    </div>
  </div>
</template>

<script>
import { reactive } from 'vue';
// pages gardées en mémoire du navigateur le temps de la session (on peut changer d'écran et revenir)
const sc = reactive({ pages: [], sel: 0, mode: 'view', name: '', fmt: 'a4', hq: false, busy: '' });
</script>

<script setup>
import { computed } from 'vue';
import { useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { todayStr, fmtDate } from '../utils/format.js';
import { download, uid, pdfHandoff } from '../utils/officeDoc.js';
import { SC_FILTERS, scImg, scFromFile, scDetect, scWarp, scClean, scRotate } from '../utils/scan.js';
import '../assets/office.css';

const session = useSession();
const ui = useUi();
const router = useRouter();
const canSign = computed(() => session.canWrite('admindocs'));
const cur = computed(() => sc.pages[sc.sel] || null);
if (!sc.name) sc.name = 'Document scanné ' + fmtDate(todayStr()).replace(/\//g, '-');

async function addFiles(files) {
  for (const f of files) {
    if (!/^image\//.test(f.type) && !/\.(jpe?g|png|webp|heic)$/i.test(f.name)) { ui.toast(f.name + ' : seules les photos sont acceptées.', true); continue; }
    try {
      const r = await scFromFile(f, 2400), im = await scImg(r.src);
      sc.pages.push({ id: uid('p'), src: r.src, w: r.w, h: r.h, q: scDetect(im), rot: 0, filter: 'auto', out: '', ow: 0, oh: 0, busy: true });
      sc.sel = sc.pages.length - 1; sc.mode = 'view';
      await run(sc.pages[sc.sel]);
    } catch (e) { ui.toast('Photo illisible : ' + e.message, true); }
  }
}
function add(ev) { const files = [...(ev.target.files || [])]; ev.target.value = ''; addFiles(files); }
function drop(ev) { addFiles([...((ev.dataTransfer && ev.dataTransfer.files) || [])]); }
async function run(p) {
  if (!p) return;
  p.busy = true; await new Promise((ok) => setTimeout(ok, 30));
  try { const im = await scImg(p.src), cv = scRotate(scClean(scWarp(im, p.q, sc.hq ? 2800 : 2000), p.filter), p.rot); p.out = cv.toDataURL('image/jpeg', sc.hq ? 0.9 : 0.82); p.ow = cv.width; p.oh = cv.height; }
  catch (e) { ui.toast('Traitement impossible : ' + e.message, true); }
  p.busy = false;
}
async function runAll() { for (const p of sc.pages) await run(p); }
function set(k, v) { const p = cur.value; if (!p) return; p[k] = v; run(p); }
function rot(dd) { const p = cur.value; if (!p) return; p.rot = (p.rot + dd + 4) % 4; run(p); }
async function auto() { const p = cur.value; if (!p) return; p.q = scDetect(await scImg(p.src)); }
function full() { const p = cur.value; if (p) p.q = [[0, 0], [1, 0], [1, 1], [0, 1]]; }
function move(i, k) { const L = sc.pages, x = L.splice(i, 1)[0]; L.splice(i + k, 0, x); sc.sel = i + k; }
function del(i) { sc.pages.splice(i, 1); sc.sel = Math.max(0, Math.min(sc.sel, sc.pages.length - 1)); }
async function clearAll() { if (await ui.confirm('Tout effacer', 'Retirer les ' + sc.pages.length + ' page(s) scannées ?', 'Effacer')) { sc.pages = []; sc.sel = 0; } }
function drag(ev, k) {
  const p = cur.value, R = ev.currentTarget.parentElement.getBoundingClientRect();
  const mv = (e) => { e.preventDefault(); p.q[k] = [Math.max(0, Math.min(1, (e.clientX - R.left) / R.width)), Math.max(0, Math.min(1, (e.clientY - R.top) / R.height))]; };
  const up = () => { window.removeEventListener('pointermove', mv); window.removeEventListener('pointerup', up); window.removeEventListener('pointercancel', up); };
  window.addEventListener('pointermove', mv, { passive: false }); window.addEventListener('pointerup', up); window.addEventListener('pointercancel', up);
}
async function makePdf() {
  const { jsPDF } = await import('jspdf');
  let pdf = null;
  for (const p of sc.pages) {
    const src = p.out || p.src, w = p.ow || p.w, h = p.oh || p.h, land = w > h;
    if (sc.fmt === 'doc') {
      const pw = land ? 297 : 210, ph = pw * h / w;
      if (!pdf) pdf = new jsPDF({ unit: 'mm', format: [pw, ph], orientation: land ? 'landscape' : 'portrait' }); else pdf.addPage([pw, ph], land ? 'landscape' : 'portrait');
      pdf.addImage(src, 'JPEG', 0, 0, pw, ph, undefined, 'FAST');
    } else {
      const PW = land ? 297 : 210, PH = land ? 210 : 297;
      if (!pdf) pdf = new jsPDF({ unit: 'mm', format: 'a4', orientation: land ? 'landscape' : 'portrait' }); else pdf.addPage('a4', land ? 'landscape' : 'portrait');
      const k = Math.min(PW / w, PH / h), dw = w * k, dh = h * k;
      pdf.addImage(src, 'JPEG', (PW - dw) / 2, (PH - dh) / 2, dw, dh, undefined, 'FAST');
    }
  }
  pdf.setProperties({ title: sc.name, creator: 'IGS Pharma' });
  return pdf;
}
async function out(how) {
  if (sc.pages.some((p) => p.busy)) { ui.toast('Une page est encore en préparation.', true); return; }
  sc.busy = how;
  try {
    const blob = (await makePdf()).output('blob'), name = (String(sc.name || 'Document scanné').replace(/[\\/:*?"<>|]/g, '').trim() || 'Document scanné') + '.pdf';
    const file = new File([blob], name, { type: 'application/pdf' });
    if (how === 'pdf') download(blob, name);
    else if (how === 'share') {
      if (navigator.canShare && navigator.canShare({ files: [file] })) await navigator.share({ files: [file], title: name }).catch(() => {});
      else ui.toast('Ce navigateur ne peut pas joindre un fichier : téléchargez le PDF puis glissez-le dans WhatsApp Web.', true);
    } else if (how === 'sign') { pdfHandoff.file = file; router.push('/pdf-sign'); }
  } catch (e) { ui.toast('PDF impossible : ' + e.message, true); }
  sc.busy = '';
}
</script>

<style scoped>
.scGrid{display:grid;grid-template-columns:minmax(0,1fr) 300px;gap:16px;align-items:start}@media(max-width:980px){.scGrid{grid-template-columns:1fr}}
.scThumbs{display:grid;grid-template-columns:repeat(auto-fill,minmax(96px,1fr));gap:10px}.scTh{position:relative;border:2px solid var(--line);border-radius:10px;background:#fff;padding:4px;cursor:pointer}.scTh.on{border-color:var(--brand,#1B475D)}.scTh img{display:block;width:100%;aspect-ratio:3/4;object-fit:contain;background:#f3f4f6;border-radius:6px}.scTh>b{position:absolute;left:8px;top:8px;background:var(--brand,#1B475D);color:#fff;font-size:11px;border-radius:999px;padding:1px 7px}
.scThB{display:flex;justify-content:center;gap:4px;margin-top:4px}.scThB button{border:1px solid var(--line);background:var(--card,#fff);border-radius:7px;width:28px;height:24px;cursor:pointer;font-weight:800;color:inherit;padding:0}.scThB button:disabled{opacity:.35}
.scEdWrap{display:flex;flex-direction:column;align-items:center;gap:10px}.scChips{display:flex;gap:6px;flex-wrap:wrap;justify-content:center}.scChips button{border:1px solid var(--line);background:var(--card,#fff);border-radius:999px;padding:7px 13px;font-weight:600;font-size:13px;cursor:pointer;color:inherit}.scChips button.on{background:#1B475D;color:#fff;border-color:#1B475D}.scChips button.primary{background:var(--brand,#1B475D);color:#fff;border-color:var(--brand,#1B475D)}
.scEd{position:relative;display:inline-block;max-width:100%;touch-action:none;user-select:none}.scEd img{display:block;max-width:100%;max-height:64vh;pointer-events:none}.scEd svg{position:absolute;inset:0;width:100%;height:100%;pointer-events:none}.scEd polygon{fill:rgba(20,184,166,.16);stroke:#14B8A6;stroke-width:3;vector-effect:non-scaling-stroke}
.scH{position:absolute;width:30px;height:30px;margin:-15px 0 0 -15px;border-radius:50%;background:rgba(255,255,255,.9);border:3px solid #14B8A6;box-shadow:0 2px 8px rgba(0,0,0,.3);touch-action:none;cursor:grab}
.scView{position:relative;display:inline-block;max-width:100%}.scView img{display:block;max-width:100%;max-height:64vh;box-shadow:0 4px 18px rgba(0,0,0,.15);background:#fff}
.scSpin{position:absolute;right:8px;bottom:8px;width:20px;height:20px;border-radius:50%;border:3px solid rgba(27,71,93,.25);border-top-color:#1B475D;animation:scSp .8s linear infinite}@keyframes scSp{to{transform:rotate(360deg)}}
.scDrop{display:flex;flex-direction:column;align-items:center;gap:10px;padding:34px 16px;border:2px dashed var(--line2);border-radius:16px;text-align:center;background:var(--card,#fff)}
</style>
