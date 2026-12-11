<template>
  <PageHead title="Documents utiles" sub="Aperçu en direct, impression en nombre et envoi par WhatsApp, au nom de la pharmacie avec logo, cachet et filigrane." />

  <div class="docGrid">
    <div class="docSide">
      <button v-for="dd in DOCS" :key="dd.key" type="button" class="docPick" :class="{ on: kind === dd.key }" @click="kind = dd.key">
        <span class="dpIc"><AppIcon :name="ICON[dd.key] || 'list'" :size="17" /></span>
        <span><b>{{ dd.title }}</b><small>{{ dd.desc }}</small></span>
      </button>
      <div class="card"><div class="cardBody">
        <b class="secT">Présentation</b>
        <label class="chk"><input v-model="o.logo" type="checkbox"> Logo de la pharmacie</label>
        <label class="chk"><input v-model="o.watermark" type="checkbox"> Logo en filigrane</label>
        <label class="chk"><input v-model="o.stamp" type="checkbox" :disabled="!stampImg"> Cachet de la pharmacie<small v-if="!stampImg" style="color:var(--muted)"> (à téléverser dans Paramètres)</small></label>
        <b class="secT">Thème et couleurs</b>
        <div class="swatches">
          <button v-for="c in COLORS" :key="c" type="button" :style="{ background: c, boxShadow: o.main === c ? '0 0 0 2px var(--ink)' : '0 0 0 1px var(--line)' }" :title="c" @click="o.main = c"></button>
          <input v-model="o.main" type="color" title="Couleur personnalisée">
        </div>
        <div class="field"><label>Style</label><select v-model="o.style"><option value="classic">Classique</option><option value="band">Bandeau de couleur</option><option value="sober">Sobre (moins d'encre)</option></select></div>
        <b class="secT">Contenu</b>
        <template v-if="kind === 'facturier'">
          <div class="field"><label>Nombre de factures</label><input v-model.number="o.count" type="number" min="1" max="500"></div>
          <div class="field"><label>Exemplaires</label><select v-model.number="o.copies"><option :value="1">Original seul</option><option :value="2">Original + double</option></select></div>
          <p class="fHint">Les numéros (FAC-...) sont réservés au moment d'imprimer ou de télécharger : jamais deux fois le même. L'aperçu montre des numéros d'exemple.</p>
        </template>
        <template v-else-if="kind === 'temp'">
          <div class="field"><label>Mois</label><input v-model="o.month" type="month" :max="thisMonth"></div>
          <label class="chk"><input v-model="o.fill" type="checkbox"> Remplir avec les relevés enregistrés (ouvertures et clôtures de caisse)</label>
          <p class="fHint">{{ o.fill ? 'Matin : premier relevé avant 14 h ; soir : dernier relevé après 14 h.' : 'Fiche vierge à remplir à la main et à afficher près du frigo.' }} {{ tempsInfo }}</p>
        </template>
        <div v-else class="field"><label>Nombre de {{ kind === 'coupure' ? 'feuilles' : 'pages (8 par page)' }}</label><input v-model.number="o.pages" type="number" min="1" max="200"></div>
        <div v-if="kind !== 'temp'" class="field"><label>Date (vide : à la main)</label><input v-model="o.date" type="date"></div>
        <div v-if="kind === 'coupure'" class="field"><label>Créneau</label><select v-model="o.slot"><option value="">à la main</option><option>Matin</option><option>Soir</option><option>Garde</option></select></div>
        <div v-if="kind === 'coupure' || kind === 'suivi'" class="field"><label>{{ kind === 'coupure' ? 'Dispensé par' : 'Pharmacien' }}</label><input v-model="o.by" type="text" placeholder="à la main"></div>
      </div></div>
    </div>

    <div class="card docPrev">
      <div class="dpBar">
        <b>{{ cur.title }}</b><span style="flex:1"></span>
        <button class="btn secondary" type="button" :disabled="busy" @click="act('download')"><AppIcon name="download" :size="15" />PDF</button>
        <input v-model="phone" type="tel" placeholder="Numéro WhatsApp" style="width:150px">
        <button class="btn waBtn" type="button" :disabled="busy" @click="act('whatsapp')"><AppIcon name="whatsapp" :size="15" />Envoyer</button>
        <button class="btn primary" type="button" :disabled="busy" @click="act('print')"><AppIcon name="print" :size="15" />Imprimer {{ kind === 'facturier' ? o.count + ' facture(s)' : kind === 'temp' ? 'le relevé' : o.pages + ' page(s)' }}</button>
      </div>
      <div class="dpView">
        <iframe v-if="preview" :src="preview" title="Aperçu du document"></iframe>
        <p v-else class="dpWait">Préparation de l'aperçu...</p>
      </div>
    </div>
  </div>

  <div v-if="log.length" class="card" style="margin-top:14px"><div class="cardBody">
    <b>Dernières impressions et envois</b>
    <div v-for="(x, i) in log" :key="i" class="tRow"><span class="tl">{{ x.t }}</span><span style="color:var(--muted)">{{ x.who }} · {{ x.at }}</span></div>
  </div></div>
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted, onBeforeUnmount } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { java } from '../api.js';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { DOCS, buildUsefulDoc, docFileName, loadImage } from '../utils/usefulDocs.js';
import { assetUrl } from '../utils/format.js';

const session = useSession();
const ui = useUi();
const ICON = { coupure: 'list', facturier: 'bill', conseil: 'rx', temp: 'calendar', suivi: 'users' };
const COLORS = ['#17784A', '#1B5EA0', '#1B475D', '#8C223A', '#C86214', '#6640A0', '#1E1E1E'];
const thisMonth = new Date().toISOString().slice(0, 7);
const LOG_KEY = 'igs-docs-log';
const kind = ref('coupure');
const o = reactive({ logo: true, watermark: true, stamp: true, main: '#17784A', style: 'classic', pages: 1, count: 20, copies: 1, date: '', by: '', slot: '', month: thisMonth, fill: true });
const busy = ref(false);
const phone = ref('');
const preview = ref('');
const log = ref((() => { try { return JSON.parse(localStorage.getItem(LOG_KEY) || '[]'); } catch (e) { return []; } })());
const logoImg = ref(null);
const stampImg = ref(null);
const temps = ref(null);
const tempsInfo = ref('');
const cur = computed(() => DOCS.find((x) => x.key === kind.value) || DOCS[0]);
const s = computed(() => session.settings || {});

/* ---------- relevés de températures du mois (caisse) ---------- */
const ZONE = (code) => { const c = String(code || '').toUpperCase(); return c.includes('FRIGO') || c.includes('FRIDGE') ? 'fridge' : c.includes('RESERV') ? 'reserve' : c.includes('AMBIA') ? 'ambient' : c.includes('SALLE') || c.includes('ROOM') ? 'room' : null; };
async function loadTemps() {
  temps.value = null; tempsInfo.value = '';
  if (kind.value !== 'temp' || !o.fill) return;
  const [y, m] = o.month.split('-').map(Number);
  const from = new Date(y, m - 1, 1), to = new Date(y, m, 1);
  try {
    const rows = await java.all('/readings', { from: from.toISOString(), to: to.toISOString() }, 200, 20);
    const nDays = new Date(y, m, 0).getDate();
    const days = Array.from({ length: nDays }, () => ({ morning: null, evening: null }));
    let count = 0;
    const lim = { fridge: [2, 8], room: [null, 25], reserve: [null, 25], ambient: [null, 30] };
    rows.forEach((r) => {
      const z = ZONE(r.typeCode);
      if (!z || r.value === null || r.value === undefined) return;
      const at = new Date(r.recordedAt);
      if (at < from || at >= to) return;
      count++;
      const day = days[at.getDate() - 1];
      const slot = at.getHours() < 14 ? 'morning' : 'evening';
      const time = at.toTimeString().slice(0, 5);
      const cell = day[slot];
      // matin : premier relevé ; soir : dernier
      if (!cell || (slot === 'evening' ? time >= cell.time : time < cell.time)) day[slot] = { ...(cell && cell.time === time ? cell : {}), time, by: r.recordedBy || '' };
      if (day[slot].time === time) day[slot][z] = Number(r.value);
    });
    const stats = {};
    ['fridge', 'room', 'reserve', 'ambient'].forEach((k) => {
      const v = days.flatMap((d) => [d.morning, d.evening]).filter((x) => x && x[k] !== undefined).map((x) => x[k]);
      const [lo, hi] = lim[k];
      stats[k] = v.length ? { min: Math.min(...v), max: Math.max(...v), avg: Math.round(v.reduce((a, x) => a + x, 0) / v.length * 10) / 10, n: v.length, out: v.filter((x) => (lo !== null && x < lo) || (hi !== null && x > hi)).length } : { n: 0, out: 0 };
    });
    const daysWithout = days.filter((d, i) => !d.morning && !d.evening && new Date(y, m - 1, i + 1) <= new Date()).length;
    temps.value = { month: o.month, limits: lim, days, readings: count, daysWithout, stats };
    tempsInfo.value = count ? count + ' relevé(s) de température trouvé(s) pour ce mois.' : 'Aucun relevé de température ce mois-ci : la fiche sera vierge.';
    if (!count) temps.value = null;
  } catch (e) {
    tempsInfo.value = 'Relevés indisponibles pour votre profil : fiche vierge.';
  }
}

function opts(numbers, forPreview) {
  return {
    theme: { main: o.main, style: o.style }, kind: kind.value, pages: forPreview ? Math.min(o.pages, 2) : o.pages, numbers, copies: o.copies,
    date: o.date, by: o.by, slot: o.slot, month: o.month, temps: kind.value === 'temp' ? temps.value : null,
    logo: o.logo, watermark: o.watermark, stamp: o.stamp && !!stampImg.value, logoImg: logoImg.value, stampImg: stampImg.value
  };
}
const docSettings = () => ({ ...s.value, BusinessName: s.value.BusinessName || 'Pharmacie' });
let prevTimer = null;
let lastUrl = '';
async function renderPreview() {
  try {
    const sample = kind.value === 'facturier' ? Array.from({ length: Math.min(o.count, o.copies === 2 ? 2 : 4) }, (_, i) => 'FAC-' + new Date().getFullYear() + '-' + String(i + 1).padStart(6, '0')) : null;
    const doc = await buildUsefulDoc(opts(sample, true), docSettings());
    const url = URL.createObjectURL(doc.output('blob')) + '#toolbar=0&navpanes=0';
    if (lastUrl) URL.revokeObjectURL(lastUrl.split('#')[0]);
    lastUrl = url;
    preview.value = url;
  } catch (e) { ui.error(e); }
}
const later = () => { clearTimeout(prevTimer); prevTimer = setTimeout(renderPreview, 300); };
watch([kind, () => ({ ...o })], () => later(), { deep: true });
watch([kind, () => o.month, () => o.fill], async () => { await loadTemps(); later(); });

async function act(action) {
  busy.value = true;
  try {
    let numbers = null;
    if (kind.value === 'facturier') {
      const n = Math.max(1, Math.min(500, o.count | 0));
      const r = await ui.run('Réservation des numéros...', () => java.post('/documents/numbers', { type: 'FAC', count: n }));
      if (!r) return;
      numbers = r.numbers;
    }
    const doc = await buildUsefulDoc(opts(numbers, false), docSettings());
    const blob = doc.output('blob');
    const name = docFileName(kind.value, { numbers, month: kind.value === 'temp' ? o.month : '' });
    if (action === 'print') {
      const u = URL.createObjectURL(blob);
      const w = window.open(u, '_blank');
      if (!w) { const a = document.createElement('a'); a.href = u; a.download = name; a.click(); }
    } else if (action === 'download') {
      const a = document.createElement('a'); a.href = URL.createObjectURL(blob); a.download = name; a.click();
    } else if (action === 'whatsapp') {
      const text = '*' + (s.value.BusinessName || 'Pharmacie') + '*\n' + cur.value.title + (kind.value === 'temp' ? ' : ' + o.month.split('-').reverse().join('/') : '') + (numbers ? ' ' + numbers[0] + ' à ' + numbers[numbers.length - 1] : '');
      const file = new File([blob], name, { type: 'application/pdf' });
      let done = false;
      if (navigator.canShare && navigator.canShare({ files: [file] })) { try { await navigator.share({ files: [file], text }); done = true; } catch (e) { done = e && e.name === 'AbortError'; } }
      if (!done) {
        // envoi automatique si WhatsApp Business est configuré, sinon lien wa.me + PDF téléchargé à glisser dans la discussion
        const d = phone.value.replace(/\D/g, '');
        let sent = false;
        if (d) {
          try {
            const st = await java.get('/whatsapp/status');
            if (st && st.automatic) {
              const fd = new FormData();
              fd.append('file', file, name); fd.append('to', d); fd.append('caption', text.replace(/\*/g, ''));
              const { call } = await import('../backend/http.js');
              await call('POST', '/whatsapp/document', undefined, { form: fd, timeout: 120000 });
              ui.toast('Document envoyé par WhatsApp.'); sent = true;
            }
          } catch (e) { /* repli sur wa.me */ }
        }
        if (!sent) {
          const a = document.createElement('a'); a.href = URL.createObjectURL(blob); a.download = name; a.click();
          window.open('https://wa.me/' + (d.length === 9 ? '221' + d : d) + '?text=' + encodeURIComponent(text + '\n(PDF joint)'), '_blank', 'noopener');
          ui.toast('PDF téléchargé : glissez-le dans la discussion WhatsApp qui vient de s\'ouvrir.');
        }
      }
    }
    log.value.unshift({ t: cur.value.title + ' ' + ({ print: 'imprimé', download: 'téléchargé', whatsapp: 'envoyé par WhatsApp' }[action]) + (numbers ? ' · ' + numbers[0] + ' à ' + numbers[numbers.length - 1] : kind.value === 'temp' ? ' · ' + o.month.split('-').reverse().join('/') : ' · ' + o.pages + ' page(s)'), who: (session.user && session.user.name) || '', at: new Date().toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' }) });
    log.value = log.value.slice(0, 20);
    try { localStorage.setItem(LOG_KEY, JSON.stringify(log.value)); } catch (e) { /* stockage plein */ }
    if (numbers) ui.toast('Factures ' + numbers[0] + ' à ' + numbers[numbers.length - 1] + ' réservées.');
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}

onMounted(async () => {
  const [lg, st] = await Promise.all([loadImage(s.value.LogoImageURL ? assetUrl(s.value.LogoImageURL) : ''), loadImage(s.value.StampImageURL ? assetUrl(s.value.StampImageURL) : '')]);
  logoImg.value = lg; stampImg.value = st;
  if (!st) o.stamp = false;
  renderPreview();
});
onBeforeUnmount(() => { clearTimeout(prevTimer); if (lastUrl) URL.revokeObjectURL(lastUrl.split('#')[0]); });
</script>

<style scoped>
.docGrid { display: grid; grid-template-columns: minmax(260px, 330px) 1fr; gap: 14px; align-items: start; }
.docSide { display: grid; gap: 8px; }
.docPick { display: flex; gap: 10px; text-align: left; border: 1.5px solid var(--line); background: var(--card); border-radius: 12px; padding: 10px; cursor: pointer; color: var(--ink); font: inherit; }
.docPick.on { border-color: var(--brand); background: var(--softer); }
.docPick b { display: block; font-size: 13.5px; }
.docPick small { color: var(--muted); font-size: 11.5px; }
.dpIc { width: 32px; height: 32px; flex: none; border-radius: 9px; display: grid; place-items: center; background: var(--softer); color: var(--brand); }
.secT { display: block; font-size: 13px; margin: 10px 0 4px; }
.secT:first-child { margin-top: 0; }
.chk { margin: 3px 0; }
.swatches { display: flex; flex-wrap: wrap; gap: 6px; margin: 6px 0; align-items: center; }
.swatches button { width: 26px; height: 26px; border-radius: 50%; border: 2px solid #fff; cursor: pointer; padding: 0; }
.swatches input { width: 32px; height: 28px; padding: 0; border: 0; background: none; }
.docPrev { overflow: hidden; }
.dpBar { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; padding: 10px 12px; border-bottom: 1px solid var(--line); }
.dpView { background: #525659; height: 78vh; }
.dpView iframe { width: 100%; height: 100%; border: 0; display: block; }
.dpWait { color: #fff; padding: 20px; }
.waBtn { background: #25D366 !important; border-color: #25D366 !important; color: #fff !important; }
@media (max-width: 900px) { .docGrid { grid-template-columns: 1fr; } .dpView { height: 60vh; } }
</style>
