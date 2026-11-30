<template>
  <AppModal title="Journal du poste" icon="list" size="lg" @close="$emit('close')">
    <p class="fHint" style="margin:0 0 12px">
      Ce qui a été fait sur ce poste pendant les coupures. Les opérations en attente partent toutes seules au retour du réseau.
      <template v-if="!off.online"><br><b>Hors ligne</b> : ne videz pas les données du navigateur, les ventes en attente seraient perdues.</template>
    </p>
    <div v-if="!unlocked" class="empty">{{ off.pending ? off.pending + ' opération(s) en attente : connectez-vous sur ce poste pour les voir et les envoyer.' : 'Aucune opération de coupure sur ce poste.' }}</div>
    <div v-else-if="!rows.length" class="empty">Aucune opération de coupure sur ce poste.</div>
    <div v-else class="tScroll">
      <table class="dt">
        <thead><tr><th>Heure</th><th>Opération</th><th>N°</th><th>État</th><th></th></tr></thead>
        <tbody>
          <tr v-for="e in rows" :key="e.id">
            <td>{{ fmtDate(e.createdAt) }}<br><small style="color:var(--muted)">{{ e.userName }}</small></td>
            <td style="white-space:normal;min-width:180px">
              <b>{{ label(e) }}</b>
              <div v-if="e.display && e.display.items" class="fHint" style="margin:2px 0 0">{{ e.display.items.map((i) => i.ProductName + ' x' + i.Qty).join(', ') }}</div>
              <div v-for="(iss, i) in e.issues || []" :key="i" class="issue">{{ iss }}</div>
            </td>
            <td>{{ e.ref || e.id }}<br><small v-if="e.ref" style="color:var(--muted)">{{ e.id }}</small></td>
            <td><span class="pill" :class="cls(e)">{{ state(e) }}</span></td>
            <td><div class="rowBtns">
              <button v-if="e.type === 'sale'" class="rowBtn" title="Réimprimer le ticket" @click="reprint(e)"><AppIcon name="print" :size="14" /></button>
              <button v-if="e.type === 'sale' && e.status === 'pending' && !e.display.voided" class="rowBtn del" title="Annuler cette vente" @click="voidIt(e)"><AppIcon name="x" :size="14" /></button>
            </div></td>
          </tr>
        </tbody>
      </table>
    </div>
    <template #footer>
      <span class="fHint" style="margin-right:auto">{{ off.deviceName ? 'Poste : ' + off.deviceName : 'Poste non déclaré' }}{{ off.snapshotAt ? ' · copie du ' + fmtDate(off.snapshotAt) : '' }}</span>
      <button v-if="off.online && off.pending && !off.offlineSession" class="btn primary" :disabled="off.syncing" @click="off.sync()"><AppIcon name="upload" :size="15" />{{ off.syncing ? 'Envoi...' : 'Envoyer maintenant' }}</button>
      <button class="btn secondary" @click="$emit('close')">Fermer</button>
    </template>
  </AppModal>
</template>

<script setup>
import { computed } from 'vue';
import AppModal from './AppModal.vue';
import AppIcon from './AppIcon.vue';
import { useOffline } from '../stores/offline.js';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { money, fmtDate } from '../utils/format.js';
import { printReceipt } from '../utils/print.js';

defineEmits(['close']);
const off = useOffline();
const session = useSession();
const ui = useUi();
const unlocked = computed(() => !!off._keys);
const rows = computed(() => off.displayJournal);
const label = (e) => {
  if (e.type === 'sale') return `Vente de ${e.display.items.reduce((a, i) => a + Number(i.Qty), 0)} article(s), ${money(e.display.total, session.settings)}${e.display.voided ? ' (annulée)' : ''}`;
  return e.display.label || e.type;
};
const state = (e) => ({ pending: 'À envoyer', sent: 'Envoyée', review: 'À vérifier', failed: 'À refaire' }[e.status] || e.status);
const cls = (e) => ({ pending: 'warn', sent: 'ok', review: 'warn', failed: 'bad' }[e.status] || '');

function reprint(e) {
  const bill = { ...e.display.bill, BillNo: e.ref || e.id, Provisional: !e.ref };
  printReceipt(bill, e.display.items, session.settings);
}
async function voidIt(e) {
  const reasons = session.listOpts('Void Reason', ['Erreur de saisie']);
  const reason = await ui.prompt('Annuler la vente ' + e.id, 'Motif', reasons[0], { options: reasons, okLabel: 'Annuler la vente' });
  if (reason === null) return;
  const ok = await ui.run('Annulation...', async () => { await off.voidSale(e.id, reason); return true; });
  if (ok) ui.toast('Vente ' + e.id + ' annulée : le stock du poste est remis à jour.');
}
</script>

<style scoped>
.issue { margin-top: 4px; font-size: 12px; color: var(--warn-ink); background: var(--warn-bg); border-radius: 7px; padding: 3px 7px; }
</style>
