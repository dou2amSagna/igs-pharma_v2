<template>
  <div class="selBar" role="region" aria-label="Bilan de la sélection">
    <div class="sbHead">
      <AppIcon name="filter" :size="15" />
      <b>{{ rows.length }} BL / facture{{ rows.length > 1 ? 's' : '' }} dans la sélection</b>
      <span class="sbSub">{{ supplierText }}<template v-if="periodText"> · {{ periodText }}</template></span>
    </div>
    <div class="sbNums">
      <div><i>Montant HT</i><b>{{ m(t.ht) }}</b></div>
      <div><i>TVA</i><b>{{ m(t.vat) }}</b></div>
      <div><i>Montant TTC</i><b>{{ m(t.ttc) }}</b></div>
      <div><i>Déjà payé</i><b>{{ m(t.paid) }}</b></div>
      <div class="due"><i>Reste à payer</i><b>{{ m(t.rest) }}</b><small v-if="t.open">{{ t.open }} à régler</small></div>
      <div v-if="canSettle" class="sbAct">
        <button class="btn primary sm" :disabled="!!why" :title="why || 'Payer en une fois tout ou partie de la sélection, en joignant la facture du fournisseur'"
                @click="emit('settle', { rows, periodFrom: period.from, periodTo: period.to })"><AppIcon name="wallet" :size="14" />Régler la sélection</button>
        <small v-if="why" class="fHint">{{ why }}</small>
      </div>
    </div>
  </div>
</template>

<script setup>
/**
 * Bilan des lignes retenues par les filtres de l'onglet Factures fournisseurs (fournisseur, période…) : HT, TVA, TTC,
 * déjà payé, reste ; et le règlement en une fois quand la sélection est d'un seul fournisseur (facture récapitulative).
 */
import { computed } from 'vue';
import AppIcon from '../AppIcon.vue';
import { useSession } from '../../stores/session.js';
import { money, num, fmtDate } from '../../utils/format.js';

const props = defineProps({
  rows: { type: Array, default: () => [] },
  filters: { type: Array, default: () => [] },
  canSettle: { type: Boolean, default: false }
});
const emit = defineEmits(['settle']);
const session = useSession();
const m = (v) => money(v, session.settings);

const t = computed(() => {
  const o = { ht: 0, vat: 0, ttc: 0, paid: 0, rest: 0, open: 0 };
  for (const r of props.rows) {
    const ttc = num(r.Total), vat = num(r.TaxAmount);
    o.ttc += ttc;
    o.vat += vat;
    o.ht += r.Subtotal !== undefined && r.Subtotal !== null && r.Subtotal !== '' ? num(r.Subtotal) : ttc - vat;
    o.paid += num(r.PaidAmount);
    if (num(r.Rest) > 0) { o.rest += num(r.Rest); o.open++; }
  }
  return o;
});
const suppliers = computed(() => [...new Map(props.rows.map((r) => [r.SupplierID, r.SupplierName])).values()]);
const supplierText = computed(() => (suppliers.value.length === 1 ? suppliers.value[0] : suppliers.value.length + ' fournisseurs'));
/** Période : celle du filtre de date, sinon les dates extrêmes des lignes. */
const period = computed(() => {
  const f = props.filters.find((x) => x.key === 'Date' && x.part === 'from');
  const to = props.filters.find((x) => x.key === 'Date' && x.part === 'to');
  const days = props.rows.map((r) => String(r.Date || '').slice(0, 10)).filter(Boolean).sort();
  return { from: f ? f.value : days[0] || '', to: to ? to.value : days[days.length - 1] || '', filtered: !!(f || to) };
});
const periodText = computed(() => {
  const p = period.value;
  if (!p.from && !p.to) return '';
  return (p.filtered ? 'période ' : 'BL ') + (p.from === p.to ? 'du ' + fmtDate(p.from) : 'du ' + fmtDate(p.from) + ' au ' + fmtDate(p.to));
});
const why = computed(() => {
  if (suppliers.value.length > 1) return 'Plusieurs fournisseurs : filtrez sur un seul fournisseur pour régler en une fois.';
  if (!t.value.open) return 'Tout est déjà payé dans cette sélection.';
  return '';
});
</script>

<style scoped>
.selBar { border: 1px solid var(--brand); background: var(--softer); border-radius: 12px; padding: 10px 14px; margin: 0 0 10px; }
.sbHead { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 8px; font-size: 13px; color: var(--ink); }
.sbHead :deep(.ic) { color: var(--brand); }
.sbSub { color: var(--muted); font-size: 12.5px; }
.sbNums { display: flex; flex-wrap: wrap; align-items: flex-end; gap: 8px 22px; margin-top: 8px; }
.sbNums > div { display: flex; flex-direction: column; }
.sbNums i { font-style: normal; font-size: 10.5px; font-weight: 800; letter-spacing: .05em; text-transform: uppercase; color: var(--muted); }
.sbNums b { font-family: 'Sora', sans-serif; font-size: 15px; }
.sbNums small { font-size: 11px; color: var(--muted); }
.sbNums .due b { color: var(--danger); }
.sbAct { margin-left: auto; align-items: flex-end; gap: 3px; }
.sbAct small { max-width: 260px; text-align: right; }
</style>
