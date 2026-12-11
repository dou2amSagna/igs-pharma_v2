<template>
  <PageHead :compact="!!hub" title="Achats" sub="Entrées de stock fournisseurs, factures, échéances et paiements.">
    <button v-if="session.canWrite('purchases') && tab === 'in'" class="btn primary" @click="openNew"><AppIcon name="plus" :size="15" />Nouvel achat</button>
    <button v-if="session.canWrite('purchases') && tab === 'inv'" class="btn primary" @click="newInvoice"><AppIcon name="plus" :size="15" />Facture hors commande</button>
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>
  <div v-if="!hub" class="seg mb14"><button :class="{ on: tab === 'in' }" @click="tab = 'in'">Réceptions</button><button :class="{ on: tab === 'inv' }" @click="tab = 'inv'; loadInv()">Factures fournisseurs</button></div>

  <template v-if="tab === 'inv'">
    <div v-if="inv" class="sumChips mb14">
      <div class="sumChip">Dû aux fournisseurs<b>{{ m(inv.totals.due) }}</b></div>
      <div class="sumChip">En retard<b style="color:var(--danger)">{{ m(inv.totals.late) }}</b></div>
      <div class="sumChip">À payer sous 7 jours<b>{{ m(inv.totals.within7) }}</b></div>
    </div>
    <div class="seg mb14"><button v-for="f in INV_FILTERS" :key="f[0]" :class="{ on: invFilter === f[0] }" @click="invFilter = f[0]; loadInv()">{{ f[1] }}</button></div>
    <div v-if="!inv" class="skel" style="height:300px"></div>
    <DataTable v-else :rows="inv.rows" :columns="invCols" export-name="Factures_fournisseurs" empty-icon="cart">
      <template #cell-InvoiceNo="{ row }"><b>{{ row.InvoiceNo || row.PurchaseID }}</b><span v-if="row.Origin === 'invoice'" class="pill" style="margin-left:5px">hors commande</span></template>
      <template #cell-State="{ row }"><span class="pill" :class="row.State === 'Payée' ? 'ok' : row.State === 'En retard' ? 'warn' : ''">{{ row.State }}<template v-if="row.DaysLate"> ({{ row.DaysLate }} j)</template></span></template>
      <template #actions="{ row }">
        <button class="rowBtn" title="Détail et paiements" @click="openInvoice(row.PurchaseID)"><AppIcon name="eye" :size="14" /></button>
        <button v-if="row.Rest > 0 && session.canWrite('purchases')" class="rowBtn" title="Payer" @click="pay(row)"><AppIcon name="wallet" :size="14" /></button>
        <button v-if="session.canWrite('purchases')" class="rowBtn" title="TVA et échéance" @click="setVat(row)"><b style="font-size:10px">TVA</b></button>
      </template>
    </DataTable>
  </template>

  <div v-else-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="rows" :columns="cols" export-name="Achats" empty-icon="cart">
    <template #cell-PurchaseID="{ value }"><b>{{ value }}</b></template>
    <template #cell-Total="{ value }"><b>{{ m(value) }}</b></template>
    <template #cell-PaidAmount="{ value }">{{ m(value) }}</template>
    <template #cell-PaymentStatus="{ value }"><StatusPill :status="value" /></template>
    <template #cell-InvoiceNo="{ value }"><span v-if="value">{{ value }}</span><span v-else class="fHint">non renseigné</span></template>
    <template #cell-Status="{ row }"><span v-if="row.PendingLines" class="pill warn" title="Lignes enregistrées sans péremption valide : hors stock jusqu'à leur complétion">À compléter ({{ row.PendingLines }})</span><span v-else class="pill ok">En stock</span></template>
    <template #actions="{ row }">
      <button class="rowBtn" title="Détail" @click="view(row.PurchaseID)"><AppIcon name="eye" :size="14" /></button>
      <button v-if="session.canWrite('purchases')" class="rowBtn" :title="row.PendingLines ? 'Modifier / compléter les lignes en attente' : 'Modifier (n° de facture, notes)'" @click="edit(row)"><AppIcon name="edit" :size="14" /></button>
      <button v-if="row.PaymentStatus !== 'Paid' && session.canWrite('purchases')" class="rowBtn" title="Enregistrer un paiement" @click="pay(row)"><AppIcon name="wallet" :size="14" /></button>
      <button v-if="session.canWrite('purchases')" class="rowBtn del" :title="canDelete ? 'Supprimer cet achat' : 'Supprimer cet achat (validation du titulaire)'" :aria-label="'Supprimer l\'achat ' + row.PurchaseID" @click="askDelete(row)"><AppIcon name="trash" :size="14" /></button>
    </template>
  </DataTable>

  <AppModal v-if="removing" :title="'Supprimer l\'achat ' + removing.p.PurchaseID" icon="trash" size="lg" @close="removing = null">
    <div class="sumChips">
      <div class="sumChip">Fournisseur<b>{{ removing.p.supplierName }}</b></div>
      <div class="sumChip">N° BL / facture<b>{{ removing.p.supplierReference || '—' }}</b></div>
      <div class="sumChip">Livré le<b>{{ fmtDate(removing.p.deliveredOn) || '—' }}</b></div>
      <div class="sumChip">Total TTC<b>{{ m(removing.p.totalTtc) }}</b></div>
      <div class="sumChip">Saisi par<b>{{ removing.p.validatedBy || '—' }}</b></div>
    </div>
    <div class="delAlert" role="alert">
      <AppIcon name="alert" :size="18" />
      <div><b>Attention : la suppression impacte le stock.</b> Les produits entrés par cet achat sont soustraits du stock (colonne « Stock après »).
        S'ils ont déjà été vendus, le stock de l'article passe en négatif et se régularise à la prochaine saisie de BL.
        <template v-if="removing.p.invoiceNumber"> La facture {{ removing.p.invoiceNumber }} est annulée<template v-if="removing.p.payments.length"> et ses paiements retirés</template>.</template>
        L'opération est tracée dans le journal et le titulaire est prévenu.</div>
    </div>
    <div class="tScroll"><table class="dt">
      <caption class="srOnly">Lignes de l'achat et effet sur le stock</caption>
      <thead><tr><th>Produit</th><th>Lot</th><th>Péremption</th><th class="num">Boîtes retirées</th><th class="num">Stock actuel</th><th class="num">Stock après</th></tr></thead>
      <tbody><tr v-for="(l, i) in removing.p.lines" :key="i">
        <td>{{ l.productName }}<span v-if="!l.inStock" class="pill" style="margin-left:5px">hors stock (en attente)</span></td>
        <td>{{ l.lotNumber || '—' }}</td><td>{{ fmtDate(l.expiryDate) || '—' }}</td>
        <td class="num">{{ l.inStock ? '−' + l.boxes : '0' }}</td><td class="num">{{ l.stockBoxes }}<small v-if="l.stockUnits" class="fHint"> + {{ l.stockUnits }} u.</small></td>
        <td class="num"><b :style="l.stockBoxesAfter < 0 ? 'color:var(--bad-ink)' : ''">{{ l.stockBoxesAfter }}</b><span v-if="l.stockBoxesAfter < 0" class="pill bad" style="margin-left:5px">négatif</span></td>
      </tr></tbody>
    </table></div>
    <template v-if="removing.p.payments.length">
      <h4 style="margin:14px 0 6px">Paiements retirés</h4>
      <div v-for="x in removing.p.payments" :key="x.id" class="tRow">
        <span class="tl">{{ fmtDate(x.date) }} · {{ x.methodLabel }}{{ x.reference ? ' · ' + x.reference : '' }}<br><small style="color:var(--muted)">{{ x.blocker || x.effect }}</small></span><b>{{ m(x.amount) }}</b>
      </div>
    </template>
    <div v-if="removing.p.blockers.length" class="delAlert block" role="alert">
      <AppIcon name="lock" :size="18" />
      <div><b>Suppression impossible :</b><ul style="margin:4px 0 0 18px;padding:0"><li v-for="(b, i) in removing.p.blockers" :key="i">{{ b }}</li></ul></div>
    </div>
    <div v-else class="field" style="margin-top:12px"><label for="delReason">Motif de la suppression *</label><input id="delReason" v-model="removing.reason" type="text" maxlength="300" placeholder="Ex. : BL saisi deux fois"></div>
    <p v-if="!removing.p.blockers.length && !canDelete" class="fHint">Vous n'avez pas le droit « Supprimer un achat » : le titulaire (ou un utilisateur qui a ce droit) validera avec son identifiant et son PIN.</p>
    <template #footer>
      <button class="btn secondary" @click="removing = null">Annuler</button>
      <button class="btn danger" :disabled="!!removing.p.blockers.length || !String(removing.reason || '').trim()" @click="confirmDelete"><AppIcon name="trash" :size="15" />Supprimer l'achat</button>
    </template>
  </AppModal>

  <AppModal v-if="invDetail" :title="'Facture ' + (invDetail.purchase.InvoiceNo || invDetail.purchase.PurchaseID)" icon="wallet" size="lg" @close="invDetail = null">
    <div class="sumChips">
      <div class="sumChip">Fournisseur<b>{{ invDetail.purchase.SupplierName }}</b></div><div class="sumChip">Total<b>{{ m(invDetail.purchase.Total) }}</b></div>
      <div class="sumChip">dont TVA<b>{{ m(invDetail.purchase.TaxAmount) }}</b></div><div class="sumChip">Payé<b>{{ m(invDetail.purchase.PaidAmount) }}</b></div>
      <div class="sumChip">Échéance<b>{{ fmtDate(invDetail.purchase.Due) }}</b></div>
    </div>
    <h4 style="margin:12px 0 6px">Paiements</h4>
    <p v-if="!invDetail.payments.length" class="fHint">Aucun paiement.</p>
    <div v-for="x in invDetail.payments" :key="x.PayID" class="tRow" :style="{ opacity: x.Cancelled === 'YES' ? .5 : 1 }">
      <span class="tl">{{ fmtDate(x.Date) }} · {{ x.Mode }}{{ x.AccountName ? ' (' + x.AccountName + ')' : '' }}{{ x.Reference ? ' · ' + x.Reference : '' }}<template v-if="x.Cancelled === 'YES'"> · annulé : {{ x.CancelReason }}</template><br v-if="x.Note"><small v-if="x.Note" style="color:var(--muted)">{{ x.Note }}</small></span>
      <span style="display:flex;gap:6px;align-items:center"><b>{{ m(x.Amount) }}</b>
        <template v-if="owner && x.Cancelled !== 'YES'"><button class="btn ghost sm" @click="correctPay(x)">Corriger</button><button class="btn ghost sm" @click="cancelPay(x)">Annuler</button></template></span>
    </div>
  </AppModal>

  <AppModal v-if="detail" :title="'Achat ' + detail.purchase.PurchaseID" icon="cart" size="xl" @close="detail = null">
    <div class="sumChips">
      <div class="sumChip">Fournisseur<b>{{ detail.purchase.SupplierName }}</b></div><div class="sumChip">Total<b>{{ m(detail.purchase.Total) }}</b></div>
      <div class="sumChip">Payé<b>{{ m(detail.purchase.PaidAmount) }}</b></div><div class="sumChip">Statut<b>{{ statusLabel(detail.purchase.PaymentStatus) }}</b></div>
      <div class="sumChip">N° facture<b>{{ detail.purchase.InvoiceNo || '—' }}</b></div>
    </div>
    <p v-if="detail.purchase.PendingLines" class="fHint" style="margin:8px 0">{{ detail.purchase.PendingLines }} ligne(s) en attente de complétion : elles n'entreront en stock qu'une fois la péremption renseignée (bouton Modifier).</p>
    <p v-if="session.canWrite('purchases')" class="fHint" style="margin:8px 0">Erreur de quantité, d'article ou de code sur une ligne ? Bouton « Corriger » : le stock est ajusté et le titulaire est prévenu.</p>
    <div class="tScroll"><table class="dt">
      <thead><tr><th>Produit</th><th>Code</th><th class="num">Qté</th><th class="num">Gratuites</th><th class="num">Qté stock</th><th>Lot</th><th>Péremption</th><th class="num">P.U.</th><th class="num">Total</th><th></th></tr></thead>
      <tbody><tr v-for="it in detail.items" :key="it.PurchaseItemID"><td>{{ it.ProductName }} <span v-if="it.Pending" class="pill warn">en attente, hors stock</span></td><td>{{ it.RawCode || '—' }}</td><td class="num">{{ it.Qty }}</td><td class="num">{{ it.FreeQty || '' }}</td><td class="num">{{ it.StockQty }}</td><td>{{ it.BatchNo }}</td><td>{{ fmtDate(it.ExpiryDate) || '—' }}</td><td class="num">{{ m(it.Rate) }}</td><td class="num"><b>{{ m(it.LineTotal) }}</b></td>
        <td><button v-if="session.canWrite('purchases') && detail.purchase.Validated" class="btn ghost sm" @click="startFix(it)"><AppIcon name="edit" :size="13" />Corriger</button></td></tr></tbody>
    </table></div>
  </AppModal>

  <!-- correction d'une ligne d'un BL enregistré : quantité, article, code fournisseur -->
  <AppModal v-if="fix" :title="'Corriger la ligne : ' + fix.item.ProductName" icon="edit" @close="fix = null">
    <div class="field"><label>Article</label><ComboBox v-model="fix.label" :options="prodOpts" :free="false" placeholder="Nom, DCI ou code..." @pick="(o) => { fix.productId = o.row.ProductID; }" /></div>
    <div class="fGrid">
      <div class="field"><label>Quantité facturée</label><input v-model.number="fix.qty" type="number" min="0" step="1"></div>
      <div class="field"><label>Gratuites</label><input v-model.number="fix.free" type="number" min="0" step="1"></div>
      <div class="field"><label>Code du fournisseur</label><input v-model="fix.code" type="text" maxlength="60" placeholder="code sur le BL"></div>
    </div>
    <div class="field"><label>Motif de la correction *</label><ComboBox v-model="fix.reason" :options="FIX_REASONS" placeholder="ex. Quantité mal saisie" /></div>
    <p class="fHint">{{ fix.item.Pending ? 'Ligne en attente : rien n\'est encore en stock.' : 'Le stock suit la correction (même lot, même péremption). La facture fournisseur rattachée garde son montant : vérifiez-la.' }} Le titulaire est prévenu (notification et WhatsApp).</p>
    <template #footer>
      <button class="btn ghost" @click="fix = null">Annuler</button>
      <button class="btn primary" :disabled="!String(fix.reason || '').trim()" @click="saveFix"><AppIcon name="check" :size="15" />Enregistrer la correction</button>
    </template>
  </AppModal>

  <AppModal v-if="form" title="Nouvel achat" icon="cart" size="xl" @close="form = null">
    <div class="fGrid">
      <div class="field"><label>Fournisseur *</label><ComboBox v-model="form.supplierName" :options="supplierOpts" :free="false" @pick="(o) => form.supplierId = o.row.SupplierID" /></div>
      <div class="field"><label>Date</label><input v-model="form.date" type="date"></div>
      <div class="field"><label>N° facture fournisseur</label><input v-model="form.invoiceNo" type="text"></div>
      <StoreModeSelect v-model="form.storeMode" />
      <div v-if="owner" class="field"><label>Payer maintenant (montant)</label><input v-model.number="form.paidAmount" type="number" step="any" min="0"></div>
      <template v-if="owner && num(form.paidAmount) > 0">
        <div class="field"><label>Moyen</label><select v-model="form.paymentMode"><option v-for="x in PAY_MODES" :key="x">{{ x }}</option></select></div>
        <div v-if="!form.paymentMode.includes('tiroir')" class="field"><label>Compte</label><select v-model="form.accountId"><option value="">Compte principal du moyen</option><option v-for="a in accounts" :key="a.AccountID" :value="a.AccountID">{{ a.Name }} ({{ a.Kind }})</option></select></div>
        <div class="field"><label>Référence</label><input v-model="form.paymentRef" type="text" placeholder="VIR-118"></div>
      </template>
    </div>
    <h4 style="margin:14px 0 8px">Lignes</h4>
    <div v-for="(ln, i) in form.lines" :key="i" class="fGrid" style="grid-template-columns:2.2fr .6fr .9fr .5fr .8fr 1fr .9fr auto;align-items:end;margin-bottom:8px">
      <div class="field" style="margin:0"><label v-if="i === 0">Produit</label><ComboBox v-model="ln.name" :options="productOpts" :free="false" :create="canCreateProduct ? 'Créer la fiche' : ''"
        @update:model-value="(v) => { if (ln.productId && v !== ln.pickedName) ln.productId = ''; }" @pick="(o) => pickProduct(ln, o.row)" @create="(t) => askNewProduct(ln, t)" /></div>
      <div class="field" style="margin:0"><label v-if="i === 0">Qté</label><input v-model.number="ln.qty" type="number" step="any" min="0"></div>
      <div class="field" style="margin:0"><label v-if="i === 0">Prix / unité achat</label><input v-model.number="ln.rate" type="number" step="any" min="0"></div>
      <div class="field" style="margin:0"><label v-if="i === 0">Taxe %</label><input v-model.number="ln.taxRate" type="number" step="any" min="0"></div>
      <div class="field" style="margin:0"><label v-if="i === 0">Lot</label><input v-model="ln.batchNo" type="text"></div>
      <div class="field" style="margin:0"><label v-if="i === 0">Péremption</label><input v-model="ln.expiryDate" type="text" inputmode="numeric" placeholder="MM/AAAA" :class="'exp-' + (expiryState(ln.expiryDate) || 'none')" :title="expiryHint(ln.expiryDate)"></div>
      <div class="field" style="margin:0"><label v-if="i === 0">Total ligne</label><input :value="m(lineTotal(ln))" readonly></div>
      <button class="rowBtn del" :disabled="form.lines.length === 1" @click="form.lines.splice(i, 1)"><AppIcon name="trash" :size="14" /></button>
      <div v-if="ln.productId && expiryState(ln.expiryDate) !== 'ok'" class="hint expHint" style="grid-column:1/-1;margin-top:-4px">{{ expiryHint(ln.expiryDate) }} — la ligne sera enregistrée en attente de complétion, hors stock.</div>
      <div v-if="ln.factor > 1" class="hint" style="grid-column:1/-1;margin-top:-4px">→ {{ fmtNum(num(ln.qty) * ln.factor) }} unités de vente ajoutées au stock (facteur {{ ln.factor }})</div>
      <div v-if="ln.created" class="hint" style="grid-column:1/-1;margin-top:-4px;color:var(--price)">Fiche créée pour ce BL.</div>
    </div>
    <div class="rowFlex" style="gap:8px;flex-wrap:wrap;align-items:center">
      <button class="btn secondary sm" @click="form.lines.push(blankLine())"><AppIcon name="plus" :size="13" />Ajouter une ligne</button>
      <button v-if="canCreateProduct" class="btn ghost sm" @click="askNewProduct(null, '')"><AppIcon name="box" :size="13" />Nouveau produit (absent du catalogue)</button>
      <span class="fHint">{{ canCreateProduct ? 'Produit introuvable dans la liste : tapez son nom puis « Créer la fiche », sans quitter le BL.' : 'Produit absent du catalogue : sa fiche est créée par un utilisateur qui a le droit « Créer et modifier les articles ».' }}</span>
    </div>
    <div class="tRow grand" style="margin-top:12px"><span class="tl">Total de l'achat</span><span>{{ m(total) }}</span></div>
    <div class="field"><label>Notes</label><input v-model="form.notes" type="text"></div>
    <template #footer><button class="btn primary" @click="save"><AppIcon name="check" :size="15" />Enregistrer l'achat</button></template>
  </AppModal>

  <!-- fiche d'un produit absent du catalogue, créée par-dessus le BL en cours de saisie -->
  <ProductModal v-if="newProd" :prefill="newProd.prefill" @close="newProd = null" @saved="productCreated" />

  <AppModal v-if="editing" :title="'Modifier l\'achat ' + editing.purchase.PurchaseID" icon="edit" size="lg" @close="editing = null">
    <div class="sumChips">
      <div class="sumChip">Fournisseur<b>{{ editing.purchase.SupplierName }}</b></div><div class="sumChip">Date<b>{{ fmtDate(editing.purchase.Date) }}</b></div>
      <div class="sumChip">Total<b>{{ m(editing.purchase.Total) }}</b></div>
    </div>
    <div class="fGrid" style="margin-top:12px">
      <div class="field"><label>N° facture fournisseur</label><input v-model="editing.invoiceNo" type="text"></div>
      <div class="field"><label>Notes</label><input v-model="editing.notes" type="text"></div>
    </div>
    <template v-if="editing.lines.length">
      <h4 style="margin:14px 0 4px">Lignes en attente de complétion</h4>
      <p class="fHint" style="margin:0 0 8px">Renseignez une péremption valide : la ligne est alors validée et son stock mis à jour. Une ligne laissée vide reste en attente.</p>
      <div v-for="ln in editing.lines" :key="ln.lineId" class="fGrid" style="grid-template-columns:2.2fr .6fr .9fr 1fr;align-items:end;margin-bottom:8px">
        <div class="field" style="margin:0"><label>Produit</label><input :value="ln.name" readonly></div>
        <div class="field" style="margin:0"><label>Qté</label><input :value="ln.qty" readonly></div>
        <div class="field" style="margin:0"><label>Lot</label><input v-model="ln.batchNo" type="text"></div>
        <div class="field" style="margin:0"><label>Péremption</label><input v-model="ln.expiryDate" type="text" inputmode="numeric" placeholder="MM/AAAA" :class="'exp-' + (expiryState(ln.expiryDate) || 'none')" :title="expiryHint(ln.expiryDate)"></div>
        <div v-if="ln.expiryDate && expiryState(ln.expiryDate) !== 'ok'" class="hint expHint" style="grid-column:1/-1;margin-top:-4px">{{ expiryHint(ln.expiryDate) }}</div>
      </div>
    </template>
    <template #footer><button class="btn primary" @click="saveEdit"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>
</template>

<script setup>
import StoreModeSelect from '../components/StoreModeSelect.vue';
import { lastStoreMode } from '../utils/storeMode.js';
import { ref, computed, onMounted, watch } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import ComboBox from '../components/ComboBox.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import ProductModal from '../components/ProductModal.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, num, r2, fmtNum, fmtDate, statusLabel, todayStr, parseExpiry, expiryState } from '../utils/format.js';
import { askApproval, approvalNeeded } from '../utils/approval.js';

const PAY_MODES = ['Virement', 'Chèque', 'Wave', 'Orange Money', 'Espèces (coffre)', 'Espèces (tiroir de caisse)'];
const INV_FILTERS = [['due', 'À payer'], ['late', 'En retard'], ['paid', 'Payées'], ['all', 'Toutes']];
const session = useSession();
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const rows = ref(null);
const detail = ref(null);
const form = ref(null);
const editing = ref(null);
const removing = ref(null);
const suppliers = ref([]);
const tab = ref('in');
const inv = ref(null);
const invFilter = ref('due');
const invDetail = ref(null);
const accounts = ref([]);
// correction d'une ligne de BL enregistré
const fix = ref(null);
const FIX_REASONS = ['Quantité mal saisie', 'Mauvais article choisi', 'Code fournisseur erroné', 'Gratuités oubliées', 'Ligne en double'];
const prodOpts = computed(() => pos.products.map((p) => ({ label: p.ProductName + (p.ProductCode ? ' · ' + p.ProductCode : ''), row: p })));
function startFix(it) {
  if (!pos.products.length) pos.ensureCatalog().catch(() => {});
  fix.value = { item: it, label: it.ProductName, productId: it.ProductID, qty: it.Qty, free: it.FreeQty || 0, code: it.RawCode || '', reason: '' };
}
async function saveFix() {
  const x = fix.value;
  const body = { quantity: num(x.qty), freeQuantity: num(x.free), productId: x.productId, code: String(x.code || '').trim(), reason: String(x.reason).trim() };
  const r = await ui.run('Correction du BL...', () => api.post('/purchases/' + encodeURIComponent(detail.value.purchase.PurchaseUUID) + '/lines/' + encodeURIComponent(x.item.PurchaseItemID) + '/correct', body));
  if (!r) return;
  ui.toast('Ligne corrigée : stock ajusté, titulaire prévenu.');
  fix.value = null;
  pos.invalidate();
  view(detail.value.purchase.PurchaseUUID);
  load();
}
const owner = computed(() => session.isAdmin || (session.user && session.user.role === 'Manager'));
/** Droit « Supprimer un achat » (titulaire par défaut) ; sans lui, la suppression demande le PIN d'un utilisateur qui l'a. */
const canDelete = computed(() => ((session.permissions && session.permissions.javaPermissions) || []).includes('purchase:delete'));
/** Droit « Créer et modifier les articles » : fiche d'un produit absent du catalogue créée depuis le BL. */
const canCreateProduct = computed(() => session.isAdmin || ((session.permissions && session.permissions.javaPermissions) || []).includes('catalog:write'));
const newProd = ref(null);
/** Fiche d'un produit absent du catalogue : nom tapé (ou code-barres scanné), code fournisseur retenu pour le fournisseur du BL. */
function askNewProduct(ln, text) {
  const t = String(text || '').trim();
  const code = /^\d{8,14}$/.test(t) ? t : '';
  newProd.value = { line: ln, prefill: { ProductName: code ? '' : t, Barcode: code, refQuery: t, PurchasePrice: ln && num(ln.rate) > 0 ? r2(num(ln.rate) / (ln.factor || 1)) : '', supplierId: form.value.supplierId || '' } };
}
/** Fiche créée : ajoutée à la liste des produits et choisie sur la ligne (ou sur une nouvelle ligne). */
function productCreated(r) {
  const p = r && r.product;
  const target = newProd.value && newProd.value.line;
  newProd.value = null;
  if (!p || !p.ProductID || !form.value) return;
  if (!pos.products.some((x) => x.ProductID === p.ProductID)) pos.products.push(p);
  let ln = target && form.value.lines.includes(target) ? target : form.value.lines.find((l) => !l.productId && !String(l.name || '').trim());
  if (!ln) { ln = blankLine(); form.value.lines.push(ln); }
  const rate = num(ln.rate);
  ln.name = p.ProductName;
  pickProduct(ln, p);
  if (rate > 0) ln.rate = rate;
  ln.created = true;
}
const invCols = [
  { key: 'InvoiceNo', label: 'Facture' }, { key: 'Date', label: 'Date', format: fmtDate }, { key: 'SupplierName', label: 'Fournisseur' },
  { key: 'Total', label: 'Total', num: true, format: (v) => m(v) }, { key: 'TaxAmount', label: 'dont TVA', num: true, format: (v) => m(v) },
  { key: 'PaidAmount', label: 'Payé', num: true, format: (v) => m(v) }, { key: 'Rest', label: 'Reste', num: true, format: (v) => m(v) },
  { key: 'Due', label: 'Échéance', format: fmtDate }, { key: 'State', label: 'Statut' }
];
const cols = [
  { key: 'PurchaseID', label: 'Achat' }, { key: 'Date', label: 'Date', format: fmtDate }, { key: 'SupplierName', label: 'Fournisseur' },
  { key: 'InvoiceNo', label: 'Facture' }, { key: 'Total', label: 'Total', num: true }, { key: 'PaidAmount', label: 'Payé', num: true },
  { key: 'PaymentStatus', label: 'Statut' }, { key: 'Status', label: 'Réception' }, { key: 'CreatedBy', label: 'Par' }
];
/** Explication de l'état d'une péremption saisie (MM/AAAA, JJ/MM/AAAA…). */
function expiryHint(v) {
  const st = expiryState(v);
  if (st === 'ok') return 'Péremption : ' + fmtDate(parseExpiry(v));
  if (st === 'past') return 'Péremption déjà passée (' + fmtDate(parseExpiry(v)) + ')';
  if (st === 'bad') return 'Date illisible : saisissez MM/AAAA ou JJ/MM/AAAA';
  return 'Péremption à renseigner (MM/AAAA ou JJ/MM/AAAA)';
}
const supplierOpts = computed(() => suppliers.value.filter((s) => s.Status === 'Active').map((s) => ({ label: s.SupplierName, row: s })));
const productOpts = computed(() => pos.products.map((p) => ({ label: p.ProductName, row: p })));
const blankLine = () => ({ productId: '', name: '', qty: '', rate: '', taxRate: 0, factor: 1, batchNo: '', expiryDate: '' });
const lineTotal = (ln) => r2(num(ln.qty) * num(ln.rate) * (1 + num(ln.taxRate) / 100));
const total = computed(() => (form.value ? r2(form.value.lines.reduce((a, ln) => a + lineTotal(ln), 0)) : 0));

async function load() { const r = await ui.run('Chargement...', () => api.get('/modules/purchases')); if (r) rows.value = r.rows; if (tab.value === 'inv') loadInv(); }
async function loadInv() { const r = await api.get('/purchases/invoices?filter=' + invFilter.value).catch((e) => { ui.toast(e.message, true); return null; }); if (r) inv.value = r; }
async function loadAccounts() { if (!accounts.value.length) accounts.value = ((await api.get('/finance/accounts').catch(() => ({ rows: [] }))).rows || []).filter((a) => a.Status === 'Active'); }
async function openInvoice(id) { const r = await ui.run('Chargement...', () => api.get('/purchases/' + encodeURIComponent(id) + '/detail')); if (r) invDetail.value = r; }
async function newInvoice() {
  if (!suppliers.value.length) suppliers.value = (await api.get('/modules/suppliers')).rows;
  if (owner.value) await loadAccounts();
  const f = await ui.form({ title: 'Facture hors commande', icon: 'wallet', okLabel: 'Enregistrer',
    fields: [
      { key: 'supplierId', label: 'Fournisseur *', type: 'select', required: true, options: suppliers.value.filter((x) => x.Status === 'Active').map((x) => ({ value: x.SupplierID, label: x.SupplierName })) },
      { key: 'invoiceNo', label: 'N° de facture' }, { key: 'date', label: 'Date de la facture', type: 'date', value: todayStr() },
      { key: 'total', label: 'Montant TTC *', type: 'number', required: true }, { key: 'vatAmount', label: 'dont TVA', type: 'number', value: 0 },
      { key: 'dueDate', label: 'Échéance (sinon : date + délai du fournisseur)', type: 'date' }, { key: 'notes', label: 'Objet' }
    ] });
  if (!f) return;
  const r = await ui.run('Enregistrement...', () => api.post('/purchases/invoices', { ...f, total: num(f.total), vatAmount: num(f.vatAmount) }));
  if (r) { ui.toast('Facture enregistrée.'); tab.value = 'inv'; loadInv(); }
}
async function setVat(row) {
  const f = await ui.form({ title: 'TVA de la facture ' + (row.InvoiceNo || row.PurchaseID), icon: 'wallet', okLabel: 'Enregistrer',
    fields: [{ key: 'vatAmount', label: `dont TVA (total ${m(row.Total)})`, type: 'number', value: row.TaxAmount }, { key: 'invoiceNo', label: 'N° de facture', value: row.InvoiceNo || '' }, { key: 'dueDate', label: 'Échéance', type: 'date', value: row.Due }] });
  if (!f) return;
  const ok = await ui.run('Enregistrement...', async () => { await api.post('/purchases/' + encodeURIComponent(row.PurchaseID) + '/vat', { ...f, vatAmount: num(f.vatAmount) }); return true; });
  if (ok) loadInv();
}
async function correctPay(x) {
  const f = await ui.form({ title: 'Corriger le paiement', icon: 'edit', okLabel: 'Corriger',
    fields: [{ key: 'amount', label: 'Montant', type: 'number', value: x.Amount }, { key: 'date', label: 'Date', type: 'date', value: x.Date }, { key: 'reference', label: 'Référence', value: x.Reference }, { key: 'reason', label: 'Motif *', required: true }] });
  if (!f) return;
  const ok = await ui.run('Correction...', async () => { await api.post('/supplier-payments/' + encodeURIComponent(x.PayID) + '/correct', { ...f, amount: num(f.amount) }); return true; });
  if (ok) { openInvoice(x.PurchaseID); loadInv(); load(); }
}
async function cancelPay(x) {
  const reason = await ui.prompt('Annuler le paiement', 'Motif * (le paiement reste visible, grisé)', '');
  if (!reason) return;
  const ok = await ui.run('Annulation...', async () => { await api.post('/supplier-payments/' + encodeURIComponent(x.PayID) + '/cancel', { reason }); return true; });
  if (ok) { openInvoice(x.PurchaseID); loadInv(); load(); }
}
async function view(id) { const r = await ui.run('Chargement...', () => api.get('/purchases/' + encodeURIComponent(id))); if (r) detail.value = r; }
async function openNew() {
  const ok = await ui.run('Préparation...', async () => {
    await pos.ensureCatalog();
    suppliers.value = (await api.get('/modules/suppliers')).rows;
    if (owner.value) await loadAccounts();
    return true;
  });
  if (ok) form.value = { supplierId: '', supplierName: '', date: todayStr(), invoiceNo: '', paidAmount: 0, paymentMode: 'Virement', accountId: '', paymentRef: '', notes: '', storeMode: lastStoreMode(), lines: [blankLine()] };
}
function pickProduct(ln, p) {
  ln.productId = p.ProductID;
  ln.pickedName = p.ProductName;
  ln.created = false;
  ln.factor = num(p.ConversionFactor) || 1;
  ln.rate = r2(num(p.PurchasePrice) * ln.factor);
  ln.taxRate = 0;
}
async function save() {
  const f = form.value;
  if (!f.supplierId) { ui.toast('Choisissez un fournisseur dans la liste.', true); return; }
  const typed = f.lines.filter((l) => (l.name || '').trim() || num(l.qty) > 0);
  const unpicked = typed.find((l) => !l.productId);
  if (unpicked) { ui.toast('Choisissez le produit dans la liste pour la ligne « ' + (unpicked.name || 'sans produit') + ' »' + (canCreateProduct.value ? ' ou créez sa fiche (option « Créer la fiche » de la liste).' : '.'), true); return; }
  const kept = f.lines.filter((l) => l.productId && num(l.qty) > 0);
  if (!kept.length) { ui.toast('Ajoutez au moins une ligne avec une quantité.', true); return; }
  const items = kept.map((l) => ({ productId: l.productId, productName: l.name, qty: num(l.qty), rate: num(l.rate), taxRate: num(l.taxRate), conversionFactor: l.factor, batchNo: (l.batchNo || '').trim(), expiryDate: expiryState(l.expiryDate) === 'ok' ? parseExpiry(l.expiryDate) : null }));
  const waiting = kept.filter((l) => expiryState(l.expiryDate) !== 'ok');
  if (waiting.length) {
    const go = await ui.confirm('Lignes sans péremption valide', waiting.length + ' ligne(s) sans date de péremption valide (' + waiting.map((l) => l.name).join(', ') + ') : elles seront enregistrées en attente de complétion et n\'entreront en stock qu\'une fois complétées (bouton Modifier du tableau). Les autres lignes entrent en stock tout de suite.', 'Enregistrer quand même');
    if (!go) return;
  }
  const r = await ui.run('Enregistrement de l\'achat...', () => api.post('/purchases', { supplierId: f.supplierId, date: f.date, invoiceNo: (f.invoiceNo || '').trim(), paidAmount: owner.value ? num(f.paidAmount) : 0, paymentMode: f.paymentMode, accountId: f.accountId, paymentRef: f.paymentRef, notes: f.notes, storeMode: f.storeMode || lastStoreMode(), items }));
  if (r) {
    ui.toast(r.pendingLines ? 'Achat ' + r.purchaseId + ' enregistré. ' + r.pendingLines + ' ligne(s) en attente de complétion (hors stock).' : 'Achat ' + r.purchaseId + ' enregistré. Stock mis à jour.');
    form.value = null; pos.invalidate(); pos.products = []; load();
  }
}
async function edit(row) {
  const r = await ui.run('Chargement...', () => api.get('/purchases/' + encodeURIComponent(row.PurchaseID)));
  if (!r) return;
  editing.value = {
    id: row.PurchaseID, purchase: r.purchase, invoiceNo: r.purchase.InvoiceNo || '', notes: r.purchase.Notes || '',
    lines: r.items.filter((it) => it.Pending).map((it) => ({ lineId: it.PurchaseItemID, name: it.ProductName, qty: it.Qty, batchNo: it.BatchNo || '', expiryDate: it.ExpiryDate ? fmtDate(it.ExpiryDate) : '', orig: it.ExpiryDate ? fmtDate(it.ExpiryDate) : '' }))
  };
}
async function saveEdit() {
  const e = editing.value;
  // une ligne dont la péremption n'a pas été retouchée reste simplement en attente
  const bad = e.lines.filter((l) => String(l.expiryDate || '').trim() && l.expiryDate !== l.orig && expiryState(l.expiryDate) !== 'ok');
  if (bad.length) { ui.toast(bad[0].name + ' : ' + expiryHint(bad[0].expiryDate) + '. Corrigez-la ou videz le champ pour laisser la ligne en attente.', true); return; }
  const lines = e.lines.filter((l) => expiryState(l.expiryDate) === 'ok').map((l) => ({ lineId: l.lineId, batchNo: (l.batchNo || '').trim(), expiryDate: parseExpiry(l.expiryDate) }));
  const r = await ui.run('Enregistrement...', () => api.post('/purchases/' + encodeURIComponent(e.id) + '/update', { invoiceNo: (e.invoiceNo || '').trim(), notes: e.notes, lines }));
  if (!r) return;
  ui.toast(r.completed ? r.completed + ' ligne(s) validée(s), stock mis à jour.' + (r.pendingLines ? ' ' + r.pendingLines + ' ligne(s) encore en attente.' : '') : 'Achat modifié.');
  editing.value = null;
  if (r.completed) { pos.invalidate(); pos.products = []; }
  load();
}
async function pay(p) {
  await loadAccounts();
  const rest = r2(num(p.Total) - num(p.PaidAmount));
  const f = await ui.form({ title: 'Payer ' + p.SupplierName + (p.InvoiceNo ? ' · ' + p.InvoiceNo : ''), icon: 'wallet', okLabel: 'Payer',
    fields: [
      { key: 'amount', label: `Montant * (reste ${m(rest)})`, type: 'number', required: true, value: rest },
      { key: 'mode', label: 'Moyen', type: 'select', options: PAY_MODES, value: 'Virement' },
      { key: 'accountId', label: 'Compte (sauf espèces du tiroir)', type: 'select', options: [{ value: '', label: 'Compte principal du moyen' }, ...accounts.value.map((a) => ({ value: a.AccountID, label: a.Name + ' (' + a.Kind + ')' }))] },
      { key: 'date', label: 'Date', type: 'date', value: todayStr() }, { key: 'reference', label: 'Référence (n° de virement, chèque…)' }
    ] });
  if (!f) return;
  const ok = await ui.run('Enregistrement...', () => api.post('/purchases/' + encodeURIComponent(p.PurchaseID) + '/pay', { ...f, amount: num(f.amount) }));
  if (ok) { ui.toast('Paiement enregistré.'); load(); }
}
/** BL saisi par erreur (en double…) : récapitulatif de l'achat et de son effet sur le stock, puis suppression avec motif. */
async function askDelete(row) {
  const r = await ui.run('Préparation...', () => api.get('/purchases/' + encodeURIComponent(row.PurchaseID) + '/deletion-preview'));
  if (r) removing.value = { id: row.PurchaseID, p: r.preview, reason: '' };
}
async function confirmDelete() {
  const d = removing.value;
  const reason = String(d.reason || '').trim();
  if (!reason) { ui.toast('Indiquez le motif de la suppression.', true); return; }
  let approvalToken = null;
  for (let attempt = 0; attempt < 3; attempt++) {
    ui.loading(true, "Suppression de l'achat...");
    try {
      await api.post('/purchases/' + encodeURIComponent(d.id) + '/delete', { reason, approvalToken });
      ui.loading(false);
      ui.toast('Achat ' + d.p.PurchaseID + ' supprimé : stock mis à jour' + (d.p.invoiceNumber ? ', facture annulée.' : '.'));
      removing.value = null; pos.invalidate(); pos.products = []; load();
      return;
    } catch (e) {
      ui.loading(false);
      const perm = approvalNeeded(e);
      if (!perm) { ui.error(e); return; }
      const a = await askApproval(perm, e.code === 'APPROVAL_INVALID' ? 'La validation précédente a expiré : à refaire.' : "Suppression de l'achat " + d.p.PurchaseID + '.');
      if (!a) return;
      approvalToken = a.token;
    }
  }
}
// hub : onglet imposé par la page « Achat / Approvisionnement » (in = réceptions, inv = factures fournisseurs)
const props = defineProps({ hub: { type: String, default: '' } });
watch(() => props.hub, (k) => { if (k && k !== tab.value) { tab.value = k; if (k === 'inv') loadInv(); } });
onMounted(() => { if (props.hub) tab.value = props.hub; load(); });
</script>

<style scoped>
.seg { display: flex; gap: 6px; flex-wrap: wrap; }
.seg button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; cursor: pointer; }
.seg button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
input.exp-ok { border-color: var(--ok-ink, #1a7f37); }
input.exp-past, input.exp-bad { border-color: var(--bad-ink, #c62828); }
input.exp-none { border-color: var(--warn-ink, #b26a00); }
.delAlert { display: flex; gap: 10px; align-items: flex-start; margin: 12px 0; padding: 10px 12px; border-radius: 10px; background: var(--bad-bg); color: var(--bad-ink); border: 1px solid currentColor; line-height: 1.45; }
.delAlert .ic { flex: none; margin-top: 2px; }
.delAlert.block { background: var(--warn-bg); color: var(--warn-ink); }
.expHint { color: var(--warn-ink, #b26a00); }
</style>
