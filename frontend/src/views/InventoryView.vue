<template>
  <PageHead title="Gestion des stocks" sub="Quantités par lot (FEFO), statistiques et péremptions (rapport PDF sur une période), stock au rayon et en réserve, transferts, écarts constatés, mouvements, audit d'un produit et ventes hors stock.">
    <button v-if="session.canWrite('inventory')" class="btn primary" @click="openAdjust()"><AppIcon name="updown" :size="15" />Mouvement de stock</button>
    <button v-if="session.canWrite('inventory')" class="btn secondary" title="Recompter un produit au rayon avec un téléphone : le stock devient ce compte" @click="phoneAdjOpen = true"><AppIcon name="phone" :size="15" />Ajuster le stock</button>
    <button class="btn secondary" @click="zonesOpen = true"><AppIcon name="layers" :size="15" />Rayons</button>
    <button class="btn secondary" @click="load(true)"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>

  <!-- bandeaux : écarts signalés par la caisse, réassort du rayon -->
  <div v-if="sum && sum.openGaps" class="annBar danger" style="margin-bottom:10px"><AppIcon name="alert" :size="15" /><span><b>{{ sum.openGaps }} écart(s) de stock</b> signalé(s) par la caisse après comptage{{ sum.openGapValue ? ' · ' + m(sum.openGapValue) : '' }}.</span><button class="btn primary sm" @click="tab = 'gaps'">Voir les écarts</button></div>
  <div v-if="sum && sum.toRestock" class="annBar warning" style="margin-bottom:10px"><AppIcon name="box" :size="15" /><span><b>{{ sum.toRestock }} produit(s) à réassortir au rayon</b> : le rayon est sous son minimum et la réserve en a.</span><button class="btn primary sm" @click="tab = 'shelf'; quick.reassort = false">Liste de réassort</button></div>

  <div class="tabs">
    <button :class="{ on: tab === 'stock' }" @click="tab = 'stock'">Tous les produits</button>
    <button :class="{ on: tab === 'stats' }" @click="tab = 'stats'">Statistiques et péremptions</button>
    <button :class="{ on: tab === 'shelf' }" @click="tab = 'shelf'">Stock rayon</button>
    <button :class="{ on: tab === 'reserve' }" @click="tab = 'reserve'">Stock réserve<span v-if="sum && sum.productsInReserve" class="pill" style="margin-left:6px">{{ sum.productsInReserve }}</span></button>
    <button :class="{ on: tab === 'transfers' }" @click="tab = 'transfers'">Historique des transferts</button>
    <button :class="{ on: tab === 'gaps' }" @click="tab = 'gaps'">Écarts de stock<span v-if="sum && sum.openGaps" class="pill bad" style="margin-left:6px">{{ sum.openGaps }}</span></button>
    <button :class="{ on: tab === 'moves' }" @click="tab = 'moves'; loadMoves()">Mouvements</button>
    <button :class="{ on: tab === 'oos' }" @click="tab = 'oos'; loadOos()">Ventes hors stock<span v-if="oos && oos.length" class="pill warn" style="margin-left:6px">{{ oos.length }}</span></button>
    <button :class="{ on: tab === 'watched' }" @click="tab = 'watched'">Produits suivis<span v-if="watchedRows.length" class="pill" style="margin-left:6px">{{ watchedRows.length }}</span></button>
  </div>

  <!-- produits suivis : le titulaire est prévenu à chaque vente (plus de 5 000 F la boîte : suivi par défaut) -->
  <template v-if="tab === 'watched'">
    <p class="fHint">Le titulaire est prévenu à chaque vente d'un produit suivi (application et WhatsApp). Un nouveau produit à plus de 5 000 F la boîte est suivi par défaut ; le choix se change sur la fiche produit ou ici. Un seuil de quantité se règle dans Administration › WhatsApp › Produits surveillés.</p>
    <div v-if="canWatch" class="watchAdd">
      <div class="field" style="flex:1;min-width:260px;margin:0"><label>Suivre un produit</label>
        <ComboBox v-model="watchAdd" :options="unwatchedOpts" :free="false" placeholder="Nom, DCI, code..." @pick="(o) => setWatched(o.row, true)" /></div>
    </div>
    <DataTable :rows="watchedRows" :columns="watchedCols" export-name="Produits suivis" storage-key="stockWatched" sort="ProductName" compact empty-icon="eye" empty-text="Aucun produit suivi.">
      <template #cell-ProductName="{ row }"><b>{{ row.ProductName }}</b><span v-if="row.DrugList" class="pill bad" style="margin-left:5px">Liste {{ row.DrugList }}</span><br><small class="sub">{{ [row.ProductCode, row.Category, row.RackLocation && 'rayon ' + row.RackLocation].filter(Boolean).join(' · ') }}</small></template>
      <template #cell-SellingPrice="{ value }"><b>{{ m(value) }}</b></template>
      <template #cell-CurrentStock="{ row }">{{ row.StockTracking === 'YES' ? qtyTxt(row, row.CurrentStock) : '—' }}</template>
      <template #actions="{ row }"><button v-if="canWatch" class="btn ghost sm" :aria-label="'Ne plus suivre ' + row.ProductName" @click="setWatched(row, false)">Ne plus suivre</button></template>
    </DataTable>
  </template>

  <template v-if="tab === 'stock'">
    <div class="sumChips">
      <div v-for="(n, k) in counts" :key="k" class="sumChip" style="cursor:pointer" @click="fStatus = fStatus === k ? '' : k">{{ k }}<b :style="{ color: k === 'Rupture' ? 'var(--danger)' : k === 'Stock bas' ? 'var(--warnc)' : 'var(--ink)' }">{{ n }}</b></div>
    </div>
    <!-- filtres : panneau latéral par groupes (type, péremption, stock, rayon, fournisseur, TVA, prix) -->
    <div class="fltBar">
      <button type="button" class="btn secondary" :aria-expanded="fOpen ? 'true' : 'false'" @click="fOpen = true"><AppIcon name="filter" :size="15" />Filtres<span v-if="activeTags.length" class="pill bad" style="margin-left:4px">{{ activeTags.length }}</span></button>
      <span class="fltCount"><b>{{ stockRows.length }}</b> / {{ tracked0.length }} produit(s)</span>
      <span v-for="a in activeTags" :key="a.k" class="fltTag">{{ a.l }}<button type="button" :aria-label="'Retirer le filtre ' + a.l" @click="a.clear()">✕</button></span>
      <button v-if="activeTags.length" type="button" class="qReset" @click="resetQuick">⊗ Réinitialiser les filtres</button>
    </div>
    <Teleport to="body">
      <div v-if="fOpen" class="fBack" @mousedown.self="fOpen = false">
        <aside class="fDrawer" role="dialog" aria-modal="true" aria-label="Filtres des produits">
          <header class="fHead"><h3><AppIcon name="filter" :size="17" />Filtres</h3><button type="button" class="qReset" @click="resetQuick">Réinitialiser les filtres</button><button type="button" class="fX" aria-label="Fermer" @click="fOpen = false">✕</button></header>
          <div class="fBody">
            <section v-for="g in GROUPS" :key="g.t" class="fGrp">
              <h4>{{ g.t }}</h4>
              <label v-for="q in g.items" :key="q.k" class="fTog" :title="q.t || q.l"><span>{{ q.l }}</span><small>{{ quickCount[q.k] }}</small><input v-model="quick[q.k]" type="checkbox" class="fSw"></label>
              <template v-if="g.t === 'Stock'">
                <div class="fRange"><span>Quantité en stock</span><input v-model.number="fMin" type="number" step="any" placeholder="Min" aria-label="Quantité minimale"><input v-model.number="fMax" type="number" step="any" placeholder="Max" aria-label="Quantité maximale"></div>
              </template>
              <template v-if="g.t === 'Code géographique'">
                <select v-model="fZone" aria-label="Rayon"><option value="">Tous les rayons</option><option v-for="z in zoneNames" :key="z">{{ z }}</option></select>
                <select v-model="fCat" aria-label="Catégorie"><option value="">Toutes les catégories</option><option v-for="c in catNames" :key="c">{{ c }}</option></select>
              </template>
              <template v-if="g.t === 'Prix'">
                <div class="fRange"><span>Seuil du prix de cession</span><input v-model.number="cessMin" type="number" min="0" step="any" aria-label="Seuil du prix de cession"></div>
              </template>
            </section>
            <section class="fGrp"><h4>Fournisseur par défaut</h4>
              <select v-model="fSupp" aria-label="Fournisseur par défaut"><option value="">Tous les fournisseurs</option><option value="-">Sans fournisseur (jamais livré)</option><option v-for="x in supplierNames" :key="x">{{ x }}</option></select>
              <small class="fHint" style="margin:0">Fournisseur du dernier BL validé de l'article.</small>
            </section>
            <section class="fGrp"><h4>TVA</h4>
              <select v-model="fTva" aria-label="TVA"><option value="">Tous les taux</option><option v-for="x in tvaRates" :key="x" :value="x === '' ? 'def' : String(x)">{{ x === '' ? 'Taux par défaut' : x + ' %' }}</option></select>
            </section>
          </div>
          <footer class="fFoot"><button type="button" class="btn ghost" @click="resetQuick">Réinitialiser</button><button type="button" class="btn primary" @click="fOpen = false">Voir {{ stockRows.length }} produit(s)</button></footer>
        </aside>
      </div>
    </Teleport>
    <DataTable :rows="stockRows" :columns="stockCols" :export-columns="STOCK_EXPORT_COLUMNS" export-name="Stock" export-title="État du stock" empty-icon="box" row-key="ProductID" compact>
      <template #cell-ProductName="{ row }"><b>{{ row.ProductName }}</b><span v-if="row.DrugList" class="pill bad" style="margin-left:5px">Liste {{ row.DrugList }}</span><span v-if="row.ReturnFlag" class="pill bad" style="margin-left:5px" :title="'À retourner au fournisseur : ' + row.ReturnFlag">à retourner</span><br><small class="sub">{{ [row.ProductCode, row.Category, row.RackLocation && 'rayon ' + row.RackLocation].filter(Boolean).join(' · ') }}</small></template>
      <template #cell-CurrentStock="{ row }"><span class="pill" :class="num(row.CurrentStock) <= num(row.ReorderLevel) ? 'bad' : 'ok'" :title="qtyTxt(row, row.CurrentStock)">{{ qtyTxt(row, row.CurrentStock) }}</span><div v-if="packLevels(row).length" class="subTxt">boîte de {{ packLevels(row).map((l) => l.per + ' ' + plural(l.name, l.per)).join(' de ') }}</div></template>
      <template #cell-ShelfStock="{ row }"><b :style="{ color: restockOf(row) ? 'var(--warn-ink)' : num(row.ShelfStock) <= 0 ? 'var(--danger)' : '' }" :title="qtyTxt(row, row.ShelfStock)">{{ fmtNum(openedBox(row, row.ShelfStock).whole) }}</b><small v-if="openedBox(row, row.ShelfStock).units > 0" class="subTxt">+ entamée ({{ openedBox(row, row.ShelfStock).units }} {{ plural(openedBox(row, row.ShelfStock).name, openedBox(row, row.ShelfStock).units) }})</small><small v-if="restockOf(row)" class="subTxt" style="color:var(--warn-ink)">à réassortir</small></template>
      <template #cell-Reserve="{ row }"><b>{{ num(row.Reserve) }}</b><small v-if="row.ReserveLocation" class="subTxt">{{ row.ReserveLocation }}</small>
        <button v-if="canMoveReserve" class="btn ghost sm" style="padding:2px 6px;margin-left:4px" title="Transférer entre rayon et réserve" @click="reserveFor = row">⇄</button></template>
      <template #cell-PurchasePrice="{ value }">{{ num(value) > 0 ? m(value) : '-' }}</template>
      <template #cell-SellingPrice="{ row, value }"><b style="color:var(--price)">{{ m(value) }}</b><br><small class="sub">cession {{ num(row.PurchasePrice) > 0 ? m(row.PurchasePrice) : '-' }}</small></template>
      <template #cell-Status="{ row, value }"><span class="pill" :class="value === 'Normal' ? 'ok' : value === 'Surstock' ? '' : value === 'Jamais reçu' ? '' : 'bad'">{{ value }}</span><br><small class="sub">min {{ num(row.ReorderLevel) }}<template v-if="num(row.MaxStock) > 0"> · max {{ num(row.MaxStock) }}</template></small></template>
      <template #cell-Lots="{ row }"><div v-for="(l, i) in row.Lots || []" :key="l.LotNo + l.ExpiryDate" class="lotLine"><b v-if="i === 0" title="Sort en premier">▶</b> <span :style="{ color: expColor(l.ExpiryDate) }">{{ l.ExpiryDate ? fmtDate(l.ExpiryDate) : 'sans date' }}</span> · reste <b>{{ l.SealedBoxes != null ? boxesLabel(row, l.SealedBoxes, l.LooseUnits) : qtyTxt(row, l.Qty) }}</b></div><span v-if="!(row.Lots || []).length" style="color:var(--muted)">-</span></template>
      <template #cell-ExpiryDate="{ row }"><span :style="{ color: expColor(row.ExpiryDate) }">{{ row.ExpiryDate ? fmtDate(row.ExpiryDate) : '-' }}</span></template>
      <template #actions="{ row }">
        <button class="rowBtn" title="Audit du produit" @click="$router.push({ path: '/product-audit', query: { product: row.ProductID } })"><AppIcon name="eye" :size="14" /></button>
        <button class="rowBtn" title="Lots et mouvements" @click="openLots(row)"><AppIcon name="layers" :size="14" /></button>
        <button v-if="session.canWrite('inventory')" class="rowBtn" title="Mouvement" @click="openAdjust(row)"><AppIcon name="updown" :size="14" /></button>
      </template>
    </DataTable>
  </template>

  <StockStatsTab v-if="tab === 'stats'" />
  <ShelfReserveTab v-if="tab === 'shelf'" where="shelf" @changed="loadSummary" />
  <ShelfReserveTab v-if="tab === 'reserve'" where="reserve" @changed="loadSummary" />
  <TransfersTab v-if="tab === 'transfers'" />
  <StockGapsTab v-if="tab === 'gaps'" @changed="loadSummary(); load(true)" />

  <template v-if="tab === 'moves'">
    <div v-if="!rows" class="skel" style="height:380px"></div>
    <DataTable v-else :rows="rows" :columns="cols" export-name="Mouvements_stock" empty-icon="layers">
      <template #cell-ProductName="{ value }"><b>{{ value }}</b></template>
      <template #cell-TxnType="{ value }"><span class="pill" :class="value === 'Sale' ? 'bad' : ['Purchase', 'Opening', 'Refund Restock', 'Void Restock', 'Entry'].includes(value) ? 'ok' : 'warn'">{{ statusLabel(value) }}</span></template>
      <template #cell-Balance="{ row }"><b>{{ fmtNum(row.Balance) }}</b> {{ row.Unit }}</template>
    </DataTable>
  </template>

  <template v-if="tab === 'oos'">
    <p class="fHint">Produits vendus au-delà du stock du logiciel (« Vendre quand même » à la caisse), sur 90 jours. Le stock de l'article est passé en négatif : la saisie du BL de la livraison le régularise automatiquement (« Reste à régulariser » revient à 0). Sinon, corrigez par un mouvement ou un inventaire.</p>
    <DataTable :rows="oos || []" :columns="oosCols" export-name="Ventes_hors_stock" empty-icon="check" />
  </template>

  <!-- Mouvement : entrée, sortie, casse, péremption, correction, avec un motif -->
  <AppModal v-if="adj" title="Mouvement de stock" icon="updown" @close="adj = null">
    <div class="field"><label>Produit *</label><ComboBox v-model="adj.label" :options="tracked" :free="false" placeholder="Rechercher un produit..." @pick="pickAdj" /></div>
    <div v-if="adj.product" class="sumChips" style="margin-bottom:10px">
      <div class="sumChip">Stock actuel<b>{{ qtyTxt(adj.product, adj.product.CurrentStock) }}</b></div>
      <div class="sumChip">Vendu au détail (ch)<b :style="{ color: retailTxt(adj.product) ? 'var(--ok-ink)' : '' }">{{ retailTxt(adj.product) ? 'Oui' : 'Non, boîte entière' }}</b><small v-if="retailTxt(adj.product)">{{ retailTxt(adj.product) }}</small></div>
    </div>
    <div class="fGrid">
      <div class="field"><label>Type *</label><select v-model="adj.type" @change="typeChanged"><option v-for="(l, k) in TYPES" :key="k" :value="k">{{ l }}</option></select></div>
      <!-- vente au détail (CH) : boîtes + plaquettes de la boîte entamée -->
      <template v-if="adjUpb > 1">
        <div v-if="adj.type === 'Adjustment'" class="field"><label>Sens *</label><select v-model="adj.sign"><option value="1">Ajouter au stock (+)</option><option value="-1">Retirer du stock (−)</option></select></div>
        <div class="field"><label>Boîtes</label><input v-model.number="adj.boxes" type="number" min="0" step="1" placeholder="0"></div>
        <div class="field"><label>{{ cap(plural(adjUnit, 2)) }} (boîte entamée)</label><input v-model.number="adj.units" type="number" min="0" step="1" placeholder="0"></div>
      </template>
      <div v-else class="field"><label>Quantité *</label><input v-model.number="adj.qty" type="number" step="any" :placeholder="adj.type === 'Adjustment' ? '+ ajouter / - retirer' : 'quantité'"></div>
      <div class="field"><label>Lot</label><select v-model="adj.lotId" @change="lotPicked"><option value="">{{ adj.type === 'Entry' ? 'Nouveau lot / le plus récent' : 'Automatique (FEFO)' }}</option><option v-for="l in adj.lots" :key="l.LotID" :value="l.LotID">{{ l.LotNo || 'sans n°' }} · {{ l.ExpiryDate ? fmtDate(l.ExpiryDate) : 'sans date' }} · {{ boxesLabel(adj.product, l.SealedBoxes, l.LooseUnits) }}</option></select></div>
      <!-- péremption du lot choisi : affichée, corrigeable (appliquée avec le mouvement, ou seule sans quantité) -->
      <div v-if="adjLot && adjLot.Deficit !== 'YES'" class="field"><label>Péremption du lot</label><DateField v-model="adj.lotExpiry" v-model:incomplete="adj.lotExpiryBad" />
        <small v-if="adj.lotExpiry && adj.lotExpiry !== adjLot.ExpiryDate" class="fHint" style="color:var(--warnc)">Corrigée à l'application (avant : {{ adjLot.ExpiryDate ? fmtDate(adjLot.ExpiryDate) : 'sans date' }})</small></div>
      <template v-if="adj.type === 'Entry' && !adj.lotId">
        <div class="field"><label>N° de lot</label><input v-model="adj.lotNo" type="text"></div>
        <div class="field"><label>Péremption</label><DateField v-model="adj.expiryDate" v-model:incomplete="adj.expiryBad" /></div>
      </template>
      <div class="field"><label>Motif *</label><ComboBox v-model="adj.reason" :options="reasonsFor(adj.type)" placeholder="Choisir un motif ou le saisir..." /></div>
    </div>
    <div class="field"><label>Notes</label><input v-model="adj.notes" type="text"></div>
    <p v-if="adjLot || adjMoveTxt" class="fHint"><template v-if="adjLot">Lot choisi : <b>{{ boxesLabel(adj.product, adjLot.SealedBoxes, adjLot.LooseUnits) }}</b></template><template v-if="adjLot && adjMoveTxt"> · </template><template v-if="adjMoveTxt">mouvement : <b>{{ adjMoveTxt }}</b></template></p>
    <p v-if="adj.product && !adj.lotId && adj.type !== 'Entry'" class="fHint">Pour voir ou corriger une date de péremption, choisissez le lot.</p>
    <template #footer><button class="btn primary" @click="saveAdjust"><AppIcon name="check" :size="15" />Appliquer</button></template>
  </AppModal>

  <!-- Lots d'un produit : péremption, blocage (rappel de lot), clients à prévenir -->
  <AppModal v-if="lots" :title="lots.product.ProductName" icon="layers" size="lg" @close="lots = null">
    <div class="sumChips">
      <div class="sumChip">Stock<b>{{ qtyTxt(lots.product, lots.product.CurrentStock) }}</b></div>
      <div class="sumChip">Rayon<b>{{ lots.product.RackLocation || '-' }}</b></div>
      <div class="sumChip">Seuils<b>{{ fmtNum(lots.product.ReorderLevel) }} / {{ lots.product.MaxStock ? fmtNum(lots.product.MaxStock) : '-' }}</b></div>
      <div class="sumChip">Vendu au détail (ch)<b>{{ retailTxt(lots.product) ? 'Oui' : 'Non, boîte entière' }}</b><small v-if="retailTxt(lots.product)">{{ retailTxt(lots.product) }}</small></div>
    </div>
    <div class="tScroll"><table class="dt">
      <thead><tr><th>Lot</th><th>Péremption</th><th class="num">Quantité</th><th class="num">Coût</th><th>Reçu</th><th>État</th><th></th></tr></thead>
      <tbody><tr v-for="l in lots.lots" :key="l.LotID" :style="num(l.Qty) <= 0 ? 'opacity:.5' : ''">
        <td><b>{{ l.LotNo }}</b><br><small style="color:var(--muted)">{{ l.Source }}</small></td><td :style="{ color: expColor(l.ExpiryDate) }">{{ l.ExpiryDate ? fmtDate(l.ExpiryDate) : '-' }}</td>
        <td class="num">{{ boxesLabel(lots.product, l.SealedBoxes, l.LooseUnits) }}</td><td class="num">{{ m(l.UnitCost) }}</td><td>{{ fmtDate(l.ReceivedAt) }}</td>
        <td><span v-if="l.Blocked === 'YES'" class="pill bad" :title="l.BlockReason">Bloqué</span><span v-else-if="l.Expired === 'YES'" class="pill bad">Périmé</span><span v-else class="pill ok">Vendable</span></td>
        <td style="white-space:nowrap"><button v-if="canOpenBox(l)" class="btn secondary sm" title="1 boîte en moins, ses unités vendues au détail" @click="openBox(l)">Ouvrir une boîte</button>
          <button v-if="session.canWrite('inventory') && l.Deficit !== 'YES'" class="btn ghost sm" title="Corriger la date de péremption ou le n° de lot (quantités inchangées)" @click="fixLotExpiry(l)">Péremption</button>
          <button v-if="session.canWrite('inventory')" class="btn ghost sm" @click="toggleBlock(l)">{{ l.Blocked === 'YES' ? 'Débloquer' : 'Bloquer (rappel)' }}</button>
          <button class="rowBtn" title="Clients qui ont acheté ce lot" @click="recall(l)"><AppIcon name="users" :size="14" /></button></td></tr></tbody>
    </table></div>
    <div v-if="recallRows" class="card" style="margin-top:12px;border-color:var(--warnc)"><div class="cardBody">
      <b>Clients à prévenir (lot {{ recallLot }}) : {{ recallRows.length }}</b>
      <div v-for="c in recallRows" :key="c.BillNo" class="tRow"><span class="tl">{{ c.CustomerName }} {{ c.Mobile }}</span><span>{{ c.BillNo }} · {{ fmtDate(c.DateTime) }} · x{{ fmtNum(c.Qty) }}</span></div>
    </div></div>
    <h4 style="margin:14px 0 6px">Derniers mouvements</h4>
    <div class="tScroll"><table class="dt">
      <thead><tr><th>Date</th><th>Type</th><th>Lot</th><th class="num">Entrée</th><th class="num">Sortie</th><th>Réf.</th><th>Par</th></tr></thead>
      <tbody><tr v-for="mv in lots.movements" :key="mv.LedgerID"><td>{{ fmtDate(mv.DateTime) }}</td><td>{{ statusLabel(mv.TxnType) }}</td><td>{{ mv.LotNo }}</td><td class="num">{{ num(mv.QtyIn) ? stockLabel(lots.product, mv.QtyIn, { move: true }) : '' }}</td><td class="num">{{ num(mv.QtyOut) ? stockLabel(lots.product, mv.QtyOut, { move: true }) : '' }}</td><td>{{ mv.Reference }}</td><td>{{ mv.Username }}</td></tr></tbody>
    </table></div>
  </AppModal>

  <ZonesModal v-if="zonesOpen" @close="zonesOpen = false; load(true)" />
  <StockAdjustPhoneModal v-if="phoneAdjOpen" @close="phoneAdjOpen = false; load(true)" />
  <ReserveModal v-if="reserveFor" :product="reserveFor" @close="reserveFor = null" @changed="onReserveChanged" />
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import ComboBox from '../components/ComboBox.vue';
import DataTable from '../components/DataTable.vue';
import ZonesModal from '../components/ZonesModal.vue';
import StockAdjustPhoneModal from '../components/stock/StockAdjustPhoneModal.vue';
import ReserveModal from '../components/pos/ReserveModal.vue';
import ShelfReserveTab from '../components/stock/ShelfReserveTab.vue';
import TransfersTab from '../components/stock/TransfersTab.vue';
import StockGapsTab from '../components/stock/StockGapsTab.vue';
import StockStatsTab from '../components/stock/StockStatsTab.vue';
import DateField from '../components/DateField.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api, java } from '../api.js';
import { num, fmtNum, fmtDate, statusLabel, money, daysUntil, yes } from '../utils/format.js';
import { boxesLabel, openedBox, packLevels, plural, stockLabel } from '../utils/packaging.js';
import { fold } from '../utils/search.js';
import { useRoute } from 'vue-router';
import { STOCK_EXPORT_COLUMNS } from '../utils/productExport.js';
/** Quantité en boîtes, ou « 5 boîtes + 2 plaquettes » pour un produit vendu au détail. */
// stock sans virgule : boîtes entières + boîte entamée (déconditionnée pour le détail)
const qtyTxt = (p, v) => stockLabel(p, v);
/** Vente au détail (ch) : « boîte de 3 plaquettes · 450 F la plaquette » ; '' si le produit se vend à la boîte entière. */
function retailTxt(p) {
  const lv = packLevels(p);
  if (!lv.length) return '';
  return 'boîte de ' + lv.map((l) => l.per + ' ' + plural(l.name, l.per)).join(' de ') + lv.filter((l) => l.price > 0).map((l) => ' · ' + m(l.price) + ' / ' + l.name).join('');
}

const session = useSession();
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const TYPES = { Entry: 'Entrée', Exit: 'Sortie', Breakage: 'Casse', Expiry: 'Péremption', Adjustment: 'Correction (+/-)' };
// motifs proposés selon le type (le premier est choisi par défaut) ; ceux de la liste « Stock Adjustment Reason » s'ajoutent
const ADJ_REASONS = {
  Adjustment: ['Ajustement après inventaire', 'Correction du stock', 'Recomptage en rayon', 'Erreur de saisie (vente ou BL)'],
  Entry: ['Correction du stock', 'Retour client', 'Don ou échantillon reçu', 'Transfert reçu'],
  Exit: ['Correction du stock', 'Usage interne', 'Don ou échantillon remis', 'Transfert envoyé'],
  Breakage: ['Casse en rayon', 'Produit abîmé à la livraison', 'Casse pendant le transport'],
  Expiry: ['Produit périmé retiré du rayon', 'Péremption proche, retiré de la vente', 'Retour fournisseur (périmé)']
};
function reasonsFor(type) { return [...new Set([...(ADJ_REASONS[type] || ADJ_REASONS.Adjustment), ...session.listOpts('Stock Adjustment Reason')])]; }
/** Type changé : le motif suit s'il était encore un motif proposé (pas un motif saisi à la main). */
function typeChanged() {
  const a = adj.value;
  if (a && (!a.reason || Object.values(ADJ_REASONS).some((l) => l.includes(a.reason)))) a.reason = reasonsFor(a.type)[0];
}
const tab = ref('stock');
// produits suivis (alerte au titulaire à chaque vente)
const canWatch = computed(() => session.canWrite('inventory') || session.canWrite('products'));
const watchAdd = ref('');
const watchedRows = computed(() => pos.products.filter((p) => p.Watched === 'YES' && p.Status !== 'Inactive'));
const unwatchedOpts = computed(() => pos.products.filter((p) => p.Watched !== 'YES' && p.Status !== 'Inactive')
  .map((p) => ({ label: p.ProductName + (p.ProductCode ? ' · ' + p.ProductCode : '') + ' · ' + m(p.SellingPrice), row: p })));
const watchedCols = [
  { key: 'ProductName', label: 'Produit' }, { key: 'SellingPrice', label: 'Prix de vente', num: true },
  { key: 'CurrentStock', label: 'Stock', num: true }, { key: 'ProductCode', label: 'Code', hidden: true }, { key: 'Category', label: 'Catégorie', hidden: true }
];
async function setWatched(p, on) {
  const r = await ui.run('Enregistrement...', () => api.post('/products/' + encodeURIComponent(p.ProductID) + '/watched', { watched: on }));
  watchAdd.value = '';
  if (!r) return;
  const live = pos.product(p.ProductID);
  if (live) live.Watched = r.watched ? 'YES' : 'NO';
  p.Watched = r.watched ? 'YES' : 'NO';
  ui.toast(r.watched ? p.ProductName + ' : suivi (le titulaire est prévenu à chaque vente).' : p.ProductName + ' : plus suivi.');
  pos.invalidate();
}
const rows = ref(null);
const oos = ref(null);
const adj = ref(null);
const lots = ref(null);
const recallRows = ref(null);
const recallLot = ref('');
const zonesOpen = ref(false);
const phoneAdjOpen = ref(false); // Ajuster le stock : QR code pour un téléphone
const fStatus = ref('');
const fZone = ref('');
const fExp = ref('');
const fCat = ref('');
const sum = ref(null);
const reserveFor = ref(null);
const perms = computed(() => (session.permissions && session.permissions.javaPermissions) || []);
const canMoveReserve = computed(() => session.isAdmin || ['stock:adjust', 'stock:decondition', 'inventory:count'].some((k) => perms.value.includes(k)));
/** Déconditionnement : article vendu au détail, lot avec des boîtes fermées (ni bloqué ni « à régulariser »). */
const canOpenBox = (l) => lots.value && num(lots.value.product.UnitsPerBox) > 1 && lots.value.product.RetailEnabled === 'YES' && num(l.SealedBoxes) > 0
  && l.Deficit !== 'YES' && l.Blocked !== 'YES' && (session.isAdmin || perms.value.includes('stock:decondition'));
/** Ouvre une boîte pour la vente au détail ; une boîte entamée pas finie demande une confirmation. */
async function openBox(l, force = false) {
  const p = lots.value.product;
  if (!force && !(await ui.confirm('Ouvrir une boîte', `Lot <b>${l.LotNo || 'sans n°'}</b> : 1 boîte en moins, ${num(p.UnitsPerBox)} ${p.UnitName || 'unité'}(s) pour la vente au détail.`, 'Ouvrir'))) return;
  try {
    await api.post('/stock/decondition', { lotId: l.LotID, force });
    ui.toast('Boîte ouverte pour la vente au détail.');
    pos.invalidate();
    await openLots(p);
  } catch (e) {
    if (e.code === 'OPENED_BOX_PENDING' && !force) {
      if (await ui.confirm('Boîte entamée pas finie', e.message + '.<br>Ouvrir quand même une autre boîte ?', 'Ouvrir quand même', true)) openBox(l, true);
    } else ui.toast(e.message, true);
  }
}
const restockOf = (p) => num(p.Reserve) > 0 && num(p.ShelfStock) <= num(p.ShelfMin);
const expDays = (p) => (p.Lots || []).map((l) => daysUntil(l.ExpiryDate)).filter((d) => d !== null);
const fOpen = ref(false);
const fMin = ref('');
const fMax = ref('');
const fSupp = ref('');
const fTva = ref('');
const cessMin = ref(5000);
const extraF = ref({ dormant: new Set(), lastSupplier: {} });
const nameKey = (p) => fold(p.ProductName).replace(/\s+/g, ' ').trim();
const dupKeys = computed(() => { const c = {}; pos.products.forEach((p) => { const k = nameKey(p); c[k] = (c[k] || 0) + 1; }); return c; });
// groupes du panneau de filtres ; « Péremption » : un des choix suffit, les autres filtres se cumulent
const GROUPS = [
  { t: 'Type', items: [
    { k: 'archived', l: 'Produits archivés', t: 'Fiches désactivées (cachées par défaut)', f: (p) => p.Archived },
    { k: 'private', l: 'Produits privés', t: 'Créés par la pharmacie (hors référentiel)', f: (p) => !p.GlobalProductID },
    { k: 'ref', l: 'Produits du référentiel', f: (p) => !!p.GlobalProductID },
    { k: 'decond', l: 'Avec déconditionnement', f: (p) => packLevels(p).length > 0 },
    { k: 'ctrl', l: 'Médicaments contrôlés', t: 'Listes I, II et stupéfiants', f: (p) => !!p.DrugList },
    { k: 'rx', l: 'Sur ordonnance', f: (p) => yes(p.PrescriptionRequired) }
  ] },
  { t: 'Péremption', or: true, items: [
    { k: 'exp', l: 'Périmés', f: (p) => expDays(p).some((d) => d < 0) },
    { k: 'exp1', l: 'Périment dans 1 mois', f: (p) => expDays(p).some((d) => d >= 0 && d <= 30) },
    { k: 'exp3', l: 'Périment dans 3 mois', f: (p) => expDays(p).some((d) => d >= 0 && d <= 90) },
    { k: 'gt3', l: 'Périme dans plus de 3 mois', f: (p) => expDays(p).length > 0 && expDays(p).every((d) => d > 90) },
    { k: 'withDate', l: 'Avec date de péremption', f: (p) => expDays(p).length > 0 },
    { k: 'noDate', l: 'Sans date de péremption', f: (p) => num(p.CurrentStock) > 0 && !expDays(p).length }
  ] },
  { t: 'Stock', items: [
    { k: 'dormant', l: 'Produits dormants', t: 'En stock, aucune vente depuis 90 jours', f: (p) => extraF.value.dormant.has(p.ProductID) },
    { k: 'dup', l: 'Produits en doublons', t: 'Même nom sur plusieurs fiches', f: (p) => dupKeys.value[nameKey(p)] > 1 },
    { k: 'alert', l: 'Avec une alerte de stock', f: (p) => num(p.ReorderLevel) > 0 && num(p.CurrentStock) <= num(p.ReorderLevel) },
    { k: 'zero', l: 'Stock zéro ou négatif', f: (p) => num(p.CurrentStock) <= 0 },
    { k: 'reassort', l: 'À réassortir', t: 'Rayon sous son minimum et réserve disponible', f: restockOf },
    { k: 'inRes', l: 'Avec stock en réserve', f: (p) => num(p.Reserve) > 0 },
    { k: 'noRes', l: 'Rien en réserve', f: (p) => !(num(p.Reserve) > 0) },
    { k: 'inStock', l: 'Produits en stock', f: (p) => num(p.CurrentStock) > 0 }
  ] },
  { t: 'Code géographique', items: [
    { k: 'noGeo', l: 'Produits sans code géo', t: 'Sans rayon', f: (p) => !String(p.RackLocation || '').trim() }
  ] },
  { t: 'Prix', items: [
    { k: 'cessGe', l: 'Prix de cession ≥ seuil', f: (p) => num(p.PurchasePrice) >= num(cessMin.value) },
    { k: 'noCess', l: 'Sans prix de cession', f: (p) => !(num(p.PurchasePrice) > 0) }
  ] }
];
const QUICK = GROUPS.flatMap((g) => g.items.map((q) => ({ ...q, or: !!g.or })));
const quick = reactive(Object.fromEntries(QUICK.map((q) => [q.k, false])));
const supplierNames = computed(() => [...new Set(Object.values(extraF.value.lastSupplier))].sort());
const tvaRates = computed(() => [...new Set(pos.products.map((p) => (p.TaxRate === null || p.TaxRate === undefined ? '' : p.TaxRate)))].sort((a, b) => num(a) - num(b)));
const route = useRoute();
function resetQuick() { Object.keys(quick).forEach((k) => { quick[k] = false; }); fStatus.value = ''; fZone.value = ''; fExp.value = ''; fCat.value = ''; fMin.value = ''; fMax.value = ''; fSupp.value = ''; fTva.value = ''; }
async function loadFilters() {
  try {
    const r = await java.get('/stock/filters', { dormantDays: 90 });
    extraF.value = { dormant: new Set(r.dormant || []), lastSupplier: r.lastSupplier || {} };
  } catch (e) { /* filtres serveur indisponibles : les autres restent utilisables */ }
}
const catNames = computed(() => [...new Set(pos.products.map((p) => p.Category).filter(Boolean))].sort());
const cols = [
  { key: 'LedgerID', label: 'N°' }, { key: 'DateTime', label: 'Date / heure', format: fmtDate }, { key: 'ProductName', label: 'Produit' },
  { key: 'LotNo', label: 'Lot' }, { key: 'TxnType', label: 'Type' }, { key: 'QtyIn', label: 'Entrée', num: true },
  { key: 'QtyOut', label: 'Sortie', num: true }, { key: 'Balance', label: 'Solde', num: true }, { key: 'Reference', label: 'Réf.' }, { key: 'Username', label: 'Par' }
];
const oosCols = [{ key: 'DateTime', label: 'Date', format: fmtDate }, { key: 'BillNo', label: 'Vente' }, { key: 'ProductName', label: 'Produit' }, { key: 'Qty', label: 'Qté', num: true }, { key: 'CurrentStock', label: 'Stock actuel', num: true }, { key: 'ToSettle', label: 'Reste à régulariser', num: true }, { key: 'Cashier', label: 'Caisse' }];
// colonnes resserrées : code, catégorie et rayon sous le nom, prix de cession sous le prix public, min / max sous le
// statut, péremption dans les lots ; colonnes masquées gardées pour la recherche, les filtres et les exports
const stockCols = [
  { key: 'ProductName', label: 'Médicament', wrap: true }, { key: 'ProductCode', label: 'Code', hidden: true }, { key: 'Category', label: 'Catégorie', hidden: true },
  { key: 'PurchasePrice', label: 'Prix de cession', num: true, hidden: true }, { key: 'SellingPrice', label: 'Prix public', num: true },
  { key: 'CurrentStock', label: 'En stock', num: true }, { key: 'ShelfStock', label: 'Au rayon', num: true }, { key: 'Reserve', label: 'Réserve', num: true },
  { key: 'Lots', label: 'Lots FEFO (reste)', format: (v) => (v || []).map((l) => `${l.ExpiryDate || 'sans date'} : ${l.Qty}`).join(' | ') }, { key: 'ExpiryDate', label: 'Péremption', hidden: true },
  { key: 'RackLocation', label: 'Rayon', hidden: true }, { key: 'ReorderLevel', label: 'Min', num: true, hidden: true }, { key: 'MaxStock', label: 'Max', num: true, hidden: true }, { key: 'Status', label: 'Statut' }
];
const statusOf = (p) => {
  const st = num(p.CurrentStock);
  if (st <= 0 && !p.BatchNo) return 'Jamais reçu';
  if (st <= 0) return 'Rupture';
  if (st <= num(p.ReorderLevel)) return 'Stock bas';
  if (num(p.MaxStock) > 0 && st > num(p.MaxStock)) return 'Surstock';
  return 'Normal';
};
// articles reçus d'abord (rupture, stock bas, normal…), les « jamais reçus » du catalogue de base ensuite
const tracked0 = computed(() => pos.products.filter((p) => p.StockTracking === 'YES').map((p) => ({ ...p, ShelfStock: p.ShelfStock ?? p.CurrentStock, Reserve: num(p.Reserve), Status: statusOf(p), Archived: p.Status === 'Inactive' }))
  .sort((a, b) => (a.Status === 'Jamais reçu') - (b.Status === 'Jamais reçu')));
const counts = computed(() => { const c = { Normal: 0, 'Stock bas': 0, Rupture: 0, Surstock: 0, 'Jamais reçu': 0 }; tracked0.value.forEach((p) => { c[p.Status]++; }); return c; });
const zoneNames = computed(() => [...new Set(pos.products.map((p) => p.RackLocation).filter(Boolean))].sort());
function expOk(p) {
  if (!fExp.value) return true;
  const d = daysUntil(p.ExpiryDate);
  if (fExp.value === 'none') return d === null;
  if (d === null) return false;
  if (fExp.value === 'exp') return d < 0;
  if (fExp.value === 'gt90') return d > 90;
  return d >= 0 && d <= Number(fExp.value);
}
const activeQuick = computed(() => QUICK.filter((q) => quick[q.k] && q.k !== 'archived'));
const quickCount = computed(() => Object.fromEntries(QUICK.map((q) => [q.k, tracked0.value.filter(q.f).length])));
const activeTags = computed(() => {
  const out = QUICK.filter((q) => quick[q.k]).map((q) => ({ k: q.k, l: q.k === 'cessGe' ? 'Prix de cession ≥ ' + m(cessMin.value) : q.l, clear: () => { quick[q.k] = false; } }));
  if (fStatus.value) out.push({ k: 'st', l: fStatus.value, clear: () => { fStatus.value = ''; } });
  if (fZone.value) out.push({ k: 'z', l: 'Rayon ' + fZone.value, clear: () => { fZone.value = ''; } });
  if (fCat.value) out.push({ k: 'c', l: fCat.value, clear: () => { fCat.value = ''; } });
  if (fMin.value !== '' || fMax.value !== '') out.push({ k: 'q', l: 'Stock ' + (fMin.value !== '' ? '≥ ' + fMin.value : '') + (fMin.value !== '' && fMax.value !== '' ? ' et ' : '') + (fMax.value !== '' ? '≤ ' + fMax.value : ''), clear: () => { fMin.value = ''; fMax.value = ''; } });
  if (fSupp.value) out.push({ k: 's', l: fSupp.value === '-' ? 'Sans fournisseur' : fSupp.value, clear: () => { fSupp.value = ''; } });
  if (fTva.value !== '') out.push({ k: 't', l: 'TVA ' + (fTva.value === 'def' ? 'par défaut' : fTva.value + ' %'), clear: () => { fTva.value = ''; } });
  return out;
});
const stockRows = computed(() => {
  const ands = activeQuick.value.filter((q) => !q.or);
  const ors = activeQuick.value.filter((q) => q.or);
  const sup = extraF.value.lastSupplier;
  return tracked0.value.filter((p) => (quick.archived ? p.Archived : !p.Archived)
    && (!fStatus.value || p.Status === fStatus.value) && (!fZone.value || p.RackLocation === fZone.value)
    && (!fCat.value || p.Category === fCat.value) && expOk(p) && ands.every((q) => q.f(p)) && (!ors.length || ors.some((q) => q.f(p)))
    && (fMin.value === '' || num(p.CurrentStock) >= num(fMin.value)) && (fMax.value === '' || num(p.CurrentStock) <= num(fMax.value))
    && (!fSupp.value || (fSupp.value === '-' ? !sup[p.ProductID] : sup[p.ProductID] === fSupp.value))
    && (fTva.value === '' || (fTva.value === 'def' ? p.TaxRate === null || p.TaxRate === undefined || p.TaxRate === '' : String(p.TaxRate) === fTva.value)));
});
const tracked = computed(() => pos.products.filter((p) => p.StockTracking === 'YES').map((p) => ({ label: `${p.ProductName} (${stockLabel(p, p.CurrentStock)})`, row: p })));
const expColor = (d) => { const n = daysUntil(d); return n === null ? '' : n < 0 ? 'var(--danger)' : n <= 90 ? 'var(--warnc)' : ''; };

async function load(force = false) { await ui.run('Chargement...', () => pos.ensureCatalog(force)); if (tab.value === 'moves') loadMoves(); loadSummary(); }
async function loadSummary() { try { sum.value = await java.get('/stock/shelf-reserve/summary'); } catch (e) { sum.value = null; } }
function onReserveChanged(p) { const o = pos.product(p.ProductID); if (o) Object.assign(o, { Reserve: p.Reserve, ShelfStock: p.ShelfStock, ReserveLocation: p.ReserveLocation, ShelfMin: p.ShelfMin }); loadSummary(); }
async function loadMoves() { const r = await ui.run('Chargement...', () => api.get('/modules/stockledger?limit=1500')); if (r) rows.value = r.rows; }
async function loadOos() { const r = await ui.run('Chargement...', () => api.get('/stock/out-of-stock-sales')); if (r) oos.value = r.rows; }

/** Mouvement de stock : unités par boîte (vente au détail), lot choisi, résumé du mouvement saisi. */
const adjUpb = computed(() => (adj.value && adj.value.product ? Math.max(1, Math.round(num(adj.value.product.UnitsPerBox))) : 1));
const adjUnit = computed(() => (adj.value && adj.value.product && adj.value.product.UnitName) || 'unité');
const adjLot = computed(() => (adj.value && adj.value.lotId ? adj.value.lots.find((l) => l.LotID === adj.value.lotId) || null : null));
const cap = (t) => (t ? t.charAt(0).toUpperCase() + t.slice(1) : t);
/** Total du mouvement en unités (signé) ; boîtes décimales hors détail. */
function adjUnits(a) {
  const upb = adjUpb.value;
  if (upb > 1) {
    const t = Math.round(num(a.boxes)) * upb + Math.round(num(a.units));
    const sign = a.type === 'Adjustment' ? Number(a.sign) || 1 : ['Exit', 'Breakage', 'Expiry'].includes(a.type) ? -1 : 1;
    return sign * t;
  }
  const q = num(a.qty);
  return Math.round((['Exit', 'Breakage', 'Expiry'].includes(a.type) ? -Math.abs(q) : a.type === 'Entry' ? Math.abs(q) : q) * upb);
}
const adjMoveTxt = computed(() => {
  const a = adj.value;
  if (!a || !a.product || adjUpb.value <= 1) return '';
  const t = adjUnits(a);
  if (!t) return '';
  const abs = Math.abs(t);
  return (t < 0 ? '−' : '+') + boxesLabel(a.product, Math.floor(abs / adjUpb.value), abs % adjUpb.value);
});
function lotPicked() { const l = adjLot.value; adj.value.lotExpiry = l && l.ExpiryDate ? l.ExpiryDate.slice(0, 10) : ''; adj.value.lotExpiryBad = false; }
async function pickAdj(o) {
  adj.value.product = o.row;
  adj.value.lotId = '';
  lotPicked();
  try { adj.value.lots = (await api.get('/products/' + encodeURIComponent(o.row.ProductID) + '/lots')).lots.filter((l) => num(l.Qty) > 0 || adj.value.type === 'Entry'); } catch (e) { adj.value.lots = []; }
}
function openAdjust(p) {
  adj.value = { label: p ? p.ProductName : '', product: null, type: 'Adjustment', qty: '', boxes: '', units: '', sign: '1', reason: ADJ_REASONS.Adjustment[0], notes: '', lotId: '', lotNo: '', expiryDate: '', expiryBad: false, lotExpiry: '', lotExpiryBad: false, lots: [] };
  if (p) pickAdj({ row: p });
}
async function saveAdjust() {
  const a = adj.value;
  if (!a.product) { ui.toast('Choisissez un produit dans la liste.', true); return; }
  const lot = adjLot.value;
  if (a.lotExpiryBad || a.expiryBad) { ui.toast('Date de péremption incomplète : jour, mois et année.', true); return; }
  const expiryFix = lot && lot.Deficit !== 'YES' && a.lotExpiry && a.lotExpiry !== (lot.ExpiryDate || '').slice(0, 10);
  const units = adjUnits(a);
  if (!units && !expiryFix) { ui.toast('Saisissez une quantité non nulle (ou corrigez la péremption du lot).', true); return; }
  if (!a.reason) { ui.toast('Un motif est obligatoire.', true); return; }
  const body = { productId: a.product.ProductID, type: a.type, reason: a.reason, notes: a.notes, lotId: a.lotId, lotNo: a.lotNo, expiryDate: a.expiryDate, lotExpiry: expiryFix ? a.lotExpiry : '' };
  // détail : boîtes + unités (signées par le type) ; sinon boîtes décimales
  if (adjUpb.value > 1) { const abs = Math.abs(units); const sg = units < 0 ? -1 : 1; Object.assign(body, { boxes: sg * Math.floor(abs / adjUpb.value), units: sg * (abs % adjUpb.value), qty: units / adjUpb.value }); }
  else body.qty = num(a.qty);
  const r = await ui.run('Mouvement...', () => api.post('/inventory/adjust', body));
  if (r) {
    ui.toast(units ? 'Stock mis à jour. Nouveau solde : ' + fmtNum(r.newBalance) + '.' + (expiryFix ? ' Péremption du lot corrigée.' : '') : 'Péremption du lot corrigée.');
    adj.value = null; load(true);
  }
}
async function openLots(p) { recallRows.value = null; const r = await ui.run('Chargement...', () => api.get('/products/' + encodeURIComponent(p.ProductID) + '/lots')); if (r) lots.value = r; }
async function toggleBlock(l) {
  let reason = '';
  if (l.Blocked !== 'YES') {
    reason = await ui.prompt('Bloquer le lot ' + l.LotNo, 'Le lot ne sera plus vendable. Motif (rappel du fabricant, contrôle...) :', 'Rappel de lot', { required: true });
    if (reason === null) return;
  }
  const r = await ui.run('Mise à jour...', () => api.post('/lots/' + encodeURIComponent(l.LotID) + '/block', { blocked: l.Blocked !== 'YES', reason }));
  if (!r) return;
  if (r.recall && r.recall.length) { recallRows.value = r.recall; recallLot.value = l.LotNo; }
  await openLots(lots.value.product);
  if (r.recall) { recallRows.value = r.recall; recallLot.value = l.LotNo; }
  pos.invalidate();
}
/** Corrige la péremption (et le n° de lot) d'un lot, sans toucher aux quantités ; l'ancienne date reste au journal. */
async function fixLotExpiry(l) {
  const f = await ui.form({ title: 'Lot ' + (l.LotNo || 'sans n°'), icon: 'layers', okLabel: 'Enregistrer',
    message: 'Date lue sur les boîtes. Les quantités ne changent pas ; l\'ancienne date reste dans le journal.',
    fields: [{ key: 'exp', label: 'Péremption', type: 'date', value: (l.ExpiryDate || '').slice(0, 10) }, { key: 'lotNo', label: 'N° de lot', type: 'text', value: l.LotNo || '' }] });
  if (!f) return;
  if (!f.exp) { ui.toast('Saisissez la date de péremption.', true); return; }
  const r = await ui.run('Enregistrement...', () => api.put('/stock/lots/' + encodeURIComponent(l.LotID) + '/expiry', { expiryDate: f.exp, lotNo: f.lotNo, reason: 'Correction depuis la fiche des lots' }));
  if (!r) return;
  ui.toast('Péremption du lot corrigée : ' + fmtDate(r.ExpiryDate) + '.');
  await openLots(lots.value.product);
  pos.invalidate();
}
async function recall(l) { const r = await ui.run('Recherche...', () => api.get('/lots/' + encodeURIComponent(l.LotID) + '/customers')); if (r) { recallRows.value = r.rows; recallLot.value = l.LotNo; } }
onMounted(() => {
  load();
  loadFilters();
  // lien de la cloche : filtre déjà posé (périmés, stock bas, péremption sous 90 jours)
  const pre = { expired: 'exp', alert: 'alert', exp90: 'exp3', dormant: 'dormant', restock: 'reassort' }[route.query.f];
  if (pre) quick[pre] = true;
  if (route.query.tab) tab.value = String(route.query.tab);
  if (tab.value === 'oos') loadOos();
});
</script>

<style scoped>
.lotLine { font-size: 12px; white-space: nowrap; }
.subTxt { display: block; font-size: 11px; color: var(--muted); font-weight: 500; }
.qChips { display: flex; flex-wrap: wrap; gap: 6px; margin: -2px 0 10px; }
.fltBar { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin: 0 0 10px; }
.fltCount { color: var(--muted); font-size: 13px; }
.fltCount b { color: var(--ink); }
.fltTag { display: inline-flex; align-items: center; gap: 4px; background: var(--brand); color: #fff; border-radius: 99px; padding: 3px 5px 3px 11px; font-size: 12px; font-weight: 700; }
.fltTag button { border: none; background: rgba(255, 255, 255, .25); color: #fff; width: 18px; height: 18px; border-radius: 50%; font-size: 10px; cursor: pointer; display: flex; align-items: center; justify-content: center; }
.fBack { position: fixed; inset: 0; background: rgba(15, 23, 42, .35); z-index: 80; display: flex; justify-content: flex-end; }
.fDrawer { width: min(420px, 100vw); height: 100%; background: var(--card); color: var(--ink); display: flex; flex-direction: column; box-shadow: -10px 0 30px rgba(0, 0, 0, .2); }
.fHead { display: flex; align-items: center; gap: 10px; padding: 14px 16px; border-bottom: 1px solid var(--line); }
.fHead h3 { margin: 0; flex: 1; display: flex; gap: 8px; align-items: center; font-size: 17px; }
.fX { border: none; background: none; font-size: 16px; cursor: pointer; color: var(--muted); }
.fBody { flex: 1; overflow: auto; padding: 6px 16px 16px; }
.fGrp { border-bottom: 1px solid var(--line); padding: 10px 0; display: grid; gap: 6px; }
.fGrp h4 { margin: 2px 0 2px; font-size: 11px; letter-spacing: .06em; text-transform: uppercase; color: var(--muted); }
.fTog { display: flex; align-items: center; gap: 8px; cursor: pointer; padding: 3px 0; font-size: 13.5px; font-weight: 600; }
.fTog span { flex: 1; }
.fTog small { color: var(--muted); font-weight: 700; min-width: 28px; text-align: right; }
.fSw { appearance: none; width: 36px; height: 20px; border-radius: 99px; background: var(--line2); position: relative; cursor: pointer; transition: .15s; flex: none; margin: 0; }
.fSw::after { content: ''; position: absolute; top: 2px; left: 2px; width: 16px; height: 16px; border-radius: 50%; background: #fff; transition: .15s; box-shadow: 0 1px 2px rgba(0, 0, 0, .25); }
.fSw:checked { background: var(--brand); }
.fSw:checked::after { left: 18px; }
.fRange { display: grid; grid-template-columns: 1fr 90px 90px; gap: 6px; align-items: center; font-size: 13px; font-weight: 600; }
.fRange input:only-of-type { grid-column: span 2; }
.fFoot { display: flex; gap: 8px; justify-content: space-between; padding: 12px 16px; border-top: 1px solid var(--line); }
.qChip { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 999px; padding: 4px 11px; font: inherit; font-size: 12px; font-weight: 600; cursor: pointer; }
.qChip small { color: var(--muted); font-weight: 700; margin-left: 2px; }
.qChip.on { background: var(--brand); border-color: var(--brand); color: #fff; }
.qChip.on small { color: #fff; }
.qReset { border: none; background: none; color: var(--danger); font: inherit; font-size: 12px; font-weight: 700; cursor: pointer; }
.lotLine b { color: var(--brand); }
.tabs { display: flex; gap: 6px; margin-bottom: 14px; flex-wrap: wrap; }
.tabs button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; }
.tabs button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
.watchAdd { display: flex; gap: 8px; align-items: flex-end; flex-wrap: wrap; margin-bottom: 10px; }
</style>
