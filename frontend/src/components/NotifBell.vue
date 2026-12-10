<template>
  <div ref="root" class="nbWrap">
    <button type="button" class="tbBtn bell" :aria-label="'Notifications' + (badge ? ' : ' + badge + ' à voir' : '')" :aria-expanded="open ? 'true' : 'false'" aria-controls="nb-menu" title="Notifications" @click="toggle">
      <AppIcon name="bell" /><span v-if="badge" class="bellN">{{ badge > 99 ? '99+' : badge }}</span>
    </button>
    <div v-if="open" id="nb-menu" class="nbMenu" role="region" aria-label="Notifications">
      <div class="nbHead">
        <span>Notifications</span>
        <button v-if="unread" type="button" class="nbAll" @click="readAll">Tout marquer comme lu</button>
      </div>
      <p v-if="!sections.length" class="nbEmpty">Rien à signaler pour le moment.</p>
      <section v-for="s in sections" :key="s.key" class="nbSec">
        <h4>{{ s.title }}</h4>
        <ul class="nbList">
          <li v-for="it in s.items" :key="it.key" class="nbLi">
            <button type="button" class="nbItem" :class="{ unread: it.unread }" @click="go(it)">
              <span class="nbTitle"><span v-if="it.unread" class="nbDot" aria-hidden="true"></span>{{ it.label }}</span>
              <span v-if="it.sub" class="nbBody">{{ it.sub }}</span>
              <span v-if="it.at" class="nbAt">{{ fmtDate(it.at) }}</span>
            </button>
            <span v-if="it.count" class="nbCount">{{ it.count }}</span>
            <button v-if="it.sig" type="button" class="nbX" :title="'Masquer : ' + it.label" @click.stop="hide(it)">✕</button>
          </li>
        </ul>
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
      key: 'duty-' + d.DutyID, sig: d.DutyID + (d.SharedAt ? '-s' : ''), to: { path: '/duties', query: { duty: d.DutyID } },
      label: (d.daysLeft === 0 ? 'Garde aujourd\'hui' : d.daysLeft === 1 ? 'Garde demain' : 'Garde dans ' + d.daysLeft + ' jours') + ' · ' + d.Kind,
      sub: 'À partir du ' + String(d.DateFrom).split('-').reverse().join('/') + (d.SharedAt ? '' : ' · pensez à publier l\'affiche')
    })));
  }
  if (Array.isArray(x.mail)) {
    const open2 = x.mail.filter((m) => ['OPEN', 'IN_PROGRESS'].includes(m.status));
    const late = open2.filter((m) => m.late).length;
    const mine = open2.filter((m) => m.assignedTo && m.assignedTo === session.user.id).length;
    add('mail', 'Courrier', [
      late && { key: 'mail-late', sig: 'n' + late, count: late, label: 'Courriers en retard', to: '/mail-register' },
      mine && { key: 'mail-mine', sig: 'n' + mine, count: mine, label: 'Courriers à traiter pour vous', to: '/mail-register' }
    ]);
  }
  if (session.has('messages') && chat.unread) add('msg', 'Messages', [{ key: 'msg', count: chat.unread, label: 'Messages non lus', to: '/messages' }]);
  if (x.hr && x.hr.rows) add('hr', 'Personnel', x.hr.rows.map((b, i) => ({ key: 'hr-' + i + '-' + b.to, sig: b.label, label: b.label, to: b.to })));
  if (x.stock && (x.stock.openGaps || x.stock.toRestock)) {
    add('ctl', 'Contrôles de stock', [
      x.stock.openGaps && { key: 'gaps', sig: 'n' + x.stock.openGaps, count: x.stock.openGaps, label: 'Écarts de stock signalés par la caisse', to: '/inventory' },
      x.stock.toRestock && { key: 'restock', sig: 'n' + x.stock.toRestock, count: x.stock.toRestock, label: 'Produits à réassortir au rayon', to: '/inventory' }
    ]);
  }
  if (x.audit && x.audit.bySeverity && x.audit.bySeverity.bad) {
    const n = x.audit.bySeverity.bad;
    add('audit', 'Audit financier', [{ key: 'audit-' + x.audit.month, sig: 'n' + n, count: n, label: 'Anomalies critiques ce mois', to: '/financial-audit' }]);
  }
  if (session.has('inventory') && pos.products.length) {
    const tracked = pos.products.filter((p) => p.StockTracking === 'YES' && p.Status === 'Active');
    const lotsDays = (p) => (p.Lots || []).filter((l) => num(l.Qty) > 0).map((l) => daysUntil(l.ExpiryDate)).filter((d) => d !== null);
    const expired = tracked.filter((p) => lotsDays(p).some((d) => d < 0)).length;
    const low = tracked.filter((p) => num(p.ReorderLevel) > 0 && num(p.CurrentStock) <= num(p.ReorderLevel)).length;
    const soon = tracked.filter((p) => lotsDays(p).some((d) => d >= 0 && d <= 90)).length;
    add('stock', 'Stock', [
      expired && { key: 'st-exp', sig: 'n' + expired, count: expired, label: 'Produits avec lots périmés en stock', to: { path: '/inventory', query: { f: 'expired' } } },
      low && { key: 'st-low', sig: 'n' + low, count: low, label: 'Produits sous le seuil (stock bas)', to: { path: '/inventory', query: { f: 'alert' } } },
      soon && { key: 'st-90', sig: 'n' + soon, count: soon, label: 'Péremption dans les 90 jours', to: { path: '/inventory', query: { f: 'exp90' } } }
    ]);
  }
  if (list.value.length) {
    add('notif', 'Notifications', list.value.slice(0, 30).map((n) => ({ key: 'n-' + n.id, notif: n, unread: !n.read, label: n.title, sub: n.body, at: n.at })));
  }
  return out;
});
const badge = computed(() => unread.value + sections.value.filter((s) => s.key !== 'notif' && s.key !== 'msg').reduce((a, s) => a + s.items.length, 0));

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
.nbWrap { position: relative; }
.bell { position: relative; }
.bellN { position: absolute; top: 2px; right: 2px; background: var(--danger); color: #fff; font-size: 9.5px; font-weight: 800; min-width: 16px; height: 16px; padding: 0 3px; border-radius: 99px; display: flex; align-items: center; justify-content: center; }
.nbMenu { position: absolute; right: 0; top: 44px; z-index: 45; width: min(390px, 94vw); max-height: 76vh; overflow: auto; background: var(--card); color: var(--ink); border: 1px solid var(--line); border-radius: 14px; box-shadow: 0 14px 30px rgba(0, 0, 0, .18); padding: 6px 8px 10px; }
.nbHead { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 6px 6px 2px; font-size: 14px; font-weight: 800; }
.nbAll { border: none; background: none; color: var(--brand); font: inherit; font-size: 11px; font-weight: 700; cursor: pointer; text-decoration: underline; }
.nbEmpty { margin: 8px; color: var(--muted); font-size: 13px; }
.nbSec h4 { margin: 10px 6px 4px; font-size: 10.5px; letter-spacing: .06em; color: var(--muted); text-transform: uppercase; }
.nbList { list-style: none; margin: 0; padding: 0; display: grid; gap: 3px; }
.nbLi { display: flex; align-items: center; gap: 4px; border: 1px solid var(--line); border-radius: 10px; background: var(--softer); padding-right: 6px; }
.nbItem { flex: 1; min-width: 0; display: grid; gap: 2px; text-align: left; padding: 8px 9px; border: none; border-radius: 10px; background: none; color: var(--ink); font: inherit; cursor: pointer; }
.nbItem:hover, .nbItem:focus-visible { background: var(--card); }
.nbItem.unread .nbTitle { color: var(--ink); }
.nbTitle { display: flex; align-items: center; gap: 6px; font-size: 13px; font-weight: 700; }
.nbDot { width: 8px; height: 8px; border-radius: 50%; background: var(--danger); flex: none; }
.nbBody { font-size: 12px; color: var(--muted); line-height: 1.35; }
.nbAt { font-size: 11px; color: var(--muted); }
.nbCount { min-width: 22px; height: 22px; padding: 0 6px; border-radius: 99px; background: var(--danger); color: #fff; font-size: 11px; font-weight: 800; display: flex; align-items: center; justify-content: center; }
.nbX { border: none; background: none; color: var(--muted); cursor: pointer; font-size: 12px; padding: 4px; }
.nbX:hover { color: var(--danger); }
</style>
