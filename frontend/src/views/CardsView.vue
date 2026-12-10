<template>
  <PageHead :title="key ? 'Carte de ' + (d && d.name) : tab === 'team' ? 'Cartes de visite de l\'équipe' : 'Ma carte de visite'"
            :sub="tab === 'team' && !key ? 'Une carte avec QR code pour chaque membre : modifiez-la, partagez-la sur WhatsApp ou imprimez toute l\'équipe.' : 'Carte numérique avec QR code : touchez-la pour la retourner, puis partagez-la sur WhatsApp, en image ou imprimée.'">
    <button v-if="key" class="btn secondary" @click="back"><AppIcon name="chevr" :size="15" style="transform:rotate(180deg)" />Retour à l'équipe</button>
    <button v-if="tab === 'team' && !key" class="btn primary" :disabled="busy" @click="printAll"><AppIcon name="print" :size="15" />{{ busy ? 'Préparation...' : 'Imprimer toutes les cartes' }}</button>
  </PageHead>

  <div v-if="!key" class="tabs">
    <button :class="{ on: tab === 'mine' }" @click="tab = 'mine'; img = ''">Ma carte</button>
    <button :class="{ on: tab === 'team' }" @click="tab = 'team'">Cartes de l'équipe ({{ team.length }})</button>
  </div>

  <div v-if="tab === 'team' && !key" class="vcGrid">
    <div v-for="(r, i) in team" :key="r.userId" class="vcMini" :style="{ animationDelay: (i * 0.06) + 's' }">
      <div class="vcFace vcFront mini" :class="['th-' + r.d.theme, { hasQr: !!telQr(r.d) }]" @click="openCard(r)"><i class="vcSheen"></i>
        <div class="vcTop"><span class="vcCross"><img v-if="logo" :src="logo" alt=""><template v-else>✚</template></span><div><b>{{ r.d.pharma }}</b></div></div>
        <div class="vcMid"><div class="vcAv"><img v-if="r.d.photo" :src="r.d.photo" alt=""><span v-else>{{ ini(r.d.name) }}</span></div><div><h3>{{ r.d.name }}</h3><p>{{ r.d.title }}</p></div></div>
        <div v-if="telQr(r.d)" class="vcTelQr"><img :src="qr[telQr(r.d)] || ''" alt=""></div>
      </div>
      <div class="vcMiniBar"><span><b>{{ r.name }}</b><small>{{ r.jobTitle || '' }}</small></span>
        <button class="btn secondary sm" @click="openCard(r)"><AppIcon :name="canTeam || r.userId === me ? 'edit' : 'eye'" :size="14" />{{ canTeam || r.userId === me ? 'Modifier' : 'Voir' }}</button>
        <a class="btn sm waBtn" :href="waFor(r.d)" target="_blank" rel="noopener" title="Envoyer sur WhatsApp"><AppIcon name="whatsapp" :size="14" /></a>
        <button v-if="r.userId !== me" class="btn ghost sm" title="Écrire dans la messagerie" @click="$router.push({ path: '/messages', query: { with: r.userId } })"><AppIcon name="mail" :size="14" /></button>
      </div>
    </div>
  </div>

  <div v-if="(tab === 'mine' || key) && d" class="vcWrap">
    <div class="vcStage">
      <div class="vcCard" :class="{ flip }" title="Toucher pour retourner" @click="flip = !flip">
        <div class="vcFace vcFront" :class="['th-' + d.theme, { hasQr: !!telQr(d) }]">
          <i class="vcSheen"></i><i v-for="n in 7" :key="n" class="vcDot" :style="{ left: (n * 13) % 100 + '%', animationDelay: (n * 0.9) + 's', animationDuration: (8 + n % 4 * 2) + 's' }"></i>
          <div class="vcTop"><span class="vcCross"><img v-if="logo" :src="logo" alt=""><template v-else>✚</template></span><div><b>{{ d.pharma }}</b><small>{{ d.city }}</small></div></div>
          <div class="vcMid"><div class="vcAv"><img v-if="d.photo" :src="d.photo" alt=""><span v-else>{{ ini(d.name) }}</span></div><div><h3>{{ d.name }}</h3><p>{{ d.title }}</p><small v-if="d.role">{{ d.role }}</small></div></div>
          <div class="vcLines"><span v-if="d.phone">📞 {{ d.phone }}</span><span v-if="d.wa">💬 {{ d.wa }}</span><span v-if="d.email">✉ {{ d.email }}</span><span v-if="d.address">📍 {{ d.address }}</span></div>
          <div v-if="telQr(d)" class="vcTelQr"><img :src="qr[telQr(d)] || ''" alt="QR numéro"><small>{{ d.frontQr === 'wa' ? 'WhatsApp' : 'Appelez-moi' }}</small></div>
        </div>
        <div class="vcFace vcBack" :class="'th-' + d.theme">
          <div class="vcQrWrap"><img :src="qr[qrText(d)] || ''" alt="QR"><i class="vcScan"></i></div>
          <div class="vcBackTxt"><b>{{ d.pharma }}</b><span>{{ backTxt(d) }}</span><small v-if="d.hours">{{ d.hours }}</small><small v-if="d.motto"><i>« {{ d.motto }} »</i></small><small v-if="d.url" class="vcUrl">{{ d.url }}</small></div>
        </div>
      </div>
      <div class="vcHint">↻ Touchez la carte pour voir {{ flip ? 'le recto' : 'le QR code' }}</div>
      <div v-if="editable" class="vcThemes"><button v-for="t in THEMES" :key="t.k" type="button" :class="['th-' + t.k, { on: d.theme === t.k }]" :title="t.l" @click="d.theme = t.k; save()"></button></div>
      <div class="card vcShare"><div class="cardBody">
        <h3 style="margin:0 0 10px">Partager</h3>
        <div class="field"><label>Numéro WhatsApp du destinataire</label><input v-model="to" type="tel" placeholder="ex. 77 123 45 67 (vide : choisir dans WhatsApp)"></div>
        <div style="display:flex;gap:8px;flex-wrap:wrap">
          <a class="btn primary waBtn" :href="waFor(d, to)" target="_blank" rel="noopener"><AppIcon name="whatsapp" :size="16" />Envoyer sur WhatsApp</a>
          <button class="btn secondary" type="button" :disabled="busy" @click="makeImage"><AppIcon name="download" :size="15" />{{ busy ? 'Préparation...' : 'Image de la carte' }}</button>
          <button class="btn secondary" type="button" @click="printCards([cur])"><AppIcon name="print" :size="15" />Imprimer</button>
          <button class="btn ghost" type="button" @click="vcf"><AppIcon name="download" :size="15" />Fiche contact (.vcf)</button>
        </div>
        <p class="fHint" style="margin-bottom:0">WhatsApp reçoit vos coordonnées et, si vous l'avez renseigné, le lien de votre carte en ligne. L'image se partage depuis un téléphone (bouton Partager) ou par copier-coller dans WhatsApp Web.</p>
        <div v-if="img" class="vcImgOut"><img :src="img" alt="carte"><div style="display:flex;gap:8px;flex-wrap:wrap;margin-top:8px"><button class="btn primary sm" type="button" @click="shareImg"><AppIcon name="whatsapp" :size="14" />Partager l'image</button><a class="btn secondary sm" :href="img" :download="'Carte_' + slug(d.name) + '.png'">Télécharger</a></div></div>
      </div></div>
    </div>
    <div class="card"><div class="cardHead"><h3>{{ editable ? 'Informations de la carte' : 'Coordonnées' }}</h3></div><div class="cardBody">
      <fieldset :disabled="!editable" style="border:none;padding:0;margin:0">
      <div class="fGrid">
        <div class="field"><label>Nom complet</label><input v-model="d.name" @change="save"></div>
        <div class="field"><label>Titre</label><input v-model="d.title" list="vcTitles" @change="save"><datalist id="vcTitles"><option>Docteur en pharmacie</option><option>Pharmacien titulaire</option><option>Pharmacien assistant</option><option>Préparateur en pharmacie</option><option>Vendeur en pharmacie</option><option>Caissier</option><option>Comptable</option></datalist></div>
        <div class="field"><label>Fonction ou spécialité</label><input v-model="d.role" placeholder="ex. Conseil en dermocosmétique" @change="save"></div>
        <div class="field"><label>Téléphone</label><input v-model="d.phone" type="tel" @change="save"></div>
        <div class="field"><label>WhatsApp</label><input v-model="d.wa" type="tel" @change="save"></div>
        <div class="field"><label>E-mail</label><input v-model="d.email" type="email" @change="save"></div>
        <div class="field"><label>Pharmacie</label><input v-model="d.pharma" @change="save"></div>
        <div class="field"><label>Ville ou quartier</label><input v-model="d.city" @change="save"></div>
        <div class="field" style="grid-column:1/-1"><label>Adresse</label><input v-model="d.address" @change="save"></div>
        <div class="field"><label>Horaires</label><input v-model="d.hours" placeholder="ex. 8 h - 23 h, 7 j/7" @change="save"></div>
        <div class="field"><label>Devise</label><input v-model="d.motto" maxlength="60" @change="save"></div>
        <div class="field" style="grid-column:1/-1"><label>Lien de la carte en ligne (facultatif)</label><input v-model="d.url" type="url" placeholder="ex. https://..." @change="save"></div>
        <div class="field"><label>Le QR code contient</label><select v-model="d.qrMode" @change="save"><option value="vcard">Ma fiche contact (s'enregistre dans le téléphone)</option><option value="url" :disabled="!d.url">Le lien de ma carte en ligne</option><option value="tel">Mon numéro (appel direct)</option><option value="wa">Mon WhatsApp (discussion directe)</option></select></div>
        <div class="field"><label>QR du numéro sur le recto</label><select v-model="d.frontQr" @change="save"><option value="tel">Appel direct ({{ d.phone || 'téléphone' }})</option><option value="wa">Discussion WhatsApp ({{ d.wa || 'WhatsApp' }})</option><option value="">Aucun</option></select></div>
        <div class="field"><label>Photo</label><div style="display:flex;gap:6px;align-items:center"><label class="btn secondary sm" style="cursor:pointer">Choisir une photo<input type="file" accept="image/*" hidden @change="photo"></label><button v-if="d.photo" class="btn ghost sm" type="button" @click="d.photo = ''; save()">Retirer</button></div></div>
      </div>
      </fieldset>
      <p v-if="savedAt" class="fHint" style="margin-bottom:0">Enregistré à {{ savedAt }}.</p>
    </div></div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, watch, reactive } from 'vue';
import QRCode from 'qrcode';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { java } from '../api.js';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { assetUrl } from '../utils/format.js';
import '../assets/cards.css';

const session = useSession();
const ui = useUi();
const THEMES = [{ k: 'petrole', l: 'Bleu pétrole' }, { k: 'emeraude', l: 'Émeraude' }, { k: 'nuit', l: 'Nuit et or' }, { k: 'corail', l: 'Corail' }];
const tab = ref('mine');
const key = ref('');
const rows = ref([]);
const flip = ref(false);
const busy = ref(false);
const img = ref('');
const to = ref('');
const savedAt = ref('');
const qr = reactive({});
const me = computed(() => session.user && session.user.id);
const perms = computed(() => (session.permissions && session.permissions.javaPermissions) || []);
const canTeam = computed(() => session.isAdmin || ['users:manage', 'hr:manage'].some((k) => perms.value.includes(k)));
const s = computed(() => session.settings || {});
const logo = computed(() => (s.value.LogoImageURL ? assetUrl(s.value.LogoImageURL) : ''));
const ini = (n) => String(n || '?').split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0].toUpperCase()).join('');
const slug = (n) => String(n || 'carte').normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/[^A-Za-z0-9]+/g, '_');
const digits = (v) => { const x = String(v || '').replace(/\D/g, ''); return x.length === 9 ? '221' + x : x; };

/** Carte affichée : données enregistrées, complétées par la fiche de l'utilisateur et la pharmacie. */
function cardOf(r) {
  const x = r.data || {};
  return {
    theme: x.theme || 'petrole', name: x.name || r.name || '', title: x.title ?? (r.jobTitle || ''), role: x.role || '',
    phone: x.phone ?? (r.phone || ''), wa: x.wa ?? (r.whatsapp || r.phone || ''), email: x.email ?? (r.email || ''),
    pharma: x.pharma || s.value.BusinessName || 'Pharmacie', city: x.city ?? (s.value.City || ''), address: x.address ?? (s.value.Address || ''),
    hours: x.hours || '', motto: x.motto || '', url: x.url || '', qrMode: x.qrMode || 'vcard', frontQr: x.frontQr ?? 'tel', photo: x.photo || ''
  };
}
const team = computed(() => rows.value.map((r) => ({ ...r, d: cardOf(r) })));
const cur = computed(() => team.value.find((r) => r.userId === (key.value || me.value)) || null);
const d = ref(null);
const editable = computed(() => !!cur.value && (cur.value.userId === me.value || canTeam.value));
// la carte en cours d'édition n'est remplacée qu'en changeant de personne (pas à chaque enregistrement)
watch(() => (cur.value ? cur.value.userId : null), () => { const c = cur.value; d.value = c ? reactive({ ...c.d }) : null; img.value = ''; flip.value = false; }, { immediate: true });

function vcardText(x) {
  const parts = String(x.name || '').trim().split(/\s+/);
  const last = parts.length > 1 ? parts.slice(-1)[0] : '';
  const first = parts.length > 1 ? parts.slice(0, -1).join(' ') : parts[0] || '';
  return ['BEGIN:VCARD', 'VERSION:3.0', `N:${last};${first};;;`, `FN:${x.name}`, `ORG:${x.pharma}`, x.title ? `TITLE:${x.title}` : '',
    x.phone ? `TEL;TYPE=CELL:+${digits(x.phone)}` : '', x.wa && x.wa !== x.phone ? `TEL;TYPE=WORK:+${digits(x.wa)}` : '', x.email ? `EMAIL:${x.email}` : '',
    x.address ? `ADR;TYPE=WORK:;;${x.address};${x.city || ''};;;` : '', x.url ? `URL:${x.url}` : '', 'END:VCARD'].filter(Boolean).join('\n');
}
const qrText = (x) => (x.qrMode === 'url' && x.url ? x.url : x.qrMode === 'tel' && x.phone ? 'tel:+' + digits(x.phone) : x.qrMode === 'wa' && x.wa ? 'https://wa.me/' + digits(x.wa) : vcardText(x));
const telQr = (x) => (x.frontQr === 'wa' && x.wa ? 'https://wa.me/' + digits(x.wa) : x.frontQr === 'tel' && x.phone ? 'tel:+' + digits(x.phone) : '');
const backTxt = (x) => (x.qrMode === 'url' && x.url ? 'Scannez pour ouvrir ma carte en ligne' : x.qrMode === 'tel' ? 'Scannez pour m\'appeler' : x.qrMode === 'wa' ? 'Scannez pour m\'écrire sur WhatsApp' : 'Scannez pour enregistrer mon contact');
async function ensureQr(text) {
  if (!text || qr[text]) return;
  try { qr[text] = await QRCode.toDataURL(text, { margin: 1, width: 320, errorCorrectionLevel: 'M' }); } catch (e) { /* texte trop long */ }
}
watch(() => [team.value.map((r) => [qrText(r.d), telQr(r.d)]), d.value && [qrText(d.value), telQr(d.value)]], (v) => { v.flat(2).forEach((t) => ensureQr(t)); }, { immediate: true, deep: true });

function waText(x) {
  return [`*${x.name}*`, x.title, x.role, x.pharma + (x.city ? ' · ' + x.city : ''), x.phone ? '📞 ' + x.phone : '', x.wa ? '💬 ' + x.wa : '', x.email ? '✉ ' + x.email : '', x.address ? '📍 ' + x.address : '', x.hours ? '🕘 ' + x.hours : '', x.url || ''].filter(Boolean).join('\n');
}
const waFor = (x, num = '') => 'https://wa.me/' + (num ? digits(num) : '') + '?text=' + encodeURIComponent(waText(x));

async function load() {
  try { rows.value = await java.get('/cards'); } catch (e) { ui.error(e); }
}
let saveT = null;
function save() {
  if (!editable.value || !d.value) return;
  clearTimeout(saveT);
  saveT = setTimeout(async () => {
    const id = cur.value.userId;
    const data = { ...d.value };
    try {
      const r = id === me.value ? await java.put('/cards/me', data) : await java.put('/cards/' + id, data);
      const i = rows.value.findIndex((x) => x.userId === id);
      if (i >= 0 && r) rows.value.splice(i, 1, r);
      savedAt.value = new Date().toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' });
    } catch (e) { ui.error(e); }
  }, 300);
}
function photo(e) {
  const f = e.target.files && e.target.files[0];
  e.target.value = '';
  if (!f) return;
  const rd = new FileReader();
  rd.onload = () => {
    const im = new Image();
    im.onload = () => {
      const k = Math.min(1, 240 / Math.max(im.naturalWidth, im.naturalHeight));
      const c = document.createElement('canvas');
      c.width = Math.round(im.naturalWidth * k); c.height = Math.round(im.naturalHeight * k);
      c.getContext('2d').drawImage(im, 0, 0, c.width, c.height);
      d.value.photo = c.toDataURL('image/jpeg', 0.82);
      save();
    };
    im.src = rd.result;
  };
  rd.readAsDataURL(f);
}
function openCard(r) { key.value = r.userId; }
function back() { key.value = ''; img.value = ''; flip.value = false; }

/* ---------- image (canvas) ---------- */
const GRAD = { petrole: ['#2e8b8b', '#1B475D', '#0e2a38'], emeraude: ['#5fd3a5', '#16835f', '#0b4a3a'], nuit: ['#3a3f63', '#1b1e33', '#0c0d18'], corail: ['#ffb38a', '#e76f51', '#9c3b2a'] };
const loadImg = (src) => new Promise((res) => { if (!src) { res(null); return; } const i = new Image(); i.crossOrigin = 'anonymous'; i.onload = () => res(i); i.onerror = () => res(null); i.src = src; });
async function drawCard(x) {
  const W = 1012, H = 638, c = document.createElement('canvas');
  c.width = W; c.height = H;
  const g = c.getContext('2d');
  const col = GRAD[x.theme] || GRAD.petrole;
  const rg = g.createRadialGradient(W, 0, 40, W, 0, W * 1.3);
  rg.addColorStop(0, col[0]); rg.addColorStop(0.45, col[1]); rg.addColorStop(1, col[2]);
  g.fillStyle = rg;
  g.beginPath(); g.roundRect(0, 0, W, H, 36); g.fill();
  g.strokeStyle = 'rgba(255,255,255,.06)'; g.lineWidth = 60; g.beginPath(); g.arc(W - 30, H + 20, 230, 0, Math.PI * 2); g.stroke();
  const gold = x.theme === 'nuit' ? '#e9c46a' : '#fff';
  g.fillStyle = 'rgba(255,255,255,.14)'; g.beginPath(); g.roundRect(48, 44, 72, 72, 18); g.fill();
  const lg = await loadImg(logo.value);
  if (lg) g.drawImage(lg, 56, 52, 56, 56); else { g.fillStyle = x.theme === 'nuit' ? '#e9c46a' : '#7ff0c1'; g.font = 'bold 46px sans-serif'; g.fillText('✚', 64, 97); }
  g.fillStyle = '#fff'; g.font = 'bold 30px sans-serif'; g.fillText(x.pharma, 140, 78);
  g.globalAlpha = 0.8; g.font = '22px sans-serif'; g.fillText(x.city || '', 140, 108); g.globalAlpha = 1;
  // photo ou initiales
  g.save(); g.beginPath(); g.arc(118, 280, 66, 0, Math.PI * 2); g.closePath(); g.fillStyle = 'rgba(255,255,255,.15)'; g.fill(); g.clip();
  const ph = await loadImg(x.photo);
  if (ph) g.drawImage(ph, 52, 214, 132, 132); else { g.fillStyle = '#fff'; g.font = 'bold 48px sans-serif'; g.textAlign = 'center'; g.fillText(ini(x.name), 118, 297); g.textAlign = 'left'; }
  g.restore();
  g.strokeStyle = 'rgba(255,255,255,.7)'; g.lineWidth = 4; g.beginPath(); g.arc(118, 280, 66, 0, Math.PI * 2); g.stroke();
  g.fillStyle = gold; g.font = 'bold 46px sans-serif'; g.fillText(x.name, 210, 270);
  g.fillStyle = '#fff'; g.font = '600 28px sans-serif'; g.fillText(x.title || '', 210, 312);
  if (x.role) { g.globalAlpha = 0.85; g.font = '22px sans-serif'; g.fillText(x.role, 210, 346); g.globalAlpha = 1; }
  g.font = '24px sans-serif';
  const lines = [x.phone && '📞 ' + x.phone, x.wa && '💬 ' + x.wa, x.email && '✉ ' + x.email, x.address && '📍 ' + x.address].filter(Boolean);
  lines.forEach((t, i) => g.fillText(t, 56, 440 + i * 40));
  const tq = telQr(x);
  if (tq) {
    await ensureQr(tq);
    const q = await loadImg(qr[tq]);
    if (q) { g.fillStyle = '#fff'; g.beginPath(); g.roundRect(W - 210, H - 230, 170, 170, 16); g.fill(); g.drawImage(q, W - 200, H - 220, 150, 150); }
    g.font = '20px sans-serif'; g.textAlign = 'center'; g.fillText(x.frontQr === 'wa' ? 'WhatsApp' : 'Appelez-moi', W - 125, H - 30); g.textAlign = 'left';
  }
  return c;
}
async function makeImage() {
  busy.value = true;
  try { img.value = (await drawCard(d.value)).toDataURL('image/png'); } catch (e) { ui.error(e); } finally { busy.value = false; }
}
async function shareImg() {
  try {
    const blob = await (await fetch(img.value)).blob();
    const file = new File([blob], 'Carte_' + slug(d.value.name) + '.png', { type: 'image/png' });
    if (navigator.canShare && navigator.canShare({ files: [file] })) { await navigator.share({ files: [file], text: waText(d.value) }); return; }
    if (navigator.clipboard && window.ClipboardItem) { await navigator.clipboard.write([new window.ClipboardItem({ 'image/png': blob })]); ui.toast('Image copiée : collez-la dans WhatsApp Web (Ctrl+V).'); return; }
    ui.toast('Téléchargez l\'image puis joignez-la dans WhatsApp.', true);
  } catch (e) { if (!(e && e.name === 'AbortError')) ui.error(e); }
}
function vcf() {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([vcardText(d.value)], { type: 'text/vcard' }));
  a.download = slug(d.value.name) + '.vcf';
  a.click();
}

/* ---------- impression : recto (et verso avec QR) au format carte bancaire ---------- */
async function printCards(list) {
  busy.value = true;
  try {
    const out = [];
    for (const r of list) {
      const x = r.userId === (cur.value && cur.value.userId) && d.value ? d.value : r.d;
      const front = (await drawCard(x)).toDataURL('image/png');
      await ensureQr(qrText(x));
      out.push({ front, back: qr[qrText(x)] || '', x });
    }
    const esc = (v) => String(v ?? '').replace(/[&<>"]/g, (ch) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[ch]));
    const html = '<!DOCTYPE html><html><head><meta charset="utf-8"><title>Cartes de visite</title><style>@page{size:A4;margin:10mm}body{font-family:Arial,sans-serif;margin:0}.g{display:grid;grid-template-columns:85.6mm 85.6mm;gap:6mm 8mm;justify-content:center}.c{width:85.6mm;height:54mm;border-radius:3mm;overflow:hidden;border:0.2mm dashed #bbb}.c img{width:100%;height:100%;display:block}.b{display:flex;align-items:center;gap:4mm;padding:4mm;box-sizing:border-box}.b img{width:40mm;height:40mm}.b div{font-size:9pt;color:#1B475D}.b b{display:block;font-size:11pt;margin-bottom:2mm}</style></head><body><div class="g">' +
      out.map((o) => `<div class="c"><img src="${o.front}"></div><div class="c b"><img src="${o.back}"><div><b>${esc(o.x.pharma)}</b>${esc(backTxt(o.x))}<br>${esc(o.x.hours || '')}</div></div>`).join('') +
      '</div><script>window.onload=function(){setTimeout(function(){window.print()},300)}<\/script></body></html>';
    const w = window.open('', '_blank');
    if (!w) { ui.toast('Autorisez les fenêtres pour imprimer.', true); return; }
    w.document.write(html);
    w.document.close();
  } finally { busy.value = false; }
}
const printAll = () => printCards(team.value);
onMounted(load);
</script>

<style scoped>
.tabs { display: flex; gap: 6px; margin-bottom: 14px; flex-wrap: wrap; }
.tabs button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; }
.tabs button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
</style>
