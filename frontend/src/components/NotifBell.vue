<template>
  <div ref="root" class="nbWrap">
    <button type="button" class="tbBtn bell" :aria-label="'Notifications' + (badge ? ' : ' + badge + ' à voir' : '')" :aria-expanded="open ? 'true' : 'false'" aria-controls="nb-menu" :title="badge ? badge + ' notification(s)' : 'Notifications'" @click="toggle">
      <AppIcon name="bell" :size="17" /><span v-if="badge" class="bellN" :class="{ urgent }">{{ badge > 99 ? '99+' : badge }}</span>
    </button>
    <div v-if="open" id="nb-menu" class="nbMenu" role="region" aria-label="Notifications">
      <div class="nbHead">
        <b>Notifications</b>
        <span class="sp"></span>
        <button v-if="unread" type="button" class="nbAll" @click="readAll">Tout marquer comme lu</button>
        <button type="button" class="nbClose" title="Fermer" aria-label="Fermer" @click="open = false">✕</button>
      </div>
      <div v-if="!sections.length" class="nbEmpty"><AppIcon name="check" :size="18" />Aucune notification : tout est à jour.</div>
      <section v-for="s in sections" :key="s.key" class="nbSec">
        <h4>{{ s.title }}</h4>
        <div v-for="it in s.items" :key="it.key" class="nbRow" :class="[it.lv || 'info', { unread: it.unread }]" role="button" tabindex="0" @click="go(it)" @keydown.enter="go(it)">
          <span class="nbIc" aria-hidden="true"><AppIcon :name="it.icon || 'info'" :size="15" /></span>
          <span class="nbTxt">
            <span class="nbTitle">{{ it.label }}<i v-if="it.unread" class="nbDot" title="Non lue"></i></span>
            <small v-if="it.sub" class="nbBody">{{ it.sub }}</small>
            <small v-if="it.at" class="nbAt">{{ ago(it.at) }}</small>
          </span>
          <button v-if="it.sig" type="button" class="nbX" :title="'Masquer : ' + it.label" @click.stop="hide(it)">✕</button>
          <b v-if="it.count" class="nbCount">{{ it.count }}</b>
        </div>
      </section>
    </div>
  </div>
</template>

<script setup>
// Cloche de la barre du haut, au format du modèle : sections GARDES, ANNONCES, COURRIER, MESSAGES, PERSONNEL,
// CONTRÔLES DE STOCK, AUDIT FINANCIER, STOCK, puis les notifications du serveur (prix modifié, vente sans
// prescripteur, tiroir ouvert...). Un ✕ masque une alerte jusqu'à ce que son contenu change.
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import { useRouter } from 'vue-router';
import AppIcon from './AppIcon.vue';
import { api, java } from '../api.js';
import { useUi } from '../stores/ui.js';
import { useOffline } from '../stores/offline.js';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useChat } from '../stores/chat.js';
import { fmtDate, num, daysUntil } from '../utils/format.js';

/** Notifications du serveur : icône, gravité (bad / warn / info) et rubrique, par type de message. */
const TYPE = {
  RX_NO_PRESCRIBER: ['rx', 'bad', 'Caisse'], WATCHED_SALE: ['eye', 'warn', 'Caisse'], OUT_OF_STOCK_SALE: ['box', 'warn', 'Caisse'], RX_SELF_CHECKED: ['rx', 'warn', 'Caisse'], PRICE_OVERRIDE: ['tag', 'warn', 'Caisse'], DISCOUNT_GRANTED: ['tag', 'warn', 'Caisse'],
  SALE_CANCELLED: ['x', 'bad', 'Caisse'], SALE_CORRECTED: ['edit', 'warn', 'Caisse'], DRAWER_OPENED: ['drawer', 'warn', 'Caisse'], CASH_GAP: ['alert', 'bad', 'Caisse'],
  CASH_SESSION_OPENED: ['play', 'info', 'Caisse'], CASH_SESSION_CLOSED: ['lock', 'info', 'Caisse'], SHOP_ORDER: ['store', 'info', 'Boutique en ligne'],
  STOCK_CONTROL_GAP: ['alert', 'bad', 'Stock'], STOCK_ALERT: ['box', 'warn', 'Stock'], DELIVERY_CORRECTED: ['truck', 'warn', 'Achats'],
  MONTHLY_STATEMENT: ['chart', 'info', 'Finances'], IMPORT_FINISHED: ['upload', 'info', 'Système'], SYNC_CONFLICT: ['refresh', 'warn', 'Système'],
  STAFF_REQUEST: ['users', 'warn', 'Personnel'], STAFF_REQUEST_REPLY: ['chat', 'info', 'Personnel'], LEAVE_REQUEST: ['calendar', 'warn', 'Personnel'],
  LEAVE_DECISION: ['calendar', 'info', 'Personnel'], SCHEDULE_UPDATED: ['calendar', 'info', 'Personnel'], PAYSLIP_PUBLISHED: ['wallet', 'info', 'Personnel'],
  SERVICE_NOTE: ['mail', 'info', 'Personnel'], ATTENDANCE_OUT_OF_ZONE: ['clock', 'warn', 'Personnel'],
  NEW_DEVICE_LOGIN: ['shield', 'warn', 'Sécurité'], PASSWORD_RESET: ['lock', 'info', 'Sécurité'], USER_CREATED: ['user', 'info', 'Sécurité'],
  ANNOUNCEMENT: ['info', 'info', 'Annonces']
};
const typeOf = (t) => TYPE[t] || ['bell', 'info', 'Autres notifications'];
function ago(at) {
  const d = new Date(at);
  if (Number.isNaN(d.getTime())) return fmtDate(at);
  const s = Math.round((Date.now() - d.getTime()) / 1000);
  if (s < 60) return 'à l\'instant';
  if (s < 3600) return 'il y a ' + Math.round(s / 60) + ' min';
  if (s < 86400) return 'il y a ' + Math.round(s / 3600) + ' h';
  return fmtDate(at);
}

const router = useRouter();
const ui = useUi();
const off = useOffline();
const session = useSession();
const pos = usePos();
const chat = useChat();
const root = ref(null);
const open = ref(false);
const list = ref([]);
const unread = ref(0);
const extra = ref({});
const hidden = ref(loadHidden());
let timer = null;
let slowTimer = null;
let lastTop = null;

function loadHidden() { try { return JSON.parse(localStorage.getItem('igs-bell-hide') || '{}'); } catch (e) { return {}; } }
function hide(it) {
  hidden.value = { ...hidden.value, [it.key]: it.sig };
  try { localStorage.setItem('igs-bell-hide', JSON.stringify(hidden.value)); } catch (e) { /* stockage indisponible */ }
}
const visible = (it) => !it.sig || hidden.value[it.key] !== it.sig;

async function load() {
  if (!off.online) return;
  try {
    const r = await api.get('/notifications/list');
    const top = r.rows.find((n) => !n.read);
    // nouvelle notification depuis le dernier relevé : message discret
    if (lastTop !== null && top && top.id !== lastTop && r.unread > unread.value) ui.toast(top.title);
    lastTop = top ? top.id : '';
    list.value = r.rows;
    unread.value = r.unread;
  } catch (e) { /* notifications indisponibles */ }
}

/** Sources plus lourdes (toutes les 5 minutes) : chacune n'est lue que si l'utilisateur a le module. */
async function loadSlow() {
  if (!off.online) return;
  const safe = (p) => p.catch(() => null);
  const month = new Date().toISOString().slice(0, 7);
  const [duty, mail, hr, stock, audit] = await Promise.all([
    session.has('help') && !session.off('duties') ? safe(api.get('/duties/upcoming')) : null,
    session.has('mailreg') ? safe(java.get('/mail-register')) : null,
    session.has('hrspace') ? safe(api.get('/hr/alerts')) : null,
    session.has('inventory') ? safe(java.get('/stock/shelf-reserve/summary')) : null,
    session.has('finaudit') ? safe(java.get('/financial-audit', { month })) : null
  ]);
  extra.value = { duty, mail, hr, stock, audit };
}

const sections = computed(() => {
  const out = [];
  const add = (key, title, items) => { const v = items.filter(Boolean).filter(visible); if (v.length) out.push({ key, title, items: v }); };
  const x = extra.value;
  if (x.duty && x.duty.soon) {
    add('duty', 'Gardes', x.duty.soon.map((d) => ({
      key: 'duty-' + d.DutyID, sig: d.DutyID + (d.SharedAt ? '-s' : ''), to: { path: '/duties', query: { duty: d.DutyID } }, icon: 'calendar', lv: d.SharedAt ? 'info' : 'warn',
      label: (d.daysLeft === 0 ? 'Garde aujourd\'hui' : d.daysLeft === 1 ? 'Garde demain' : 'Garde dans ' + d.daysLeft + ' jours') + ' · ' + d.Kind,
      sub: 'À partir du ' + String(d.DateFrom).split('-').reverse().join('/') + (d.SharedAt ? '' : ' · pensez à publier l\'affiche')
    })));
  }
  if (Array.isArray(x.mail)) {
    const open2 = x.mail.filter((m) => ['OPEN', 'IN_PROGRESS'].includes(m.status));
    const late = open2.filter((m) => m.late).length;
    const mine = open2.filter((m) => m.assignedTo && m.assignedTo === session.user.id).length;
    add('mail', 'Courrier', [
      late && { key: 'mail-late', sig: 'n' + late, count: late, label: 'Courriers en retard', to: '/mail-register', icon: 'mail', lv: 'bad' },
      mine && { key: 'mail-mine', sig: 'n' + mine, count: mine, label: 'Courriers à traiter pour vous', to: '/mail-register', icon: 'mail', lv: 'warn' }
    ]);
  }
  if (session.has('messages') && chat.unread) add('msg', 'Messages', [{ key: 'msg', count: chat.unread, label: 'Messages non lus', to: '/messages', icon: 'chat', lv: 'warn' }]);
  if (x.hr && x.hr.rows) add('hr', 'Personnel', x.hr.rows.map((b, i) => ({ key: 'hr-' + i + '-' + b.to, sig: b.label, label: b.label, to: b.to, icon: 'users', lv: 'warn' })));
  if (x.stock && (x.stock.openGaps || x.stock.toRestock)) {
    add('ctl', 'Contrôles de stock', [
      x.stock.openGaps && { key: 'gaps', sig: 'n' + x.stock.openGaps, count: x.stock.openGaps, label: 'Écarts de stock signalés par la caisse', sub: 'Quantité comptée différente du stock du logiciel', to: '/inventory', icon: 'alert', lv: 'bad' },
      x.stock.toRestock && { key: 'restock', sig: 'n' + x.stock.toRestock, count: x.stock.toRestock, label: 'Produits à réassortir au rayon', to: '/inventory', icon: 'truck', lv: 'warn' }
    ]);
  }
  if (x.audit && x.audit.bySeverity && x.audit.bySeverity.bad) {
    const n = x.audit.bySeverity.bad;
    add('audit', 'Audit financier', [{ key: 'audit-' + x.audit.month, sig: 'n' + n, count: n, label: 'Anomalies critiques ce mois', to: '/financial-audit', icon: 'alert', lv: 'bad' }]);
  }
  if (session.has('inventory') && pos.products.length) {
    const tracked = pos.products.filter((p) => p.StockTracking === 'YES' && p.Status === 'Active');
    const lotsDays = (p) => (p.Lots || []).filter((l) => num(l.Qty) > 0).map((l) => daysUntil(l.ExpiryDate)).filter((d) => d !== null);
    const expired = tracked.filter((p) => lotsDays(p).some((d) => d < 0)).length;
    const low = tracked.filter((p) => num(p.ReorderLevel) > 0 && num(p.CurrentStock) <= num(p.ReorderLevel)).length;
    const soon = tracked.filter((p) => lotsDays(p).some((d) => d >= 0 && d <= 90)).length;
    add('stock', 'Stock', [
      expired && { key: 'st-exp', sig: 'n' + expired, count: expired, label: 'Produits avec lots périmés en stock', to: { path: '/inventory', query: { f: 'expired' } }, icon: 'alert', lv: 'bad' },
      low && { key: 'st-low', sig: 'n' + low, count: low, label: 'Produits sous le seuil (stock bas)', to: { path: '/inventory', query: { f: 'alert' } }, icon: 'box', lv: 'warn' },
      soon && { key: 'st-90', sig: 'n' + soon, count: soon, label: 'Péremption dans les 90 jours', to: { path: '/inventory', query: { f: 'exp90' } }, icon: 'calendar', lv: 'info' }
    ]);
  }
  // notifications du serveur, rangées par rubrique (caisse, stock, achats…), non lues d'abord
  const groups = new Map();
  [...list.value.slice(0, 30)].sort((a, b) => (a.read === b.read ? 0 : a.read ? 1 : -1)).forEach((n) => {
    const [icon, lv, title] = typeOf(n.type);
    if (!groups.has(title)) groups.set(title, []);
    groups.get(title).push({ key: 'n-' + n.id, notif: n, unread: !n.read, label: n.title, sub: n.body, at: n.at, icon, lv: n.read && lv === 'bad' ? 'warn' : lv });
  });
  groups.forEach((items, title) => add('n-' + title, title, items));
  return out;
});
const badge = computed(() => unread.value + sections.value.filter((s) => !s.key.startsWith('n-') && s.key !== 'msg').reduce((a, s) => a + s.items.length, 0));
const urgent = computed(() => sections.value.some((s) => s.items.some((it) => it.lv === 'bad' && (!it.notif || it.unread))));

function toggle() { open.value = !open.value; if (open.value) { load(); if (!pos.products.length && session.has('inventory')) pos.ensureCatalog().catch(() => {}); } }

/** Lien du serveur → écran du poste. */
function target(link) {
  if (!link) return null;
  if (link.startsWith('/caisse/sessions')) return '/shifts';
  const [p, hash] = link.split('#');
  const r = router.resolve(p);
  return r.matched.length ? { path: p, hash: hash ? '#' + hash : '' } : null;
}

async function go(it) {
  open.value = false;
  if (it.notif) {
    const n = it.notif;
    if (!n.read) {
      n.read = true;
      unread.value = Math.max(0, unread.value - 1);
      api.post('/notifications/' + encodeURIComponent(n.id) + '/read').catch(() => {});
    }
    const to = target(n.link);
    if (to) router.push(to);
    return;
  }
  if (it.to) router.push(it.to);
}

async function readAll() {
  try { await api.post('/notifications/read-all'); list.value.forEach((n) => { n.read = true; }); unread.value = 0; } catch (e) { ui.error(e); }
}

const onDoc = (e) => { if (open.value && root.value && !root.value.contains(e.target)) open.value = false; };
const onKey = (e) => { if (e.key === 'Escape' && open.value) open.value = false; };
onMounted(() => {
  load();
  setTimeout(loadSlow, 3000);
  timer = setInterval(load, 60000);
  slowTimer = setInterval(loadSlow, 300000);
  document.addEventListener('mousedown', onDoc);
  document.addEventListener('keydown', onKey);
});
onBeforeUnmount(() => {
  clearInterval(timer);
  clearInterval(slowTimer);
  document.removeEventListener('mousedown', onDoc);
  document.removeEventListener('keydown', onKey);
});
</script>

<style scoped>
/* Format du modèle : rubriques en petites capitales, une ligne par alerte avec pastille d'icône colorée selon la
   gravité (rouge = à traiter, orange = à surveiller, bleu = information), compteur à droite. */
.nbWrap { position: relative; }
.bell { position: relative; }
.bellN { position: absolute; top: 1px; right: 1px; background: #e0a100; color: #fff; font-size: 9.5px; font-weight: 800; min-width: 16px; height: 16px; line-height: 16px; padding: 0 4px; border-radius: 99px; text-align: center; }
.bellN.urgent { background: var(--danger, #d64545); }
.nbMenu { position: absolute; right: 0; top: calc(100% + 8px); z-index: 500; width: 360px; max-width: 92vw; max-height: 72vh; overflow: auto; background: var(--card, #fff); color: var(--ink); border: 1px solid var(--line); border-radius: 14px; box-shadow: 0 14px 40px rgba(0, 0, 0, .18); padding: 8px; }
.nbHead { display: flex; align-items: center; gap: 8px; padding: 4px 6px 8px; border-bottom: 1px solid var(--line); }
.nbHead b { font-size: 14px; }
.nbHead .sp { flex: 1; }
.nbAll { border: none; background: none; color: var(--brand); font: inherit; font-size: 11.5px; font-weight: 700; cursor: pointer; text-decoration: underline; padding: 2px 4px; }
.nbClose { border: 1px solid var(--line); background: none; color: var(--muted); border-radius: 8px; width: 26px; height: 26px; cursor: pointer; font-size: 12px; }
.nbClose:hover { color: var(--ink); background: var(--softer); }
.nbEmpty { display: flex; align-items: center; gap: 8px; color: var(--muted); font-size: 13px; padding: 14px 8px; }
.nbSec h4 { margin: 0; padding: 9px 8px 3px; font-size: 10.5px; font-weight: 800; letter-spacing: .06em; color: var(--muted); text-transform: uppercase; }
.nbRow { display: flex; align-items: center; gap: 9px; padding: 7px 8px; border-radius: 9px; color: var(--ink); font-size: 13px; cursor: pointer; outline: none; }
.nbRow:hover, .nbRow:focus-visible { background: var(--softer); }
.nbIc { width: 26px; height: 26px; border-radius: 8px; display: grid; place-items: center; flex: none; background: rgba(40, 120, 200, .12); color: #2878c8; }
.nbRow.warn .nbIc { background: rgba(224, 161, 0, .14); color: #b98500; }
.nbRow.bad .nbIc { background: rgba(214, 69, 69, .12); color: var(--danger, #d64545); }
.nbTxt { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.nbTitle { display: flex; align-items: center; gap: 6px; line-height: 1.3; }
.nbRow.unread .nbTitle { font-weight: 700; }
.nbDot { width: 7px; height: 7px; border-radius: 50%; background: var(--danger, #d64545); flex: none; }
.nbBody { display: block; color: var(--muted); font-size: 11.5px; line-height: 1.35; overflow: hidden; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; }
.nbAt { color: var(--muted); font-size: 10.5px; margin-top: 1px; }
.nbX { border: none; background: none; color: var(--muted); cursor: pointer; padding: 2px 4px; font-size: 12px; }
.nbX:hover { color: var(--danger, #d64545); }
.nbCount { font-size: 12px; min-width: 22px; text-align: center; border-radius: 99px; padding: 1px 7px; background: var(--softer); color: var(--ink); }
.nbRow.bad .nbCount { background: var(--danger, #d64545); color: #fff; }
/* téléphone et tablette : la cloche n'est pas au bord de l'écran, le menu se cale sur le bord droit de la fenêtre */
@media (max-width: 900px) {
  .nbMenu { position: fixed; top: 64px; right: 8px; left: auto; width: min(380px, calc(100vw - 16px)); max-width: none; max-height: calc(100dvh - 64px - 84px); }
}
</style>
