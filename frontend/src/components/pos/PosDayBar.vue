<template>
  <div ref="root" class="dayBar">
    <!-- caisse en cours de la pharmacie (ouverte par soi ou par un collègue) : ouverture et clôture sans quitter la page de vente -->
    <div v-if="session.permissions.canCash !== false" class="shiftBox" :class="{ on: !!pos.openShift }">
      <span class="dot" aria-hidden="true"></span>
      <span class="sTxt" :title="pos.openShift ? 'Vos ventes s\'ajoutent à cette caisse, à votre nom' : ''">
        <template v-if="pos.openShift">Caisse en cours {{ pos.openShift.ShiftID }} <small>ouverte par {{ pos.shiftMine ? 'vous' : pos.openShift.Username || 'un collègue' }} {{ since }}</small></template>
        <template v-else>Caisse fermée</template>
      </span>
      <template v-if="session.canWrite('shifts')">
        <button v-if="pos.canCloseShift" class="btn secondary sm" @click="$emit('close-shift')"><AppIcon name="check" :size="13" />Clôturer</button>
        <button v-else-if="!pos.openShift" class="btn primary sm" @click="$emit('open-shift')"><AppIcon name="play" :size="13" />Ouvrir la caisse</button>
      </template>
    </div>

    <!-- chiffres du jour (profils qui voient le chiffre d'affaires) -->
    <template v-if="canSee">
      <button v-for="c in chips" :key="c.key" type="button" class="stat" :aria-expanded="open ? 'true' : 'false'" aria-controls="dayPanel" :aria-label="c.label + ' : ' + c.value + (c.sub ? ', ' + c.sub : '') + (c.trend ? ', ' + c.trend + ' par rapport à la veille' : '') + ' (afficher le détail du jour)'" title="Activité du jour : cliquer pour le détail" @click="toggle">
        <span class="sLbl">{{ c.label }}</span>
        <span class="sVal">{{ c.value }}<small v-if="c.sub">{{ c.sub }}</small><small v-if="c.trend" :class="c.trendCls">{{ c.trend }}</small></span>
      </button>
      <button type="button" class="btn ghost sm moreBtn" :aria-expanded="open ? 'true' : 'false'" aria-controls="dayPanel" @click="toggle">
        {{ open ? 'Réduire' : 'Détails' }}<AppIcon name="chevd" :size="13" :style="{ transform: open ? 'rotate(180deg)' : '' }" />
      </button>
    </template>

    <!-- l'actualisation du catalogue se fait avec le bouton de la barre du haut -->
    <span class="spacer"></span>
    <span class="meta xwideOnly">Catalogue actualisé : <b>{{ pos.refreshedAt ? fmtDate(pos.refreshedAt) : '-' }}</b></span>

    <!-- détail : se superpose aux produits sans décaler la page -->
    <section v-if="open && canSee" id="dayPanel" class="dayPanel" role="region" aria-label="Activité du jour">
      <div class="pHead">
        <h4><AppIcon name="chart" :size="15" />{{ scopeTitle }} <small>{{ todayLabel }}</small></h4>
        <button class="btn ghost sm iconOnly" title="Fermer" aria-label="Fermer le détail" @click="open = false"><AppIcon name="x" :size="14" /></button>
      </div>
      <!-- titulaire : la journée d'abord, puis chaque équipe ; chaque caisse se choisit en dessous -->
      <div v-if="base && base.fullView" class="dTabs" role="tablist" aria-label="Période affichée">
        <button v-for="t in TABS" :key="t.code" type="button" role="tab" class="tab" :class="{ on: sel.team === t.code && !sel.sessionId }"
          :aria-selected="sel.team === t.code && !sel.sessionId ? 'true' : 'false'" @click="select(t.code, '')">
          {{ t.label }}<small v-if="t.code">{{ m(base.teams[t.code] || 0) }}</small><small v-else>{{ m(base.kpis.sales) }}</small>
        </button>
      </div>
      <div v-if="base && shownSessions.length && (base.fullView || shownSessions.length > 1)" class="sess" aria-label="Sessions de caisse">
        <span class="sessL">{{ base.fullView ? 'Caisses' : 'Caisses du jour' }}</span>
        <button v-for="s in shownSessions" :key="s.id" type="button" class="sChip" :class="{ on: activeSession === s.id, live: s.open }"
          :aria-pressed="activeSession === s.id ? 'true' : 'false'" :title="'Session ' + s.number + ' · ' + s.teamLabel + ' · ' + s.cashier + ' · ouverte ' + hhmm(s.openedAt) + (s.closedAt ? ', clôturée ' + hhmm(s.closedAt) : ', en cours')"
          @click="select(base.fullView ? sel.team : '', activeSession === s.id && base.fullView ? '' : s.id)">
          <span class="dot" aria-hidden="true"></span><b>{{ s.number }}</b> {{ s.cashier }}<small>{{ s.teamLabel }} · {{ hhmm(s.openedAt) }}{{ s.closedAt ? '–' + hhmm(s.closedAt) : '' }} · {{ m(s.revenue) }}</small>
        </button>
      </div>
      <p v-if="base && !base.fullView && !base.sessionId" class="fHint">Aucune caisse en cours : les chiffres s'affichent dès l'ouverture de la caisse.</p>
      <p v-if="error" class="fHint" style="color:var(--danger)">{{ error }}</p>
      <div v-if="!d || switching" class="skel" style="height:150px"></div>
      <template v-else>
        <div class="kGrid">
          <div v-for="k in kpis" :key="k.label" class="k">
            <span class="kL">{{ k.label }}</span><b class="kV">{{ k.value }}</b><span v-if="k.sub" class="kS">{{ k.sub }}</span>
          </div>
        </div>
        <div class="cols">
          <div>
            <h5>Modes de paiement</h5>
            <p v-if="!d.payments.length" class="fHint">Aucun encaissement {{ d.scope === 'DAY' ? 'aujourd\'hui' : 'sur cette période' }}.</p>
            <div v-for="p in d.payments" :key="p.label" class="bar">
              <div class="bTop"><span>{{ p.label }}</span><b>{{ m(p.value) }} <small>{{ pct(p.value) }}</small></b></div>
              <div class="bTrack" aria-hidden="true"><div class="bFill" :style="{ width: Math.max(2, share(p.value)) + '%' }"></div></div>
              <small v-if="p.refunded" class="bSub">encaissé {{ m(p.received) }} · remboursé {{ m(p.refunded) }}</small>
            </div>
            <div v-if="d.payments.length > 1" class="bTot"><span>Total net</span><b>{{ m(payTotal) }}</b></div>
          </div>
          <div>
            <h5>Dernières ventes</h5>
            <p v-if="!d.recent.length" class="fHint">Aucune vente {{ d.scope === 'DAY' ? 'aujourd\'hui' : 'sur cette période' }}.</p>
            <table v-else class="recent">
              <caption class="sr">Dernières ventes</caption>
              <thead><tr><th scope="col">Heure</th><th scope="col">Facture</th><th scope="col" class="num">Montant</th><th scope="col">Statut</th><th scope="col" class="act">Action</th></tr></thead>
              <tbody>
                <template v-for="b in d.recent" :key="b.BillID">
                  <tr :class="{ opened: rowOpen[b.BillID] }">
                    <td>{{ hhmm(b.DateTime) }}</td>
                    <td><b>{{ b.BillNo }}</b><small>{{ [b.Cashier, b.CustomerName !== 'Client de passage' ? b.CustomerName : ''].filter(Boolean).join(' · ') }}</small></td>
                    <td class="num">{{ m(b.GrandTotal) }}<small>{{ b.PaymentDetail || b.PaymentMode }}</small></td>
                    <td><StatusPill :status="b.Status" /></td>
                    <td class="act">
                      <button type="button" class="aBtn" :aria-expanded="rowOpen[b.BillID] ? 'true' : 'false'" :aria-controls="'pl-' + b.BillID" :aria-label="(rowOpen[b.BillID] ? 'Masquer' : 'Voir') + ' les ' + b.Lines.length + ' produit(s) de ' + b.BillNo" :title="rowOpen[b.BillID] ? 'Masquer les produits' : 'Produits vendus'" @click="toggleRow(b)"><AppIcon name="list" :size="13" /><span class="aN">{{ b.Lines.length }}</span></button>
                      <button type="button" class="aBtn" :aria-label="'Détail de ' + b.BillNo + ' : articles, paiements, reçu ou facture'" title="Détail · reçu · facture" @click="viewId = b.BillID"><AppIcon name="eye" :size="13" /></button>
                      <button type="button" class="aBtn" :aria-label="'Imprimer le reçu de ' + b.BillNo" title="Imprimer le reçu" :disabled="printing === b.BillID" @click="printBill(b)"><AppIcon name="print" :size="13" /></button>
                    </td>
                  </tr>
                  <tr v-if="rowOpen[b.BillID]" :id="'pl-' + b.BillID" class="sub">
                    <td colspan="5">
                      <ul class="pList" :aria-label="'Produits vendus, ' + b.BillNo">
                        <li v-for="(it, i) in b.Lines" :key="i" :class="{ back: it.returned && it.returned >= it.qty }">
                          <span class="pn">{{ it.name }}<em v-if="it.edited" class="pe">prix modifié</em></span>
                          <span class="pq">×{{ fmtNum(it.qty) }}{{ it.unit ? ' ' + it.unit : '' }}</span>
                          <span class="pt">{{ m(it.total) }}</span>
                          <small v-if="it.returned" class="ret">{{ it.returned >= it.qty ? 'retourné' : fmtNum(it.returned) + ' retourné(s)' }}</small>
                        </li>
                      </ul>
                    </td>
                  </tr>
                </template>
              </tbody>
            </table>
          </div>
        </div>
      </template>
      <div class="pFoot">
        <span class="fHint" style="margin:0">{{ d ? 'Mis à jour à ' + hhmm(d.refreshedAt) : '' }}</span>
        <button class="btn ghost sm" :disabled="loading" @click="refresh()"><AppIcon name="refresh" :size="13" />Actualiser</button>
        <button v-if="session.has('dashboard')" class="btn primary sm" @click="$router.push('/dashboard')"><AppIcon name="dash" :size="13" />Voir le tableau de bord</button>
      </div>
    </section>
    <BillViewModal v-if="viewId" :bill-id="viewId" @close="viewId = ''" />
  </div>
</template>

<script setup>
// Page de vente : état de la caisse (ouvrir / clôturer) et chiffres du jour en petits encarts dépliables.
import { ref, reactive, computed, onMounted, onBeforeUnmount } from 'vue';
import AppIcon from '../AppIcon.vue';
import StatusPill from '../StatusPill.vue';
import BillViewModal from '../BillViewModal.vue';
import { useUi } from '../../stores/ui.js';
import { printReceipt } from '../../utils/print.js';
import { usePos } from '../../stores/pos.js';
import { useSession } from '../../stores/session.js';
import { useOffline } from '../../stores/offline.js';
import { api } from '../../api.js';
import { money, fmtNum, fmtDate, todayStr } from '../../utils/format.js';

defineEmits(['open-shift', 'close-shift']);
const pos = usePos();
const session = useSession();
const off = useOffline();
const m = (v) => money(v, session.settings);
const root = ref(null);
const open = ref(false);
// base : vue par défaut (journée pour le titulaire, sa caisse pour un vendeur), qui alimente aussi les encarts ;
// view : équipe ou caisse choisie dans le détail
const base = ref(null);
const view = ref(null);
const sel = reactive({ team: '', sessionId: '' });
const switching = ref(false);
const d = computed(() => (sel.team || sel.sessionId ? view.value : base.value));
const TABS = [{ code: '', label: 'Journée' }, { code: 'MATIN', label: 'Matin' }, { code: 'SOIR', label: 'Soir' }, { code: 'GARDE', label: 'Garde' }];
const TEAM_NAMES = { MATIN: 'Matin', SOIR: 'Soir', GARDE: 'Garde' };
const activeSession = computed(() => sel.sessionId || (base.value && !base.value.fullView ? base.value.sessionId : ''));
const shownSessions = computed(() => {
  const all = (base.value && base.value.sessions) || [];
  return sel.team ? all.filter((s) => s.team === sel.team) : all;
});
const scopeTitle = computed(() => {
  const x = d.value || base.value;
  if (!x) return 'Activité du jour';
  if (x.scope === 'SESSION') return 'Caisse ' + (x.sessionNumber || '') + (x.teamLabel ? ' · ' + x.teamLabel : '');
  if (x.scope === 'TEAM') return 'Équipe ' + (TEAM_NAMES[x.team] || x.teamLabel || '');
  return 'Activité du jour';
});
async function select(team, sessionId) {
  sel.team = team || '';
  sel.sessionId = sessionId || '';
  if (!sel.team && !sel.sessionId) return;
  switching.value = true;
  try {
    view.value = await api.get('/dashboard/activity', { team: sel.team, sessionId: sel.sessionId });
    error.value = '';
  } catch (e) {
    error.value = (e && e.message) || 'Chiffres indisponibles.';
  } finally { switching.value = false; }
}
const error = ref('');
const loading = ref(false);
let timer = null;
let lastLoad = 0;
const ui = useUi();
// dernières ventes : produits dépliés sur la ligne, fiche complète (reçu, facture, paiements) et impression rapide
const rowOpen = ref({});
const viewId = ref('');
const printing = ref('');
const toggleRow = (b) => { rowOpen.value = { ...rowOpen.value, [b.BillID]: !rowOpen.value[b.BillID] }; };
async function printBill(b) {
  printing.value = b.BillID;
  try {
    const r = await api.get('/bills/' + encodeURIComponent(b.BillID));
    const st = session.settings;
    printReceipt(r.bill, r.items, st, st.ReceiptPaperSize === 'A4' ? 'A4' : st.ReceiptPaperSize === '4 inch' ? '4 inch' : '3 inch');
  } catch (e) { ui.error(e); } finally { printing.value = ''; }
}

// le serveur réserve ces chiffres à finance:read ou cash:validate (un caissier clôture à l'aveugle)
const canSee = computed(() => {
  const p = session.permissions || {};
  return !!(p.admin || p.seesRevenue || (p.javaPermissions || []).includes('cash:validate'));
});
const hhmm = (v) => {
  if (!v) return '';
  const x = new Date(String(v).replace(' ', 'T'));
  return Number.isNaN(x.getTime()) ? String(v).slice(11, 16) : String(x.getHours()).padStart(2, '0') + ':' + String(x.getMinutes()).padStart(2, '0');
};
const since = computed(() => {
  const t = pos.openShift && pos.openShift.OpeningTime;
  if (!t) return '';
  return String(t).slice(0, 10) === todayStr() ? 'depuis ' + hhmm(t) : 'depuis le ' + String(t).slice(8, 10) + '/' + String(t).slice(5, 7) + ' ' + hhmm(t);
});
const todayLabel = computed(() => new Date((base.value ? base.value.date : todayStr()) + 'T12:00:00').toLocaleDateString('fr-FR', { weekday: 'long', day: 'numeric', month: 'long' }));
// évolution des ventes par rapport à la veille : flèche + texte, jamais la couleur seule
const signed = (p) => (p === null || p === undefined ? '' : (p > 0 ? '▲ +' : p < 0 ? '▼ ' : '= ') + String(p).replace('.', ',') + ' %');

const chips = computed(() => {
  if (!base.value) return [{ key: 'l', label: 'Ventes du jour', value: '…' }];
  const k = base.value.kpis, y = base.value.yesterday, last = base.value.recent[0];
  const p = y ? y.changePct : null;
  return [
    { key: 'sales', label: 'Ventes nettes', value: m(k.sales), sub: fmtNum(k.orders) + ' fact.', trend: p === null ? '' : signed(p), trendCls: p > 0 ? 'up' : p < 0 ? 'down' : '' },
    { key: 'avg', label: 'Panier moyen', value: m(k.avgBill) },
    { key: 'last', label: 'Dernière vente', value: last ? m(last.GrandTotal) : 'Aucune', sub: last ? hhmm(last.DateTime) : '' }
  ];
});
const kpis = computed(() => {
  const k = d.value.kpis, y = d.value.yesterday;
  return [
    { label: 'Ventes nettes', value: m(k.sales), sub: [k.refundAmount ? 'brut ' + m(k.grossSales) : '', y ? 'veille : ' + m(y.sales) + (y.changePct === null ? '' : ' · ' + signed(y.changePct)) : ''].filter(Boolean).join(' · ') },
    { label: 'Factures', value: fmtNum(k.orders), sub: y ? 'veille : ' + fmtNum(y.orders) : '' },
    { label: 'Panier moyen', value: m(k.avgBill), sub: y ? 'veille : ' + m(y.avgBill) : '' },
    { label: 'Marge brute', value: m(k.grossMargin), sub: k.sales ? Math.round((k.grossMargin / k.sales) * 100) + ' % des ventes' : '' },
    { label: 'Remises', value: m(k.discounts) },
    { label: 'Part tiers payant', value: m(k.insurerPart) },
    { label: 'Annulations', value: fmtNum(k.voids), sub: k.voids ? m(k.voidedAmount) + ' exclus' : '' },
    { label: 'Remboursements', value: m(k.refundAmount), sub: k.refunds ? fmtNum(k.refunds) + ' avoir(s) déduit(s)' : '' }
  ];
});
const payTotal = computed(() => (d.value ? d.value.payments.reduce((a, p) => a + p.value, 0) : 0));
const share = (v) => (payTotal.value ? (v / payTotal.value) * 100 : 0);
const pct = (v) => (payTotal.value ? Math.round(share(v)) + ' %' : '');

async function refresh(silent = false) {
  if (!canSee.value || !off.online || loading.value) return;
  loading.value = true;
  try {
    base.value = await api.get('/dashboard/activity');
    if (sel.team || sel.sessionId) view.value = await api.get('/dashboard/activity', { team: sel.team, sessionId: sel.sessionId });
    error.value = '';
    lastLoad = Date.now();
  } catch (e) {
    if (!silent) error.value = (e && e.message) || 'Chiffres du jour indisponibles.';
  } finally { loading.value = false; }
}
function toggle() {
  open.value = !open.value;
  if (open.value && Date.now() - lastLoad > 60000) refresh();
}
// clic hors du panneau : fermeture, sauf pendant une fenêtre ouverte depuis le panneau (fiche facture)
const onDoc = (e) => { if (open.value && !viewId.value && !(window.__modalStack || []).length && root.value && !root.value.contains(e.target)) open.value = false; };
const onKey = (e) => { if (e.key === 'Escape' && open.value && !(window.__modalStack || []).length) open.value = false; };
const onVisible = () => { if (document.visibilityState === 'visible' && Date.now() - lastLoad > 120000) refresh(true); };

onMounted(() => {
  refresh(true);
  timer = setInterval(() => { if (document.visibilityState === 'visible') refresh(true); }, 180000);
  document.addEventListener('mousedown', onDoc);
  document.addEventListener('keydown', onKey);
  document.addEventListener('visibilitychange', onVisible);
});
onBeforeUnmount(() => {
  clearInterval(timer);
  document.removeEventListener('mousedown', onDoc);
  document.removeEventListener('keydown', onKey);
  document.removeEventListener('visibilitychange', onVisible);
});
defineExpose({ refresh });
</script>

<style scoped>
.dayBar { position: relative; display: flex; align-items: center; gap: 6px; flex-wrap: wrap; margin-bottom: 8px; font-size: 11.5px; color: var(--muted); }
.shiftBox { display: inline-flex; align-items: center; gap: 7px; background: var(--card); border: 1px solid var(--line); border-radius: 99px; padding: 3px 4px 3px 10px; min-height: 34px; }
.shiftBox .dot { width: 8px; height: 8px; border-radius: 50%; background: #b8bec4; flex: none; }
.shiftBox.on .dot { background: var(--ok-ink, #2e7d32); box-shadow: 0 0 0 3px var(--ok-bg); }
.sTxt { font-weight: 700; color: var(--ink); }
.sTxt small { font-weight: 600; color: var(--muted); }
.shiftBox .btn { min-height: 26px; padding: 3px 10px; }
.stat { display: grid; gap: 1px; text-align: left; background: var(--card); border: 1px solid var(--line); border-radius: 10px; padding: 3px 10px; min-height: 34px; cursor: pointer; color: var(--ink); }
.stat:hover, .stat:focus-visible { border-color: var(--brand); }
.sLbl { font-size: 9.5px; font-weight: 700; letter-spacing: .4px; text-transform: uppercase; color: var(--muted); }
.sVal { font-family: 'Sora', sans-serif; font-size: 13px; font-weight: 800; white-space: nowrap; }
.sVal small { font-family: Inter, sans-serif; font-size: 10.5px; font-weight: 600; color: var(--muted); margin-left: 5px; }
.sVal small.up { color: var(--ok-ink); }
.sVal small.down { color: var(--danger); }
.moreBtn { min-height: 30px; }
.spacer { flex: 1; }
.meta b { color: var(--ink); }
.dayPanel { position: absolute; top: calc(100% + 4px); left: 0; z-index: 40; width: min(900px, 100%); max-height: calc(100vh - 160px); overflow: auto; background: var(--card); border: 1px solid var(--line); border-radius: 14px; box-shadow: var(--shadow); padding: 12px 14px; color: var(--ink); font-size: 12.5px; }
.pHead { display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px; }
.pHead h4 { display: flex; align-items: center; gap: 6px; margin: 0; font-size: 14px; }
.pHead h4 small { font-weight: 600; color: var(--muted); font-size: 12px; text-transform: none; }
.dTabs { display: flex; gap: 4px; flex-wrap: wrap; margin: 0 0 8px; border-bottom: 1px solid var(--line); }
.dTabs .tab { display: inline-flex; align-items: baseline; gap: 6px; border: none; border-bottom: 2px solid transparent; background: none; padding: 6px 10px; font-weight: 700; color: var(--muted); cursor: pointer; font-size: 12.5px; }
.dTabs .tab small { font-weight: 600; font-size: 11px; }
.dTabs .tab.on { color: var(--brand); border-bottom-color: var(--brand); }
.sess { display: flex; gap: 6px; flex-wrap: wrap; align-items: center; margin: 0 0 10px; }
.sessL { font-size: 10px; font-weight: 700; letter-spacing: .4px; text-transform: uppercase; color: var(--muted); margin-right: 2px; }
.sChip { display: inline-flex; align-items: center; gap: 5px; border: 1px solid var(--line); border-radius: 99px; background: var(--card); color: var(--ink); padding: 3px 10px; font-size: 12px; cursor: pointer; }
.sChip small { color: var(--muted); font-size: 10.5px; }
.sChip .dot { width: 7px; height: 7px; border-radius: 50%; background: #b8bec4; }
.sChip.live .dot { background: var(--ok-ink, #2e7d32); }
.sChip.on { border-color: var(--brand); background: var(--soft); box-shadow: 0 0 0 1px var(--brand) inset; }
.kGrid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; margin-bottom: 12px; }
.k { background: var(--softer); border: 1px solid var(--line); border-radius: 10px; padding: 7px 9px; display: grid; gap: 2px; }
.kL { font-size: 10px; font-weight: 700; letter-spacing: .4px; text-transform: uppercase; color: var(--muted); }
.kV { font-family: 'Sora', sans-serif; font-size: 14.5px; }
.kS { font-size: 10.5px; color: var(--muted); }
.cols { display: grid; grid-template-columns: minmax(0, 2fr) minmax(0, 3fr); gap: 16px; }
h5 { margin: 0 0 7px; font-size: 12px; text-transform: uppercase; letter-spacing: .4px; color: var(--muted); }
.bar { margin-bottom: 8px; }
.bTop { display: flex; justify-content: space-between; gap: 8px; margin-bottom: 3px; }
.bTop small { color: var(--muted); font-weight: 600; }
.bTrack { height: 6px; border-radius: 99px; background: var(--softer); overflow: hidden; }
.bFill { height: 100%; border-radius: 99px; background: var(--brand); }
.recent { width: 100%; border-collapse: collapse; font-size: 12px; }
.recent th { text-align: left; font-size: 10px; text-transform: uppercase; letter-spacing: .4px; color: var(--muted); font-weight: 700; padding: 0 6px 4px 0; }
.recent td { padding: 4px 6px 4px 0; border-top: 1px solid var(--line); vertical-align: middle; }
.recent td small { display: block; color: var(--muted); font-size: 10.5px; }
.recent .num { text-align: right; white-space: nowrap; }
.recent .act { text-align: right; white-space: nowrap; padding-right: 0; }
.recent tr.opened td { background: var(--softer); }
.aBtn { display: inline-flex; align-items: center; gap: 3px; min-width: 28px; min-height: 28px; justify-content: center; margin-left: 3px; padding: 0 6px; border: 1px solid var(--line); border-radius: 8px; background: var(--card); color: var(--ink); cursor: pointer; }
.aBtn:hover, .aBtn:focus-visible { border-color: var(--brand); color: var(--brand); }
.aBtn[aria-expanded="true"] { background: var(--brand); border-color: var(--brand); color: #fff; }
.aBtn:disabled { opacity: .5; cursor: wait; }
.aN { font-size: 10.5px; font-weight: 800; }
.recent tr.sub td { border-top: none; padding: 0 0 8px; background: var(--softer); }
.pList { list-style: none; margin: 0; padding: 4px 8px; display: grid; gap: 3px; }
.pList li { display: grid; grid-template-columns: minmax(0, 1fr) auto auto; gap: 1px 10px; align-items: baseline; padding: 2px 0; border-bottom: 1px dashed var(--line); }
.pList .pq { color: var(--muted); font-weight: 700; white-space: nowrap; }
.pList .pt { font-weight: 700; white-space: nowrap; text-align: right; }
.pList .ret { grid-column: 1 / -1; color: var(--danger); font-weight: 700; }
.pList li.back .pn, .pList li.back .pt { text-decoration: line-through; color: var(--muted); }
.pe { margin-left: 6px; font-style: normal; font-size: 10px; font-weight: 700; color: var(--warn-ink); }
.bSub { display: block; margin-top: 2px; font-size: 10.5px; color: var(--muted); }
.bTot { display: flex; justify-content: space-between; margin-top: 4px; padding-top: 6px; border-top: 1px solid var(--line); font-weight: 700; }
.pFoot { display: flex; align-items: center; justify-content: flex-end; gap: 8px; margin-top: 10px; padding-top: 9px; border-top: 1px solid var(--line); }
.pFoot .fHint { margin-right: auto !important; }
.sr { position: absolute; width: 1px; height: 1px; overflow: hidden; clip: rect(0 0 0 0); white-space: nowrap; }
@media (max-width: 1760px) { .xwideOnly { display: none; } }
@media (max-width: 760px) { .kGrid { grid-template-columns: repeat(2, minmax(0, 1fr)); } .cols { grid-template-columns: 1fr; } }
</style>
