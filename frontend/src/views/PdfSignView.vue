<template>
  <PageHead title="Cachet et signature sur un PDF" sub="Importez un document PDF, placez le cachet de la pharmacie, votre signature, la date ou une mention, puis téléchargez le document signé.">
    <template v-if="ps.pages.length">
      <button class="btn secondary" @click="reset"><AppIcon name="upload" :size="15" />Autre document</button>
      <button class="btn primary" :disabled="!!ps.busy || !ps.items.length" @click="exportPdf('dl')"><AppIcon name="download" :size="15" />{{ ps.busy === 'dl' ? 'Préparation…' : 'Télécharger le PDF signé' }}</button>
    </template>
  </PageHead>
  <p v-if="!can" class="ofErr">Cachet et signature : réservé au titulaire et aux pharmaciens.</p>
  <template v-else>
    <label v-if="!ps.pages.length" class="psDrop" :class="{ on: ps.over }" @dragover.prevent="ps.over = true" @dragleave="ps.over = false" @drop.prevent="ps.over = false; openFile($event.dataTransfer.files[0])">
      <AppIcon name="doc" :size="40" /><b>{{ ps.busy === 'load' ? 'Ouverture du document…' : 'Choisir un document PDF' }}</b><small>ou glissez-le ici · 30 Mo au plus · il reste sur cet appareil, rien n'est envoyé au serveur</small>
      <span class="btn primary" style="pointer-events:none"><AppIcon name="upload" :size="15" />Importer un PDF</span>
      <input type="file" accept="application/pdf,.pdf" hidden @change="openFile($event.target.files[0]); $event.target.value = ''"></label>
    <p v-if="ps.err" class="ofErr" style="margin:12px 0 0">{{ ps.err }}</p>
    <div v-if="ps.pages.length" class="psGrid">
      <div class="psSide">
        <div class="card"><div class="cardBody">
          <b style="display:block;margin-bottom:2px">{{ ps.name }}</b><small class="fHint" style="margin:0 0 10px;display:block">{{ ps.pages.length }} page{{ ps.pages.length > 1 ? 's' : '' }} · cliquez sur un élément pour le déplacer ou l'agrandir</small>
          <div class="field"><label>Ajouter sur la page</label><select v-model.number="ps.page"><option v-for="(p, i) in ps.pages" :key="i" :value="i">Page {{ i + 1 }}{{ i === ps.pages.length - 1 ? ' (dernière)' : '' }}</option></select></div>
          <div class="psTools">
            <button class="btn secondary" @click="add('stamp')"><AppIcon name="stamp" :size="15" />Cachet</button>
            <button class="btn secondary" :disabled="!sig.sign" :title="sig.sign ? '' : 'Aucune signature enregistrée : signez à la main'" @click="add('sign')"><AppIcon name="pen" :size="15" />Signature</button>
            <button class="btn secondary" @click="padOpen"><AppIcon name="edit" :size="15" />Signer à la main</button>
            <button class="btn secondary" @click="add('date')"><AppIcon name="calendar" :size="15" />Date</button>
            <button class="btn secondary" @click="add('text')"><AppIcon name="plus" :size="15" />Mention</button>
            <label class="btn secondary" style="cursor:pointer"><AppIcon name="camera" :size="15" />Image<input type="file" accept="image/*" hidden @change="addImg"></label>
          </div>
          <button class="btn ghost sm" style="margin-top:8px;white-space:normal;text-align:left;height:auto;line-height:1.35" @click="quick"><AppIcon name="sparkle" :size="14" />Cachet, signature et date en bas de la dernière page</button>
        </div></div>
        <div v-if="sel" class="card"><div class="cardBody">
          <b style="display:block;margin-bottom:8px">{{ KINDS[sel.kind] }}</b>
          <div v-if="sel.kind === 'text' || sel.kind === 'date'" class="field"><label>Texte</label><input v-model="sel.text" type="text" list="psTexts" @input="retext(sel)"><datalist id="psTexts"><option>Pour copie conforme</option><option>Vu et approuvé</option><option>Bon pour accord</option><option>Payé</option><option>Reçu le {{ fmtDate(todayStr()) }}</option><option>Le pharmacien titulaire</option></datalist></div>
          <div v-if="sel.kind === 'text' || sel.kind === 'date'" class="field"><label>Couleur</label><select v-model="sel.color" @change="retext(sel)"><option value="#16203A">Noir</option><option value="#2B4C9B">Bleu (comme le cachet)</option><option value="#B3261E">Rouge</option><option value="#17784A">Vert</option></select></div>
          <div class="field"><label>Taille</label><input v-model.number="sel.fw" type="range" min="0.04" max="0.9" step="0.005"></div>
          <div class="field"><label>Opacité · {{ Math.round(sel.op * 100) }} %</label><input v-model.number="sel.op" type="range" min="0.3" max="1" step="0.05"></div>
          <div class="field"><label>Page</label><select v-model.number="sel.page"><option v-for="(p, i) in ps.pages" :key="i" :value="i">Page {{ i + 1 }}</option></select></div>
          <label class="dFld"><input v-model="sel.all" type="checkbox">Répéter sur toutes les pages</label>
          <div style="display:flex;gap:6px;margin-top:10px"><button class="btn secondary sm" @click="dup(sel)"><AppIcon name="plus" :size="14" />Dupliquer</button><button class="btn ghost sm" style="color:var(--danger)" @click="del(sel)"><AppIcon name="trash" :size="14" />Supprimer</button></div>
        </div></div>
        <div class="card"><div class="cardBody">
          <div class="field"><label>Nom du fichier</label><input v-model="ps.outName" type="text"></div>
          <div style="display:flex;gap:6px;flex-wrap:wrap"><button class="btn primary" :disabled="!!ps.busy || !ps.items.length" @click="exportPdf('dl')"><AppIcon name="download" :size="15" />Télécharger</button><button class="btn secondary waBtn" :disabled="!!ps.busy || !ps.items.length" @click="exportPdf('share')"><AppIcon name="whatsapp" :size="15" />Partager</button></div>
          <p class="fHint" style="margin:8px 0 0">Le texte du document reste intact : le cachet et la signature sont ajoutés par-dessus, comme sur papier. Ce n'est pas une signature électronique certifiée.</p>
        </div></div>
      </div>
      <div class="psPages" @pointerdown.self="ps.sel = ''">
        <div v-for="(p, i) in ps.pages" :key="i" class="psPage" @pointerdown.self="ps.sel = ''; ps.page = i"><small>Page {{ i + 1 }} / {{ ps.pages.length }}</small><img :src="p.img" :alt="'Page ' + (i + 1)">
          <div v-for="it in onPage(i)" :key="it.id + '_' + i" class="psIt" :class="{ on: ps.sel === it.id }" :style="{ left: (it.fx * 100) + '%', top: (it.fy * 100) + '%', width: (it.fw * 100) + '%', height: (it.fw * p.w / it.ratio / p.h * 100) + '%', opacity: it.op }" @pointerdown.stop="down($event, it, i, 'move')">
            <img :src="it.src" alt=""><button class="psX" title="Supprimer" @pointerdown.stop @click.stop="del(it)">×</button><i class="psRs" @pointerdown.stop="down($event, it, i, 'size')"></i></div>
        </div>
      </div>
    </div>
  </template>

  <AppModal v-if="pad" title="Signer à la main" icon="pen" size="lg" sticky @close="pad = null">
    <p class="fHint" style="margin-top:0">Signez dans le cadre avec la souris, le doigt ou un stylet.</p>
    <canvas ref="padEl" class="psPad" width="1200" height="440" @pointerdown="padDown" @pointermove="padMove" @pointerup="padUp" @pointerleave="padUp"></canvas>
    <div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap;margin-top:8px"><label class="dFld">Couleur <select v-model="pad.color" style="width:auto"><option value="#1a2a6c">Bleu</option><option value="#111111">Noir</option></select></label>
      <label v-if="canKeep" class="dFld"><input v-model="pad.keep" type="checkbox">Enregistrer comme signature de la pharmacie (papier à en-tête, lettres, documents)</label></div>
    <template #footer><button class="btn secondary" @click="padClear">Effacer</button><button class="btn secondary" @click="pad = null">Annuler</button><button class="btn primary" @click="padUse"><AppIcon name="check" :size="15" />Utiliser cette signature</button></template>
  </AppModal>
</template>

<script setup>
import { reactive, ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import { java } from '../api.js';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { todayStr, fmtDate } from '../utils/format.js';
import { download, uid, pdfHandoff } from '../utils/officeDoc.js';
import { pdfLibs, psTextImg, imgDataUrl } from '../utils/officeRender.js';
import '../assets/office.css';

const session = useSession();
const ui = useUi();
const can = computed(() => session.canWrite('admindocs'));
// la signature enregistrée se remplace avec le droit de modifier les réglages de la pharmacie (titulaire)
const canKeep = computed(() => session.isAdmin || ((session.permissions && session.permissions.javaPermissions) || []).includes('settings:write'));
const KINDS = { stamp: 'Cachet', sign: 'Signature', date: 'Date', text: 'Mention', img: 'Image' };
const blank = () => ({ name: '', outName: '', pages: [], items: [], sel: '', page: 0, busy: '', err: '', over: false });
const ps = reactive(blank());
const sig = reactive({ sign: null, version: 0 });
const pad = ref(null);
const padEl = ref(null);
let bytes = null;
let viewports = [];
let stampCache = null;
let stroke = null;
let inked = false;

const sel = computed(() => ps.items.find((x) => x.id === ps.sel) || null);
const city = () => (session.settings.City || String(session.settings.Address || 'Dakar').split(/\s+-\s+|,/)[0] || 'Dakar').trim();
function reset() { Object.assign(ps, blank()); bytes = null; viewports = []; }

async function openFile(f) {
  if (!f) return; ps.err = '';
  if (!/\.pdf$/i.test(f.name) && f.type !== 'application/pdf') { ps.err = 'Ce fichier n\'est pas un PDF.'; return; }
  if (f.size > 30 * 1024 * 1024) { ps.err = 'Document trop lourd (30 Mo au plus).'; return; }
  ps.busy = 'load';
  try {
    const { pdfjs } = await pdfLibs(), b = new Uint8Array(await f.arrayBuffer());
    const pdf = await pdfjs.getDocument({ data: b.slice(), isEvalSupported: false }).promise;
    if (pdf.numPages > 80) throw new Error('document de plus de 80 pages');
    const pages = [], vps = [];
    for (let n = 1; n <= pdf.numPages; n++) {
      const pg = await pdf.getPage(n), vp1 = pg.getViewport({ scale: 1 }), sc = Math.min(2.2, 1300 / vp1.width), vp = pg.getViewport({ scale: sc });
      const c = document.createElement('canvas'); c.width = Math.round(vp.width); c.height = Math.round(vp.height); const g = c.getContext('2d'); g.fillStyle = '#fff'; g.fillRect(0, 0, c.width, c.height);
      await pg.render({ canvasContext: g, viewport: vp }).promise;
      pages.push({ img: c.toDataURL('image/jpeg', 0.85), w: vp1.width, h: vp1.height }); vps.push(vp1);
    }
    if (pdf.destroy) pdf.destroy();
    bytes = b; viewports = vps;
    Object.assign(ps, blank(), { name: f.name, outName: f.name.replace(/\.pdf$/i, '') + ' - signé.pdf', pages, page: pages.length - 1 });
  } catch (e) {
    const m = String((e && (e.name === 'PasswordException' ? 'document protégé par un mot de passe' : e.name === 'InvalidPDFException' ? 'fichier PDF illisible ou abîmé' : e.message)) || e);
    ps.busy = ''; ps.err = 'Ouverture impossible : ' + m + '.';
  }
}
const onPage = (i) => ps.items.filter((x) => x.page === i || x.all);
function addItem(o) {
  const it = Object.assign({ id: uid('i'), page: ps.page, all: false, op: 1, fx: 0.6, fy: 0.75, fw: 0.2, ratio: 1, text: '', color: '#2B4C9B' }, o);
  const p = ps.pages[it.page], fh = it.fw * p.w / it.ratio / p.h;
  it.fx = Math.max(0, Math.min(1 - it.fw, it.fx)); it.fy = Math.max(0, Math.min(1 - fh, it.fy));
  ps.items.push(it); ps.sel = it.id; return it;
}
/** Cachet de la pharmacie (Paramètres), sinon un cachet rond dessiné avec le nom de la pharmacie. */
async function stampImg() {
  if (stampCache) return stampCache;
  const up = await imgDataUrl(session.settings.StampImageURL);
  if (up) {
    const ratio = await new Promise((ok) => { const i = new Image(); i.onload = () => ok(i.naturalWidth / i.naturalHeight || 1); i.onerror = () => ok(1); i.src = up; });
    stampCache = { data: up, ratio }; return stampCache;
  }
  const c = document.createElement('canvas'); c.width = c.height = 360; const x = c.getContext('2d'), col = '#2B4C9B';
  x.strokeStyle = col; x.fillStyle = col; x.lineWidth = 8; x.beginPath(); x.arc(180, 180, 168, 0, 7); x.stroke(); x.lineWidth = 3; x.beginPath(); x.arc(180, 180, 140, 0, 7); x.stroke();
  const name = String(session.settings.BusinessName || 'Pharmacie').toUpperCase(); x.textAlign = 'center'; x.textBaseline = 'middle';
  [...name].forEach((ch, i, a) => { const ang = -Math.PI / 2 + (i - (a.length - 1) / 2) * 0.16; x.save(); x.translate(180 + 154 * Math.cos(ang), 180 + 154 * Math.sin(ang)); x.rotate(ang + Math.PI / 2); x.font = 'bold 22px Arial'; x.fillText(ch, 0, 0); x.restore(); });
  x.font = 'bold 34px Arial'; x.fillText('LE PHARMACIEN', 180, 165);
  let nm2 = session.settings.OwnerName ? 'Dr ' + session.settings.OwnerName : (session.user && session.user.name) || ''; x.font = '26px Arial';
  while (x.measureText(nm2).width > 240 && nm2.length > 4) nm2 = nm2.slice(0, -1);
  x.fillText(nm2, 180, 205);
  stampCache = { data: c.toDataURL('image/png'), ratio: 1 }; return stampCache;
}
async function add(kind, at) {
  const a = at || {};
  if (kind === 'stamp') { const im = await stampImg(); return addItem(Object.assign({ kind, src: im.data, ratio: im.ratio || 1, fw: 0.2, op: 0.92, fx: 0.62, fy: 0.72 }, a)); }
  if (kind === 'sign') { const im = sig.sign; if (!im) { padOpen(); return null; } return addItem(Object.assign({ kind, src: im.data, ratio: im.ratio || 2.5, fw: 0.22, fx: 0.36, fy: 0.76 }, a)); }
  const text = kind === 'date' ? 'Fait à ' + city() + ', le ' + fmtDate(todayStr()) : 'Pour copie conforme', color = kind === 'date' ? '#16203A' : '#2B4C9B', t = psTextImg(text, color);
  return addItem(Object.assign({ kind, text, color, src: t.src, ratio: t.ratio, fw: Math.min(0.42, 0.018 * text.length), fx: 0.36, fy: 0.68 }, a));
}
function retext(it) { const t = psTextImg(it.text, it.color), k = it.fw / it.ratio; it.src = t.src; it.ratio = t.ratio; it.fw = Math.min(0.95, k * t.ratio); }
async function quick() {
  const n = ps.pages.length - 1; ps.page = n; const P = ps.pages[n], k = P.w / P.h;
  await add('date', { page: n, fx: 0.42, fy: 0.86 - 0.3 * k });
  if (sig.sign) await add('sign', { page: n, fx: 0.42, fy: 0.9 - 0.24 * k, fw: 0.2 });
  await add('stamp', { page: n, fx: 0.7, fy: 0.9 - 0.24 * k, fw: 0.18 });
}
function addImg(ev) {
  const f = ev.target.files[0]; ev.target.value = ''; if (!f) return;
  const rd = new FileReader();
  rd.onload = () => { const im = new Image(); im.onload = () => { const r = Math.min(1, 900 / Math.max(im.naturalWidth, im.naturalHeight)), c = document.createElement('canvas'); c.width = Math.round(im.naturalWidth * r); c.height = Math.round(im.naturalHeight * r); c.getContext('2d').drawImage(im, 0, 0, c.width, c.height); addItem({ kind: 'img', src: c.toDataURL('image/png'), ratio: c.width / c.height, fw: 0.25 }); }; im.src = rd.result; };
  rd.readAsDataURL(f);
}
function dup(it) { const p = ps.pages[it.page]; addItem(Object.assign({}, it, { id: undefined, fx: it.fx + 0.03, fy: it.fy + 0.03 * p.w / p.h })); }
function del(it) { ps.items = ps.items.filter((x) => x !== it); if (ps.sel === it.id) ps.sel = ''; }
function down(ev, it, i, mode) {
  ps.sel = it.id; ps.page = i; const el = ev.currentTarget.closest('.psPage'); if (!el) return;
  const R = el.getBoundingClientRect(), p = ps.pages[i], s = { x: ev.clientX, y: ev.clientY, fx: it.fx, fy: it.fy, fw: it.fw };
  const mv = (e) => {
    e.preventDefault(); const dx = (e.clientX - s.x) / R.width, dy = (e.clientY - s.y) / R.height;
    if (mode === 'size') it.fw = Math.max(0.03, Math.min(1 - it.fx, s.fw + dx));
    const fh = it.fw * p.w / it.ratio / p.h;
    if (mode === 'move') { it.fx = Math.max(0, Math.min(1 - it.fw, s.fx + dx)); it.fy = Math.max(0, Math.min(1 - fh, s.fy + dy)); }
  };
  const up = () => { window.removeEventListener('pointermove', mv); window.removeEventListener('pointerup', up); window.removeEventListener('pointercancel', up); };
  window.addEventListener('pointermove', mv, { passive: false }); window.addEventListener('pointerup', up); window.addEventListener('pointercancel', up);
}
async function exportPdf(how) {
  if (!bytes || !ps.items.length) return;
  ps.busy = how; ps.err = '';
  try {
    const { PDFLib } = await pdfLibs(), { PDFDocument, degrees } = PDFLib;
    const out = await PDFDocument.load(bytes, { updateMetadata: false }), pages = out.getPages(), cache = {};
    const embed = async (src) => { if (!cache[src]) { const b = Uint8Array.from(atob(src.split(',')[1]), (ch) => ch.charCodeAt(0)); cache[src] = /^data:image\/jpe?g/.test(src) ? await out.embedJpg(b) : await out.embedPng(b); } return cache[src]; };
    for (const it of ps.items) {
      const img = await embed(it.src), targets = it.all ? pages.map((_, k) => k) : [it.page];
      for (const k of targets) {
        const vp = viewports[k], W = vp.width, H = vp.height, w = it.fw * W, h = w / it.ratio, l = it.fx * W, t = it.fy * H;
        const P0 = vp.convertToPdfPoint(l, t + h), P1 = vp.convertToPdfPoint(l + w, t + h), ang = Math.atan2(P1[1] - P0[1], P1[0] - P0[0]) * 180 / Math.PI;
        pages[k].drawImage(img, { x: P0[0], y: P0[1], width: w, height: h, rotate: degrees(Math.round(ang * 100) / 100), opacity: Math.max(0.3, Math.min(1, +it.op || 1)) });
      }
    }
    out.setModificationDate(new Date()); out.setProducer('IGS Pharma');
    const res = await out.save(), name = (String(ps.outName || 'document signé').replace(/[\\/:*?"<>|]/g, '').trim() || 'document signé').replace(/(\.pdf)?$/i, '.pdf');
    const blob = new Blob([res], { type: 'application/pdf' });
    if (how === 'share') {
      const file = new File([blob], name, { type: 'application/pdf' });
      if (navigator.canShare && navigator.canShare({ files: [file] })) await navigator.share({ files: [file], title: name }).catch((e) => { if (e && e.name !== 'AbortError') throw e; });
      else ui.toast('Ce navigateur ne peut pas joindre un fichier : téléchargez le PDF puis glissez-le dans WhatsApp Web.', true);
    } else { download(blob, name); ui.toast('PDF signé enregistré : « ' + name + ' ».'); }
  } catch (e) { ps.err = 'Enregistrement impossible : ' + (/encrypt/i.test(String(e && e.message)) ? 'document protégé (chiffré), il ne peut pas être modifié' : (e && e.message) || e) + '.'; }
  ps.busy = '';
}

/* ---------- signature à la main ---------- */
function padOpen() { pad.value = { color: '#1a2a6c', keep: false }; stroke = null; inked = false; }
function padXY(e) { const c = padEl.value, R = c.getBoundingClientRect(); return [(e.clientX - R.left) * c.width / R.width, (e.clientY - R.top) * c.height / R.height]; }
function padDown(e) {
  const c = padEl.value; if (!c) return; if (c.setPointerCapture) c.setPointerCapture(e.pointerId);
  const g = c.getContext('2d'); g.lineCap = g.lineJoin = 'round'; g.strokeStyle = pad.value.color; g.lineWidth = 7;
  stroke = { last: padXY(e) }; inked = true; g.beginPath(); g.arc(stroke.last[0], stroke.last[1], 3, 0, 7); g.fillStyle = pad.value.color; g.fill();
}
function padMove(e) { if (!stroke) return; const g = padEl.value.getContext('2d'), p = padXY(e), l = stroke.last; g.beginPath(); g.moveTo(l[0], l[1]); g.quadraticCurveTo(l[0], l[1], (l[0] + p[0]) / 2, (l[1] + p[1]) / 2); g.lineTo(p[0], p[1]); g.stroke(); stroke.last = p; }
function padUp() { stroke = null; }
function padClear() { const c = padEl.value; if (c) c.getContext('2d').clearRect(0, 0, c.width, c.height); inked = false; }
async function padUse() {
  const c = padEl.value; if (!c || !inked) { ui.toast('Signez d\'abord dans le cadre.', true); return; }
  const dd = c.getContext('2d').getImageData(0, 0, c.width, c.height).data; let x0 = c.width, y0 = c.height, x1 = 0, y1 = 0;
  for (let y = 0; y < c.height; y += 2) for (let x = 0; x < c.width; x += 2) if (dd[(y * c.width + x) * 4 + 3] > 20) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y; }
  if (x1 <= x0) { ui.toast('Signez d\'abord dans le cadre.', true); return; }
  x0 = Math.max(0, x0 - 10); y0 = Math.max(0, y0 - 10); x1 = Math.min(c.width, x1 + 10); y1 = Math.min(c.height, y1 + 10);
  const o = document.createElement('canvas'); o.width = x1 - x0; o.height = y1 - y0; o.getContext('2d').drawImage(c, x0, y0, o.width, o.height, 0, 0, o.width, o.height);
  const im = { data: o.toDataURL('image/png'), ratio: o.width / o.height };
  if (pad.value.keep && canKeep.value) {
    try {
      const r = await java.put('/office/documents/signature', { data: { sign: im, by: (session.user && session.user.name) || '', at: new Date().toISOString() }, version: sig.version });
      sig.sign = im; sig.version = r.version; ui.toast('Signature de la pharmacie enregistrée.');
    } catch (e) { ui.error(e); }
  }
  pad.value = null;
  if (ps.pages.length) addItem({ kind: 'sign', src: im.data, ratio: im.ratio, fw: 0.22, fx: 0.36, fy: 0.76 });
}

onMounted(async () => {
  if (!can.value) return;
  await java.get('/office/documents/signature').then((r) => { sig.sign = (r && r.data && r.data.sign) || null; sig.version = (r && r.version) || 0; }).catch(() => {});
  if (pdfHandoff.file) { const f = pdfHandoff.file; pdfHandoff.file = null; openFile(f); }
});
</script>
