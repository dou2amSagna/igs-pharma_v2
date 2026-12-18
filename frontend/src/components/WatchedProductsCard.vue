<template>
  <div class="card"><div class="cardHead"><h3><AppIcon name="eye" :size="16" /> Produits suivis (alerte à chaque vente)</h3><span class="pill">{{ items.length }}</span></div>
    <div class="cardBody">
      <p class="fHint" style="margin-top:0">Le propriétaire est prévenu quand un de ces produits est vendu (stupéfiants, produits chers, produits souvent volés…), à chaque vente ou à partir d'une quantité. Même liste que la case « Produit suivi » de la fiche produit et Gestion des stocks › Produits suivis ; un produit à plus de 5 000 F la boîte est suivi par défaut. L'alerte WhatsApp « Vente d'un produit suivi » doit être active ci-dessus (la notification dans l'application part toujours).</p>
      <div v-if="!loaded" class="skel" style="height:90px"></div>
      <template v-else>
        <div class="addRow">
          <ComboBox v-model="pick" :options="opts" :free="false" placeholder="Ajouter un produit : nom, DCI ou code..." @pick="add" />
        </div>
        <div class="tScroll"><table class="dt">
          <thead><tr><th>Produit</th><th style="width:260px">Prévenir</th><th style="width:44px"></th></tr></thead>
          <tbody>
            <tr v-if="!items.length"><td colspan="3" class="fHint" style="text-align:center;padding:14px">Aucun produit suivi.</td></tr>
            <tr v-for="(it, i) in items" :key="it.productId">
              <td><b>{{ it.name }}</b><small class="sub">{{ [it.code, m(it.price), SCHED[it.schedule]].filter(Boolean).join(' · ') }}</small></td>
              <td><div class="when">
                <select v-model="it.mode" aria-label="Quand prévenir"><option value="each">À chaque vente</option><option value="from">À partir de</option></select>
                <input v-if="it.mode === 'from'" v-model.number="it.minQty" type="number" min="2" step="1" aria-label="Quantité minimale"><span v-if="it.mode === 'from'" class="fHint">boîtes</span>
              </div></td>
              <td><button class="rowBtn del" :title="'Retirer ' + it.name" @click="items.splice(i, 1)"><AppIcon name="trash" :size="14" /></button></td>
            </tr>
          </tbody>
        </table></div>
        <label class="switch" style="margin:10px 0"><input v-model="listed" type="checkbox"><span class="tr"></span>Surveiller tous les produits sur liste (I, II, stupéfiants)</label>
        <div><button class="btn primary" :disabled="busy" @click="save"><AppIcon name="check" :size="15" />Enregistrer les produits surveillés</button></div>
      </template>
    </div>
  </div>
</template>

<script setup>
// Produits surveillés à la vente (Administration › WhatsApp) : enregistrés sur le serveur, contrôlés à chaque vente.
import { ref, computed, onMounted } from 'vue';
import AppIcon from './AppIcon.vue';
import ComboBox from './ComboBox.vue';
import { java } from '../api.js';
import { usePos } from '../stores/pos.js';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { money } from '../utils/format.js';

const SCHED = { A: 'liste I', C: 'liste II', B: 'stupéfiant' };
const pos = usePos();
const session = useSession();
const ui = useUi();
const m = (v) => money(v, session.settings);
const items = ref([]);
const listed = ref(false);
const loaded = ref(false);
const busy = ref(false);
const pick = ref('');
const opts = computed(() => pos.products.filter((p) => !items.value.some((i) => i.productId === p.ProductID))
  .map((p) => ({ label: p.ProductName + (p.ProductCode ? ' · ' + p.ProductCode : ''), row: p })));

function toItem(x) { return { ...x, mode: x.minQty > 1 ? 'from' : 'each', minQty: x.minQty > 1 ? x.minQty : 2 }; }
function add(o) {
  const p = o.row;
  items.value.push({ productId: p.ProductID, name: p.ProductName, code: p.ProductCode || '', price: p.SellingPrice, schedule: p.DrugSchedule || '', mode: 'each', minQty: 2 });
  pick.value = '';
}
async function load() {
  try {
    const r = await java.get('/whatsapp/watched-products');
    items.value = (r.items || []).map(toItem);
    listed.value = !!r.listed;
  } catch (e) { ui.error(e); }
  loaded.value = true;
}
async function save() {
  busy.value = true;
  try {
    const r = await java.put('/whatsapp/watched-products', {
      listed: listed.value, items: items.value.map((i) => ({ productId: i.productId, minQty: i.mode === 'from' ? Math.max(2, Number(i.minQty) || 2) : 0 }))
    });
    items.value = (r.items || []).map(toItem);
    listed.value = !!r.listed;
    ui.toast('Produits surveillés enregistrés.');
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}
onMounted(() => { load(); pos.ensureCatalog().catch(() => {}); });
</script>

<style scoped>
.addRow { margin-bottom: 8px; max-width: 520px; }
.sub { display: block; color: var(--muted); font-size: 12px; }
.when { display: flex; gap: 6px; align-items: center; }
.when select { width: auto; padding: 5px 8px; }
.when input { width: 70px; padding: 5px 8px; }
</style>
