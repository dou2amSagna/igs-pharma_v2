<template>
  <div class="cntBar" role="group" aria-label="Clients servis en parallèle : vente directe et comptoirs">
    <span class="cntL" title="Un comptoir = un client en cours de service. Servez-en plusieurs à la fois : en changeant de comptoir, le panier en cours y reste.">Comptoirs</span>
    <button type="button" class="cnt" :class="{ on: !pos.needsCounter }" :aria-pressed="!pos.needsCounter" :disabled="busy" title="Vendre directement, sans comptoir" @click="direct">
      <b>Vente directe</b><small>{{ !pos.needsCounter && pos.cart.length ? cartText : 'sans comptoir' }}</small>
    </button>
    <button v-for="t in pos.tables" :key="t.TableID" type="button" class="cnt" :class="[state(t), { on: isActive(t) }]" :aria-pressed="isActive(t)" :disabled="busy" :title="tip(t)" @click="go(t)">
      <b>{{ t.TableNumber }}</b>
      <small v-if="isActive(t)">{{ pos.cart.length ? cartText : 'en cours' }}</small>
      <small v-else-if="t.OpenOrder">{{ t.OpenOrder.ItemCount }} art. · {{ m(t.OpenOrder.GrandTotal) }}<template v-if="t.OpenOrder.CreatedBy"> · {{ t.OpenOrder.CreatedBy }}</template></small>
      <small v-else>{{ t.Status === 'On Hold' ? 'réservé' : 'libre' }}</small>
    </button>
    <button type="button" class="cnt add" :disabled="busy" title="Ajouter un comptoir pour servir un client de plus en parallèle" @click="add"><b><AppIcon name="plus" :size="13" /> Comptoir</b></button>
  </div>
</template>

<script setup>
// Comptoirs sur la page de vente : chaque comptoir garde le panier d'un client. On passe de l'un à l'autre d'un clic : le
// panier en cours est enregistré sur son comptoir, celui du comptoir choisi revient. Plusieurs vendeurs s'en servent à la
// fois, et chaque encaissement va dans la caisse en cours au nom de celui qui encaisse.
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import AppIcon from '../AppIcon.vue';
import { usePos } from '../../stores/pos.js';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { api } from '../../api.js';
import { money } from '../../utils/format.js';

const pos = usePos();
const session = useSession();
const ui = useUi();
const busy = ref(false);
const m = (v) => money(v, session.settings);
const cartText = computed(() => pos.cart.length + ' art. · ' + m(pos.totals.total));
const isActive = (t) => pos.needsCounter && pos.tableNumber === t.TableNumber;
const state = (t) => (t.OpenOrder ? 'occ' : t.Status === 'On Hold' ? 'res' : 'free');
const tip = (t) => (isActive(t) ? 'Comptoir en cours : le panier affiché est celui de ce client'
  : t.OpenOrder ? 'Reprendre le panier de ' + t.OpenOrder.CustomerName + (t.OpenOrder.CreatedBy ? ', préparé par ' + t.OpenOrder.CreatedBy : '')
    : pos.cart.length && !pos.needsCounter ? 'Placer le panier en cours sur ce comptoir' : 'Servir un nouveau client sur ce comptoir');

async function act(label, fn) {
  if (busy.value) return null;
  busy.value = true;
  try { return await ui.run(label, fn); } finally { busy.value = false; }
}
/** Panier sans comptoir au moment de changer de client : il part dans « En attente », d'où il se reprend. */
async function okToLeave() {
  if (!pos.cart.length || pos.tableNumber) return true;
  return !!(await ui.ask({ title: 'Panier en cours', icon: 'hold',
    message: 'Le panier affiché n\'est sur aucun comptoir. Le mettre en attente pour passer à un autre client ? Vous le retrouverez avec le bouton « En attente ».',
    buttons: [{ label: 'Rester sur ce panier', value: false, cls: 'secondary' }, { label: 'Mettre en attente', value: true, cls: 'primary' }] }));
}
async function direct() {
  if (!pos.needsCounter) return;
  await act('Vente directe...', () => pos.goDirect());
}
async function go(t) {
  if (isActive(t)) return;
  if (t.OpenOrder && !(await okToLeave())) return;
  await act('Comptoir ' + t.TableNumber + '...', () => pos.goCounter(t.TableNumber));
}
async function add() {
  const used = new Set(pos.tables.map((t) => String(t.TableNumber).toUpperCase()));
  let n = 1;
  while (used.has('C' + n)) n++;
  const name = await ui.prompt('Nouveau comptoir', 'Nom du comptoir (un comptoir = un client servi en parallèle)', 'C' + n, { required: true });
  if (name === null || !String(name).trim()) return;
  const number = String(name).trim();
  const ok = await act('Ajout du comptoir...', async () => { await api.post('/modules/tables', { TableNumber: number }); await pos.refreshLive(); return true; });
  if (!ok) return;
  ui.toast('Comptoir ' + number + ' ajouté.');
  await act('Comptoir ' + number + '...', () => pos.goCounter(number));
}

// autres postes : paniers, comptoirs et caisse suivis sans recharger la page
const tick = () => { if (document.visibilityState === 'visible' && !busy.value) pos.refreshLive().catch(() => {}); };
let timer = null;
onMounted(() => { tick(); timer = setInterval(tick, 20000); document.addEventListener('visibilitychange', tick); });
onBeforeUnmount(() => { clearInterval(timer); document.removeEventListener('visibilitychange', tick); });
</script>

<style scoped>
.cntBar { display: flex; gap: 6px; align-items: stretch; flex-wrap: wrap; margin-bottom: 8px; }
.cntL { align-self: center; font-size: 10px; font-weight: 700; letter-spacing: .4px; text-transform: uppercase; color: var(--muted); cursor: help; }
.cnt { display: grid; gap: 1px; align-content: center; text-align: left; min-height: 38px; padding: 4px 11px; border: 1.5px solid var(--line2); border-radius: 10px; background: var(--card); color: var(--ink); cursor: pointer; font-size: 12.5px; max-width: 230px; }
.cnt b { display: flex; align-items: center; gap: 3px; }
.cnt small { font-size: 10.5px; color: var(--muted); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.cnt:hover, .cnt:focus-visible { border-color: var(--brand); }
.cnt.occ { background: var(--warn-bg); border-color: var(--warn-ink); }
.cnt.res { border-style: dashed; }
.cnt.on { background: var(--brand); border-color: var(--brand); color: #fff; }
.cnt.on small { color: #fff; opacity: .9; }
.cnt.add { border-style: dashed; color: var(--brand); }
.cnt:disabled { opacity: .6; cursor: wait; }
</style>
