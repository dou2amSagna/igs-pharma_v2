<template>
  <PageHead :compact="!!hub" title="Approvisionnement" sub="Importer factures et bons de livraison (CSV, Excel, PDF), préparer les commandes fournisseurs avec l'assistant.">
    <button class="btn secondary" @click="reloadTab"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>
  <div v-if="!hub" class="tabs">
    <button v-for="(l, k) in TABS" :key="k" :class="{ on: tab === k }" @click="go(k)">{{ l }}</button>
  </div>

  <!-- ================= préparer une commande ================= -->
  <template v-if="tab === 'prep'">
    <div class="card mb14"><div class="cardBody">
      <div class="aiHead"><span class="aiIc"><AppIcon name="chart" :size="20" /></span>
        <div><b>Assistant de commande</b><small>Il étudie les ventes des 90 derniers jours (avec la tendance du dernier mois), le stock vendable, les lots qui vont périmer, ce qui est déjà commandé, les seuils et le stock maximum, puis propose les quantités à commander.{{ aiCfg.reorder ? ' L\'assistant IA peut ensuite relire la proposition et l\'expliquer.' : '' }}</small></div></div>
      <div class="fGrid" style="margin-top:12px">
        <div class="field"><label>Fournisseur</label><select v-model="pp.supplierId"><option value="">Tous (selon le dernier fournisseur de chaque produit)</option><option v-for="s in suppliers" :key="s.SupplierID" :value="s.SupplierID">{{ s.SupplierName }}</option></select></div>
        <div class="field"><label>Couvrir les ventes pendant (jours)</label><input v-model.number="pp.coverDays" type="number" min="3" max="180"></div>
        <div class="field"><label>Délai de livraison (jours)</label><input v-model.number="pp.leadDays" type="number" min="0" max="60"></div>
        <div class="field"><label>Budget (facultatif, FCFA)</label><input v-model.number="pp.budget" type="number" min="0" placeholder="sans limite"></div>
        <div class="field"><label>Niveau de sécurité</label><select v-model.number="pp.serviceLevel"><option :value="90">Normal (90 %)</option><option :value="95">Élevé (95 %)</option><option :value="98">Très élevé (98 %)</option></select></div>
      </div>
      <div class="rowFlex" style="gap:8px;flex-wrap:wrap"><button class="btn primary" @click="suggest"><AppIcon name="check" :size="15" />Calculer la proposition</button>
        <button v-if="sg && aiCfg.reorder" class="btn secondary aiBtn" @click="review"><AppIcon name="info" :size="15" />Relecture par l'IA</button></div>
    </div></div>

    <template v-if="sg">
      <div class="sumChips mb14">
        <div class="sumChip">Lignes retenues<b>{{ chosen.length }}</b></div>
        <div class="sumChip">Montant<b>{{ m(chosenTotal) }}</b></div>
        <div class="sumChip">Ruptures<b style="color:var(--danger)">{{ sg.totals.ruptures }}</b></div>
        <div class="sumChip">Urgent<b style="color:var(--warn-ink)">{{ sg.totals.urgent }}</b></div>
        <div v-if="sg.totals.outOfBudget" class="sumChip">Hors budget<b>{{ sg.totals.outOfBudget }}</b></div>
      </div>
      <div v-if="aiRes" class="card mb14 aiCard"><div class="cardBody">
        <b><AppIcon name="info" :size="15" /> Avis de l'IA</b><p style="white-space:pre-wrap;margin:6px 0">{{ aiRes.summary }}</p>
        <div v-if="aiRes.adjustments.length"><small>Ajustements proposés :</small>
          <div v-for="a in aiRes.adjustments" :key="a.productId" class="tRow"><span class="tl">{{ nameOf(a.productId) }} : {{ qtyOf(a.productId) }} → <b>{{ a.qty }}</b> · {{ a.reason }}</span><button class="btn ghost sm" @click="applyAdj(a)">Appliquer</button></div>
          <button class="btn secondary sm" style="margin-top:6px" @click="aiRes.adjustments.forEach(applyAdj)">Tout appliquer</button></div>
        <small class="fHint">Conseils à vérifier : l'IA ne connaît que les chiffres envoyés (aucun nom de patient).</small>
      </div></div>
      <div class="card"><div class="tScroll"><table class="dt">
        <thead><tr><th><input type="checkbox" :checked="sg.lines.every((l) => l.on)" style="width:auto" @change="(e) => sg.lines.forEach((l) => (l.on = e.target.checked))"></th><th>Produit</th><th>Priorité</th><th class="num">Stock</th><th class="num">Ventes / j</th><th class="num">Jours</th><th class="num">À commander</th><th class="num">Coût</th><th class="num">Montant</th><th>Pourquoi</th></tr></thead>
        <tbody><tr v-for="l in sg.lines" :key="l.productId" :style="{ opacity: l.on ? 1 : .45 }">
          <td><input v-model="l.on" type="checkbox" style="width:auto"></td>
          <td><b>{{ l.name }}</b><small v-if="l.supplierName" style="display:block;color:var(--muted)">{{ l.supplierName }}</small></td>
          <td><span class="pill" :class="PRIO[l.priority]">{{ l.priority }}</span></td>
          <td class="num">{{ fmtNum(l.stock) }}<small v-if="l.onOrder" style="display:block;color:var(--muted)">+{{ fmtNum(l.onOrder) }} cdé</small></td>
          <td class="num">{{ fmtNum(l.avgDaily) }}<small v-if="Math.abs(l.trend) >= .15" :style="{ display: 'block', color: l.trend > 0 ? 'var(--price)' : 'var(--danger)' }">{{ l.trend > 0 ? '↗' : '↘' }} {{ Math.round(Math.abs(l.trend) * 100) }} %</small></td>
          <td class="num">{{ l.daysLeft === null ? '-' : l.daysLeft }}</td>
          <td class="num"><input v-model.number="l.qty" type="number" min="0" style="width:74px;text-align:right"><small style="display:block;color:var(--muted)">{{ l.purchaseUnit }}{{ l.factor > 1 ? ' ×' + l.factor : '' }}</small></td>
          <td class="num">{{ m(l.unitCost) }}</td><td class="num"><b>{{ m(l.qty * l.unitCost) }}</b></td>
          <td style="font-size:12px;color:var(--muted);max-width:320px">{{ l.reason }}<span v-if="l.aiNote" style="display:block;color:var(--brand)">IA : {{ l.aiNote }}</span></td>
        </tr></tbody>
      </table></div>
        <p v-if="!sg.lines.length" class="fHint" style="padding:14px">Rien à commander avec ces paramètres : le stock couvre les ventes prévues.</p>
      </div>
      <div class="rowFlex" style="gap:8px;margin-top:12px;flex-wrap:wrap">
        <button class="btn primary" :disabled="!chosen.length" @click="createOrders"><AppIcon name="cart" :size="15" />Créer {{ groups.length > 1 ? groups.length + ' bons de commande (un par fournisseur)' : 'le bon de commande' }}</button>
        <button class="btn ghost" :disabled="!chosen.length" @click="exportSuggest"><AppIcon name="download" :size="15" />Excel</button>
      </div>
    </template>
  </template>

  <!-- ================= bons de commande ================= -->
  <template v-if="tab === 'orders'">
    <DataTable :rows="orders || []" :columns="ordCols" export-name="Bons_de_commande" empty-icon="cart" empty-text="Aucun bon de commande : préparez-en un avec l'assistant.">
      <template #cell-OrderID="{ value }"><b>{{ value }}</b></template>
      <template #cell-Status="{ value }"><span class="pill" :class="ORD_CLS[value]">{{ value }}</span></template>
      <template #actions="{ row }"><button class="rowBtn" title="Ouvrir" @click="openOrder(row.OrderID)"><AppIcon name="eye" :size="14" /></button></template>
    </DataTable>
  </template>

  <!-- ================= importer ================= -->
  <template v-if="tab === 'import'">
    <div v-if="!off.online" class="offNote mb14"><b>Hors ligne</b> : un fichier CSV ou Excel se lit sur ce poste et le BL entre en stock tout de suite (numéro définitif au retour du réseau).
      Un PDF ou une photo se lit sur le serveur : le fichier est gardé ici et vous sera proposé au retour du réseau. La création de fiches et la mise à jour du stock par fichier attendent aussi le réseau.</div>
    <div v-else-if="waiting.length" class="offNote info mb14"><b>{{ waiting.length }} BL chargé(s) pendant la coupure, à lire maintenant :</b>
      <span v-for="w in waiting" :key="w.id" style="display:inline-flex;gap:6px;align-items:center;margin:4px 10px 0 0"><button class="btn primary sm" @click="readWaiting(w)"><AppIcon name="upload" :size="13" />{{ w.fileName }}</button><small>{{ w.at }}</small></span></div>
    <div class="card mb14"><div class="cardBody">
      <div class="drop" :class="{ over: dragOver }" @click="fileEl.click()" @dragover.prevent="dragOver = true" @dragleave="dragOver = false" @drop.prevent="onDrop">
        <AppIcon name="upload" :size="28" />
        <b>Déposez une facture, un bon de livraison ou un état de stock</b>
        <small v-if="aiCfg.documents"><b>Photo du BL ou PDF scanné</b> : lu par l'assistant IA, à vérifier ligne par ligne avant validation.</small>
        <small>PDF du fournisseur, CSV, texte ou Excel. Les fichiers des grossistes (BL, factures, BL valorisés) sont reconnus d'office ; sinon les colonnes sont reconnues par leur nom : code / CIP, désignation, quantité, gratuites (UG), prix de cession, TVA, prix public, lot, péremption.</small>
      </div>
      <input ref="fileEl" type="file" :accept="aiCfg.documents ? '.pdf,.csv,.txt,.xlsx,.xls,.jpg,.jpeg,.png,.webp' : '.pdf,.csv,.txt,.xlsx,.xls'" style="display:none" @change="(e) => readFile(e.target.files[0])">
      <div class="fGrid" style="margin-top:12px">
        <div class="field"><label>Utilisation du fichier</label><select v-model="imp.mode"><option value="reception">Entrée en stock (facture / livraison)</option><option value="count">Mise à jour du stock (le fichier donne le stock réel)</option></select></div>
        <div v-if="aiCfg.documents" class="field"><label>Assistant IA pour les PDF</label><select v-model="imp.useAi"><option :value="false">Si la lecture automatique échoue</option><option :value="true">Toujours relire avec l'IA</option></select></div>
      </div>
    </div></div>

    <template v-if="pv">
      <div class="card mb14"><div class="cardBody">
        <div class="sumChips"><div class="sumChip">Fichier<b style="font-size:13px">{{ imp.fileName }}</b></div><div class="sumChip">Lignes lues<b>{{ pv.stats.total }}</b></div>
          <div v-if="pv.stats.format" class="sumChip">Format reconnu<b style="font-size:13px">{{ pv.stats.format }}</b></div>
          <div v-if="pv.stats.missing" class="sumChip" title="Lignes du document livrées à 0 (manquants) : non reprises">Non livrées<b>{{ pv.stats.missing }}</b></div>
          <div v-if="pv.stats.credit" class="sumChip" title="Quantités négatives : avoir du grossiste, à saisir en retour fournisseur">Lignes d'avoir<b>{{ pv.stats.credit }}</b></div>
          <div v-if="handCount" class="sumChip" title="Produits absents du fichier, ajoutés à la main au chargement">Ajoutées à la main<b>{{ handCount }}</b></div>
          <div class="sumChip">Produits reconnus<b :style="{ color: unmatched ? 'var(--warn-ink)' : 'var(--price)' }">{{ pv.lines.filter((l) => l.productId).length }} / {{ pv.lines.length }}</b>
            <button v-if="unmatched" class="linkBtn" @click="toUnknown">{{ unmatched }} non reconnu(s) : voir</button></div>
          <div class="sumChip">{{ rec ? 'Total HT' : 'Montant' }}<b>{{ m(impTot.ht) }}</b></div>
          <template v-if="rec"><div class="sumChip">TVA<b>{{ m(impTot.vat) }}</b></div><div class="sumChip">Total TTC<b>{{ m(impTot.ht + impTot.vat) }}</b></div>
            <div v-if="impTot.missing" class="sumChip">Non livré (avoir à réclamer)<b>{{ m(impTot.missing) }}</b></div></template>
          <div v-if="pv.aiUsed" class="sumChip" title="Lignes lues par l'assistant IA : vérifiez chaque produit, quantité, prix, lot et péremption avant de valider">Lecture<b>Assistant IA</b></div>
          <div v-if="pv.aiUsed && pv.stats.printedTtc" class="sumChip" title="Total TTC imprimé sur le document (lu par l'IA) : comparez-le au total calculé">Total imprimé TTC<b>{{ m(pv.stats.printedTtc) }}</b></div></div>
        <div v-if="pv.columns.length" class="fGrid" style="margin-top:10px">
          <div v-for="k in ['code', 'barcode', 'name', 'qty', 'free', 'price', 'vat', 'sale', 'lot', 'expiry']" :key="k" class="field"><label>Colonne {{ COLS[k] }}</label><select v-model="imp.mapping[k]"><option value="">(aucune)</option><option v-for="c in pv.columns" :key="c">{{ c }}</option></select></div>
          <div class="field" style="align-self:end"><button class="btn secondary sm" @click="preview(true)">Relire avec ces colonnes</button></div>
        </div>
        <div v-if="imp.mode === 'reception'" class="fGrid" style="margin-top:10px">
          <div class="field"><label>Fournisseur *<small v-if="pv.head.supplierGuess" style="color:var(--muted)"> (lu : {{ pv.head.supplierGuess }})</small></label><select v-model="imp.supplierId"><option value="">Choisir…</option><option v-for="s in suppliers" :key="s.SupplierID" :value="s.SupplierID">{{ s.SupplierName }}</option></select></div>
          <div class="field"><label>N° de facture / BL</label><input v-model="imp.invoiceNo" type="text"></div>
          <StoreModeSelect v-model="imp.storeMode" />
          <div class="field"><label>Date</label><input v-model="imp.date" type="date"></div>
          <div class="field"><label>Bon de commande reçu</label><select v-model="imp.orderId"><option value="">(aucun)</option><option v-for="o in (orders || []).filter((x) => ['Envoyée', 'Reçue partiellement'].includes(x.Status))" :key="o.OrderID" :value="o.OrderID">{{ o.OrderID }} · {{ o.SupplierName }}</option></select></div>
        </div>
      </div></div>
      <div class="card"><div class="tScroll"><table class="dt impTbl" :class="{ full: rec, noStack: rec }">
        <thead><tr><th></th><th>Lu dans le fichier</th><th>Produit du catalogue</th><th class="num">Qté</th><th v-if="rec" class="num" title="Unités gratuites">UG</th><th class="num">{{ rec ? 'P. cession HT' : 'Prix unitaire' }}</th>
          <template v-if="rec"><th>TVA</th><th class="num">P. public</th><th title="Vendu au détail">Ch (détail)</th></template><th>Lot</th><th>Péremption</th><th v-if="rec">Livré</th><th v-if="rec" class="num">Total HT</th></tr></thead>
        <tbody><template v-for="(l, i) in pv.lines" :key="i"><tr class="lnRow" :style="{ opacity: l.skip ? .4 : 1 }">
          <td class="ck"><input type="checkbox" :checked="!l.skip" style="width:auto" @change="l.skip = !$event.target.checked"></td>
          <td class="nm"><b>{{ l.name }}</b><small v-if="!l.manual" style="display:block;color:var(--muted)">{{ [l.code, l.barcode && 'EAN ' + l.barcode].filter(Boolean).join(' · ') }}</small>
            <div v-else class="handRow"><span class="pill handPill" title="Absente du fichier : ajoutée à la main au chargement">ajoutée à la main</span>
              <input v-model="l.code" type="text" maxlength="60" class="codeIn" :placeholder="'code ' + (supName || 'fournisseur') + ' (facultatif)'" title="Code de l'article chez le fournisseur : retenu pour reconnaître les prochains BL">
              <button class="linkBtn" title="Retirer cette ligne ajoutée à la main" @click="removeHand(l)">Retirer</button></div></td>
          <td class="pr" style="min-width:220px"><select v-model="l.productId" :class="{ warnSel: !l.productId }" @change="onPick(l)">
            <option value="">— non reconnu —</option>
            <option v-for="s in l.suggestions" :key="s.productId" :value="s.productId">{{ s.name }} ({{ Math.round(s.score * 100) }} %)</option>
            <option v-if="l.productId && !l.suggestions.some((s) => s.productId === l.productId)" :value="l.productId">{{ l.productName }}</option>
          </select>
            <div class="pickRow"><button class="linkBtn" @click="searchProduct(l)">Chercher…</button>
              <small v-if="l.created" style="color:var(--price)">fiche créée</small>
              <small v-else-if="l.productId && l.score === 1" style="color:var(--price)">code reconnu</small>
              <small v-else-if="l.productId && l.score > 0" style="color:var(--muted)">reconnu par le nom</small></div>
            <small v-if="l.productId && l.lastCost && l.price && Math.abs(l.price - l.lastCost) / l.lastCost > .1" style="display:block;color:var(--warn-ink)">dernier prix {{ m(l.lastCost) }}</small></td>
          <td data-label="Qté" class="num"><input v-model.number="l.qty" type="number" min="0" style="width:64px;text-align:right" :data-imp-qty="i"></td>
          <td data-label="UG" v-if="rec" class="num"><input v-model.number="l.free" type="number" min="0" step="1" style="width:54px;text-align:right" title="Boîtes gratuites : elles entrent en stock sans être facturées"></td>
          <td data-label="P. cession HT" class="num"><input v-model.number="l.price" type="number" min="0" style="width:90px;text-align:right"></td>
          <template v-if="rec">
            <td data-label="TVA"><select v-model.number="l.vat" style="width:76px"><option v-for="t in vatOpts(l)" :key="t" :value="t">{{ t }} %</option></select></td>
            <td data-label="P. public" class="num"><input v-model.number="l.salePrice" type="number" min="0" step="any" style="width:90px;text-align:right" :disabled="!l.productId" :readonly="!canPrice" :title="canPrice ? 'Prix public (prix de vente) : la fiche article est mise à jour à l\'entrée en stock' : 'Prix de vente de la fiche ; le changer demande le droit « Modifier les prix »'">
              <button v-if="l.productId && canPrice && l.filePublic && num(l.salePrice) !== l.filePublic" class="linkBtn" style="display:block;margin-left:auto" title="Reprendre le prix public lu dans le fichier" @click="l.salePrice = l.filePublic">BL : {{ m(l.filePublic) }}</button>
              <small v-else-if="l.productId && canPrice && l.catalogSale && num(l.salePrice) > 0 && num(l.salePrice) !== l.catalogSale" style="display:block;color:var(--price)">avant {{ m(l.catalogSale) }}</small></td>
            <td data-label="Ch (détail)"><button type="button" class="chBtn" :class="{ on: l.ch.on }" :disabled="l.ch.locked || !l.productId" :title="l.ch.locked ? 'Déjà vendu au détail (réglé sur la fiche)' : 'Vendu au détail ? Cliquez pour changer'" @click="l.ch.on = !l.ch.on">{{ l.ch.on ? 'Oui' : 'Non' }}</button></td>
          </template>
          <td data-label="Lot"><input v-model="l.lot" type="text" style="width:90px"></td>
          <td data-label="Péremption"><input v-model="l.expiry" type="text" inputmode="numeric" placeholder="MM/AAAA" maxlength="10" style="width:96px" :class="[rec && !l.skip ? 'exp-' + (expiryState(l.expiry) || 'none') : '', { proposed: l.expiryProposed }]" :title="l.expiryProposed ? 'Dernière péremption enregistrée pour ce produit : vérifiez-la sur les boîtes' : expiryTitle(l.expiry, l.expiryIso)" @input="maskExpiry(l, 'expiry'); l.expiryProposed = false">
            <small v-if="l.expiryProposed && !l.skip" class="propTxt">proposée · <button class="linkBtn" @click="l.expiryProposed = false">vérifiée</button></small>
            <small v-else-if="!l.expiry && !l.skip && imp.mode === 'reception'" class="propTxt">sans date : en attente</small>
            <small v-else-if="rec && !l.skip && ['bad', 'past'].includes(expiryState(l.expiry))" class="propTxt bad">{{ expiryState(l.expiry) === 'past' ? 'déjà passée' : 'illisible : MM/AAAA' }}</small></td>
          <td data-label="Livré" v-if="rec"><button type="button" class="chBtn" :class="l.delivered ? 'on' : 'no'" :title="l.delivered ? 'Livré : entre en stock' : 'Facturé mais non livré : hors stock, avoir à réclamer'" @click="l.delivered = !l.delivered">{{ l.delivered ? 'Oui' : 'Non' }}</button></td>
          <td data-label="Total HT" v-if="rec" class="num"><b>{{ m(num(l.qty) * num(l.price)) }}</b><small v-if="!l.delivered" style="display:block;color:var(--warn-ink)">avoir attendu</small></td>
        </tr>
          <tr v-if="rec && l.ch.on && !l.skip" class="chRow"><td colspan="13"><LineRetail :ch="l.ch" :sale="l.salePrice" :can-price="canPrice" /></td></tr></template></tbody></table></div></div>

      <!-- produits livrés absents du fichier (ligne non lue, produit non remonté, livré en plus) : ajoutés à la main au chargement -->
      <div class="card addCard" style="margin-top:14px"><div class="cardBody">
        <div class="addHead"><AppIcon name="plus" :size="18" />
          <div><b>Produit absent du fichier ?</b>
            <small>Ligne que la lecture n'a pas remontée, ou produit {{ rec ? 'livré' : 'compté' }} en plus : cherchez-le dans votre catalogue et ajoutez-le au chargement.
              Introuvable : ajoutez-le sous le nom (ou le code) lu sur le BL, il rejoint les produits non reconnus{{ canCreateProduct ? ' : fiche créée en un clic ou rattachée à une fiche existante' : ' : rattachez-le à une fiche existante' }}.</small></div></div>
        <div class="scanBar">
          <AppIcon name="search" :size="15" />
          <input ref="addEl" v-model="addQ" type="text" autocomplete="off" role="combobox" aria-autocomplete="list" :aria-expanded="addOpen" aria-controls="impSug"
            placeholder="Nom, DCI, code, CIP ou code-barres (↑ ↓ puis Entrée)" @keydown="onAddKey" @focus="addOpen = true" @blur="addOpen = false" @input="addOpen = true; addHi = 0">
          <button class="btn secondary sm" :disabled="!addQ.trim()" @click="addPick"><AppIcon name="plus" :size="13" />Ajouter</button>
          <div v-if="addOpen && addQ.trim()" id="impSug" class="sugList" role="listbox">
            <div v-for="(p, i) in addSug" :key="p.ProductID" class="sugOpt" :class="{ hl: i === addHi }" role="option" :aria-selected="i === addHi" @mousedown.prevent="addFromCatalog(p)" @mouseenter="addHi = i">
              <span class="sName">{{ p.ProductName }}<small v-if="p.DCI"> · {{ p.DCI }}</small><span v-if="inImport(p.ProductID)" class="pill" style="margin-left:4px">déjà sur ce BL</span></span>
              <span class="sMeta">{{ [p.ProductCode, p.Barcode].filter(Boolean).join(' · ') }} · stock {{ stockLabel(p, p.CurrentStock) }} · cession {{ m(p.PurchasePrice) }} · public {{ m(p.SellingPrice) }}</span>
            </div>
            <div v-if="!addSug.length" class="sugEmpty">Aucun produit de votre catalogue ne correspond à « {{ addQ.trim() }} ».</div>
            <div class="sugOpt create" :class="{ hl: addHi === addSug.length }" role="option" :aria-selected="addHi === addSug.length" @mousedown.prevent="addUnknown" @mouseenter="addHi = addSug.length">
              <span class="sName"><AppIcon name="plus" :size="13" /> Ajouter « {{ addQ.trim() }} » : produit absent du catalogue</span>
              <span class="sMeta">reconnu par son code chez le fournisseur s'il est connu, sinon listé dans « Produits non reconnus »</span>
            </div>
          </div>
        </div>
      </div></div>

      <!-- produits absents du catalogue : listés à la fin du chargement, fiches créées en un clic -->
      <div v-if="missingLines.length" id="blUnknown" class="card unkCard" style="margin-top:14px"><div class="cardBody">
        <div class="unkHead"><AppIcon name="alert" :size="18" />
          <div><b>{{ missingLines.length }} produit(s) non reconnu(s) dans votre catalogue</b>
            <small>Les autres lignes sont déjà rattachées à leur fiche. {{ canCreateProduct ? 'Créez ces fiches en un clic : désignation ci-dessous (celle du catalogue de référence si le code y figure), prix d\'achat du BL et prix de vente proposé, modifiables.' : '' }}
              Le code lu est retenu pour reconnaître les prochains BL{{ imp.supplierId ? '' : ' (choisissez d\'abord le fournisseur)' }}.</small></div></div>
        <div v-if="canCreateProduct" class="fGrid" style="margin:10px 0 4px">
          <div class="field"><label>Prix de vente proposé = prix d'achat ×</label><input v-model.number="coef" type="number" min="1" step="0.01"><div class="fHint">Prix public du BL ou du catalogue de référence quand il est connu.</div></div>
        </div>
        <div class="tScroll"><table class="dt">
          <thead><tr><th>Désignation de la fiche</th><th>Code lu</th><th class="num">Qté</th><th class="num">Prix d'achat</th><th class="num">Prix de vente</th><th></th></tr></thead>
          <tbody><tr v-for="l in missingLines" :key="pv.lines.indexOf(l)">
            <td style="min-width:240px"><input v-model="l.newName" type="text" maxlength="250">
              <small v-if="l.refId" style="display:block;color:var(--price)">Catalogue de référence : {{ l.refName }}</small>
              <small v-else-if="l.newName !== l.name" style="display:block;color:var(--muted)">Lu sur le BL : {{ l.name }}</small></td>
            <td>{{ l.code || '—' }}</td><td class="num">{{ l.qty }}</td><td class="num">{{ m(l.price) }}</td>
            <td class="num"><input :value="saleOf(l)" type="number" min="0" step="any" style="width:100px;text-align:right" @input="l.newSale = $event.target.value">
              <small v-if="(l.filePublic || l.refPrice) && l.newSale === ''" style="display:block;color:var(--muted)">prix public{{ l.filePublic ? ' du BL' : '' }}</small></td>
            <td v-if="nearOf(l)" class="nearCell"><span>Ressemble à <b>{{ nearOf(l).name }}</b> ({{ Math.round(nearOf(l).score * 100) }} %)</span>
              <span><button class="btn secondary sm" @click="linkLine(l, nearOf(l).productId, nearOf(l).name, false)">C'est ce produit</button>
                <button class="btn ghost sm" @click="l.isNew = true">Nouveau produit</button></span></td>
            <td v-else style="white-space:nowrap"><button class="linkBtn" @click="searchProduct(l)">Rattacher à une fiche…</button>
              <template v-if="canCreateProduct"> · <button class="linkBtn" @click="openProductForm(l)">Fiche détaillée…</button></template>
              · <button class="linkBtn" @click="l.skip = true">Ignorer</button></td>
          </tr></tbody></table></div>
        <p v-if="toCheck" class="fHint" style="color:var(--warn-ink)">{{ toCheck }} ligne(s) ressemblent à une fiche existante sans la nommer entièrement : « C'est ce produit » ou « Nouveau produit ».</p>
        <div class="rowFlex" style="gap:10px;margin-top:10px;flex-wrap:wrap;align-items:center">
          <button v-if="canCreateProduct && toCreate.length" class="btn primary" @click="createAll"><AppIcon name="plus" :size="15" />Créer {{ toCreate.length > 1 ? 'les ' + toCreate.length + ' fiches' : 'la fiche' }} en un clic</button>
          <span v-else-if="!canCreateProduct" class="fHint">Création des fiches réservée au droit « Créer et modifier les articles » : rattachez ces lignes à une fiche existante ou décochez-les.</span>
        </div>
      </div></div>

      <div class="rowFlex" style="gap:10px;margin-top:12px;flex-wrap:wrap;align-items:center">
        <button class="btn primary" @click="confirm"><AppIcon name="check" :size="15" />{{ imp.mode === 'count' ? 'Mettre le stock à jour' : 'Enregistrer l\'entrée en stock' }}</button>
        <button v-if="pv.text" class="btn ghost sm" @click="showText = !showText">{{ showText ? 'Masquer' : 'Voir' }} le texte lu dans le PDF</button>
      </div>
      <pre v-if="showText" class="pdfText">{{ pv.text }}</pre>
    </template>
    <ProductModal v-if="prodFor" :prefill="prodFor.prefill" @close="prodFor = null" @saved="productSaved" />
  </template>

  <!-- ================= assistant IA (réglé par IGS Pharma dans la console) ================= -->
  <template v-if="tab === 'ai'">
    <div class="card" style="max-width:720px"><div class="cardBody">
      <b>Assistant IA</b>
      <p class="fHint">L'assistant IA est fourni et réglé par IGS Pharma pour toutes les pharmacies : aucune clé à saisir ici. Sans lui, l'assistant de commande et la lecture des fichiers des grossistes fonctionnent avec le moteur intégré, sans rien envoyer à l'extérieur.</p>
      <div class="sumChips">
        <div class="sumChip">État<b :style="{ color: aiCfg.configured ? 'var(--price)' : 'var(--muted)' }">{{ aiCfg.configured ? 'Activé' : 'Non activé' }}</b></div>
        <div v-if="aiCfg.provider" class="sumChip">Fournisseur<b style="font-size:13px">{{ aiCfg.provider }}</b></div>
        <div v-if="aiCfg.model" class="sumChip">Modèle<b style="font-size:13px">{{ aiCfg.model }}</b></div>
        <div v-if="aiCfg.configured" class="sumChip">Requêtes ce mois-ci<b>{{ aiCfg.usedThisMonth }}{{ aiCfg.monthlyLimit ? ' / ' + aiCfg.monthlyLimit : '' }}</b></div>
      </div>
      <ul class="fHint" style="margin:10px 0 0;padding-left:18px">
        <li>Lecture des BL et factures (photo ou PDF scanné) : {{ aiCfg.documents ? 'activée' : 'non activée' }}.</li>
        <li>Relecture des propositions de commande : {{ aiCfg.reorder ? 'activée' : 'non activée' }}.</li>
        <li>Ce qui part vers l'IA : le document déposé, ou les noms de produits, quantités et prix de la proposition. Rien n'est enregistré sans votre validation.</li>
      </ul>
      <p class="fHint">Pour activer l'assistant ou relever le plafond mensuel, contactez IGS Pharma (Aide et support).</p>
    </div></div>
  </template>

  <!-- bon de commande -->
  <AppModal v-if="ord" :title="'Bon de commande ' + ord.order.OrderID" icon="cart" size="xl" @close="ord = null">
    <div class="sumChips">
      <div class="sumChip">Fournisseur<b>{{ ord.order.SupplierName || '-' }}</b></div><div class="sumChip">Statut<b>{{ ord.order.Status }}</b></div>
      <div class="sumChip">Montant<b>{{ m(ord.items.reduce((a, i) => a + i.Qty * i.UnitCost, 0)) }}</b></div><div class="sumChip">Créé<b style="font-size:13px">{{ fmtDate(ord.order.CreatedAt) }}</b></div>
    </div>
    <p v-if="ord.order.AiSummary" class="fHint" style="white-space:pre-wrap">IA : {{ ord.order.AiSummary }}</p>
    <!-- commande sur l'extranet du grossiste : exporter le BC dans le format qu'il accepte, puis le déposer sur son site -->
    <div v-if="ord.supplier && ord.order.Status !== 'Annulée'" class="extBox">
      <AppIcon name="network" :size="16" />
      <span><b>Commande en ligne chez {{ ord.supplier.SupplierName }}</b> : exportez le BC ({{ ({ CSV: 'CSV', PDF: 'PDF', BOTH: 'CSV ou PDF' })[ord.supplier.OrderFormat] || 'CSV' }}),
        ouvrez l'extranet et déposez le fichier<template v-if="ord.order.Status === 'Brouillon'">, puis « Marquer envoyée »</template>. À la livraison, téléchargez le BL sur l'extranet et importez-le dans Achats.</span>
      <a v-if="extUrl" class="btn ghost sm" :href="extUrl" target="_blank" rel="noopener noreferrer"><AppIcon name="network" :size="13" />Ouvrir l'extranet</a>
      <span v-else class="fHint">Lien extranet à renseigner dans Fournisseurs.</span>
    </div>
    <div class="tScroll"><table class="dt">
      <thead><tr><th>Produit</th><th class="num">Commandé</th><th class="num">Reçu</th><th class="num">Coût</th><th class="num">Montant</th><th v-if="receiving" class="num">Livré</th><th v-if="receiving">Lot</th><th v-if="receiving">Péremption</th><th v-if="receiving" class="num">Prix facturé</th></tr></thead>
      <tbody><tr v-for="it in ord.items" :key="it.ItemID">
        <td><b>{{ it.ProductName }}</b><small style="display:block;color:var(--muted)">{{ it.Reason }}</small></td>
        <td class="num"><input v-if="ord.order.Status === 'Brouillon'" v-model.number="it.Qty" type="number" min="0" style="width:70px;text-align:right"><template v-else>{{ it.Qty }}</template></td>
        <td class="num">{{ it.ReceivedQty || 0 }}</td><td class="num">{{ m(it.UnitCost) }}</td><td class="num">{{ m(it.Qty * it.UnitCost) }}</td>
        <template v-if="receiving"><td class="num"><input v-model.number="it.rq" type="number" min="0" style="width:70px;text-align:right"></td><td><input v-model="it.lot" type="text" style="width:90px"></td><td><input v-model="it.exp" type="text" inputmode="numeric" placeholder="MM/AAAA" maxlength="10" style="width:96px" :class="['exp-' + (expiryState(it.exp) || 'none'), { proposed: it.expProposed }]" :title="it.expProposed ? 'Dernière péremption enregistrée pour ce produit : vérifiez-la sur les boîtes' : expiryTitle(it.exp, it.expIso)" @input="maskExpiry(it, 'exp'); it.expProposed = false"><small v-if="it.expProposed" class="propTxt">proposée · <button class="linkBtn" @click="it.expProposed = false">vérifiée</button></small></td><td class="num"><input v-model.number="it.rp" type="number" min="0" style="width:90px;text-align:right"></td></template>
      </tr></tbody></table></div>
    <div v-if="receiving" class="fGrid" style="margin-top:10px"><div class="field"><label>N° de facture / BL</label><input v-model="recv.invoiceNo" type="text"></div><StoreModeSelect v-model="recv.storeMode" /><div class="field"><label>Date</label><input v-model="recv.date" type="date"></div></div>
    <template #footer>
      <button v-if="canExport('CSV')" class="btn secondary" title="BC au format CSV attendu par l'extranet du fournisseur (codes articles du fournisseur)" @click="exportBc('csv')"><AppIcon name="download" :size="15" />Exporter CSV</button>
      <button v-if="canExport('PDF')" class="btn secondary" title="BC en PDF à déposer sur l'extranet ou à envoyer" @click="exportBc('pdf')"><AppIcon name="download" :size="15" />Exporter PDF</button>
      <button class="btn ghost" @click="printOrder"><AppIcon name="print" :size="15" />Imprimer</button>
      <button class="btn secondary wabtn" @click="sendWhatsApp"><AppIcon name="whatsapp" :size="15" />WhatsApp</button>
      <button v-if="ord.order.Status === 'Brouillon'" class="btn secondary" @click="saveDraft">Enregistrer</button>
      <button v-if="ord.order.Status === 'Brouillon'" class="btn primary" @click="setStatus('Envoyée')">Marquer envoyée</button>
      <button v-if="['Envoyée', 'Reçue partiellement'].includes(ord.order.Status) && !receiving" class="btn primary" @click="startReceive">Réceptionner</button>
      <button v-if="receiving" class="btn primary" @click="doReceive"><AppIcon name="check" :size="15" />Valider la réception</button>
      <button v-if="['Brouillon', 'Envoyée', 'Reçue partiellement'].includes(ord.order.Status)" class="btn ghost" @click="setStatus(ord.order.Status === 'Reçue partiellement' ? 'Reçue' : 'Annulée')">{{ ord.order.Status === 'Reçue partiellement' ? 'Clore' : 'Annuler' }}</button>
    </template>
  </AppModal>
</template>

<script setup>
import StoreModeSelect from '../components/StoreModeSelect.vue';
import LineRetail from '../components/purchasing/LineRetail.vue';
import { chOf, chBody, chError } from '../utils/blLine.js';
import { usePos } from '../stores/pos.js';
import { lastStoreMode } from '../utils/storeMode.js';
import { ref, reactive, computed, onMounted, watch, nextTick, toRaw } from 'vue';
import { fold, searchWords, matchesAll } from '../utils/search.js';
import { stockLabel } from '../utils/packaging.js';
import { useRoute } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import DataTable from '../components/DataTable.vue';
import ProductModal from '../components/ProductModal.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { useOffline } from '../stores/offline.js';
import { api, download, fetchBlob } from '../api.js';
import { money, num, fmtNum, fmtDate, todayStr, parseExpiry, expiryState } from '../utils/format.js';
import { exportObjects, readFirstSheet } from '../utils/excel.js';
import { printDoc } from '../utils/print.js';
import { docHead } from '../utils/docDesign.js';

const TABS = { prep: 'Préparer une commande', orders: 'Bons de commande', import: 'Importer (CSV, Excel, PDF)', ai: 'Réglages IA' };
const PRIO = { Rupture: 'warn', Urgent: 'warn', 'Sous le seuil': '', 'À prévoir': 'ok' };
const ORD_CLS = { Brouillon: '', Envoyée: 'warn', 'Reçue partiellement': 'warn', Reçue: 'ok', Annulée: '' };
const COLS = { code: 'code article fournisseur (CIP)', barcode: 'code-barres (EAN)', name: 'désignation', qty: 'quantité', free: 'gratuites (UG)', price: 'prix de cession', vat: 'TVA', sale: 'prix public', lot: 'lot', expiry: 'péremption' };
const session = useSession();
const ui = useUi();
const pos = usePos();
const m = (v) => money(v, session.settings);
const tab = ref('prep');
const suppliers = ref([]);
const aiCfg = ref({ enabled: false, configured: false, documents: false, reorder: false, provider: '', model: '', monthlyLimit: 0, usedThisMonth: 0 });
const pp = reactive({ supplierId: '', coverDays: 30, leadDays: 3, budget: '', serviceLevel: 95 });
const sg = ref(null);
const aiRes = ref(null);
const orders = ref(null);
const ord = ref(null);
const receiving = ref(false);
const recv = reactive({ invoiceNo: '', date: todayStr(), storeMode: lastStoreMode() });
const fileEl = ref(null);
const dragOver = ref(false);
const pv = ref(null);
const showText = ref(false);
const imp = reactive({ mode: 'reception', useAi: false, fileName: '', kind: '', rows: null, base64: '', mapping: {}, supplierId: '', invoiceNo: '', date: todayStr(), orderId: '', storeMode: lastStoreMode() });
const ordCols = [{ key: 'OrderID', label: 'Bon' }, { key: 'CreatedAt', label: 'Créé le', format: fmtDate }, { key: 'SupplierName', label: 'Fournisseur' }, { key: 'Lines', label: 'Lignes', num: true }, { key: 'Total', label: 'Montant', num: true, format: (v) => m(v) }, { key: 'Status', label: 'Statut' }, { key: 'CreatedBy', label: 'Par' }];

const chosen = computed(() => (sg.value ? sg.value.lines.filter((l) => l.on && num(l.qty) > 0) : []));
const chosenTotal = computed(() => chosen.value.reduce((a, l) => a + num(l.qty) * num(l.unitCost), 0));
const groups = computed(() => [...new Set(chosen.value.map((l) => (pp.supplierId || l.supplierId || '')))]);
const missingLines = computed(() => (pv.value ? pv.value.lines.filter((l) => !l.skip && !l.productId) : []));
const unmatched = computed(() => missingLines.value.length);
/** Droit « Créer et modifier les articles » : fiches des produits non reconnus créées depuis le chargement du BL. */
const canCreateProduct = computed(() => session.isAdmin || ((session.permissions && session.permissions.javaPermissions) || []).includes('catalog:write'));
// prix de vente proposé d'une fiche créée : prix public du référentiel, sinon prix d'achat × coefficient (mémorisé sur le poste)
const COEF_KEY = 'igs.bl.saleCoef';
const coef = ref(Number(localStorage.getItem(COEF_KEY)) || 1.4);
watch(coef, (v) => { if (Number(v) >= 1) localStorage.setItem(COEF_KEY, String(v)); });
const round5 = (v) => Math.round(v / 5) * 5;
const saleOf = (l) => (l.newSale !== undefined && l.newSale !== '' ? l.newSale : l.filePublic || l.refPrice || (num(l.price) > 0 && num(coef.value) > 0 ? round5(num(l.price) * num(coef.value)) : 0));
const prodFor = ref(null);
/** Droit « Modifier les prix » : le prix public et le prix du détail saisis mettent à jour la fiche article. */
const canPrice = computed(() => session.isAdmin || ((session.permissions && session.permissions.javaPermissions) || []).includes('price:write'));
const rec = computed(() => imp.mode === 'reception');
const vatOpts = (l) => [...new Set([0, 18, num(l.vat)])].sort((a, b) => a - b);
const impTot = computed(() => {
  const t = { ht: 0, vat: 0, missing: 0 };
  (pv.value ? pv.value.lines : []).filter((l) => !l.skip).forEach((l) => {
    const ht = num(l.qty) * num(l.price), vat = ht * num(l.vat) / 100;
    t.ht += ht; t.vat += vat;
    if (!l.delivered) t.missing += ht + vat;
  });
  return { ht: Math.round(t.ht), vat: Math.round(t.vat), missing: Math.round(t.missing) };
});
/** Valeurs de la fiche rattachée : prix public, détail (CH), et TVA quand le fichier ne la donne pas. */
async function fillCard(l) {
  const id = l.productId;
  if (l.cardOf === id) return;
  l.cardOf = id; l.salePrice = ''; l.catalogSale = 0; l.ch = chOf(null);
  if (!l.vatRead) l.vat = 0;
  if (!id) return;
  let c = pos.product(id);
  if (c) c = { salePrice: num(c.SellingPrice), vatRate: num(c.TaxRate), card: c };
  else c = await api.get('/purchases/last-entry/' + encodeURIComponent(id)).catch(() => null);
  if (!c || l.productId !== id) return;
  l.catalogSale = num(c.salePrice); l.salePrice = l.catalogSale || '';
  l.ch = chOf(c.card || c);
  if (!l.vatRead) l.vat = num(c.vatRate);
}
/** Lignes rattachées à une autre fiche : la dernière péremption enregistrée pour ce produit est proposée (une requête pour toutes). */
function proposeFor(lines) {
  const todo = lines.filter((l) => l.expOf !== l.productId);
  todo.forEach((l) => { if (l.expiryProposed) { l.expiry = ''; l.expiryIso = ''; l.expiryProposed = false; } l.expOf = l.productId; });
  proposeExpiries(todo.filter((l) => l.productId && !l.created), 'expiry', 'expiryProposed');
}
// toute façon de rattacher une ligne (liste, recherche, fiche créée, code du fournisseur) remplit ses champs et sa péremption proposée
watch(() => (pv.value ? pv.value.lines.map((l) => l.productId).join() : ''), () => { if (pv.value) { pv.value.lines.forEach(fillCard); proposeFor(pv.value.lines); } });
/** Fiche existante au nom proche (non retenue d'office : un mot ou un dosage de la fiche manque sur le BL), à confirmer. */
const nearOf = (l) => (!l.isNew && l.suggestions && l.suggestions[0] && l.suggestions[0].score >= 0.5 ? l.suggestions[0] : null);
const toCheck = computed(() => missingLines.value.filter((l) => nearOf(l)).length);
const toCreate = computed(() => missingLines.value.filter((l) => !nearOf(l)));
const nameOf = (id) => ((sg.value.lines.find((l) => l.productId === id) || {}).name || id);
const qtyOf = (id) => ((sg.value.lines.find((l) => l.productId === id) || {}).qty ?? '-');

function go(k) { tab.value = k; if (k === 'orders' || k === 'import') loadOrders(); }
function reloadTab() { if (tab.value === 'prep' && sg.value) suggest(); else go(tab.value); }
async function loadOrders() { const r = await api.get('/supply/orders').catch(() => null); if (r) orders.value = r.rows; }

/* ---- proposition ---- */
async function suggest() {
  const q = new URLSearchParams(Object.entries(pp).filter(([, v]) => v !== '' && v !== null)).toString();
  const r = await ui.run('Calcul de la proposition...', () => api.get('/supply/suggest?' + q));
  if (r) { r.lines.forEach((l) => { l.on = l.inBudget; }); sg.value = r; aiRes.value = null; }
}
async function review() {
  const r = await ui.run('L\'IA relit la proposition...', () => api.post('/supply/ai-review', { params: sg.value.params, lines: sg.value.lines.filter((l) => l.on) }));
  if (r) aiRes.value = r;
}
function applyAdj(a) { const l = sg.value.lines.find((x) => x.productId === a.productId); if (l) { l.qty = a.qty; l.on = a.qty > 0; l.aiNote = a.reason; } }
async function createOrders() {
  const byS = {};
  chosen.value.forEach((l) => { const k = pp.supplierId || l.supplierId || ''; (byS[k] = byS[k] || []).push(l); });
  const r = await ui.run('Création...', async () => {
    const ids = [];
    for (const [sid, items] of Object.entries(byS)) ids.push((await api.post('/supply/orders', { supplierId: sid, params: sg.value.params, aiSummary: aiRes.value ? aiRes.value.summary : '', items: items.map((l) => ({ productId: l.productId, qty: l.qty, factor: l.factor, unitCost: l.unitCost, reason: l.reason + (l.aiNote ? ' · IA : ' + l.aiNote : ''), priority: l.priority })) })).orderId);
    return ids;
  });
  if (r) { ui.toast(r.length + ' bon(s) de commande créé(s) : ' + r.join(', ')); sg.value = null; go('orders'); if (r.length === 1) openOrder(r[0]); }
}
function exportSuggest() { exportObjects('Proposition_commande', ['Produit', 'Fournisseur', 'Priorité', 'Stock', 'Ventes par jour', 'Jours de stock', 'Quantité', 'Coût', 'Montant', 'Pourquoi'], chosen.value.map((l) => ({ Produit: l.name, Fournisseur: l.supplierName, Priorité: l.priority, Stock: l.stock, 'Ventes par jour': l.avgDaily, 'Jours de stock': l.daysLeft, Quantité: l.qty, Coût: l.unitCost, Montant: l.qty * l.unitCost, Pourquoi: l.reason }))); }

/* ---- bons de commande ---- */
async function openOrder(id) { const r = await ui.run('Chargement...', () => api.get('/supply/orders/' + encodeURIComponent(id))); if (r) { ord.value = r; receiving.value = false; } }
async function saveDraft() {
  const o = ord.value;
  const ok = await ui.run('Enregistrement...', async () => { await api.post('/supply/orders', { orderId: o.order.OrderID, supplierId: o.order.SupplierID, aiSummary: o.order.AiSummary, notes: o.order.Notes, items: o.items.map((i) => ({ productId: i.ProductID, qty: i.Qty, factor: i.Factor, unitCost: i.UnitCost, reason: i.Reason, priority: i.Priority })) }); return true; });
  if (ok) { ui.toast('Brouillon enregistré.'); openOrder(o.order.OrderID); loadOrders(); }
}
async function setStatus(status) {
  if (status === 'Annulée' && !(await ui.confirm('Annuler', 'Annuler ce bon de commande ?', 'Annuler la commande', true))) return;
  if (ord.value.order.Status === 'Brouillon' && status === 'Envoyée') await saveDraft();
  const ok = await ui.run('Enregistrement...', async () => { await api.post('/supply/orders/' + encodeURIComponent(ord.value.order.OrderID) + '/status', { status }); return true; });
  if (ok) { openOrder(ord.value.order.OrderID); loadOrders(); }
}
function startReceive() {
  ord.value.items.forEach((i) => { i.rq = Math.max(0, i.Qty - (i.ReceivedQty || 0)); i.rp = i.UnitCost; i.lot = ''; i.exp = ''; i.expIso = ''; i.expProposed = false; });
  recv.invoiceNo = ''; recv.date = todayStr(); receiving.value = true;
  proposeExpiries(ord.value.items, 'exp', 'expProposed');
}
/**
 * Lignes sans péremption : la dernière date enregistrée pour le produit est proposée (marquée « proposée » jusqu'à ce
 * qu'on la retouche ou la confirme), pour ne pas enregistrer de lignes sans date.
 */
async function proposeExpiries(rows, key, flag) {
  const empty = rows.filter((r) => !r[key] && (r.productId || r.ProductID));
  if (!empty.length) return;
  const lx = await api.post('/purchases/last-expiries', { productIds: empty.map((r) => r.productId || r.ProductID) }).catch(() => null);
  if (!lx) return;
  empty.forEach((r) => { const x = lx.map[r.productId || r.ProductID]; if (x && x.expiry && !r[key]) { r[key] = isoToMonth(x.expiry); r[key + 'Iso'] = x.expiry; r[flag] = true; } });
}
/*
 * Péremption en mois et année (MM/AAAA), comme la saisie manuelle du BL : « 0628 » ou « 062028 » devient 06/28, 06/2028
 * (JJ/MM/AAAA reste accepté). Une date lue dans le fichier, ou proposée, garde son jour tant que le mois n'est pas
 * retouché ; un mois saisi vaut sa fin de mois.
 */
const isoToMonth = (d) => (d && /^\d{4}-\d{2}/.test(d) ? d.slice(5, 7) + '/' + d.slice(0, 4) : '');
function maskExpiry(row, key) {
  const v = String(row[key] || '');
  if (/^\d{3,6}$/.test(v)) row[key] = v.slice(0, 2) + '/' + v.slice(2);
}
function expiryOut(text, iso) {
  const p = parseExpiry(text);
  if (!p) return '';
  const monthOnly = /^\s*\d{1,2}\s*[/.\-\s]\s*\d{2,4}\s*$/.test(String(text || ''));
  return monthOnly && iso && String(iso).slice(0, 7) === p.slice(0, 7) ? String(iso).slice(0, 10) : p;
}
function expiryTitle(text, iso) {
  const st = expiryState(text);
  if (st === 'ok') return 'Péremption : ' + fmtDate(expiryOut(text, iso));
  if (st === 'past') return 'Péremption déjà passée (' + fmtDate(expiryOut(text, iso)) + ')';
  if (st === 'bad') return 'Péremption illisible : MM/AAAA';
  return 'Péremption à renseigner (MM/AAAA)';
}
/** Première ligne dont la péremption saisie est illisible (à corriger avant d'enregistrer). */
const badExpiry = (rows, key) => rows.find((r) => expiryState(r[key]) === 'bad');
/** Confirmation des dates proposées non retouchées ; false = l'utilisateur veut les vérifier. */
async function confirmProposed(rows, key, flag, name) {
  const left = rows.filter((r) => r[flag] && r[key]);
  if (!left.length) return true;
  return ui.confirm('Péremptions proposées à vérifier', left.length + ' ligne(s) gardent la dernière péremption enregistrée, sans retouche : '
    + left.map((r) => name(r) + ' (' + fmtDate(r[key]) + ')').join(', ') + '. Vérifiez-les sur les boîtes : si elles sont justes, enregistrez ; sinon corrigez-les.', 'Dates vérifiées : enregistrer');
}
async function doReceive() {
  const lines = ord.value.items.filter((i) => num(i.rq) > 0).map((i) => ({ productId: i.ProductID, qty: num(i.rq), price: num(i.rp), factor: i.Factor, lot: i.lot, expiry: expiryOut(i.exp, i.expIso) }));
  if (!lines.length) { ui.toast('Saisissez au moins une quantité livrée.', true); return; }
  const badExp = badExpiry(ord.value.items.filter((i) => num(i.rq) > 0), 'exp');
  if (badExp) { ui.toast((badExp.ProductName || '') + ' : péremption illisible, saisissez-la en MM/AAAA.', true); return; }
  if (!(await confirmProposed(ord.value.items.filter((i) => num(i.rq) > 0), 'exp', 'expProposed', (i) => i.ProductName || ''))) return;
  const r = await ui.run('Réception...', () => api.post('/supply/orders/' + encodeURIComponent(ord.value.order.OrderID) + '/receive', { invoiceNo: recv.invoiceNo, date: recv.date, storeMode: recv.storeMode, lines }));
  if (r) { ui.toast('Réception ' + r.purchaseId + ' enregistrée : stock mis à jour.'); openOrder(ord.value.order.OrderID); loadOrders(); }
}
// lien extranet du fournisseur (http/https seulement)
const extUrl = computed(() => {
  const u = String((ord.value && ord.value.supplier && ord.value.supplier.ExtranetURL) || '').trim();
  if (!u) return '';
  const v = /^https?:\/\//i.test(u) ? u : 'https://' + u;
  return /^https?:\/\/[^\s]+$/i.test(v) ? v : '';
});
const canExport = (kind) => {
  if (!ord.value || ord.value.order.Status === 'Annulée') return false;
  const f = (ord.value.supplier && ord.value.supplier.OrderFormat) || 'BOTH';
  return f === 'BOTH' || f === kind;
};
async function exportBc(kind) {
  const o = ord.value;
  if (o.order.Status === 'Brouillon') await saveDraft();
  const id = o.order.OrderUUID;
  const code = (o.supplier && (o.supplier.SupplierCode || o.supplier.SupplierName)) || 'fournisseur';
  const base = (o.order.OrderID + '-' + code).replace(/[^\w.-]+/g, '_');
  if (kind === 'pdf') {
    await ui.run('Export PDF...', () => download('/purchasing/orders/' + id + '/pdf', base + '.pdf'));
    return;
  }
  const c = await ui.run('Contrôle des codes...', () => api.get('/supply/orders/' + encodeURIComponent(o.order.OrderID) + '/export-check'));
  if (!c) return;
  if (!c.ok) { ui.toast(c.message + (canExport('PDF') ? ' Exportez le BC en PDF.' : ''), true); return; }
  if (c.unmapped.length) {
    const list = c.unmapped.slice(0, 8).map((x) => '• ' + x).join('<br>') + (c.unmapped.length > 8 ? '<br>…' : '');
    if (!(await ui.confirm('Articles sans code fournisseur', `${c.unmapped.length} article(s) n'ont pas de code ${c.codeType || ''} chez ${o.supplier ? o.supplier.SupplierName : 'ce fournisseur'} : ils ne seront pas dans le fichier (à commander à part ou à compléter dans la fiche produit).<br><br>${list}<br><br>Exporter les ${c.mapped} autres ?`, 'Exporter'))) return;
  }
  const ok = await ui.run('Export CSV...', async () => { await download('/purchasing/orders/' + id + '/export.csv?allowPartial=true', base + '.csv'); return true; });
  if (ok) { ui.toast('BC exporté : déposez le fichier sur l\'extranet du fournisseur.'); openOrder(o.order.OrderID); loadOrders(); }
}
/** WhatsApp au fournisseur : le PDF du bon de commande part en pièce jointe (pas la liste recopiée en texte). */
async function sendWhatsApp() {
  const o = ord.value, sup = o.supplier || {};
  if (o.order.Status === 'Brouillon') await saveDraft();
  const base = (o.order.OrderID + '-' + (sup.SupplierCode || sup.SupplierName || 'fournisseur')).replace(/[^\w.-]+/g, '_');
  ui.sendPdf({ title: 'Bon de commande ' + o.order.OrderID + ' par WhatsApp', make: async () => ({ blob: await fetchBlob('/purchasing/orders/' + o.order.OrderUUID + '/pdf'), name: base + '.pdf' }),
    phone: sup.WhatsApp || sup.Mobile || '', caption: 'Bon de commande ' + o.order.OrderID + ' · ' + (session.settings.BusinessName || 'Pharmacie') + ' (' + o.items.length + ' article(s))', ref: 'bc-' + o.order.OrderID });
}
function printOrder() {
  const o = ord.value, s = session.settings, esc = (x) => String(x ?? '').replace(/[&<>]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;' }[c]));
  printDoc(`<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(o.order.OrderID)}</title><style>@page{size:A4;margin:14mm}body{font-family:Arial;font-size:12px}h1{color:#1B475D;margin:0}table{width:100%;border-collapse:collapse;margin-top:14px}th,td{border:1px solid #bbb;padding:6px;text-align:left}th{background:#EAF0EF}.n{text-align:right}</style></head><body>
    ${docHead(s, 'report', 'BON DE COMMANDE', `<div>N° <b>${esc(o.order.OrderID)}</b></div>`)}
    <p>Fournisseur : <b>${esc(o.order.SupplierName || '-')}</b><br>Date : ${esc(fmtDate(o.order.CreatedAt))}</p>
    <table><thead><tr><th>Code</th><th>Désignation</th><th class="n">Quantité</th><th class="n">Prix unitaire</th><th class="n">Montant</th></tr></thead><tbody>
    ${o.items.map((i) => `<tr><td>${esc(i.Barcode || i.ProductCode || '')}</td><td>${esc(i.ProductName)}</td><td class="n">${i.Qty}</td><td class="n">${esc(m(i.UnitCost))}</td><td class="n">${esc(m(i.Qty * i.UnitCost))}</td></tr>`).join('')}
    <tr><td colspan="4" class="n"><b>Total estimé</b></td><td class="n"><b>${esc(m(o.items.reduce((a, i) => a + i.Qty * i.UnitCost, 0)))}</b></td></tr></tbody></table>
    <p style="margin-top:40px">Signature et cachet</p></body></html>`);
}

/* ---- import ---- */
function onDrop(e) { dragOver.value = false; readFile(e.dataTransfer.files[0]); }
/** CSV : séparateur deviné (; , tabulation), guillemets gérés. */
function parseCsv(text) {
  const first = text.split(/\r?\n/)[0] || '';
  const sep = [';', '\t', ','].sort((a, b) => first.split(b).length - first.split(a).length)[0];
  const rows = []; let row = [], cell = '', q = false;
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (q) { if (c === '"' && text[i + 1] === '"') { cell += '"'; i++; } else if (c === '"') q = false; else cell += c; continue; }
    if (c === '"') q = true; else if (c === sep) { row.push(cell); cell = ''; } else if (c === '\n' || c === '\r') { if (c === '\r' && text[i + 1] === '\n') i++; row.push(cell); rows.push(row); row = []; cell = ''; } else cell += c;
  }
  if (cell || row.length) { row.push(cell); rows.push(row); }
  const head = (rows.shift() || []).map((h, i) => h.trim() || 'Colonne ' + (i + 1));
  return rows.filter((r) => r.some((x) => String(x).trim())).map((r) => Object.fromEntries(head.map((h, i) => [h, (r[i] || '').trim()])));
}
async function readFile(file) {
  if (!file) return;
  fileEl.value.value = '';
  const ext = file.name.toLowerCase().split('.').pop();
  const photo = ['jpg', 'jpeg', 'png', 'webp'].includes(ext) || /^image\//.test(file.type);
  if (photo && !aiCfg.value.documents) { ui.toast('Photo : la lecture par l\'assistant IA n\'est pas activée pour la pharmacie. Déposez le PDF ou le fichier du grossiste.', true); return; }
  if (!photo && file.size > 15 * 1024 * 1024) { ui.toast('Fichier trop lourd (15 Mo au plus).', true); return; }
  imp.fileName = file.name; imp.mapping = {}; imp.base64 = ''; imp.rows = null;
  // fichier d'origine joint dans tous les cas : le serveur y reconnaît les formats des grossistes (CSV sans en-tête, texte, Excel, PDF)
  imp.base64 = photo ? await shrinkImage(file).catch((e) => { ui.toast(e.message, true); return ''; })
    : await new Promise((res, rej) => { const fr = new FileReader(); fr.onload = () => res(String(fr.result).split(',')[1]); fr.onerror = rej; fr.readAsDataURL(file); });
  if (!imp.base64) return;
  if (photo) {
    imp.kind = 'image';
  } else if (ext === 'pdf') {
    imp.kind = 'pdf';
  } else {
    imp.kind = 'csv';
    if (ext === 'csv' || ext === 'txt') { const buf = await file.arrayBuffer(); let txt = new TextDecoder('utf-8').decode(buf); if (txt.includes('�')) txt = new TextDecoder('windows-1252').decode(buf); imp.rows = parseCsv(txt.replace(/^﻿/, '')); }
    else imp.rows = await readFirstSheet(file);
  }
  preview();
}
/** Photo réduite à 1 568 px sur le grand côté (JPEG) : la taille que lit l'IA, plus légère à envoyer. */
async function shrinkImage(file) {
  const url = URL.createObjectURL(file);
  try {
    const img = await new Promise((res, rej) => { const i = new Image(); i.onload = () => res(i); i.onerror = () => rej(new Error('Photo illisible : prenez-la en JPEG ou PNG.')); i.src = url; });
    const k = Math.min(1, 1568 / Math.max(img.naturalWidth, img.naturalHeight));
    const c = document.createElement('canvas');
    c.width = Math.round(img.naturalWidth * k); c.height = Math.round(img.naturalHeight * k);
    c.getContext('2d').drawImage(img, 0, 0, c.width, c.height);
    return c.toDataURL('image/jpeg', 0.88).split(',')[1];
  } finally { URL.revokeObjectURL(url); }
}
/** Lecture du fichier ; keepHand (« Relire avec ces colonnes ») : les lignes ajoutées à la main sont gardées. */
async function preview(keepHand) {
  const hand = keepHand === true && pv.value ? pv.value.lines.filter((l) => l.manual) : [];
  const body = imp.kind === 'image' ? { kind: 'image', base64: imp.base64, fileName: imp.fileName, supplierId: imp.supplierId || null }
    : imp.kind === 'pdf' ? { kind: 'pdf', base64: imp.base64, fileName: imp.fileName, useAi: imp.useAi, aiAllowed: aiCfg.value.documents, supplierId: imp.supplierId || null }
    : { kind: 'csv', rows: imp.rows, mapping: imp.mapping, supplierId: imp.supplierId || null, base64: imp.base64, fileName: imp.fileName };
  const byAi = imp.kind === 'image' || (imp.kind === 'pdf' && imp.useAi);
  const r = await ui.run(byAi ? 'Lecture par l\'assistant IA (quelques secondes)...' : imp.kind === 'pdf' ? 'Lecture du PDF...' : 'Lecture du fichier...', () => api.post('/supply/import/preview', body));
  if (!r) return;
  // produit non reconnu : désignation de la future fiche (celle du référentiel si le code y figure), prix de vente proposé
  r.lines.forEach((l) => { l.newName = l.refName || l.name; l.newSale = ''; l.created = false; l.expiryProposed = false; l.expOf = undefined;
    l.expiryIso = l.expiry || ''; l.expiry = isoToMonth(l.expiry);
    Object.assign(l, { delivered: true, salePrice: '', catalogSale: 0, ch: chOf(null), cardOf: null, vatRead: l.vat !== null, vat: l.vat === null ? 0 : l.vat }); });
  await pos.ensureCatalog().catch(() => {});
  r.lines.push(...hand);
  pv.value = r; showText.value = false; addQ.value = '';
  pv.value.lines.forEach(fillCard);
  proposeFor(pv.value.lines);
  if (r.mapping && Object.keys(r.mapping).length) imp.mapping = { ...r.mapping };
  if (r.head.supplierId) imp.supplierId = r.head.supplierId;
  if (r.head.invoiceNo) imp.invoiceNo = r.head.invoiceNo;
  if (r.head.date) imp.date = r.head.date;
  if (!suppliers.value.length) loadSuppliers();
}
function onPick(l) { const s = l.suggestions.find((x) => x.productId === l.productId); if (s) l.productName = s.name; }
async function searchProduct(l) {
  const q = await ui.prompt('Chercher un produit', 'Nom, DCI ou code', l.name);
  if (!q) return;
  const r = await api.post('/supply/match', { lines: [{ name: q, code: /^\d{7,14}$/.test(q.trim()) ? q.trim() : '', qty: 1 }] }).catch(() => null);
  if (!r || !r.lines[0]) return;
  const x = r.lines[0];
  l.suggestions = [...(x.productId && !x.suggestions.some((s) => s.productId === x.productId) ? [{ productId: x.productId, name: x.productName, score: x.score }] : []), ...x.suggestions];
  if (l.suggestions.length) { l.productId = l.suggestions[0].productId; l.productName = l.suggestions[0].name; } else ui.toast('Aucun produit trouvé.', true);
}
/* ---- produits absents du fichier : ajoutés à la main au chargement ---- */
const addQ = ref('');
const addEl = ref(null);
const addOpen = ref(false);
const addHi = ref(0);
watch(addQ, () => { addHi.value = 0; });
const handCount = computed(() => (pv.value ? pv.value.lines.filter((l) => l.manual && !l.skip).length : 0));
const supName = computed(() => { const s = suppliers.value.find((x) => x.SupplierID === imp.supplierId); return s ? s.SupplierName.split(/\s+/)[0] : ''; });
// recherche dans le catalogue : texte replié calculé une fois par article (nom, DCI, codes, marque, dosage)
const SEARCH_FIELDS = ['ProductName', 'DCI', 'ProductCode', 'Barcode', 'Brand', 'SizeVolume'];
const addIndex = computed(() => pos.products.map((p) => { const r = toRaw(p); return { p, hay: fold(SEARCH_FIELDS.map((k) => r[k] || '').join(' ')), codes: [r.Barcode, r.ProductCode].filter(Boolean).map((c) => String(c).toLowerCase()) }; }));
const addSug = computed(() => {
  const t = addQ.value.trim();
  const words = searchWords(t);
  if (!words.length) return [];
  const low = t.toLowerCase();
  const exact = [];
  const out = [];
  for (const x of addIndex.value) {
    if (x.codes.includes(low)) exact.push(x.p);
    else if (out.length < 40 && matchesAll(x.hay, words)) out.push(x.p);
  }
  // noms qui commencent par la saisie, puis articles en stock, d'abord
  const first = words[0];
  const rank = (p) => (fold(p.ProductName).startsWith(first) ? 0 : 2) + (num(p.CurrentStock) > 0 ? 0 : 1);
  return [...exact, ...out.sort((a, b) => rank(a) - rank(b))].slice(0, 30);
});
/** Produit déjà sur une ligne retenue du chargement. */
const inImport = (pid) => !!(pv.value && pid && pv.value.lines.some((l) => !l.skip && l.productId === pid));
/** Ligne ajoutée à la main : même forme qu'une ligne lue dans le fichier (quantité 1, péremption proposée ensuite). */
function handLine(x) {
  const l = { code: '', barcode: '', name: '', qty: 1, price: 0, lot: '', expiry: '', raw: '', productId: '', productName: '', score: 0, factor: 1, lastCost: 0,
    suggestions: [], refId: '', refName: '', refPrice: 0, free: 0, filePublic: 0, ...x };
  return Object.assign(l, { manual: true, skip: false, newName: l.refName || l.name, newSale: '', created: false, expiryProposed: false, expOf: undefined, expiry: '', expiryIso: '',
    delivered: true, salePrice: '', catalogSale: 0, ch: chOf(null), cardOf: null, vatRead: false, vat: 0 });
}
/** Ajoute la ligne au chargement et place le curseur sur sa quantité. */
function pushHand(line) {
  pv.value.lines.push(line);
  const i = pv.value.lines.length - 1;
  addQ.value = ''; addOpen.value = false;
  nextTick(() => { const el = document.querySelector('[data-imp-qty="' + i + '"]'); if (el) { el.focus(); el.select(); el.scrollIntoView({ block: 'center' }); } });
  return pv.value.lines[i]; // ligne réactive (préremplissage asynchrone)
}
/** Produit du catalogue absent du fichier : prix d'achat de la fiche, code chez le fournisseur repris s'il est connu. */
async function addFromCatalog(p) {
  if (!pv.value || !p) return;
  if (inImport(p.ProductID)) ui.toast(p.ProductName + ' est déjà sur ce BL : une ligne de plus est ajoutée (autre lot ?). Sinon, corrigez la quantité de la ligne existante.');
  const l = pushHand(handLine({ name: p.ProductName, productId: p.ProductID, productName: p.ProductName, score: 1, price: num(p.PurchasePrice), lastCost: num(p.PurchasePrice),
    suggestions: [{ productId: p.ProductID, name: p.ProductName, score: 1 }] }));
  if (!imp.supplierId) return;
  const e = await api.get('/purchases/last-entry/' + encodeURIComponent(p.ProductID) + '?supplierId=' + encodeURIComponent(imp.supplierId)).catch(() => null);
  if (e && e.supplierCode && !String(l.code || '').trim() && l.productId === p.ProductID) l.code = e.supplierCode;
}
/**
 * Produit introuvable dans le catalogue : rapproché par le serveur (code chez le fournisseur, CIP, catalogue de
 * référence) ; sinon il rejoint les produits non reconnus (fiche créée en un clic, ou rattachée).
 */
async function addUnknown() {
  const t = addQ.value.trim();
  if (!t || !pv.value) return;
  const digits = /^\d{6,14}$/.test(t);
  const r = await api.post('/supply/match', { supplierId: imp.supplierId || null, lines: [{ code: digits ? t : '', name: t, qty: 1 }] }).catch(() => null);
  const x = r && r.lines && r.lines[0];
  const known = !!(x && x.productId && x.score === 1);
  const l = pushHand(handLine({ name: t, code: digits ? t : '', ...(x ? { refId: x.refId, refName: x.refName, refPrice: x.refPrice, lastCost: x.lastCost || 0,
    suggestions: x.suggestions || [], ...(known ? { productId: x.productId, productName: x.productName, score: 1, price: x.lastCost || 0 } : {}) } : {}) }));
  if (digits && !l.refName) l.newName = '';
  if (known) ui.toast('« ' + t + ' » reconnu : ' + x.productName + '. Renseignez la quantité et le prix.');
  else ui.toast('« ' + t + ' » ajouté aux produits non reconnus : renseignez quantité et prix sur la ligne, puis ' + (canCreateProduct.value ? 'créez sa fiche ou rattachez-le' : 'rattachez-le à une fiche existante') + ' (cadre « Produits non reconnus »).');
}
/** Entrée : code exact du catalogue, sinon produit surligné, sinon « absent du catalogue ». */
function addPick() {
  const t = addQ.value.trim();
  if (!t) return;
  const low = t.toLowerCase();
  const byCode = pos.products.find((p) => [p.Barcode, p.ProductCode].some((c) => c && String(c).toLowerCase() === low));
  if (byCode) { addFromCatalog(byCode); return; }
  const list = addSug.value;
  if (addHi.value < list.length && list[addHi.value]) { addFromCatalog(list[addHi.value]); return; }
  addUnknown();
}
function onAddKey(e) {
  const n = addSug.value.length + 1;
  if (e.key === 'ArrowDown') { e.preventDefault(); addOpen.value = true; addHi.value = (addHi.value + 1) % n; scrollAddSug(); }
  else if (e.key === 'ArrowUp') { e.preventDefault(); addOpen.value = true; addHi.value = (addHi.value - 1 + n) % n; scrollAddSug(); }
  else if (e.key === 'Escape') { if (addOpen.value && addQ.value.trim()) { e.preventDefault(); e.stopPropagation(); addOpen.value = false; } }
  else if (e.key === 'Enter') { e.preventDefault(); addPick(); }
}
function scrollAddSug() { nextTick(() => { const el = document.querySelector('#impSug .sugOpt.hl'); if (el) el.scrollIntoView({ block: 'nearest' }); }); }
function removeHand(l) { const i = pv.value.lines.indexOf(l); if (i >= 0) pv.value.lines.splice(i, 1); }

/* ---- produits non reconnus ---- */
function toUnknown() { const el = document.getElementById('blUnknown'); if (el) el.scrollIntoView({ behavior: 'smooth', block: 'start' }); }
/** Ligne rattachée à sa fiche (créée ou existante). */
function linkLine(l, id, name, created) {
  l.productId = id; l.productName = name; l.created = !!created;
  l.suggestions = [{ productId: id, name, score: 1 }, ...(l.suggestions || []).filter((s) => s.productId !== id)];
}
/** Fiches de tous les produits non reconnus, en un clic (pas de doublon : une fiche existante au même code ou au même nom est rattachée). */
async function createAll() {
  const todo = toCreate.value.slice();
  if (!todo.length) return;
  if (imp.mode === 'reception' && !imp.supplierId) { ui.toast('Choisissez d\'abord le fournisseur : son code article sera retenu sur chaque fiche.', true); return; }
  const noName = todo.find((l) => !String(l.newName || '').trim());
  if (noName) { ui.toast('Indiquez la désignation de la fiche pour la ligne « ' + noName.name + ' ».', true); return; }
  const r = await ui.run('Création des fiches...', () => api.post('/supply/import/products', { supplierId: imp.supplierId || null,
    lines: todo.map((l) => ({ code: l.code, barcode: l.barcode || null, name: String(l.newName).trim(), purchasePrice: num(l.price), salePrice: num(saleOf(l)), refId: l.refId || null })) }));
  if (!r) return;
  r.products.forEach((p, i) => linkLine(todo[i], p.productId, p.name, p.created));
  const made = new Set(r.products.filter((p) => p.created).map((p) => p.productId)).size;
  const kept = new Set(r.products.filter((p) => !p.created).map((p) => p.productId)).size;
  ui.toast((made ? made + ' fiche(s) créée(s)' : 'Aucune fiche créée') + (kept ? ', ' + kept + ' déjà au catalogue (rattachée(s))' : '')
    + (toCheck.value ? ' ; ' + toCheck.value + ' ligne(s) encore à confirmer.' : ' : vérifiez puis enregistrez l\'entrée en stock.'));
}
/** Fiche détaillée (catalogue de référence, catégorie, détail…) ouverte par-dessus le chargement. */
function openProductForm(l) {
  const ean = /^(\d{8}|\d{13})$/.test(String(l.code || '')) ? l.code : '';
  prodFor.value = { line: l, prefill: { ProductName: String(l.newName || l.name).trim(), Barcode: ean, PurchasePrice: num(l.price) || '', SellingPrice: num(saleOf(l)) || '',
    supplierId: imp.supplierId || '', supplierCode: ean ? '' : l.code || '', refQuery: l.code || l.newName || l.name } };
}
function productSaved(r) {
  const l = prodFor.value && prodFor.value.line;
  prodFor.value = null;
  if (l && r && r.product && r.product.ProductID) linkLine(l, r.product.ProductID, r.product.ProductName, true);
}
// fournisseur choisi après la lecture : ses codes article reconnaissent les lignes restantes
watch(() => imp.supplierId, async (sid) => {
  // lignes du catalogue ajoutées à la main sans code : code de l'article chez ce fournisseur, s'il est connu
  (sid && pv.value ? pv.value.lines.filter((l) => l.manual && l.productId && !String(l.code || '').trim()) : []).forEach(async (l) => {
    const e = await api.get('/purchases/last-entry/' + encodeURIComponent(l.productId) + '?supplierId=' + encodeURIComponent(sid)).catch(() => null);
    if (e && e.supplierCode && !String(l.code || '').trim() && imp.supplierId === sid) l.code = e.supplierCode;
  });
  const todo = sid && pv.value ? pv.value.lines.filter((l) => !l.productId && l.code) : [];
  if (!todo.length) return;
  const r = await api.post('/supply/match', { supplierId: sid, lines: todo.map((l) => ({ code: l.code, name: l.name, qty: l.qty })) }).catch(() => null);
  if (!r) return;
  r.lines.forEach((x, i) => {
    const l = todo[i];
    if (l.productId) return;
    if (x.productId && x.score === 1) { linkLine(l, x.productId, x.productName, false); l.score = 1; l.lastCost = x.lastCost; }
    else if (x.refId && !l.refId) { l.refId = x.refId; l.refName = x.refName; l.refPrice = x.refPrice; if (l.newName === l.name) l.newName = x.refName; }
  });
});
async function confirm() {
  const lines = pv.value.lines.filter((l) => !l.skip);
  if (imp.mode === 'reception' && !imp.supplierId) { ui.toast('Choisissez le fournisseur.', true); return; }
  const missing = lines.filter((l) => !l.productId).length;
  if (missing) { ui.toast(missing + ' produit(s) non reconnu(s) : créez leur fiche (cadre « Produits non reconnus »), rattachez-les à une fiche existante ou décochez les lignes.', true); toUnknown(); return; }
  const badCh = rec.value ? lines.find((l) => chError(l.ch)) : null;
  if (badCh) { ui.toast((badCh.productName || badCh.name) + ' : ' + chError(badCh.ch) + '.', true); return; }
  const badExp = rec.value ? badExpiry(lines.filter((l) => l.delivered !== false), 'expiry') : null;
  if (badExp) { ui.toast((badExp.productName || badExp.name) + ' : péremption illisible, saisissez-la en MM/AAAA (ou videz-la : la ligne reste en attente).', true); return; }
  const newPrices = rec.value && canPrice.value ? lines.filter((l) => l.delivered && num(l.salePrice) > 0 && num(l.salePrice) !== l.catalogSale).length : 0;
  const msg = imp.mode === 'count' ? `Le stock de <b>${lines.length}</b> produit(s) sera mis à la quantité du fichier (écarts tracés).` : `Entrée en stock de <b>${lines.length}</b> ligne(s) pour <b>${m(impTot.value.ht + impTot.value.vat)}</b> TTC.${newPrices ? `<br>Prix public changé sur <b>${newPrices}</b> fiche(s).` : ''}${impTot.value.missing ? `<br>Non livré : ${m(impTot.value.missing)} à réclamer en avoir.` : ''}`;
  if (imp.mode === 'reception' && !(await confirmProposed(lines, 'expiry', 'expiryProposed', (l) => l.productName || l.name))) return;
  if (!(await ui.confirm('Valider l\'import', msg, 'Valider'))) return;
  const r = await ui.run('Enregistrement...', () => api.post('/supply/import/confirm', { mode: imp.mode, supplierId: imp.supplierId, invoiceNo: imp.invoiceNo, date: imp.date, orderId: imp.orderId, fileName: imp.fileName, reference: imp.fileName, storeMode: imp.storeMode,
    handAdded: lines.filter((l) => l.manual).length,
    lines: lines.map((l) => ({ ...l, expiry: expiryOut(l.expiry, l.expiryIso), expiryIso: undefined, salePrice: canPrice.value ? num(l.salePrice) : 0, ch: undefined, ...chBody(l.ch, canPrice.value) })) }));
  if (r) { ui.toast(r.mode === 'count' ? `Stock mis à jour : ${r.changed} produit(s) modifié(s).` : `Entrée ${r.purchaseId} enregistrée${r.created ? ', ' + r.created + ' fiche(s) créée(s)' : ''}.`); pv.value = null; pos.invalidate(); }
}

/* ---- IA ---- */
async function loadAi() { const r = await api.get('/supply/ai-config').catch(() => null); if (r) aiCfg.value = r; }
/* ---- PDF et photos chargés pendant une coupure : lus par le serveur au retour du réseau ---- */
const off = useOffline();
const waiting = ref([]);
async function loadWaiting() { waiting.value = off.online ? await off.pendingFiles() : []; }
watch(() => off.online, () => { loadWaiting(); if (off.online) loadAi(); });
async function readWaiting(w) {
  const f = await off.takePendingFile(w.id);
  if (!f) { loadWaiting(); return; }
  Object.assign(imp, { fileName: f.fileName, kind: f.kind, base64: f.base64, rows: null, mapping: {}, supplierId: f.supplierId || imp.supplierId });
  await loadWaiting();
  preview();
}
async function loadSuppliers() { suppliers.value = ((await api.get('/modules/suppliers').catch(() => ({ rows: [] }))).rows || []).filter((s) => s.Status !== 'Inactive'); }
const route = useRoute();
// hub : onglet imposé par la page « Achat / Approvisionnement » (la barre d'onglets propre est alors masquée)
const props = defineProps({ hub: { type: String, default: '' } });
watch(() => props.hub, (k) => { if (TABS[k] && k !== tab.value) go(k); });
onMounted(() => { loadSuppliers(); loadAi(); loadWaiting(); const k = props.hub || route.query.tab; if (TABS[k]) go(k); });
</script>

<style scoped>
.offNote { background: var(--warn-bg); color: var(--warn-ink); border-radius: 12px; padding: 11px 13px; line-height: 1.5; font-size: 13.5px; }
.offNote.info { background: var(--card); color: var(--ink); border: 1px solid var(--line); }
input.proposed { background: var(--warn-bg); border-style: dashed; }
.propTxt { display: block; font-size: 11px; color: var(--warn-ink); }
.propTxt .linkBtn { font-size: 11px; }
.propTxt.bad { color: var(--bad-ink, #c62828); }
input.exp-ok { border-color: var(--ok-ink, #1a7f37); }
input.exp-past, input.exp-bad { border-color: var(--bad-ink, #c62828); }
input.exp-none { border-color: var(--warn-ink, #b26a00); }
/* BL chargé : tous les champs de la saisie manuelle, sur deux rangées par produit (nom et fiche, puis les valeurs) */
.impTbl.full, .impTbl.full tbody { display: block; }
.impTbl.full thead { display: none; }
.impTbl.full tr { display: flex; flex-wrap: wrap; align-items: flex-start; gap: 6px 12px; padding: 10px 12px; }
.impTbl.full tr.lnRow { border-top: 1px solid var(--line); }
.impTbl.full tr.chRow { padding: 0 12px 6px 38px; }
.impTbl.full td { display: block; padding: 0; border: none; text-align: left; }
.impTbl.full td.ck { width: 14px; padding-top: 8px; }
.impTbl.full td.nm { flex: 1 1 calc(42% - 40px); }
.impTbl.full td.pr { flex: 1 1 calc(58% - 40px); }
.impTbl.full td.pr + td { margin-left: 26px; }
.impTbl.full td[data-label]::before { content: attr(data-label); display: block; font-size: 11px; font-weight: 700; color: var(--muted); margin-bottom: 3px; }
.impTbl.full input, .impTbl.full td select { padding: 7px 6px; font-size: 13px; }
.chBtn { border: 1px solid var(--line2); border-radius: 8px; padding: 7px 12px; font-weight: 800; cursor: pointer; background: var(--card); color: var(--muted); }
.chBtn.on { background: var(--ok-bg, #e8f5e9); color: var(--ok-ink, #1a7f37); border-color: currentColor; }
.chBtn.no { background: var(--bad-bg, #fdecea); color: var(--bad-ink, #c62828); }
.chBtn:disabled { cursor: default; opacity: .8; }
.tabs { display: flex; gap: 6px; margin-bottom: 14px; flex-wrap: wrap; }
.tabs button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; cursor: pointer; }
.tabs button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
.aiHead { display: flex; gap: 12px; align-items: flex-start; }
.aiHead small { display: block; color: var(--muted); margin-top: 3px; line-height: 1.45; }
.aiIc { width: 40px; height: 40px; border-radius: 12px; background: linear-gradient(135deg, #8EBD9D, #FAD564); color: #14262E; display: flex; align-items: center; justify-content: center; flex: none; }
.aiCard { border-color: var(--brand); }
.aiBtn :deep(.ic), .extBox { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin: 8px 0 10px; padding: 9px 12px; border: 1px solid var(--line); border-radius: 12px; background: var(--softer); font-size: 12.5px; }
.extBox > span { flex: 1; min-width: 260px; }
.wabtn :deep(.ic) { color: #25D366; }
.drop { border: 2px dashed var(--line2); border-radius: 14px; padding: 26px; display: flex; flex-direction: column; align-items: center; gap: 6px; text-align: center; cursor: pointer; transition: border-color .15s, background .15s; }
.drop:hover, .drop.over { border-color: var(--brand); background: var(--softer); }
.drop small { color: var(--muted); max-width: 560px; }
.warnSel { border-color: var(--warn-ink); }
.linkBtn { border: none; background: none; color: var(--brand); cursor: pointer; font-size: 12px; padding: 2px 0; text-decoration: underline; }
.unkCard { border-color: var(--warn-ink); }
.pickRow { display: flex; gap: 8px; align-items: baseline; flex-wrap: wrap; margin-top: 3px; }
.nearCell { min-width: 260px; }
.nearCell > span { display: flex; gap: 6px; flex-wrap: wrap; align-items: center; }
.nearCell > span:first-child { margin-bottom: 4px; font-size: 12.5px; }
.unkHead { display: flex; gap: 10px; align-items: flex-start; color: var(--warn-ink); }
.unkHead small { display: block; color: var(--muted); margin-top: 3px; line-height: 1.45; }
/* produits absents du fichier, ajoutés à la main (même recherche que la saisie manuelle du BL) */
.addCard { border-style: dashed; }
.addHead { display: flex; gap: 10px; align-items: flex-start; margin-bottom: 10px; color: var(--brand); }
.addHead small { display: block; color: var(--muted); margin-top: 3px; line-height: 1.45; }
.scanBar { position: relative; display: flex; gap: 8px; align-items: center; padding: 6px 10px; border: 1px solid var(--line2); border-radius: 10px; background: var(--card); }
.scanBar:focus-within { border-color: var(--brand); }
.scanBar input { flex: 1; border: 0; background: transparent; outline: none; min-width: 0; padding: 4px 0; }
.sugList { position: absolute; left: 0; right: 0; top: calc(100% + 4px); z-index: 30; max-height: 340px; overflow: auto; background: var(--card); border: 1px solid var(--line2); border-radius: 10px; box-shadow: var(--shadow); padding: 4px; }
.sugOpt { display: flex; flex-direction: column; gap: 1px; padding: 7px 10px; border-radius: 8px; cursor: pointer; }
.sugOpt.hl { background: var(--softer); box-shadow: inset 3px 0 0 var(--brand); }
.sugOpt .sName { font-weight: 700; display: flex; align-items: center; gap: 4px; }
.sugOpt .sName small { font-weight: 500; color: var(--muted); }
.sugOpt .sMeta { font-size: 11.5px; color: var(--muted); }
.sugOpt.create { border-top: 1px dashed var(--line2); margin-top: 4px; color: var(--brand); }
.sugEmpty { padding: 8px 10px; color: var(--muted); font-size: 12.5px; }
.handRow { display: flex; gap: 6px; align-items: center; flex-wrap: wrap; margin-top: 4px; }
.handPill { background: var(--warn-bg); color: var(--warn-ink); }
.codeIn { width: 150px; padding: 5px 6px; font-size: 12px; }
.pdfText { max-height: 300px; overflow: auto; background: var(--softer); padding: 10px; border-radius: 10px; font-size: 11.5px; white-space: pre-wrap; margin-top: 10px; }
</style>
