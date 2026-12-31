<template>
  <PageHead :compact="!!hub" title="Achats" sub="Entrées de stock fournisseurs, factures, échéances et paiements.">
    <button v-if="session.canWrite('purchases') && tab === 'in'" class="btn primary" @click="openNew"><AppIcon name="plus" :size="15" />Nouvel achat</button>
    <button v-if="session.canWrite('purchases') && tab === 'inv'" class="btn primary" @click="newInvoice"><AppIcon name="plus" :size="15" />Facture hors commande</button>
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>
  <div v-if="!hub" class="seg mb14"><button :class="{ on: tab === 'in' }" @click="tab = 'in'">Réceptions</button><button :class="{ on: tab === 'inv' }" @click="tab = 'inv'; loadInv()">Factures fournisseurs</button><button :class="{ on: tab === 'trash' }" @click="tab = 'trash'; loadTrash()">Corbeille</button></div>

  <!-- corbeille : achats supprimés et brouillons de BL annulés, restaurables -->
  <template v-if="tab === 'trash'">
    <p class="fHint mb14">Achats supprimés (BL saisi deux fois, erreur…) et brouillons de BL annulés. « Restaurer » remet l'achat dans la liste : ses boîtes rentrent en stock (même lot, même péremption) et sa facture est rouverte ; les paiements retirés à la suppression sont à ressaisir.</p>
    <div v-if="!trash" class="skel" style="height:300px"></div>
    <DataTable v-else :rows="trash" :columns="trashCols" export-name="Corbeille_achats" empty-icon="trash">
      <template #cell-PurchaseID="{ row }"><b>{{ row.PurchaseID }}</b></template>
      <template #cell-Kind="{ row }"><span class="pill" :class="row.Recorded ? 'warn' : ''">{{ row.Kind }}</span></template>
      <template #actions="{ row }">
        <button class="rowBtn" title="Détail" @click="view(row.PurchaseUUID)"><AppIcon name="eye" :size="14" /></button>
        <button v-if="session.canWrite('purchases')" class="rowBtn" :title="row.Recorded ? 'Restaurer l\'achat (stock remis)' : 'Restaurer le brouillon'" :aria-label="'Restaurer ' + row.PurchaseID" @click="restore(row)"><AppIcon name="trashrestore" :size="14" /></button>
      </template>
    </DataTable>
  </template>

  <template v-else-if="tab === 'inv'">
    <div v-if="inv" class="sumChips mb14">
      <div class="sumChip">Dû aux fournisseurs<b>{{ m(inv.totals.due) }}</b></div>
      <div class="sumChip">En retard<b style="color:var(--danger)">{{ m(inv.totals.late) }}</b></div>
      <div class="sumChip">À payer sous 7 jours<b>{{ m(inv.totals.within7) }}</b></div>
      <button class="btn secondary sm groupsBtn" title="Factures récapitulatives payées en une fois" @click="groups = { openId: '' }"><AppIcon name="list" :size="14" />Règlements groupés</button>
    </div>
    <div class="seg mb14"><button v-for="f in INV_FILTERS" :key="f[0]" :class="{ on: invFilter === f[0] }" @click="invFilter = f[0]; loadInv()">{{ f[1] }}</button></div>
    <div v-if="!inv" class="skel" style="height:300px"></div>
    <DataTable v-else :rows="inv.rows" :columns="invCols" export-name="Factures_fournisseurs" empty-icon="cart" date-presets>
      <!-- sélection filtrée (fournisseur, période…) : totaux HT, TVA, TTC et règlement en une fois -->
      <template #summary="{ rows: sel, narrowed, filters }">
        <InvoiceSelectionBar v-if="narrowed && sel.length" :rows="sel" :filters="filters" :can-settle="session.canWrite('purchases')" @settle="openSettle" />
        <p v-else-if="!narrowed" class="fHint mb14">Facture récapitulative du fournisseur (par quinzaine, par mois) ? Bouton « Filtres » : choisissez le fournisseur et la période (raccourcis 1re / 2e quinzaine) ; le total HT, TVA et TTC de la sélection s'affiche, avec « Régler la sélection » pour tout payer en une fois.</p>
      </template>
      <template #cell-InvoiceNo="{ row }"><b>{{ row.InvoiceNo || row.BLs || row.PurchaseID }}</b><span v-if="row.Kind === 'bl'" class="pill" style="margin-left:5px" title="BL validé encore sans facture du fournisseur">BL sans facture</span><span v-else-if="row.Origin === 'invoice'" class="pill" style="margin-left:5px">hors commande</span><template v-if="row.InvoiceNo && row.BLs && row.BLs !== row.InvoiceNo"><br><small class="sub">{{ row.BLs }}</small></template></template>
      <template #cell-State="{ row }"><span class="pill" :class="row.State === 'Payée' ? 'ok' : row.State === 'En retard' ? 'warn' : ''">{{ row.State }}<template v-if="row.DaysLate"> ({{ row.DaysLate }} j)</template></span></template>
      <template #actions="{ row }">
        <button v-if="row.Kind === 'bl'" class="rowBtn" title="Détail du BL" @click="view(row.DeliveryID)"><AppIcon name="eye" :size="14" /></button>
        <button v-else class="rowBtn" title="Détail et paiements" @click="openInvoice(row.PurchaseID)"><AppIcon name="eye" :size="14" /></button>
        <button v-if="row.Rest > 0 && session.canWrite('purchases')" class="rowBtn" title="Payer" @click="pay(row)"><AppIcon name="wallet" :size="14" /></button>
        <button v-if="session.canWrite('purchases') && row.Origin !== 'Reprise'" class="rowBtn" :title="row.Kind === 'bl' ? 'Saisir la facture du fournisseur : n°, TVA, échéance' : 'TVA, n° et échéance de la facture'" @click="setVat(row)"><b style="font-size:10px">TVA</b></button>
      </template>
    </DataTable>
  </template>

  <SupplierSettleModal v-if="settle" :rows="settle.rows" :period-from="settle.periodFrom" :period-to="settle.periodTo" :accounts="accounts" @close="settle = null" @done="settled" />
  <SettlementsModal v-if="groups" :open-id="groups.openId" :can-write="session.canWrite('purchases')" :owner="owner" @close="groups = null" @changed="loadInv(); load()" />

  <div v-if="tab === 'in' && drafts.length" class="draftBox mb14">
    <div class="draftHead"><AppIcon name="doc" :size="16" /><b>Brouillons de BL ({{ drafts.length }})</b><span class="fHint">Saisies mises de côté : reprenez-les là où vous vous êtes arrêté. Rien n'est en stock tant que le BL n'est pas enregistré.</span></div>
    <div v-for="d in drafts" :key="d.id" class="draftRow">
      <span class="dMain"><b>{{ d.supplierName || 'Fournisseur à choisir' }}</b><template v-if="d.reference"> · n° {{ d.reference }}</template><small>{{ d.lines }} ligne(s) · {{ m(d.total) }} · {{ d.updatedBy || d.createdBy }} · {{ fmtDateTime(d.updatedAt) }}</small></span>
      <span class="dBtns">
        <button v-if="session.canWrite('purchases')" class="btn primary sm" @click="resumeDraft(d)"><AppIcon name="play" :size="13" />Reprendre</button>
        <button v-if="session.canWrite('purchases')" class="btn ghost sm" @click="dropDraft(d)"><AppIcon name="trash" :size="13" />Supprimer</button>
      </span>
    </div>
  </div>
  <template v-if="tab === 'in'">
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="rows" :columns="cols" export-name="Achats" empty-icon="cart" compact>
    <template #cell-PurchaseID="{ row, value }"><b>{{ value }}</b><br><small class="sub">{{ fmtDate(row.Date) }}<template v-if="row.CreatedBy"> · {{ row.CreatedBy }}</template></small></template>
    <template #cell-SupplierName="{ row, value }">{{ value }}<br><small class="sub">{{ row.InvoiceNo ? 'facture ' + row.InvoiceNo : 'facture non renseignée' }}</small></template>
    <template #cell-Total="{ row, value }"><b>{{ m(value) }}</b><br><small class="sub">HT {{ m(row.Subtotal) }} · TVA {{ m(row.TaxAmount) }}</small></template>
    <template #cell-PaidAmount="{ value }">{{ m(value) }}</template>
    <template #cell-PaymentStatus="{ value }"><StatusPill :status="value" /></template>
    <template #cell-InvoiceNo="{ value }"><span v-if="value">{{ value }}</span><span v-else class="fHint">non renseigné</span></template>
    <template #cell-Status="{ row }"><span v-if="row.PendingLines" class="pill warn" title="Lignes enregistrées sans péremption valide : hors stock jusqu'à leur complétion">À compléter ({{ row.PendingLines }})</span><span v-else class="pill ok">En stock</span></template>
    <template #actions="{ row }">
      <button class="rowBtn" title="Détail" @click="view(row.PurchaseID)"><AppIcon name="eye" :size="14" /></button>
      <button v-if="session.canWrite('purchases')" class="rowBtn" :title="row.PendingLines ? 'Modifier / compléter les lignes en attente, ajouter un produit oublié' : 'Modifier (n° de facture, notes, produit oublié)'" @click="edit(row)"><AppIcon name="edit" :size="14" /></button>
      <button v-if="row.PaymentStatus !== 'Paid' && session.canWrite('purchases')" class="rowBtn" title="Enregistrer un paiement" @click="pay(row)"><AppIcon name="wallet" :size="14" /></button>
      <button v-if="session.canWrite('purchases')" class="rowBtn del" :title="canDelete ? 'Mettre cet achat à la corbeille' : 'Mettre cet achat à la corbeille (validation du titulaire)'" :aria-label="'Supprimer l\'achat ' + row.PurchaseID" @click="askDelete(row)"><AppIcon name="trash" :size="14" /></button>
    </template>
  </DataTable>
  </template>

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
        L'opération est tracée dans le journal et le titulaire est prévenu. L'achat va dans la <b>corbeille</b> : il peut être restauré (stock remis, facture rouverte).</div>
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
      <button class="btn danger" :disabled="!!removing.p.blockers.length || !String(removing.reason || '').trim()" @click="confirmDelete"><AppIcon name="trash" :size="15" />Mettre à la corbeille</button>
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
      <span class="tl">{{ fmtDate(x.Date) }} · {{ x.Mode }}{{ x.AccountName ? ' (' + x.AccountName + ')' : '' }}{{ x.Reference ? ' · ' + x.Reference : '' }}<template v-if="x.Cancelled === 'YES'"> · annulé : {{ x.CancelReason }}</template><span v-if="x.SettlementID" class="pill info">règlement groupé</span><br v-if="x.Note"><small v-if="x.Note" style="color:var(--muted)">{{ x.Note }}</small></span>
      <span style="display:flex;gap:6px;align-items:center"><b>{{ m(x.Amount) }}</b>
        <button v-if="x.SettlementID" class="btn ghost sm" @click="groups = { openId: x.SettlementID }">Voir le règlement</button>
        <template v-else-if="owner && x.Cancelled !== 'YES'"><button class="btn ghost sm" @click="correctPay(x)">Corriger</button><button class="btn ghost sm" @click="cancelPay(x)">Annuler</button></template></span>
    </div>
  </AppModal>

  <AppModal v-if="detail" :title="'Achat ' + detail.purchase.PurchaseID" icon="cart" size="xl" @close="detail = null">
    <div class="sumChips">
      <div class="sumChip">Fournisseur<b>{{ detail.purchase.SupplierName }}</b></div><div class="sumChip">Total HT<b>{{ m(detail.purchase.Subtotal) }}</b></div>
      <div class="sumChip">TVA<b>{{ m(detail.purchase.TaxAmount) }}</b></div><div class="sumChip">Total TTC<b>{{ m(detail.purchase.Total) }}</b></div>
      <div class="sumChip">Payé<b>{{ m(detail.purchase.PaidAmount) }}</b></div><div class="sumChip">Statut<b>{{ statusLabel(detail.purchase.PaymentStatus) }}</b></div>
      <div class="sumChip">N° facture<b>{{ detail.purchase.InvoiceNo || '—' }}</b></div>
    </div>
    <p v-if="detail.purchase.PendingLines" class="fHint" style="margin:8px 0">{{ detail.purchase.PendingLines }} ligne(s) en attente de complétion : elles n'entreront en stock qu'une fois la péremption renseignée (bouton Modifier).</p>
    <p v-if="session.canWrite('purchases') && detail.purchase.Validated" class="fHint" style="margin:8px 0">Erreur sur une ligne (article, code, quantité, gratuites, prix cession, TVA, prix public, lot, péremption) ? Bouton « Corriger » : le stock est ajusté, la facture non réglée suit, le titulaire est prévenu. Produit livré mais absent du BL : « Ajouter un produit oublié ».</p>
    <p v-else-if="detail.purchase.Status === 'Cancelled'" class="fHint" style="margin:8px 0">Achat dans la corbeille : restaurez-le pour le corriger.</p>
    <div class="tScroll"><table class="dt compact">
      <thead><tr><th>Médicament</th><th class="num">Qté</th><th class="num">P. cession</th><th class="num">TVA</th><th class="num">P. public</th><th>Lot · péremption</th><th class="num">Total HT</th><th></th></tr></thead>
      <tbody><tr v-for="it in detail.items" :key="it.PurchaseItemID"><td class="wrapCell">{{ it.ProductName }} <span v-if="it.Pending" class="pill warn">en attente, hors stock</span><span v-if="it.NotDelivered" class="pill warn">non livré : avoir à réclamer</span><br><small class="sub">code {{ it.RawCode || '—' }}</small></td>
        <td class="num">{{ it.Qty }}<small v-if="it.FreeQty" class="sub"> + {{ it.FreeQty }} UG</small><br><small class="sub">stock {{ it.NotDelivered ? 0 : it.StockQty }}</small></td><td class="num">{{ m(it.Rate) }}</td><td class="num">{{ it.TaxRate }} %</td><td class="num">{{ it.SalePrice ? m(it.SalePrice) : '—' }}</td><td>{{ it.BatchNo || '—' }}<br><small class="sub">{{ fmtDate(it.ExpiryDate) || 'sans péremption' }}</small></td><td class="num"><b>{{ m(it.LineTotal) }}</b></td>
        <td><button v-if="session.canWrite('purchases') && detail.purchase.Validated" class="btn ghost sm" @click="startFix(it)"><AppIcon name="edit" :size="13" />Corriger</button></td></tr></tbody>
    </table></div>
    <template v-if="session.canWrite('purchases') && detail.purchase.Validated" #footer>
      <button class="btn secondary" title="Produit livré mais oublié à la saisie (ou absent du fichier chargé) : il est ajouté au BL et entre en stock" @click="forgotFromDetail"><AppIcon name="plus" :size="15" />Ajouter un produit oublié</button>
    </template>
  </AppModal>

  <!-- correction d'une ligne d'un BL enregistré : article, code, quantités, prix, TVA, prix public, lot, péremption -->
  <AppModal v-if="fix" :title="'Corriger la ligne : ' + fix.item.ProductName" icon="edit" size="lg" @close="fix = null">
    <div class="field"><label>Article</label><ComboBox v-model="fix.label" :options="prodOpts" :free="false" placeholder="Nom, DCI ou code..." @pick="(o) => { fix.productId = o.row.ProductID; }" /></div>
    <div class="fGrid">
      <div class="field"><label>Code du fournisseur</label><input v-model="fix.code" type="text" maxlength="60" placeholder="code sur le BL"></div>
      <div class="field"><label>Quantité facturée</label><input v-model.number="fix.qty" type="number" min="0" step="1"></div>
      <div class="field"><label>Gratuites (UG)</label><input v-model.number="fix.free" type="number" min="0" step="1"></div>
      <div class="field"><label>Prix cession HT</label><input v-model.number="fix.rate" type="number" min="0" step="any"></div>
      <div class="field"><label>TVA</label><select v-model.number="fix.taxRate"><option v-for="t in [...new Set([0, 18, num(fix.taxRate)])].sort((a, b) => a - b)" :key="t" :value="t">{{ t }} %</option></select></div>
      <div class="field"><label>Prix public</label><input v-model.number="fix.salePrice" type="number" min="0" step="any" :readonly="!canPrice" :title="canPrice ? 'Nouveau prix de vente de la fiche article' : 'Droit « Modifier les prix » nécessaire'"></div>
      <div class="field"><label>N° de lot</label><input v-model="fix.batchNo" type="text" maxlength="60"></div>
      <div class="field"><label>Péremption</label><input v-model="fix.expiryDate" type="text" inputmode="numeric" placeholder="MM/AAAA" maxlength="10" :class="'exp-' + (expiryState(fix.expiryDate) || 'none')" :title="expiryHint(fix.expiryDate)" @input="maskExpiry(fix)"></div>
    </div>
    <div v-if="fix.expiryDate && fix.expiryDate !== fix.orig.expiryDate && expiryState(fix.expiryDate) !== 'ok'" class="hint expHint" style="margin:-4px 0 8px">{{ expiryHint(fix.expiryDate) }}</div>
    <div class="sumChips" style="margin:4px 0 10px">
      <div class="sumChip">Total HT de la ligne<b>{{ m(r2(num(fix.qty) * num(fix.rate))) }}</b></div>
      <div class="sumChip">Avant<b>{{ m(r2(num(fix.orig.qty) * num(fix.orig.rate))) }}</b></div>
    </div>
    <div class="field"><label>Motif de la correction *</label><ComboBox v-model="fix.reason" :options="FIX_REASONS" placeholder="ex. Quantité mal saisie" /></div>
    <p class="fHint">{{ fix.item.Pending ? 'Ligne en attente : rien n\'est encore en stock ; avec une péremption valide, elle entre en stock.' : 'Le stock suit la correction ; un lot ou une péremption corrigés déplacent les boîtes encore en stock vers le bon lot. La facture du fournisseur non réglée suit le nouveau total.' }} Le titulaire est prévenu (notification et WhatsApp).</p>
    <template #footer>
      <button class="btn ghost" @click="fix = null">Annuler</button>
      <button class="btn primary" :disabled="!String(fix.reason || '').trim()" @click="saveFix"><AppIcon name="check" :size="15" />Enregistrer la correction</button>
    </template>
  </AppModal>

  <AppModal v-if="form" :title="form.draftId ? 'Achat (brouillon repris)' : 'Nouvel achat'" icon="cart" size="xl" sticky @close="closeForm">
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
    <!-- BL d'une commande fournisseur : lignes reprises de la commande, pointées au scan, commande soldée à l'enregistrement -->
    <div v-if="form.orderId" class="ordBar">
      <AppIcon name="truck" :size="16" />
      <span>BL de la commande <b>{{ form.orderNumber || '' }}</b> : scannez chaque produit reçu (ou cochez « reçu ») et corrigez la quantité si la livraison diffère.
        La commande est soldée, ou marquée reçue en partie, à l'enregistrement. <b>{{ orderPointed }}/{{ orderLines }}</b> ligne(s) pointée(s).</span>
      <button class="btn ghost sm" type="button" title="Garder les lignes mais ne plus relier ce BL à la commande" @click="detachOrder">Détacher</button>
    </div>
    <div v-else-if="supplierOrders.length" class="ordBar soft">
      <AppIcon name="truck" :size="16" />
      <span>Commande{{ supplierOrders.length > 1 ? 's' : '' }} attendue{{ supplierOrders.length > 1 ? 's' : '' }} chez ce fournisseur : reprenez ses lignes (quantités restantes et prix) au lieu de tout saisir.</span>
      <button v-for="o in supplierOrders" :key="o.id" class="btn secondary sm" type="button" @click="useOrder(o)">Reprendre {{ o.number }} ({{ o.lines.length }} ligne{{ o.lines.length > 1 ? 's' : '' }}{{ o.status === 'PARTIAL' ? ', reçue en partie' : '' }})</button>
    </div>
    <h4 style="margin:14px 0 8px">Saisie manuelle du bon de livraison</h4>
    <div class="scanBar">
      <AppIcon name="search" :size="15" />
      <input ref="scanEl" v-model="scan" type="text" autocomplete="off" role="combobox" aria-autocomplete="list" :aria-expanded="sugOpen" aria-controls="blSug"
        :placeholder="'Rechercher : nom, DCI, code ' + supLabel + ', CIP ou code-barres (↑ ↓ puis Entrée)'" @keydown="onScanKey" @focus="sugOpen = true" @blur="sugOpen = false" @input="sugOpen = true; sugHi = 0">
      <button class="btn secondary sm" :disabled="!String(scan).trim()" @click="scanAdd"><AppIcon name="plus" :size="13" />Ajouter</button>
      <div v-if="sugOpen && String(scan).trim()" id="blSug" class="sugList" role="listbox">
        <div v-for="(p, i) in suggestions" :key="p.ProductID" class="sugOpt" :class="{ hl: i === sugHi }" role="option" :aria-selected="i === sugHi" @mousedown.prevent="addProduct(p)" @mouseenter="sugHi = i">
          <span class="sName">{{ p.ProductName }}<small v-if="p.DCI"> · {{ p.DCI }}</small></span>
          <span class="sMeta">{{ [p.ProductCode, p.Barcode].filter(Boolean).join(' · ') }} · stock {{ stockLabel(p, p.CurrentStock) }} · cession {{ m(p.PurchasePrice) }} · public {{ m(p.SellingPrice) }}</span>
        </div>
        <div v-if="!suggestions.length" class="sugEmpty">Aucun produit ne correspond à « {{ String(scan).trim() }} ».</div>
        <div v-if="canCreateProduct" class="sugOpt create" :class="{ hl: sugHi === suggestions.length }" role="option" :aria-selected="sugHi === suggestions.length" @mousedown.prevent="createFromScan" @mouseenter="sugHi = suggestions.length">
          <span class="sName"><AppIcon name="plus" :size="13" /> Ajouter « {{ String(scan).trim() }} » comme nouveau produit</span><span class="sMeta">fiche créée par-dessus le BL, la saisie continue ensuite</span>
        </div>
      </div>
    </div>
    <div class="tScroll blWrap"><div class="blGrid blHead">
      <span>Médicament</span><span :title="'Code de l\'article chez ' + supLabel">Code {{ supLabel }}</span><span class="r">Qté</span><span class="r" title="Unités gratuites">UG</span><span class="r" title="Prix cession HT">P. cession</span><span>TVA</span>
      <span class="r" title="Prix public">P. public</span><span title="Ch : vendu au détail">Ch</span><span>Lot</span><span title="Péremption">Péremp.</span><span>Livré</span><span class="r">Total HT</span><span></span>
    </div>
    <template v-for="(ln, i) in form.lines" :key="i">
      <div class="blGrid" :class="{ off: ln.delivered === false }">
        <ComboBox v-model="ln.name" :options="productOpts" :free="false" :create="canCreateProduct ? 'Créer la fiche' : ''" placeholder="Nom, DCI, CIP..."
          @update:model-value="(v) => { if (ln.productId && v !== ln.pickedName) ln.productId = ''; }" @pick="(o) => pickProduct(ln, o.row)" @create="(t) => askNewProduct(ln, t)" />
        <input v-model="ln.supplierCode" type="text" maxlength="60" :placeholder="'code ' + supLabel" title="Code de l'article chez le fournisseur (retenu pour les prochains BL)">
        <input v-model.number="ln.qty" class="r" type="number" step="any" min="0" title="Quantité facturée (Entrée : retour à la recherche)" :data-bl-qty="i" @keydown.enter.prevent="backToScan">
        <input v-model.number="ln.freeQty" class="r" type="number" step="1" min="0" title="Boîtes gratuites données en plus par le fournisseur (UG) : elles entrent en stock sans être facturées">
        <input v-model.number="ln.rate" class="r" type="number" step="any" min="0" title="Prix cession HT (prix d'achat d'une boîte)">
        <select v-model.number="ln.taxRate" title="TVA de la ligne"><option v-for="t in vatOptions(ln)" :key="t" :value="t">{{ t }} %</option></select>
        <input v-model.number="ln.salePrice" class="r" type="number" step="any" min="0" :readonly="!canPrice"
          :title="canPrice ? 'Prix public (prix de vente) : la fiche article est mise à jour à l\'entrée en stock' : 'Prix de vente de la fiche ; le changer demande le droit « Modifier les prix »'">
        <button type="button" class="chBtn" :class="{ on: ln.ch.on }" :disabled="ln.ch.locked || !ln.productId" :title="ln.ch.locked ? 'Déjà vendu au détail (réglé sur la fiche)' : 'Vendu au détail ? Cliquez pour changer'" @click="ln.ch.on = !ln.ch.on">{{ ln.ch.on ? 'Oui' : 'Non' }}</button>
        <input v-model="ln.batchNo" type="text" maxlength="60" :placeholder="ln.lastLot ? 'dernier : ' + ln.lastLot : 'n° de lot'">
        <input v-model="ln.expiryDate" type="text" inputmode="numeric" placeholder="MM/AAAA" maxlength="10" :class="[ln.delivered === false ? '' : 'exp-' + (expiryState(ln.expiryDate) || 'none'), { proposed: ln.expiryProposed && ln.delivered !== false }]"
          :title="ln.expiryProposed ? 'Dernière péremption enregistrée pour ce produit : vérifiez-la sur les boîtes' : expiryHint(ln.expiryDate)" @input="maskExpiry(ln); ln.expiryProposed = false">
        <button class="livre" :class="ln.delivered === false ? 'no' : 'yes'" :title="ln.delivered === false ? 'Facturé mais non livré : hors stock, avoir à réclamer' : 'Livré : entre en stock'" @click="ln.delivered = ln.delivered === false">{{ ln.delivered === false ? 'Non' : 'Oui' }}</button>
        <span class="r tot">{{ m(lineHt(ln)) }}<small v-if="ln.delivered === false">avoir attendu</small></span>
        <button class="rowBtn del" :disabled="form.lines.length === 1" title="Retirer la ligne" @click="form.lines.splice(i, 1)"><AppIcon name="trash" :size="14" /></button>
      </div>
      <LineRetail v-if="ln.ch.on" :ch="ln.ch" :sale="ln.salePrice" :can-price="canPrice" />
      <div v-if="ln.productId && ln.delivered !== false && ln.expiryProposed && expiryState(ln.expiryDate) === 'ok'" class="hint propHint blHint">Péremption proposée : dernière date enregistrée pour ce produit ({{ ln.expiryDate }}). Vérifiez-la sur les boîtes et corrigez-la si besoin. <button class="btn ghost sm" @click="ln.expiryProposed = false">Date vérifiée</button></div>
      <div v-if="ln.productId && ln.delivered !== false && expiryState(ln.expiryDate) !== 'ok'" class="hint expHint blHint">{{ expiryHint(ln.expiryDate) }} — la ligne sera enregistrée en attente de complétion, hors stock.</div>
      <div v-if="ln.factor > 1" class="hint blHint">→ {{ fmtNum((num(ln.qty) + num(ln.freeQty)) * ln.factor) }} unités de vente ajoutées au stock (facteur {{ ln.factor }})</div>
      <div v-if="ln.productId && canPrice && num(ln.salePrice) > 0 && ln.catalogSale && num(ln.salePrice) !== ln.catalogSale" class="hint blHint" style="color:var(--price)">Prix public : {{ m(ln.catalogSale) }} → {{ m(ln.salePrice) }} sur la fiche à l'entrée en stock.</div>
      <div v-if="ln.created" class="hint blHint" style="color:var(--price)">Fiche créée pour ce BL.</div>
      <div v-if="form.orderId && ln.fromOrder" class="hint blHint ordHint" :class="{ ok: ln.checked }">
        <label><input v-model="ln.checked" type="checkbox"> {{ ln.checked ? 'Reçu (pointé)' : 'À pointer' }}</label> · commandé : {{ fmtNum(ln.ordered) }}<template v-if="ln.checked && num(ln.qty) !== num(ln.ordered)"> · <b>livré {{ fmtNum(ln.qty) }}</b></template>
      </div>
    </template></div>
    <div class="rowFlex" style="gap:8px;flex-wrap:wrap;align-items:center;margin-top:8px">
      <button class="btn secondary sm" @click="form.lines.push(blankLine())"><AppIcon name="plus" :size="13" />Ajouter une ligne</button>
      <button v-if="canCreateProduct" class="btn ghost sm" @click="askNewProduct(null, '')"><AppIcon name="box" :size="13" />Nouveau produit (absent du catalogue)</button>
      <span class="fHint">{{ canCreateProduct ? 'Produit introuvable dans la liste : tapez son nom puis « Créer la fiche », sans quitter le BL.' : 'Produit absent du catalogue : sa fiche est créée par un utilisateur qui a le droit « Créer et modifier les articles ».' }}</span>
    </div>
    <div class="sumChips" style="margin-top:12px">
      <div class="sumChip">Boîtes<b>{{ fmtNum(totals.boxes) }}</b></div>
      <div class="sumChip">Total HT<b>{{ m(totals.ht) }}</b></div>
      <div class="sumChip">TVA<b>{{ m(totals.vat) }}</b></div>
      <div class="sumChip">Total TTC<b>{{ m(totals.ttc) }}</b></div>
      <div v-if="totals.missing" class="sumChip warn">Non livré (avoir à réclamer)<b>{{ m(totals.missing) }}</b></div>
    </div>
    <div class="field"><label>Notes</label><input v-model="form.notes" type="text"></div>
    <template #footer>
      <span v-if="form.draftSavedAt" class="fHint draftNote">Brouillon enregistré à {{ form.draftSavedAt }}</span>
      <button class="btn secondary" :disabled="draftBusy" title="Mettre la saisie de côté (caisse, autre tâche) et la reprendre plus tard" @click="toDraft"><AppIcon name="doc" :size="15" />Mettre en brouillon</button>
      <button class="btn primary" @click="save"><AppIcon name="check" :size="15" />Enregistrer l'entrée en stock</button>
    </template>
  </AppModal>

  <!-- fiche d'un produit absent du catalogue, créée par-dessus le BL en cours de saisie -->
  <ProductModal v-if="newProd" :prefill="newProd.prefill" @close="newProd = null" @saved="productCreated" />

  <AppModal v-if="editing" :title="'Modifier l\'achat ' + editing.purchase.PurchaseID" icon="edit" size="xl" sticky @close="closeEdit">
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
      <p class="fHint" style="margin:0 0 8px">Renseignez une péremption valide : la ligne est alors validée et son stock mis à jour, avec les quantités, prix et détail indiqués. Une ligne laissée vide reste en attente. Quantité, prix cession ou TVA changés : la facture non réglée suit et le titulaire est prévenu.</p>
      <div v-for="ln in editing.lines" :key="ln.lineId" class="pend">
        <b>{{ ln.name }}</b>
        <div class="pendGrid">
          <div class="field"><label>Qté</label><input v-model.number="ln.qty" type="number" min="0" step="1"></div>
          <div class="field"><label title="Unités gratuites">UG</label><input v-model.number="ln.freeQty" type="number" min="0" step="1"></div>
          <div class="field"><label>P. cession HT</label><input v-model.number="ln.rate" type="number" min="0" step="any"></div>
          <div class="field"><label>TVA</label><select v-model.number="ln.taxRate"><option v-for="t in vatOptions(ln)" :key="t" :value="t">{{ t }} %</option></select></div>
          <div class="field"><label>P. public</label><input v-model.number="ln.salePrice" type="number" min="0" step="any" :readonly="!canPrice" :title="canPrice ? 'Prix de vente : la fiche article est mise à jour' : 'Droit « Modifier les prix » nécessaire'"></div>
          <div class="field"><label>Ch (détail)</label><button type="button" class="chBtn" :class="{ on: ln.ch.on }" :disabled="ln.ch.locked" :title="ln.ch.locked ? 'Déjà vendu au détail (réglé sur la fiche)' : 'Vendu au détail ? Cliquez pour changer'" @click="ln.ch.on = !ln.ch.on">{{ ln.ch.on ? 'Oui' : 'Non' }}</button></div>
          <div class="field"><label>Lot</label><input v-model="ln.batchNo" type="text" maxlength="60"></div>
          <div class="field"><label>Péremption</label><input v-model="ln.expiryDate" type="text" inputmode="numeric" placeholder="MM/AAAA" maxlength="10" :class="['exp-' + (expiryState(ln.expiryDate) || 'none'), { proposed: ln.expiryProposed }]" :title="expiryHint(ln.expiryDate)" @input="maskExpiry(ln); ln.expiryProposed = false"></div>
          <div class="field"><label>Total HT</label><input :value="m(lineHt(ln))" readonly></div>
        </div>
        <LineRetail v-if="ln.ch.on" :ch="ln.ch" :sale="ln.salePrice" :can-price="canPrice" />
        <div v-if="ln.expiryProposed" class="hint propHint">Péremption proposée : dernière date enregistrée pour ce produit. Vérifiez-la sur les boîtes ; videz le champ pour laisser la ligne en attente. <button class="btn ghost sm" @click="ln.expiryProposed = false">Date vérifiée</button></div>
        <div v-if="ln.expiryDate && expiryState(ln.expiryDate) !== 'ok'" class="hint expHint">{{ expiryHint(ln.expiryDate) }}</div>
      </div>
    </template>
    <!-- produits livrés mais oubliés à la saisie (ou absents du fichier chargé) : ajoutés au BL enregistré -->
    <template v-if="editing.purchase.Validated">
      <h4 id="blForgot" style="margin:16px 0 4px">Produits oubliés sur ce BL</h4>
      <p class="fHint" style="margin:0 0 8px">Produit livré mais oublié à la saisie, ou que la lecture du fichier n'a pas remonté : ajoutez-le ici. Avec une péremption valide, il entre en stock à l'enregistrement ; sans péremption, il reste en attente de complétion. La facture non réglée suit le nouveau total et le titulaire est prévenu.</p>
      <div class="scanBar">
        <AppIcon name="search" :size="15" />
        <input ref="scanEl" v-model="scan" type="text" autocomplete="off" role="combobox" aria-autocomplete="list" :aria-expanded="sugOpen" aria-controls="blSug"
          :placeholder="'Produit oublié : nom, DCI, code ' + supLabel + ', CIP ou code-barres (↑ ↓ puis Entrée)'" @keydown="onScanKey" @focus="sugOpen = true" @blur="sugOpen = false" @input="sugOpen = true; sugHi = 0">
        <button class="btn secondary sm" :disabled="!String(scan).trim()" @click="scanAdd"><AppIcon name="plus" :size="13" />Ajouter</button>
        <div v-if="sugOpen && String(scan).trim()" id="blSug" class="sugList" role="listbox">
          <div v-for="(p, i) in suggestions" :key="p.ProductID" class="sugOpt" :class="{ hl: i === sugHi }" role="option" :aria-selected="i === sugHi" @mousedown.prevent="addProduct(p)" @mouseenter="sugHi = i">
            <span class="sName">{{ p.ProductName }}<small v-if="p.DCI"> · {{ p.DCI }}</small><span v-if="onBl(p.ProductID)" class="pill" style="margin-left:4px">déjà sur ce BL</span></span>
            <span class="sMeta">{{ [p.ProductCode, p.Barcode].filter(Boolean).join(' · ') }} · stock {{ stockLabel(p, p.CurrentStock) }} · cession {{ m(p.PurchasePrice) }} · public {{ m(p.SellingPrice) }}</span>
          </div>
          <div v-if="!suggestions.length" class="sugEmpty">Aucun produit ne correspond à « {{ String(scan).trim() }} ».</div>
          <div v-if="canCreateProduct" class="sugOpt create" :class="{ hl: sugHi === suggestions.length }" role="option" :aria-selected="sugHi === suggestions.length" @mousedown.prevent="createFromScan" @mouseenter="sugHi = suggestions.length">
            <span class="sName"><AppIcon name="plus" :size="13" /> Ajouter « {{ String(scan).trim() }} » comme nouveau produit</span><span class="sMeta">fiche créée par-dessus l'achat, la saisie continue ensuite</span>
          </div>
        </div>
      </div>
      <div v-if="editing.added.length" class="tScroll blWrap"><div class="blGrid blHead">
        <span>Médicament</span><span :title="'Code de l\'article chez ' + supLabel">Code {{ supLabel }}</span><span class="r">Qté</span><span class="r" title="Unités gratuites">UG</span><span class="r" title="Prix cession HT">P. cession</span><span>TVA</span>
        <span class="r" title="Prix public">P. public</span><span title="Ch : vendu au détail">Ch</span><span>Lot</span><span title="Péremption">Péremp.</span><span>Livré</span><span class="r">Total HT</span><span></span>
      </div>
      <template v-for="(ln, i) in editing.added" :key="'a' + i">
        <div class="blGrid" :class="{ off: ln.delivered === false }">
          <ComboBox v-model="ln.name" :options="productOpts" :free="false" :create="canCreateProduct ? 'Créer la fiche' : ''" placeholder="Nom, DCI, CIP..."
            @update:model-value="(v) => { if (ln.productId && v !== ln.pickedName) ln.productId = ''; }" @pick="(o) => pickProduct(ln, o.row)" @create="(t) => askNewProduct(ln, t)" />
          <input v-model="ln.supplierCode" type="text" maxlength="60" :placeholder="'code ' + supLabel" title="Code de l'article chez le fournisseur (retenu pour les prochains BL)">
          <input v-model.number="ln.qty" class="r" type="number" step="any" min="0" title="Quantité facturée (Entrée : retour à la recherche)" :data-bl-qty="i" @keydown.enter.prevent="backToScan">
          <input v-model.number="ln.freeQty" class="r" type="number" step="1" min="0" title="Boîtes gratuites données en plus par le fournisseur (UG) : elles entrent en stock sans être facturées">
          <input v-model.number="ln.rate" class="r" type="number" step="any" min="0" title="Prix cession HT (prix d'achat d'une boîte)">
          <select v-model.number="ln.taxRate" title="TVA de la ligne"><option v-for="t in vatOptions(ln)" :key="t" :value="t">{{ t }} %</option></select>
          <input v-model.number="ln.salePrice" class="r" type="number" step="any" min="0" :readonly="!canPrice"
            :title="canPrice ? 'Prix public (prix de vente) : la fiche article est mise à jour à l\'entrée en stock' : 'Prix de vente de la fiche ; le changer demande le droit « Modifier les prix »'">
          <button type="button" class="chBtn" :class="{ on: ln.ch.on }" :disabled="ln.ch.locked || !ln.productId" :title="ln.ch.locked ? 'Déjà vendu au détail (réglé sur la fiche)' : 'Vendu au détail ? Cliquez pour changer'" @click="ln.ch.on = !ln.ch.on">{{ ln.ch.on ? 'Oui' : 'Non' }}</button>
          <input v-model="ln.batchNo" type="text" maxlength="60" :placeholder="ln.lastLot ? 'dernier : ' + ln.lastLot : 'n° de lot'">
          <input v-model="ln.expiryDate" type="text" inputmode="numeric" placeholder="MM/AAAA" maxlength="10" :class="[ln.delivered === false ? '' : 'exp-' + (expiryState(ln.expiryDate) || 'none'), { proposed: ln.expiryProposed && ln.delivered !== false }]"
            :title="ln.expiryProposed ? 'Dernière péremption enregistrée pour ce produit : vérifiez-la sur les boîtes' : expiryHint(ln.expiryDate)" @input="maskExpiry(ln); ln.expiryProposed = false">
          <button class="livre" :class="ln.delivered === false ? 'no' : 'yes'" :title="ln.delivered === false ? 'Facturé mais non livré : hors stock, avoir à réclamer' : 'Livré : entre en stock'" @click="ln.delivered = ln.delivered === false">{{ ln.delivered === false ? 'Non' : 'Oui' }}</button>
          <span class="r tot">{{ m(lineHt(ln)) }}<small v-if="ln.delivered === false">avoir attendu</small></span>
          <button class="rowBtn del" title="Retirer la ligne" @click="editing.added.splice(i, 1)"><AppIcon name="trash" :size="14" /></button>
        </div>
        <LineRetail v-if="ln.ch.on" :ch="ln.ch" :sale="ln.salePrice" :can-price="canPrice" />
        <div v-if="ln.productId && ln.delivered !== false && ln.expiryProposed && expiryState(ln.expiryDate) === 'ok'" class="hint propHint blHint">Péremption proposée : dernière date enregistrée pour ce produit ({{ ln.expiryDate }}). Vérifiez-la sur les boîtes et corrigez-la si besoin. <button class="btn ghost sm" @click="ln.expiryProposed = false">Date vérifiée</button></div>
        <div v-if="ln.productId && ln.delivered !== false && expiryState(ln.expiryDate) !== 'ok'" class="hint expHint blHint">{{ expiryHint(ln.expiryDate) }} — la ligne sera enregistrée en attente de complétion, hors stock.</div>
        <div v-if="ln.factor > 1" class="hint blHint">→ {{ fmtNum((num(ln.qty) + num(ln.freeQty)) * ln.factor) }} unités de vente ajoutées au stock (facteur {{ ln.factor }})</div>
        <div v-if="ln.productId && canPrice && num(ln.salePrice) > 0 && ln.catalogSale && num(ln.salePrice) !== ln.catalogSale" class="hint blHint" style="color:var(--price)">Prix public : {{ m(ln.catalogSale) }} → {{ m(ln.salePrice) }} sur la fiche à l'entrée en stock.</div>
        <div v-if="ln.created" class="hint blHint" style="color:var(--price)">Fiche créée pour cet achat.</div>
        <div v-if="onRecorded(ln.productId)" class="hint blHint" style="color:var(--warn-ink)">Déjà sur ce BL : s'il s'agit d'une erreur de quantité, corrigez plutôt la ligne existante (œil › Corriger).</div>
      </template></div>
      <div class="rowFlex" style="gap:8px;flex-wrap:wrap;align-items:center;margin-top:8px">
        <button class="btn secondary sm" @click="editing.added.push(blankLine())"><AppIcon name="plus" :size="13" />Ajouter une ligne</button>
        <button v-if="canCreateProduct" class="btn ghost sm" @click="askNewProduct(null, '')"><AppIcon name="box" :size="13" />Nouveau produit (absent du catalogue)</button>
      </div>
      <template v-if="editing.added.length">
        <div class="fGrid" style="margin-top:10px">
          <div class="field"><label>Motif de l'ajout *</label><ComboBox v-model="editing.reason" :options="ADD_REASONS" placeholder="ex. Produit oublié à la saisie" /></div>
          <StoreModeSelect v-model="editing.storeMode" />
        </div>
        <div class="sumChips">
          <div class="sumChip">Boîtes ajoutées<b>{{ fmtNum(addedTotals.boxes) }}</b></div>
          <div class="sumChip">Ajout HT<b>{{ m(addedTotals.ht) }}</b></div>
          <div class="sumChip">Ajout TTC<b>{{ m(addedTotals.ttc) }}</b></div>
          <div class="sumChip">Nouveau total TTC<b>{{ m(num(editing.purchase.Total) + addedTotals.ttc) }}</b></div>
          <div v-if="addedTotals.missing" class="sumChip warn">Non livré (avoir à réclamer)<b>{{ m(addedTotals.missing) }}</b></div>
        </div>
      </template>
    </template>
    <template #footer><button class="btn primary" @click="saveEdit"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>
</template>

<script setup>
import StoreModeSelect from '../components/StoreModeSelect.vue';
import LineRetail from '../components/purchasing/LineRetail.vue';
import { chOf, chBody, chError } from '../utils/blLine.js';
import { lastStoreMode } from '../utils/storeMode.js';
import { ref, computed, onMounted, onBeforeUnmount, watch, nextTick, toRaw } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import ComboBox from '../components/ComboBox.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import ProductModal from '../components/ProductModal.vue';
import InvoiceSelectionBar from '../components/purchasing/InvoiceSelectionBar.vue';
import SupplierSettleModal from '../components/purchasing/SupplierSettleModal.vue';
import SettlementsModal from '../components/purchasing/SettlementsModal.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, num, r2, fmtNum, fmtDate, statusLabel, todayStr, parseExpiry, expiryState } from '../utils/format.js';
import { stockLabel } from '../utils/packaging.js';
import { fold, searchWords, matchesAll } from '../utils/search.js';
import { askApproval, approvalNeeded } from '../utils/approval.js';
import { useRoute, useRouter } from 'vue-router';
import { java } from '../api.js';
import { useOffline } from '../stores/offline.js';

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
// règlement en une fois d'une sélection (facture récapitulative) et liste des règlements groupés
const settle = ref(null);
const groups = ref(null);
async function openSettle(sel) {
  await loadAccounts();
  settle.value = sel;
}
function settled(s) {
  settle.value = null;
  ui.toast('Règlement ' + s.Number + ' enregistré : ' + m(s.Amount) + ' pour ' + s.Lines.filter((l) => l.Settled > 0).length + ' BL / facture(s).');
  loadInv();
  load();
}
// correction d'une ligne de BL enregistré
const fix = ref(null);
const FIX_REASONS = ['Quantité mal saisie', 'Mauvais article choisi', 'Code fournisseur erroné', 'Gratuités oubliées', 'Ligne en double'];
const prodOpts = computed(() => pos.products.map((p) => ({ label: p.ProductName + (p.ProductCode ? ' · ' + p.ProductCode : ''), row: p })));
function startFix(it) {
  if (!pos.products.length) pos.ensureCatalog().catch(() => {});
  const orig = { qty: it.Qty, free: it.FreeQty || 0, code: it.RawCode || '', rate: num(it.Rate), taxRate: num(it.TaxRate), salePrice: it.SalePrice ? num(it.SalePrice) : '', batchNo: it.BatchNo || '', expiryDate: isoToMonth(it.ExpiryDate) };
  fix.value = { item: it, label: it.ProductName, productId: it.ProductID, ...orig, orig, reason: '' };
}
async function saveFix() {
  const x = fix.value;
  const o = x.orig;
  const changed = (k) => String(x[k] ?? '') !== String(o[k] ?? '');
  if (changed('expiryDate') && String(x.expiryDate || '').trim() && expiryState(x.expiryDate) === 'bad') { ui.toast(expiryHint(x.expiryDate), true); return; }
  const body = { quantity: num(x.qty), freeQuantity: num(x.free), productId: x.productId, code: String(x.code || '').trim(), reason: String(x.reason).trim() };
  if (changed('rate')) body.rate = num(x.rate);
  if (changed('taxRate')) body.taxRate = num(x.taxRate);
  if (changed('salePrice') && canPrice.value) body.salePrice = num(x.salePrice);
  if (changed('batchNo')) body.batchNo = String(x.batchNo || '').trim();
  if (changed('expiryDate') && expiryState(x.expiryDate) !== 'bad' && String(x.expiryDate || '').trim()) body.expiryDate = parseExpiry(x.expiryDate);
  const r = await ui.run('Correction du BL...', () => api.post('/purchases/' + encodeURIComponent(detail.value.purchase.PurchaseUUID) + '/lines/' + encodeURIComponent(x.item.PurchaseItemID) + '/correct', body));
  if (!r) return;
  ui.toast('Ligne corrigée : stock ajusté, titulaire prévenu.' + (r.invoiceNote ? ' ' + r.invoiceNote + '.' : ''));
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
/*
 * Lignes saisies à la main : celles du nouveau BL (form) ou les produits oubliés ajoutés à un achat enregistré
 * (editing.added). Une seule des deux fenêtres est ouverte à la fois : recherche, fiche créée et préremplissage
 * travaillent sur celle-là, avec son fournisseur.
 */
const blLines = () => (form.value ? form.value.lines : editing.value ? editing.value.added : null);
const blSupplier = computed(() => (form.value ? { id: form.value.supplierId || '', name: form.value.supplierName || '' }
  : editing.value ? { id: editing.value.purchase.SupplierID || '', name: editing.value.purchase.SupplierName || '' } : { id: '', name: '' }));
/** Fiche d'un produit absent du catalogue : nom tapé (ou code-barres scanné), code fournisseur retenu pour le fournisseur du BL. */
function askNewProduct(ln, text) {
  const t = String(text || '').trim();
  const code = /^\d{8,14}$/.test(t) ? t : '';
  newProd.value = { line: ln, prefill: { ProductName: code ? '' : t, Barcode: code, refQuery: t, PurchasePrice: ln && num(ln.rate) > 0 ? r2(num(ln.rate) / (ln.factor || 1)) : '', supplierId: blSupplier.value.id } };
}
/** Fiche créée : ajoutée à la liste des produits et choisie sur la ligne (ou sur une nouvelle ligne). */
function productCreated(r) {
  const p = r && r.product;
  const target = newProd.value && newProd.value.line;
  newProd.value = null;
  const lines = blLines();
  if (!p || !p.ProductID || !lines) return;
  if (!pos.products.some((x) => x.ProductID === p.ProductID)) pos.products.push(p);
  let ln = target && lines.includes(target) ? target : lines.find((l) => !l.productId && !String(l.name || '').trim());
  if (!ln) { lines.push(blankLine()); ln = lines[lines.length - 1]; } // ligne réactive (préremplissage asynchrone)
  const rate = num(ln.rate);
  ln.name = p.ProductName;
  pickProduct(ln, p);
  if (rate > 0) ln.rate = rate;
  ln.created = true;
  if (!num(ln.qty)) ln.qty = 1;
  focusQty(lines.indexOf(ln));
}
// factures fournisseurs et BL encore sans facture (n° du BL sous la facture ; HT masqué, toujours exporté)
const invCols = [
  { key: 'InvoiceNo', label: 'Facture' }, { key: 'BLs', label: 'BL', hidden: true }, { key: 'Date', label: 'Date', format: fmtDate }, { key: 'SupplierName', label: 'Fournisseur' },
  { key: 'Subtotal', label: 'Total HT', num: true, format: (v) => m(v), hidden: true },
  { key: 'Total', label: 'Total', num: true, format: (v) => m(v) }, { key: 'TaxAmount', label: 'dont TVA', num: true, format: (v) => m(v) },
  { key: 'PaidAmount', label: 'Payé', num: true, format: (v) => m(v) }, { key: 'Rest', label: 'Reste', num: true, format: (v) => m(v) },
  { key: 'Due', label: 'Échéance', format: fmtDate, date: true }, { key: 'State', label: 'Statut' }
];
// colonnes resserrées : date et auteur sous le n° d'achat, facture sous le fournisseur, HT et TVA sous le TTC (masquées,
// toujours cherchables, filtrables et exportées)
const cols = [
  { key: 'PurchaseID', label: 'Achat' }, { key: 'Date', label: 'Date', format: fmtDate, hidden: true }, { key: 'SupplierName', label: 'Fournisseur', wrap: true },
  { key: 'InvoiceNo', label: 'Facture', hidden: true }, { key: 'Subtotal', label: 'Total HT', num: true, format: (v) => m(v), hidden: true },
  { key: 'TaxAmount', label: 'TVA', num: true, format: (v) => m(v), hidden: true }, { key: 'Total', label: 'Total TTC', num: true }, { key: 'PaidAmount', label: 'Payé', num: true },
  { key: 'PaymentStatus', label: 'Statut' }, { key: 'Status', label: 'Réception' }, { key: 'CreatedBy', label: 'Par', hidden: true }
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
// Ligne du BL saisi à la main, terminologie d'IGS en ligne : prix cession (achat HT), gratuites (UG), TVA, prix public (vente)
const blankLine = () => ({ productId: '', name: '', supplierCode: '', qty: '', freeQty: '', rate: '', taxRate: 0, salePrice: '', catalogSale: 0, factor: 1, batchNo: '', lastLot: '', expiryDate: '', expiryProposed: false, delivered: true, ch: chOf(null) });
/** Total HT d'une ligne : quantité facturée × prix cession (les gratuites ne sont pas facturées). */
const lineHt = (ln) => r2(num(ln.qty) * num(ln.rate));
function linesTotals(lines) {
  const t = { boxes: 0, ht: 0, vat: 0, ttc: 0, missing: 0 };
  lines.forEach((ln) => {
    const ht = lineHt(ln);
    t.ht += ht;
    t.vat += ht * num(ln.taxRate) / 100;
    if (ln.delivered === false) t.missing += ht * (1 + num(ln.taxRate) / 100);
    else t.boxes += num(ln.qty) + num(ln.freeQty);
  });
  t.ht = r2(t.ht); t.vat = Math.round(t.vat); t.ttc = r2(t.ht + t.vat); t.missing = Math.round(t.missing);
  return t;
}
const totals = computed(() => linesTotals(form.value ? form.value.lines : []));
/** Produits oubliés ajoutés à l'achat en cours de modification (lignes rattachées à une fiche). */
const addedTotals = computed(() => linesTotals(editing.value ? editing.value.added.filter((l) => l.productId) : []));
const ADD_REASONS = ['Produit oublié à la saisie', 'Ligne non lue dans le fichier du fournisseur', 'Livraison complémentaire du fournisseur'];
/** TVA au Sénégal : 0 % (médicaments) ou 18 % (parapharmacie) ; un autre taux déjà sur la fiche reste proposé. */
const vatOptions = (ln) => [...new Set([0, 18, num(ln.taxRate)])].sort((a, b) => a - b);
/** Droit « Modifier les prix » : le prix public saisi met à jour la fiche article. */
const canPrice = computed(() => session.isAdmin || ((session.permissions && session.permissions.javaPermissions) || []).includes('price:write'));
const supLabel = computed(() => (blSupplier.value.name ? blSupplier.value.name.split(/\s+/)[0] : 'fournisseur'));
/** Péremption tapée en chiffres seuls : « 0628 » ou « 062028 » devient 06/28, 06/2028 (JJ/MM/AAAA reste accepté). */
function maskExpiry(ln) {
  const v = String(ln.expiryDate || '');
  if (/^\d{3,6}$/.test(v)) ln.expiryDate = v.slice(0, 2) + '/' + v.slice(2);
}
const isoToMonth = (d) => (d && /^\d{4}-\d{2}/.test(d) ? d.slice(5, 7) + '/' + d.slice(0, 4) : '');
const scan = ref('');
const scanEl = ref(null);
const sugOpen = ref(false);
const sugHi = ref(0);
/* recherche dans le catalogue : texte replié calculé une fois par article (nom, DCI, codes, marque, dosage) */
const SEARCH_FIELDS = ['ProductName', 'DCI', 'ProductCode', 'Barcode', 'Brand', 'SizeVolume'];
const searchIndex = computed(() => pos.products.map((p) => { const r = toRaw(p); return { p, hay: fold(SEARCH_FIELDS.map((k) => r[k] || '').join(' ')), codes: [r.Barcode, r.ProductCode].filter(Boolean).map((c) => String(c).toLowerCase()) }; }));
const suggestions = computed(() => {
  const t = String(scan.value || '').trim();
  const words = searchWords(t);
  if (!words.length) return [];
  const low = t.toLowerCase();
  const exact = [];
  const out = [];
  for (const x of searchIndex.value) {
    if (x.codes.includes(low)) exact.push(x.p);
    else if (out.length < 40 && matchesAll(x.hay, words)) out.push(x.p);
  }
  // noms qui commencent par la saisie, puis articles en stock, d'abord
  const first = words[0];
  const rank = (p) => (fold(p.ProductName).startsWith(first) ? 0 : 2) + (num(p.CurrentStock) > 0 ? 0 : 1);
  return [...exact, ...out.sort((a, b) => rank(a) - rank(b))].slice(0, 30);
});
watch(scan, () => { sugHi.value = 0; });
function onScanKey(e) {
  const n = suggestions.value.length + (canCreateProduct.value ? 1 : 0);
  if (e.key === 'ArrowDown') { e.preventDefault(); sugOpen.value = true; if (n) sugHi.value = (sugHi.value + 1) % n; scrollSug(); }
  else if (e.key === 'ArrowUp') { e.preventDefault(); sugOpen.value = true; if (n) sugHi.value = (sugHi.value - 1 + n) % n; scrollSug(); }
  else if (e.key === 'Escape') { if (sugOpen.value && String(scan.value).trim()) { e.preventDefault(); e.stopPropagation(); sugOpen.value = false; } }
  else if (e.key === 'Enter') { e.preventDefault(); scanAdd(); }
}
function scrollSug() { nextTick(() => { const el = document.querySelector('#blSug .sugOpt.hl'); if (el) el.scrollIntoView({ block: 'nearest' }); }); }
function createFromScan() {
  const t = String(scan.value || '').trim();
  if (!t) return;
  if (!canCreateProduct.value) { ui.toast('Article introuvable dans le catalogue : ' + t + '. Sa fiche est créée par un utilisateur qui a le droit « Créer et modifier les articles ».', true); return; }
  askNewProduct(null, t);
  scan.value = ''; sugOpen.value = false;
}
/** Article choisi (liste, code scanné) : nouvelle ligne, ou +1 sur la ligne du même article ; le curseur va sur sa quantité. */
function addProduct(p) {
  const lines = blLines();
  if (!lines || !p) return;
  let ln = lines.find((l) => l.productId === p.ProductID && l.delivered !== false);
  // BL d'une commande : le scan pointe la ligne de la commande (sa quantité est déjà celle commandée)
  if (ln && form.value && form.value.orderId && ln.fromOrder) {
    if (ln.checked) ui.toast(p.ProductName + ' déjà pointé : corrigez la quantité si besoin.');
    ln.checked = true;
  } else if (ln) ln.qty = num(ln.qty) + 1;
  else {
    ln = lines.find((l) => !l.productId && !String(l.name || '').trim());
    if (!ln) { lines.push(blankLine()); ln = lines[lines.length - 1]; } // ligne réactive (préremplissage asynchrone)
    ln.name = p.ProductName;
    pickProduct(ln, p);
    ln.qty = 1;
  }
  scan.value = ''; sugOpen.value = false;
  focusQty(lines.indexOf(ln));
}
/** Produit déjà sur une ligne enregistrée de l'achat modifié. */
const onRecorded = (pid) => !!(editing.value && pid && (editing.value.items || []).some((it) => it.ProductID === pid));
/** Produit déjà sur l'achat modifié : ligne enregistrée ou produit oublié déjà ajouté. */
const onBl = (pid) => onRecorded(pid) || !!(editing.value && pid && editing.value.added.some((l) => l.productId === pid));
function focusQty(i) {
  nextTick(() => { const el = document.querySelector('[data-bl-qty="' + i + '"]'); if (el) { el.focus(); el.select(); el.scrollIntoView({ block: 'nearest' }); } });
}
function backToScan() { if (scanEl.value) { scanEl.value.focus(); scanEl.value.select(); } }
/**
 * Entrée dans la recherche : code-barres / CIP / code exact (lecteur) ajouté tout de suite ; sinon l'article surligné
 * de la liste ; rien ne correspond : « Ajouter comme nouveau produit » (fiche par-dessus le BL).
 */
function scanAdd() {
  const t = String(scan.value || '').trim();
  if (!t || !blLines()) return;
  const low = t.toLowerCase();
  const byCode = pos.products.find((p) => [p.Barcode, p.ProductCode].some((c) => c && String(c).toLowerCase() === low));
  if (byCode) { addProduct(byCode); return; }
  const list = suggestions.value;
  if (sugHi.value < list.length && list[sugHi.value]) { addProduct(list[sugHi.value]); return; }
  createFromScan();
}

async function load() { const r = await ui.run('Chargement...', () => api.get('/modules/purchases')); if (r) rows.value = r.rows; if (tab.value === 'inv') loadInv(); if (tab.value === 'trash') loadTrash(); loadDrafts(); }

/* ----- brouillons de BL : la saisie en cours est mise de côté (caisse, autre tâche) puis reprise ----- */
const drafts = ref([]);
const draftBusy = ref(false);
const fmtDateTime = (v) => (v ? fmtDate(String(v).slice(0, 10)) + ' ' + String(v).slice(11, 16) : '');
async function loadDrafts() { const r = await api.get('/purchase-drafts').catch(() => null); if (r) drafts.value = r.rows; }
/** Formulaire avec du contenu (fournisseur ou ligne) : vaut la peine d'être gardé. */
const hasContent = (f) => !!(f && (f.supplierId || String(f.invoiceNo || '').trim() || f.lines.some((l) => l.productId || String(l.name || '').trim() || num(l.qty) > 0)));
function draftPayload(f) {
  const { draftId, draftVersion, draftSavedAt, ...rest } = JSON.parse(JSON.stringify(f)); // eslint-disable-line no-unused-vars
  return rest;
}
let lastSaved = '';
let autoTimer = null;
/** Enregistre le brouillon (création ou mise à jour) ; silent : sans message (enregistrement automatique). */
async function saveDraft(f, silent) {
  if (!f || !hasContent(f)) return false;
  draftBusy.value = true;
  try {
    const payload = draftPayload(f);
    const t = { ttc: 0 };
    f.lines.forEach((ln) => { const ht = lineHt(ln); t.ttc += ht + ht * num(ln.taxRate) / 100; });
    const r = await api.post('/purchase-drafts', { id: f.draftId || null, version: f.draftVersion ?? null, supplierId: f.supplierId, supplierName: f.supplierName, reference: f.invoiceNo,
      lines: f.lines.filter((l) => l.productId).length, total: Math.round(t.ttc), form: payload });
    f.draftId = r.draft.id; f.draftVersion = r.draft.version;
    f.draftSavedAt = new Date().toTimeString().slice(0, 5);
    lastSaved = JSON.stringify(payload);
    return true;
  } catch (e) {
    if (!silent) ui.error(e);
    return false;
  } finally { draftBusy.value = false; }
}
// enregistrement automatique 15 s après la dernière modification : rien n'est perdu si l'écran est quitté
watch(() => (form.value ? JSON.stringify(draftPayload(form.value)) : ''), (v) => {
  clearTimeout(autoTimer);
  if (!v || v === lastSaved || !hasContent(form.value)) return;
  autoTimer = setTimeout(() => { if (form.value) saveDraft(form.value, true); }, 15000);
});
async function toDraft() {
  if (!hasContent(form.value)) { ui.toast('Rien à garder : choisissez un fournisseur ou saisissez une ligne.', true); return; }
  clearTimeout(autoTimer);
  if (await saveDraft(form.value, false)) {
    ui.toast('BL mis en brouillon : reprenez-le ici (Achat - BL › Brouillons de BL) quand vous voulez.');
    form.value = null; loadDrafts();
  }
}
/** Fermeture de la saisie : brouillon, abandon ou retour à la saisie. */
async function closeForm() {
  const f = form.value;
  if (!hasContent(f)) { clearTimeout(autoTimer); if (f && f.draftId) await api.del('/purchase-drafts/' + encodeURIComponent(f.draftId)).catch(() => {}); form.value = null; loadDrafts(); return; }
  const ch = await ui.ask({ title: 'Fermer la saisie du BL', icon: 'doc', message: 'Le BL n\'est pas enregistré. Le mettre en brouillon pour le reprendre plus tard ?',
    buttons: [{ label: 'Continuer la saisie', value: null, cls: 'secondary' }, { label: 'Abandonner', value: 'drop', cls: 'danger' }, { label: 'Mettre en brouillon', value: 'draft', cls: 'primary' }] });
  if (ch === 'draft') { await toDraft(); return; }
  if (ch === 'drop') {
    clearTimeout(autoTimer);
    if (f.draftId) await api.del('/purchase-drafts/' + encodeURIComponent(f.draftId)).catch(() => {});
    form.value = null; loadDrafts();
  }
}
async function resumeDraft(d) {
  if (form.value || editing.value) { ui.toast(form.value ? 'Une saisie de BL est déjà ouverte.' : 'Terminez d\'abord la modification de l\'achat en cours.', true); return; }
  const r = await ui.run('Ouverture du brouillon...', async () => {
    const x = await api.get('/purchase-drafts/' + encodeURIComponent(d.id));
    await pos.ensureCatalog();
    suppliers.value = (await api.get('/modules/suppliers')).rows;
    if (owner.value) await loadAccounts();
    return x;
  });
  if (!r) return;
  const f = { ...r.form, lines: (r.form.lines || []).map((l) => ({ ...blankLine(), ...l, ch: l.ch || chOf(pos.product(l.productId)) })) };
  if (!f.lines.length) f.lines.push(blankLine());
  f.draftId = r.draft.id; f.draftVersion = r.draft.version; f.draftSavedAt = '';
  lastSaved = JSON.stringify(draftPayload(f));
  form.value = f;
  nextTick(backToScan);
}
async function dropDraft(d) {
  if (!(await ui.confirm('Supprimer le brouillon', 'Supprimer le brouillon de BL ' + (d.supplierName || '') + (d.reference ? ' n° ' + d.reference : '') + ' (' + d.lines + ' ligne(s)) ? La saisie sera perdue.', 'Supprimer'))) return;
  // déjà retiré sur un autre poste : la liste est rafraîchie quand même
  await ui.run('Suppression...', async () => { await api.del('/purchase-drafts/' + encodeURIComponent(d.id)); return true; });
  loadDrafts();
}
// écran quitté (caisse, autre menu) pendant la saisie : elle est mise en brouillon automatiquement
onBeforeUnmount(() => {
  clearTimeout(autoTimer);
  const f = form.value;
  if (f && hasContent(f) && JSON.stringify(draftPayload(f)) !== lastSaved) {
    saveDraft(f, true).then((ok) => { if (ok) ui.toast('Saisie du BL mise en brouillon : reprenez-la dans Achat - BL.'); });
  }
});

/* ----- corbeille : achats supprimés et brouillons annulés ----- */
const trash = ref(null);
const trashCols = [
  { key: 'PurchaseID', label: 'Achat' }, { key: 'Kind', label: 'Type' }, { key: 'SupplierName', label: 'Fournisseur' }, { key: 'InvoiceNo', label: 'N° BL / facture' },
  { key: 'Date', label: 'Livré le', format: fmtDate }, { key: 'Total', label: 'Total TTC', num: true, format: (v) => m(v) }, { key: 'Lines', label: 'Lignes', num: true },
  { key: 'DeletedAt', label: 'Supprimé le', format: (v) => fmtDateTime(v) }, { key: 'DeletedBy', label: 'Par' }, { key: 'Reason', label: 'Motif' }
];
async function loadTrash() { const r = await api.get('/purchases/trash').catch((e) => { ui.toast(e.message, true); return null; }); if (r) trash.value = r.rows; }
async function restore(row) {
  const msg = row.Recorded
    ? 'L\'achat ' + row.PurchaseID + ' (' + row.SupplierName + (row.InvoiceNo ? ', n° ' + row.InvoiceNo : '') + ', ' + m(row.Total) + ') revient dans la liste des achats : ses boîtes rentrent en stock (même lot, même péremption) et sa facture est rouverte. Les paiements retirés à la suppression sont à ressaisir.'
    : 'Le brouillon ' + row.PurchaseID + ' (' + row.SupplierName + ') redevient un BL importé à contrôler (Chargement BL).';
  if (!(await ui.confirm('Restaurer ' + row.PurchaseID, msg, 'Restaurer'))) return;
  let approvalToken = null;
  for (let attempt = 0; attempt < 3; attempt++) {
    ui.loading(true, 'Restauration...');
    try {
      const r = await api.post('/purchases/' + encodeURIComponent(row.PurchaseUUID) + '/restore', { approvalToken });
      ui.loading(false);
      ui.toast('Achat ' + r.purchaseId + ' restauré' + (r.stockBack.length ? ' : ' + r.stockBack.length + ' ligne(s) remise(s) en stock' : '') + '.' + (r.invoiceNote ? ' ' + r.invoiceNote + '.' : ''));
      pos.invalidate(); pos.products = []; loadTrash(); load();
      return;
    } catch (e) {
      ui.loading(false);
      const perm = approvalNeeded(e);
      if (!perm) { ui.error(e); return; }
      const a = await askApproval(perm, e.code === 'APPROVAL_INVALID' ? 'La validation précédente a expiré : à refaire.' : 'Restauration de l\'achat ' + row.PurchaseID + '.');
      if (!a) return;
      approvalToken = a.token;
    }
  }
}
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
/** TVA (le TTC ne change pas, le HT suit), n° et échéance de la facture ; pour un BL sans facture : saisie de sa facture. */
async function setVat(row) {
  const bl = row.Kind === 'bl';
  const f = await ui.form({ title: (bl ? 'Facture du BL ' : 'TVA de la facture ') + (bl ? row.BLs : row.InvoiceNo || row.PurchaseID), icon: 'wallet', okLabel: 'Enregistrer',
    message: (bl ? 'Le BL reçoit sa facture, réglée ensuite comme les autres. ' : '') + `Total TTC ${m(row.Total)} inchangé : le HT suit la TVA saisie. Montants dus et payés inchangés.`,
    fields: [{ key: 'invoiceNo', label: 'N° de facture du fournisseur *', value: row.InvoiceNo || '', required: true },
      { key: 'vatAmount', label: `dont TVA (sur ${m(row.Total)} TTC) *`, type: 'number', value: row.TaxAmount, required: true },
      { key: 'dueDate', label: 'Échéance', type: 'date', value: row.Due }] });
  if (!f) return;
  const r = await ui.run('Enregistrement...', () => api.post('/purchases/' + encodeURIComponent(row.PurchaseID) + '/vat', { ...f, vatAmount: num(f.vatAmount) }));
  if (!r) return;
  ui.toast(bl ? 'Facture enregistrée pour le BL.' : 'Facture mise à jour.');
  loadInv();
  if (r.note) ui.ask({ title: 'TVA à vérifier', message: r.note, icon: 'alert', buttons: [{ label: 'Compris', value: true, cls: 'primary' }] });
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
/* ----- BL d'une commande fournisseur (envoyée ou reçue en partie) ----- */
const supplierOrders = ref([]);
const orderLines = computed(() => (form.value ? form.value.lines.filter((l) => l.fromOrder).length : 0));
const orderPointed = computed(() => (form.value ? form.value.lines.filter((l) => l.fromOrder && l.checked).length : 0));
const off = useOffline();
async function loadSupplierOrders(sid) {
  supplierOrders.value = [];
  // commandes aux grossistes : sur le serveur seulement (pas pendant une coupure)
  if (!sid || (form.value && form.value.orderId) || !off.online) return;
  try {
    const [a, b] = await Promise.all(['SENT', 'PARTIAL'].map((st) => java.get('/purchasing/orders?status=' + st + '&supplierId=' + encodeURIComponent(sid) + '&size=10')));
    if (form.value && form.value.supplierId === sid && !form.value.orderId) supplierOrders.value = [...(a.content || []), ...(b.content || [])];
  } catch (e) { supplierOrders.value = []; }
}
watch(() => (form.value ? form.value.supplierId : ''), (sid) => loadSupplierOrders(sid));
/**
 * Ligne de BL reprise d'une commande : quantité restante à livrer (boîtes de stock, ramenées à l'unité d'achat si le
 * produit s'achète par carton), prix de la commande ; à pointer au scan.
 */
function orderLine(prod, remaining, unitPrice, checked) {
  const ln = blankLine();
  ln.name = prod.ProductName;
  pickProduct(ln, prod);
  const f = ln.factor || 1;
  ln.qty = f > 1 ? r2(remaining / f) : remaining;
  if (Number(unitPrice) > 0) ln.rate = r2(Number(unitPrice) * f);
  Object.assign(ln, { fromOrder: true, ordered: ln.qty, checked: !!checked });
  return ln;
}
/** Reprend les lignes restantes d'une commande dans le BL en cours (un produit déjà saisi est seulement relié). */
async function useOrder(o) {
  const f = form.value;
  if (!f) return;
  const rest = (o.lines || []).map((l) => ({ ...l, remaining: Math.max(0, (l.quantity || 0) - (l.receivedQty || 0)) })).filter((l) => l.remaining > 0);
  if (!rest.length) { ui.toast('Tout a déjà été livré pour la commande ' + o.number + '.', true); return; }
  f.lines = f.lines.filter((l) => l.productId || String(l.name || '').trim());
  let added = 0;
  rest.forEach((l) => {
    const prod = pos.products.find((y) => y.ProductID === l.productId);
    if (!prod) return;
    const have = f.lines.find((x) => x.productId === l.productId);
    if (have) { Object.assign(have, { fromOrder: true, ordered: (have.factor || 1) > 1 ? r2(l.remaining / have.factor) : l.remaining, checked: true }); return; }
    f.lines.push(orderLine(prod, l.remaining, l.unitPrice, false));
    added++;
  });
  if (!f.lines.length) f.lines.push(blankLine());
  f.orderId = o.id; f.orderNumber = o.number;
  supplierOrders.value = [];
  ui.toast(added + ' ligne(s) reprise(s) de la commande ' + o.number + ' : scannez les boîtes reçues pour les pointer.');
  nextTick(backToScan);
}
function detachOrder() {
  const f = form.value;
  f.orderId = ''; f.orderNumber = '';
  f.lines.forEach((l) => { delete l.fromOrder; delete l.ordered; delete l.checked; });
  loadSupplierOrders(f.supplierId);
}
async function openNew() {
  if (form.value) return;
  if (editing.value) { ui.toast('Terminez d\'abord la modification de l\'achat en cours.', true); return; }
  const ok = await ui.run('Préparation...', async () => {
    await pos.ensureCatalog();
    suppliers.value = (await api.get('/modules/suppliers')).rows;
    if (owner.value) await loadAccounts();
    return true;
  });
  if (ok) { form.value = { supplierId: '', supplierName: '', date: todayStr(), invoiceNo: '', paidAmount: 0, paymentMode: 'Virement', accountId: '', paymentRef: '', notes: '', storeMode: lastStoreMode(), lines: [blankLine()], orderId: '', orderNumber: '', draftId: '', draftVersion: null, draftSavedAt: '' }; lastSaved = ''; nextTick(backToScan); }
}
function pickProduct(ln, p) {
  ln.productId = p.ProductID;
  ln.pickedName = p.ProductName;
  ln.created = false;
  ln.factor = num(p.ConversionFactor) || 1;
  ln.rate = r2(num(p.PurchasePrice) * ln.factor);
  ln.taxRate = num(p.TaxRate);
  ln.catalogSale = num(p.SellingPrice);
  ln.salePrice = ln.catalogSale || '';
  ln.ch = chOf(p);
  prefill(ln, p.ProductID);
}
/** Dernières valeurs de la fiche : prix public, TVA, dernière péremption, dernier lot, code chez ce fournisseur. */
async function prefill(ln, productId) {
  const sid = blSupplier.value.id;
  const e = await api.get('/purchases/last-entry/' + encodeURIComponent(productId) + (sid ? '?supplierId=' + encodeURIComponent(sid) : '')).catch(() => null);
  if (!e || ln.productId !== productId) return;
  ln.catalogSale = num(e.salePrice);
  if (!num(ln.salePrice) || num(ln.salePrice) === num(e.salePrice)) ln.salePrice = num(e.salePrice) || '';
  ln.taxRate = num(e.vatRate);
  // dernière péremption enregistrée : proposée, à vérifier sur les boîtes (marquée jusqu'à ce qu'on la retouche ou la confirme)
  if (!String(ln.expiryDate || '').trim() && e.lastExpiry) { ln.expiryDate = isoToMonth(e.lastExpiry); ln.expiryProposed = true; }
  ln.lastLot = e.lastLot || '';
  if (!String(ln.supplierCode || '').trim() && e.supplierCode) ln.supplierCode = e.supplierCode;
}
async function save() {
  const f = form.value;
  if (!f.supplierId) { ui.toast('Choisissez un fournisseur dans la liste.', true); return; }
  const typed = f.lines.filter((l) => (l.name || '').trim() || num(l.qty) > 0);
  const unpicked = typed.find((l) => !l.productId);
  if (unpicked) { ui.toast('Choisissez le produit dans la liste pour la ligne « ' + (unpicked.name || 'sans produit') + ' »' + (canCreateProduct.value ? ' ou créez sa fiche (option « Créer la fiche » de la liste).' : '.'), true); return; }
  let kept = f.lines.filter((l) => l.productId && num(l.qty) > 0);
  if (!kept.length) { ui.toast('Ajoutez au moins une ligne avec une quantité.', true); return; }
  // BL d'une commande : lignes de la commande non pointées (pas scannées ni cochées)
  const unpointed = f.orderId ? kept.filter((l) => l.fromOrder && !l.checked) : [];
  if (unpointed.length) {
    const ch = await ui.ask({ title: 'Lignes de la commande non pointées', icon: 'alert',
      message: unpointed.length + ' ligne(s) de la commande ' + (f.orderNumber || '') + ' pas encore pointée(s) : ' + unpointed.map((l) => l.name).join(', ') + '.<br>Non reçues, elles restent attendues sur la commande (reçue en partie).',
      buttons: [{ label: 'Continuer le pointage', value: null, cls: 'secondary' }, { label: 'Pas reçues : les retirer du BL', value: 'drop', cls: 'secondary' }, { label: 'Tout est reçu', value: 'all', cls: 'primary' }] });
    if (!ch) return;
    if (ch === 'drop') kept = kept.filter((l) => !unpointed.includes(l));
    if (!kept.length) { ui.toast('Aucune ligne reçue à enregistrer.', true); return; }
  }
  const items = kept.map((l) => ({
    productId: l.productId, productName: l.name, supplierCode: (l.supplierCode || '').trim(), qty: num(l.qty), freeQty: num(l.freeQty), rate: num(l.rate), taxRate: num(l.taxRate),
    salePrice: canPrice.value ? num(l.salePrice) : 0, delivered: l.delivered !== false, conversionFactor: l.factor, batchNo: (l.batchNo || '').trim(),
    expiryDate: expiryState(l.expiryDate) === 'ok' ? parseExpiry(l.expiryDate) : null, ...chBody(l.ch, canPrice.value)
  }));
  const badCh = kept.find((l) => chError(l.ch));
  if (badCh) { ui.toast(badCh.name + ' : ' + chError(badCh.ch) + '.', true); return; }
  const proposed = kept.filter((l) => l.delivered !== false && l.expiryProposed && expiryState(l.expiryDate) === 'ok');
  if (proposed.length) {
    const go = await ui.confirm('Péremptions proposées à vérifier', proposed.length + ' ligne(s) gardent la dernière péremption enregistrée, sans retouche : ' + proposed.map((l) => l.name + ' (' + l.expiryDate + ')').join(', ') + '. Vérifiez-les sur les boîtes : si elles sont justes, enregistrez ; sinon corrigez-les.', 'Dates vérifiées : enregistrer');
    if (!go) return;
  }
  const waiting = kept.filter((l) => l.delivered !== false && expiryState(l.expiryDate) !== 'ok');
  if (waiting.length) {
    const go = await ui.confirm('Lignes sans péremption valide', waiting.length + ' ligne(s) sans date de péremption valide (' + waiting.map((l) => l.name).join(', ') + ') : elles seront enregistrées en attente de complétion et n\'entreront en stock qu\'une fois complétées (bouton Modifier du tableau). Les autres lignes entrent en stock tout de suite.', 'Enregistrer quand même');
    if (!go) return;
  }
  const missing = kept.filter((l) => l.delivered === false);
  if (missing.length && !(await ui.confirm('Lignes non livrées', missing.length + ' ligne(s) facturée(s) mais non livrée(s) (' + missing.map((l) => l.name).join(', ') + ') : comptées dans la facture, elles n\'entrent pas en stock. Montant à réclamer en avoir au fournisseur : ' + m(totals.value.missing) + '.', 'Enregistrer'))) return;
  const r = await ui.run('Enregistrement de l\'achat...', () => api.post('/purchases', { supplierId: f.supplierId, date: f.date, invoiceNo: (f.invoiceNo || '').trim(), paidAmount: owner.value ? num(f.paidAmount) : 0, paymentMode: f.paymentMode, accountId: f.accountId, paymentRef: f.paymentRef, notes: f.notes, storeMode: f.storeMode || lastStoreMode(), orderId: f.orderId || null, items }));
  if (r) {
    ui.toast((r.pendingLines ? 'Achat ' + r.purchaseId + ' enregistré. ' + r.pendingLines + ' ligne(s) en attente de complétion (hors stock).' : 'Achat ' + r.purchaseId + ' enregistré. Stock mis à jour.')
      + (r.offline ? ' Enregistré sur ce poste pendant la coupure : envoyé au serveur au retour du réseau.' : ''));
    clearTimeout(autoTimer);
    if (f.draftId) await api.del('/purchase-drafts/' + encodeURIComponent(f.draftId)).catch(() => {});
    lastSaved = '';
    form.value = null; pos.invalidate(); pos.products = []; load();
  }
}
async function edit(row, forgot) {
  if (form.value) { ui.toast('Une saisie de BL est ouverte : enregistrez-la ou mettez-la en brouillon d\'abord.', true); return; }
  // catalogue chargé pour la recherche des produits oubliés
  const r = await ui.run('Chargement...', async () => { const x = await api.get('/purchases/' + encodeURIComponent(row.PurchaseID)); await pos.ensureCatalog().catch(() => {}); return x; });
  if (!r) return;
  const pending = r.items.filter((it) => it.Pending);
  // valeurs de la fiche pour ce que la ligne ne donne pas (prix public, détail)
  const cards = await Promise.all(pending.map((it) => api.get('/purchases/last-entry/' + encodeURIComponent(it.ProductID)).catch(() => null)));
  scan.value = ''; sugOpen.value = false;
  editing.value = {
    id: row.PurchaseID, purchase: r.purchase, items: r.items, invoiceNo: r.purchase.InvoiceNo || '', notes: r.purchase.Notes || '',
    // produits oubliés ajoutés à l'achat enregistré
    added: [], reason: ADD_REASONS[0], storeMode: lastStoreMode(),
    lines: pending.map((it, i) => withOrig({ lineId: it.PurchaseItemID, productId: it.ProductID, name: it.ProductName, qty: it.Qty, freeQty: it.FreeQty || 0, rate: num(it.Rate), taxRate: num(it.TaxRate),
      salePrice: it.SalePrice || (cards[i] && cards[i].salePrice) || '', ch: pendingCh(it, cards[i]), batchNo: it.BatchNo || '', expiryDate: isoToMonth(it.ExpiryDate), orig: isoToMonth(it.ExpiryDate), iso: it.ExpiryDate ? String(it.ExpiryDate).slice(0, 10) : '', expiryProposed: false }))
  };
  // lignes sans péremption : la dernière date enregistrée pour le produit est proposée (à vérifier)
  const empty = editing.value.lines.filter((l) => !l.expiryDate && l.productId);
  if (empty.length) {
    const lx = await api.post('/purchases/last-expiries', { productIds: empty.map((l) => l.productId) }).catch(() => null);
    empty.forEach((l) => { const x = lx && lx.map[l.productId]; if (x && x.expiry && !l.expiryDate) { l.expiryDate = isoToMonth(x.expiry); l.expiryProposed = true; } });
  }
  // ouvert par « Ajouter un produit oublié » : la recherche des produits oubliés prend la main
  if (forgot) nextTick(() => { const h = document.getElementById('blForgot'); if (h) h.scrollIntoView({ block: 'start' }); backToScan(); });
}
/** Fermeture de la modification : les produits oubliés saisis mais pas encore enregistrés sont signalés. */
async function closeEdit() {
  const e = editing.value;
  if (e && e.added.some((l) => l.productId || String(l.name || '').trim())
    && !(await ui.confirm('Fermer sans enregistrer', 'Les produits oubliés saisis ne sont pas encore ajoutés au BL : ils seront perdus. Fermer quand même ?', 'Fermer sans enregistrer', true))) return;
  editing.value = null;
}
/** Fenêtre « Détail » : « Ajouter un produit oublié » ouvre la modification de l'achat, sur les produits oubliés. */
function forgotFromDetail() {
  const p = detail.value && detail.value.purchase;
  if (!p) return;
  detail.value = null;
  edit(p, true);
}
/** Détail d'une ligne en attente : celui de la fiche, sinon celui saisi sur le BL. */
function pendingCh(it, card) {
  const ch = chOf(card);
  if (!ch.locked && it.ForRetail) Object.assign(ch, { on: true, per: it.UnitsPerBox || ch.per, label: it.RetailUnitLabel || ch.label, price: it.RetailPrice || '' });
  else if (ch.locked && it.RetailPrice) ch.price = it.RetailPrice;
  return ch;
}
const lineState = (l) => JSON.stringify([num(l.qty), num(l.freeQty), num(l.rate), num(l.taxRate), num(l.salePrice), l.ch]);
const withOrig = (l) => ({ ...l, state: lineState(l) });
async function saveEdit() {
  const e = editing.value;
  const touched = e.lines.find((l) => lineState(l) !== l.state && expiryState(l.expiryDate) !== 'ok');
  if (touched) { ui.toast(touched.name + ' : renseignez aussi une péremption valide, la ligne n\'est enregistrée qu\'à son entrée en stock.', true); return; }
  const wrong = e.lines.find((l) => expiryState(l.expiryDate) === 'ok' && (chError(l.ch) || num(l.qty) + num(l.freeQty) <= 0));
  if (wrong) { ui.toast(wrong.name + ' : ' + (chError(wrong.ch) || 'quantité à renseigner') + '.', true); return; }
  // une ligne dont la péremption n'a pas été retouchée reste simplement en attente
  const bad = e.lines.filter((l) => String(l.expiryDate || '').trim() && l.expiryDate !== l.orig && expiryState(l.expiryDate) !== 'ok');
  if (bad.length) { ui.toast(bad[0].name + ' : ' + expiryHint(bad[0].expiryDate) + '. Corrigez-la ou videz le champ pour laisser la ligne en attente.', true); return; }
  const proposed = e.lines.filter((l) => l.expiryProposed && expiryState(l.expiryDate) === 'ok');
  if (proposed.length && !(await ui.confirm('Péremptions proposées à vérifier', proposed.length + ' ligne(s) prennent la dernière péremption enregistrée : ' + proposed.map((l) => l.name + ' (' + l.expiryDate + ')').join(', ') + '. Elles entreront en stock avec cette date. Vérifiez-les sur les boîtes.', 'Dates vérifiées : enregistrer'))) return;
  const items = await checkAdded(e);
  if (!items) return;
  // mois non retouché : la date enregistrée garde son jour ; un mois saisi vaut sa fin de mois
  const lines = e.lines.filter((l) => expiryState(l.expiryDate) === 'ok').map((l) => ({ lineId: l.lineId, batchNo: (l.batchNo || '').trim(), expiryDate: l.iso && l.expiryDate === l.orig ? l.iso : parseExpiry(l.expiryDate),
    qty: num(l.qty), freeQty: num(l.freeQty), rate: num(l.rate), taxRate: num(l.taxRate), salePrice: canPrice.value ? num(l.salePrice) : 0, ...chBody(l.ch, canPrice.value) }));
  const r = await ui.run('Enregistrement...', () => api.post('/purchases/' + encodeURIComponent(e.id) + '/update', { invoiceNo: (e.invoiceNo || '').trim(), notes: e.notes, lines }));
  if (!r) return;
  // lignes en attente complétées : retirées de la fenêtre (un nouvel essai ne les renverrait pas)
  e.lines = e.lines.filter((l) => !lines.some((x) => x.lineId === l.lineId));
  let a = null;
  if (items.length) {
    a = await ui.run('Ajout des produits oubliés...', () => api.post('/purchases/' + encodeURIComponent(e.id) + '/lines', { items, reason: String(e.reason || '').trim(), storeMode: e.storeMode || lastStoreMode() }));
    if (!a) { if (r.completed) { pos.invalidate(); pos.products = []; } load(); return; } // la fenêtre reste ouverte sur les produits oubliés
  }
  const msg = [];
  if (r.completed) msg.push(r.completed + ' ligne(s) validée(s), stock mis à jour.' + (r.pendingLines ? ' ' + r.pendingLines + ' ligne(s) encore en attente.' : ''));
  if (a) msg.push(a.added + ' produit(s) oublié(s) ajouté(s) au BL' + (a.added - a.pendingLines > 0 ? ', ' + (a.added - a.pendingLines) + ' entré(s) en stock' : '')
    + (a.pendingLines ? ', ' + a.pendingLines + ' en attente de péremption' : '') + ' ; nouveau total ' + m(a.totalTtc) + ', titulaire prévenu.' + (a.invoiceNote ? ' ' + a.invoiceNote + '.' : ''));
  ui.toast(msg.length ? msg.join(' ') : 'Achat modifié.');
  editing.value = null;
  if (r.completed || a) { pos.invalidate(); pos.products = []; }
  load();
}
/**
 * Produits oubliés de l'achat modifié, contrôlés comme une saisie de BL : fiche choisie, quantité, détail, péremption
 * (proposée à confirmer, absente = en attente), lignes non livrées. Renvoie les lignes à envoyer ([] : aucune), ou
 * null si l'enregistrement est arrêté (erreur ou retour à la saisie).
 */
async function checkAdded(e) {
  const typed = e.added.filter((l) => String(l.name || '').trim() || l.productId || num(l.qty) > 0);
  if (!typed.length) return [];
  const unpicked = typed.find((l) => !l.productId);
  if (unpicked) { ui.toast('Produits oubliés : choisissez le produit dans la liste pour la ligne « ' + (unpicked.name || 'sans produit') + ' »' + (canCreateProduct.value ? ' ou créez sa fiche (option « Créer la fiche » de la liste).' : '.'), true); return null; }
  const noQty = typed.find((l) => num(l.qty) + num(l.freeQty) <= 0);
  if (noQty) { ui.toast(noQty.name + ' : quantité à renseigner (ou retirez la ligne).', true); return null; }
  const badCh = typed.find((l) => chError(l.ch));
  if (badCh) { ui.toast(badCh.name + ' : ' + chError(badCh.ch) + '.', true); return null; }
  const bad = typed.find((l) => l.delivered !== false && String(l.expiryDate || '').trim() && expiryState(l.expiryDate) === 'bad');
  if (bad) { ui.toast(bad.name + ' : ' + expiryHint(bad.expiryDate) + '.', true); return null; }
  if (!String(e.reason || '').trim()) { ui.toast('Indiquez le motif de l\'ajout des produits oubliés.', true); return null; }
  const proposed = typed.filter((l) => l.delivered !== false && l.expiryProposed && expiryState(l.expiryDate) === 'ok');
  if (proposed.length && !(await ui.confirm('Péremptions proposées à vérifier', proposed.length + ' produit(s) oublié(s) gardent la dernière péremption enregistrée, sans retouche : ' + proposed.map((l) => l.name + ' (' + l.expiryDate + ')').join(', ') + '. Vérifiez-les sur les boîtes : si elles sont justes, enregistrez ; sinon corrigez-les.', 'Dates vérifiées : enregistrer'))) return null;
  const waiting = typed.filter((l) => l.delivered !== false && expiryState(l.expiryDate) !== 'ok');
  if (waiting.length && !(await ui.confirm('Produits oubliés sans péremption valide', waiting.length + ' produit(s) sans date de péremption valide (' + waiting.map((l) => l.name).join(', ') + ') : ajoutés au BL en attente de complétion, ils n\'entreront en stock qu\'une fois la date renseignée (bouton Modifier).', 'Ajouter quand même'))) return null;
  const missing = typed.filter((l) => l.delivered === false);
  if (missing.length && !(await ui.confirm('Produits non livrés', missing.length + ' produit(s) ajouté(s) facturé(s) mais non livré(s) (' + missing.map((l) => l.name).join(', ') + ') : comptés dans la facture, ils n\'entrent pas en stock. Montant à réclamer en avoir au fournisseur : ' + m(linesTotals(missing).missing) + '.', 'Ajouter'))) return null;
  return typed.map((l) => ({
    productId: l.productId, productName: l.name, supplierCode: (l.supplierCode || '').trim(), qty: num(l.qty), freeQty: num(l.freeQty), rate: num(l.rate), taxRate: num(l.taxRate),
    salePrice: canPrice.value ? num(l.salePrice) : 0, delivered: l.delivered !== false, conversionFactor: l.factor, batchNo: (l.batchNo || '').trim(),
    expiryDate: expiryState(l.expiryDate) === 'ok' ? parseExpiry(l.expiryDate) : null, ...chBody(l.ch, canPrice.value)
  }));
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
watch(() => props.hub, (k) => { if (k && k !== tab.value) { tab.value = k; if (k === 'inv') loadInv(); if (k === 'trash') loadTrash(); } });
/**
 * Réception d'une commande (Pharma ML, fin de caisse) : saisie manuelle du BL préremplie (fournisseur, référence,
 * quantités, prix) ; avec orderId, le BL est relié à la commande et ses lignes sont pointées au scan.
 */
async function openPrefill() {
  let p = null;
  try { p = JSON.parse(sessionStorage.getItem('igs.blPrefill') || 'null'); sessionStorage.removeItem('igs.blPrefill'); } catch (e) { p = null; }
  if (!p || !Array.isArray(p.lines)) return false;
  await openNew();
  if (!form.value) return;
  const f = form.value;
  const sup = suppliers.value.find((s) => s.SupplierID === p.supplierId);
  f.supplierId = sup ? sup.SupplierID : ''; f.supplierName = sup ? sup.SupplierName : '';
  f.invoiceNo = p.invoiceNo || ''; f.notes = p.notes || '';
  if (p.orderId) { f.orderId = p.orderId; f.orderNumber = p.orderNumber || ''; }
  f.lines = [];
  p.lines.forEach((x) => {
    const prod = pos.products.find((y) => y.ProductID === x.productId);
    if (!prod) return;
    if (p.orderId) { f.lines.push(orderLine(prod, x.qty, x.rate, false)); return; }
    f.lines.push(blankLine());
    const ln = f.lines[f.lines.length - 1];
    ln.name = prod.ProductName;
    pickProduct(ln, prod);
    ln.qty = x.qty;
    if (Number(x.rate) > 0) ln.rate = r2(Number(x.rate) * (ln.factor || 1));
  });
  if (!f.lines.length) f.lines.push(blankLine());
  nextTick(backToScan);
  return true;
}
/** Liens de la fin de caisse : ?draft=<id> reprend un brouillon, ?new=1 ouvre une saisie vide (lien retiré ensuite). */
const route = useRoute();
const router = useRouter();
async function openFromLink() {
  const q = route.query || {};
  if (!q.draft && !q.new) return;
  router.replace({ query: { ...q, draft: undefined, new: undefined } });
  if (q.draft) await resumeDraft({ id: String(q.draft) });
  else await openNew();
}
onMounted(async () => {
  if (props.hub) tab.value = props.hub;
  load();
  if (!props.hub || props.hub === 'in') { if (!(await openPrefill())) openFromLink(); }
});
</script>

<style scoped>
.seg { display: flex; gap: 6px; flex-wrap: wrap; }
.groupsBtn { align-self: center; margin-left: auto; }
.seg button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; cursor: pointer; }
.seg button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
input.exp-ok { border-color: var(--ok-ink, #1a7f37); }
input.exp-past, input.exp-bad { border-color: var(--bad-ink, #c62828); }
input.exp-none { border-color: var(--warn-ink, #b26a00); }
input.proposed { background: var(--warn-bg); border-style: dashed; }
.propHint { color: var(--warn-ink, #b26a00); }
.propHint .btn { margin-left: 6px; padding: 1px 8px; }
.delAlert { display: flex; gap: 10px; align-items: flex-start; margin: 12px 0; padding: 10px 12px; border-radius: 10px; background: var(--bad-bg); color: var(--bad-ink); border: 1px solid currentColor; line-height: 1.45; }
.delAlert .ic { flex: none; margin-top: 2px; }
.delAlert.block { background: var(--warn-bg); color: var(--warn-ink); }
.expHint { color: var(--warn-ink, #b26a00); }
/* saisie manuelle du BL (colonnes d'IGS en ligne) */
.scanBar { position: relative; display: flex; gap: 8px; align-items: center; margin-bottom: 10px; padding: 6px 10px; border: 1px solid var(--line2); border-radius: 10px; background: var(--card); }
.scanBar:focus-within { border-color: var(--brand); }
.sugList { position: absolute; left: 0; right: 0; top: calc(100% + 4px); z-index: 30; max-height: 340px; overflow: auto; background: var(--card); border: 1px solid var(--line2); border-radius: 10px; box-shadow: var(--shadow); padding: 4px; }
.sugOpt { display: flex; flex-direction: column; gap: 1px; padding: 7px 10px; border-radius: 8px; cursor: pointer; }
.sugOpt.hl { background: var(--softer); box-shadow: inset 3px 0 0 var(--brand); }
.sugOpt .sName { font-weight: 700; display: flex; align-items: center; gap: 4px; }
.sugOpt .sName small { font-weight: 500; color: var(--muted); }
.sugOpt .sMeta { font-size: 11.5px; color: var(--muted); }
.sugOpt.create { border-top: 1px dashed var(--line2); margin-top: 4px; color: var(--brand); }
.sugEmpty { padding: 8px 10px; color: var(--muted); font-size: 12.5px; }
.draftBox { border: 1px solid var(--warn-ink, #b26a00); background: var(--warn-bg); border-radius: 12px; padding: 10px 12px; }
.draftHead { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin-bottom: 6px; }
.draftRow { display: flex; gap: 10px; align-items: center; justify-content: space-between; flex-wrap: wrap; padding: 7px 0; border-top: 1px solid rgba(0,0,0,.06); }
.draftRow .dMain { display: flex; flex-direction: column; }
.draftRow .dMain small { color: var(--muted); }
.draftRow .dBtns { display: flex; gap: 6px; }
.draftNote { margin-right: auto; }
.ordBar { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; padding: 9px 12px; margin: 12px 0 0; border-radius: 12px; background: #e9f8ee; color: #136c35; font-size: 13px; }
.ordBar.soft { background: var(--softer); color: var(--ink); }
.ordBar span { flex: 1; min-width: 240px; }
.ordHint label { display: inline-flex; gap: 4px; align-items: center; font-weight: 700; cursor: pointer; }
.ordHint { color: var(--warn-ink); }
.ordHint.ok { color: #136c35; }
.scanBar input { flex: 1; border: 0; background: transparent; outline: none; min-width: 0; padding: 4px 0; }
.blWrap { padding-bottom: 4px; }
.blGrid { display: grid; grid-template-columns: minmax(150px, 2.4fr) minmax(62px, .8fr) 54px 46px minmax(68px, .9fr) 62px minmax(68px, .9fr) 44px minmax(70px, .9fr) 84px 42px minmax(78px, .9fr) 28px; gap: 4px; align-items: center; min-width: 880px; margin-bottom: 5px; font-size: 13px; }
.blHead > span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.blGrid > input, .blGrid > select { width: 100%; min-width: 0; padding: 6px 6px; font-size: 13px; border: 1px solid var(--line2); border-radius: 8px; background: var(--card); color: var(--ink); font: inherit; }
.blGrid > input.r, .blGrid .r { text-align: right; }
.blGrid > input[readonly] { background: var(--soft, rgba(0,0,0,.04)); }
.blHead { font-size: 11.5px; font-weight: 800; color: var(--muted); text-transform: uppercase; letter-spacing: .02em; margin-bottom: 4px; }
.blGrid.off > *:not(.livre):not(.del) { opacity: .55; }
.blGrid .tot { font-weight: 800; display: flex; flex-direction: column; line-height: 1.15; }
.blGrid .tot small { font-weight: 600; font-size: 10.5px; color: var(--warn-ink, #b26a00); }
.chBtn { border: 1px solid var(--line2); border-radius: 8px; padding: 6px 0; font-weight: 800; cursor: pointer; background: var(--card); color: var(--muted); }
.chBtn.on { background: var(--ok-bg, #e8f5e9); color: var(--ok-ink, #1a7f37); border-color: currentColor; }
.chBtn:disabled { cursor: default; opacity: .8; }
.pend { border: 1px solid var(--line); border-radius: 12px; padding: 10px 12px; margin-bottom: 10px; }
.pendGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(112px, 1fr)); gap: 8px; margin: 8px 0; align-items: end; }
.pendGrid .field { margin: 0; }
.pendGrid .chBtn { width: 100%; padding: 9px 0; }
.livre { border: 1px solid; border-radius: 8px; padding: 6px 0; font-weight: 800; cursor: pointer; }
.livre.yes { background: var(--ok-bg, #e8f5e9); color: var(--ok-ink, #1a7f37); }
.livre.no { background: var(--bad-bg, #fdecea); color: var(--bad-ink, #c62828); }
.blHint { margin: -2px 0 6px; min-width: 880px; }
td.wrapCell { white-space: normal; min-width: 180px; }
.sumChip.warn { color: var(--warn-ink, #b26a00); border-color: currentColor; }
</style>
