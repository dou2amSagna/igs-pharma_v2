<template>
  <div v-if="!pos.loaded" style="display:grid;grid-template-columns:1fr 360px;gap:16px">
    <div><div class="skel" style="height:46px;margin-bottom:14px"></div>
      <div class="prodGrid"><div v-for="i in 10" :key="i" class="skel" style="height:170px"></div></div></div>
    <div class="skel" style="height:480px"></div>
  </div>

  <div v-else class="posWrap">
    <!-- ===== colonne produits ===== -->
    <div class="posLeft">
      <!-- vente en cours et caisse (ouverture / clôture), puis la recherche en grand -->
      <PosDayBar ref="dayBar" @open-shift="shiftOpen = { resumePay: false }" @close-shift="shiftClose = pos.openShift" />
      <CounterBar v-if="off.online && session.canWrite('pos')" />
      <div class="posSearch bigSearch">
        <span class="lead"><AppIcon name="search" :size="18" /></span>
        <input ref="searchEl" v-model="pos.search" type="text" placeholder="Nom, DCI, code ou code-barres (+ ou F2)" title="Touche +, F2 ou / : aller à la recherche · flèches : parcourir les produits · Entrée : ajouter au panier" aria-label="Rechercher un produit" @keydown="onSearchKey">
        <button type="button" class="sIcon cam" :class="{ solo: !voiceOk }" title="Recherche par image : code-barres de la boîte devant la caméra" aria-label="Recherche par image" @click="camModal = true"><AppIcon name="camera" :size="18" /></button>
        <button v-if="voiceOk" type="button" class="sIcon" :class="{ rec: listening }" :title="listening ? 'J\'écoute… (cliquer pour arrêter)' : 'Recherche vocale : dites le nom du médicament'" :aria-label="listening ? 'Arrêter la recherche vocale' : 'Recherche vocale'" @click="voice"><AppIcon name="mic" :size="18" /></button>
        <button type="button" class="goBtn" aria-label="Rechercher" @click="barcodeHit"><AppIcon name="search" :size="18" /></button>
      </div>
      <div class="posTools">
        <button v-if="off.online && canControl" type="button" class="heldChip" title="Compter un produit en rayon et vérifier le stock, seul ou à plusieurs (téléphones, autres postes)" @click="ctlModal = true"><AppIcon name="box" :size="14" />Contrôle stock</button>
        <button v-if="off.online && canEnd" type="button" class="heldChip" title="Fin de caisse : commander les produits vendus et saisir les BL reçus pendant la caisse" @click="endModal = { sessionId: '', tab: 'restock' }"><AppIcon name="truck" :size="14" />Fin de caisse · BL</button>
        <button type="button" class="heldChip" :class="{ on: scanner.phoneConnected }" title="Scanner les boîtes avec un téléphone : il se connecte par QR code et lit les codes-barres" @click="phoneModal = true">
          <AppIcon name="mobilescan" :size="15" />{{ scanner.phoneConnected ? (scanner.phones.length > 1 ? scanner.phones.length + ' téléphones' : 'Téléphone connecté') + (scanner.count ? ' · ' + scanner.count : '') : 'Scanner avec un téléphone' }}
        </button>
        <button type="button" class="heldChip kbChip" :class="{ on: kbHelp }" title="Raccourcis clavier de la caisse" :aria-expanded="kbHelp" @click="kbHelp = !kbHelp"><AppIcon name="keyboard" :size="14" />Raccourcis</button>
        <span v-if="listening" class="voiceHint" role="status">🎤 J'écoute… dites le nom du médicament</span>
      </div>
      <div v-if="kbHelp" class="kbHelp" role="note">
        <span><kbd>+</kbd> <kbd>F2</kbd> recherche</span>
        <span><kbd>↑</kbd><kbd>↓</kbd><kbd>←</kbd><kbd>→</kbd> parcourir les produits</span>
        <span><kbd>Entrée</kbd> ajouter au panier</span>
        <span><kbd>Échap</kbd> effacer la recherche</span>
        <span><kbd>Page↑</kbd><kbd>Page↓</kbd> choisir une ligne du panier</span>
        <span><kbd>Suppr</kbd> <kbd>F8</kbd> retirer la ligne (la dernière par défaut)</span>
        <span><kbd>Ctrl</kbd> <kbd>F4</kbd> encaisser</span>
        <span><kbd>Alt</kbd> annuler</span>
        <span><kbd>Alt Gr</kbd> mettre en attente</span>
      </div>
      <div v-for="code in scanner.unknown" :key="code" class="unknownBar">
        <AppIcon name="alert" :size="15" /><span>Code scanné inconnu : <b>{{ code }}</b></span>
        <button v-if="session.canWrite('products')" class="btn primary sm" @click="newFromCode(code)"><AppIcon name="plus" :size="13" />Créer le produit</button>
        <button class="btn ghost sm iconOnly" title="Ignorer" @click="scanner.dismissUnknown(code)"><AppIcon name="x" :size="13" /></button>
      </div>

      <div class="prodScroll">
        <div ref="gridEl" class="prodGrid">
          <button v-for="(p, i) in shownProducts" :key="p.ProductID" class="prodCard" :class="{ kbHi: hi === i }" :data-i="i" :style="isOut(p) ? 'opacity:.55' : ''" @click="cardClick(p)">
            <span v-if="pos.qtyInCart[p.ProductID]" class="qtyTag" :title="'Dans le panier : ' + describeStock(p, pos.qtyInCart[p.ProductID])">{{ fmtNum(Math.round(pos.qtyInCart[p.ProductID] * 100) / 100) }}</span>
            <span v-else-if="yes(p.PrescriptionRequired)" class="rxTag">Rx</span>
            <span v-if="yes(p.StockTracking)" class="prodStock" :class="{ low: num(p.CurrentStock) <= num(p.ReorderLevel) }" :title="stockLabel(p, p.CurrentStock)">{{ stockShort(p) }}</span>
            <span v-if="expiry(p)" class="expTag" :class="expiry(p).cls">{{ expiry(p).txt }}</span>
            <span v-if="yes(p.UnitSetupRequired)" class="setupTag" title="Unités par boîte à configurer sur la fiche avant de vendre cet article"><span aria-hidden="true">⚠</span> À configurer</span>
            <div class="prodImg"><ProductImage :url="p.ImageURL" :category="p.Category" /></div>
            <div class="prodName">{{ p.ProductName }}</div>
            <div v-if="toFix(p)" class="prodPrice" style="color:var(--danger)">Prix à fixer</div>
            <div v-else class="prodPrice">{{ m(p.SellingPrice) }}<span v-if="p.Promo" class="poLine" :title="p.Promo.name + (p.Promo.endsOn ? ' · jusqu\'au ' + p.Promo.endsOn : '')"><s class="poOld">{{ m(p.Promo.base) }}</s><span class="promoTag">-{{ p.Promo.pct }} %</span></span></div>
            <!-- FEFO : lot qui sort en premier et quantité qui y reste (moins le panier) -->
            <div v-if="F[p.ProductID]" class="prodLot" :class="F[p.ProductID].cls" :title="F[p.ProductID].title">
              <template v-if="F[p.ProductID].exp">Exp. {{ F[p.ProductID].exp }} · </template>reste <b>{{ F[p.ProductID].restTxt }}</b><template v-if="F[p.ProductID].more"> (+{{ F[p.ProductID].more }})</template>
            </div>
            <!-- rayon / réserve : boîtes fermées rangées hors du rayon -->
            <div v-if="num(p.Reserve) > 0" class="resRow" :class="{ low: num(p.ShelfStock) <= num(p.ShelfMin) }" :title="'Au rayon : ' + describeStock(p, p.ShelfStock) + ' · en réserve : ' + p.Reserve + ' boîte(s)' + (p.ReserveLocation ? ' (' + p.ReserveLocation + ')' : '')">
              Rayon <b>{{ stockShortQty(p, p.ShelfStock) }}</b> · Réserve <b>{{ p.Reserve }}</b>
            </div>
            <div v-if="subN(p) || isOutStock(p) || canReserve(p)" class="tagRow">
              <span v-if="subN(p)" class="subTag" role="button" :title="'Voir les ' + subN(p) + ' produit(s) de même DCI'" @click.stop="openSubs(p)">⇄ {{ subN(p) }} équiv.</span>
              <span v-if="isOutStock(p) && off.online" class="reqTag" role="button" title="Noter ce produit dans « Produits demandés »" @click.stop="requestProduct(p)">+ Demandé</span>
              <span v-if="canReserve(p)" class="resTag" role="button" :title="num(p.Reserve) > 0 ? 'Sortir des boîtes de la réserve ou en ranger' : 'Ranger des boîtes en réserve'" @click.stop="reserveFor = p"><AppIcon name="layers" :size="11" />Réserve</span>
            </div>
            <span v-if="pos.countingLots[p.ProductID]" class="invTag" :title="'Lot en cours d\'inventaire · prévenez ' + pos.countingLots[p.ProductID].counter">⚠ Inventaire</span>
            <!-- vente au détail selon le conditionnement : la boîte s'ouvre automatiquement -->
            <div v-if="PK[p.ProductID].length && !toFix(p)" class="packRow">
              <span class="packBtn box" role="button" :title="'Vendre la boîte entière : ' + m(p.SellingPrice)" @click.stop="pos.addToCart(p.ProductID, 'box')">+ boîte <small>{{ m(p.SellingPrice) }}</small></span>
              <span v-for="u in PK[p.ProductID]" :key="u.key" class="packBtn" role="button" :title="'Vendre à la ' + u.name + ' : ' + m(u.price) + ' (' + u.perBox + ' par boîte)'" @click.stop="pos.addToCart(p.ProductID, u.key)">+ {{ u.name }} <small>{{ m(u.price) }}</small></span>
            </div>
          </button>
          <button v-if="visible.length > limit" class="btn secondary" style="grid-column:1/-1" @click="limit += 60">Afficher {{ visible.length - limit }} de plus...</button>
          <div v-if="!visible.length" class="empty" style="grid-column:1/-1"><div class="eIc"><AppIcon name="search" :size="34" /></div>Aucun produit trouvé. Essayez une autre recherche ou catégorie.
            <div v-if="pos.search && off.online" style="display:flex;gap:8px;justify-content:center;margin-top:10px;flex-wrap:wrap">
              <button class="btn primary sm" @click="requestProduct({ ProductName: pos.search })"><AppIcon name="plus" :size="13" />Ajouter « {{ pos.search }} » aux produits demandés</button>
              <button v-if="session.canWrite('products')" class="btn secondary sm" @click="productDraft = { ProductName: pos.search }; productModal = true">Créer la fiche produit</button>
            </div>
          </div>
        </div>
      </div>

      <div class="catBar">
        <button v-for="c in catButtons" :key="c.CategoryName" class="catBtn" :class="{ active: pos.category === c.CategoryName }" @click="pos.category = c.CategoryName; limit = 60">
          <span class="cIc"><AppIcon :name="ICONS[c.Icon] ? c.Icon : 'pill'" :size="22" /></span>{{ c.CategoryName }}
        </button>
      </div>
    </div>

    <!-- ===== panier ===== -->
    <div class="cartPanel" :class="{ mOpen: pos.mobileCartOpen }">
      <div class="cartHead">
        <h3>{{ pos.needsCounter && pos.tableNumber ? 'Comptoir ' + pos.tableNumber : 'Encaissement' }}</h3>
        <div style="display:flex;gap:6px">
          <button class="btn ghost sm" title="Client" @click="customerModal = true"><AppIcon name="user" :size="14" />{{ pos.customerName === 'Client de passage' ? 'Client de passage' : pos.customerName }}</button>
          <button class="btn ghost sm iconOnly mobileOnly" title="Retour aux produits" @click="pos.mobileCartOpen = false"><AppIcon name="x" :size="15" /></button>
        </div>
      </div>
      <div class="cartCtx">
        <div v-if="off.online && pos.needsCounter" class="cntHint">{{ pos.tableNumber ? 'Panier du comptoir ' + pos.tableNumber + ' : il y reste si vous passez à un autre client.' : 'Choisissez un comptoir au-dessus des produits, ou « Vente directe ».' }}</div>
        <select v-else v-model="pos.orderType" aria-label="Type de vente">
          <option v-for="o in orderTypes" :key="o" :value="o">{{ o }}</option>
        </select>
        <select v-if="!off.online && pos.needsCounter" v-model="pos.tableNumber">
          <option value="">Choisir un comptoir...</option>
          <option v-for="t in pos.tables" :key="t.TableID" :value="t.TableNumber" :disabled="t.Status === 'Occupied' && t.CurrentOrderID !== pos.sourceOrderId">
            {{ t.TableNumber }} - {{ t.Area }}{{ t.Status === 'Occupied' && t.CurrentOrderID !== pos.sourceOrderId ? ' (occupé)' : t.Status === 'On Hold' ? ' (réservé)' : '' }}
          </option>
        </select>
      </div>
      <div v-if="pos.sourceOrderId && !pos.tableNumber" class="hint" style="padding:6px 16px 0">Commande reprise : <b>{{ (pos.heldOrders.find((o) => o.OrderID === pos.sourceOrderId) || {}).OrderNo || 'en attente' }}</b></div>
      <div v-if="pos.quoteId" class="hint" style="padding:6px 16px 0">Proforma : <b>{{ pos.quoteId }}</b> (transformée en vente à l'encaissement)</div>
      <div v-if="pos.custOrderId" class="hint" style="padding:6px 16px 0">{{ /^BAV/.test(pos.custOrderId) ? 'Avoir client' : 'Commande client' }} : <b>{{ pos.custOrderId }}</b> (ce qui est déjà payé se déduit avec « Avoir client »)</div>
      <div v-if="pos.shopOrderNo" class="hint" style="padding:6px 16px 0">Boutique en ligne : <b>{{ pos.shopOrderNo }}</b> (prix de la boutique, livraison comprise)</div>
      <div v-if="pos.listedLines.length && !pos.prescriberId && !String(pos.prescriberName || '').trim()" class="rxWarn" role="status">
        <AppIcon name="alert" :size="15" /><span><b>Produit sur liste sans prescripteur</b> : la vente reste possible, le titulaire sera prévenu. Renseignez le prescripteur à l'encaissement si vous l'avez.</span>
      </div>
      <div class="cartCols"><span class="ccArt">Article<button type="button" class="detBtn" title="Afficher le détail en grand" :disabled="!pos.cart.length" @click="detailModal = true"><AppIcon name="expand" :size="12" />Détail</button></span><span style="text-align:center">Qté</span><span style="text-align:right">Montant</span></div>
      <div class="cartItems">
        <div v-if="!pos.cart.length" class="empty"><div class="eIc"><AppIcon name="cart" :size="32" /></div>Panier vide.<br><small>Touchez un produit pour l'ajouter.</small><small v-if="pos.canEditPrice" class="eTip"><AppIcon name="edit" :size="11" /> Le prix d'une ligne se modifie avec son bouton crayon.</small></div>
        <div v-for="c in pos.cart" :key="c.key" class="cartRow" :class="{ kbSel: cartSel === c.key }">
          <button class="del" title="Retirer" @click="pos.removeLine(c.key)"><AppIcon name="trash" :size="15" /></button>
          <div class="cn" :title="c.name">{{ c.name }}<select v-if="(PK[c.productId] || []).length" class="unitSel" :value="c.unit || 'box'" title="Vendre à la boîte, à la plaquette, au sachet…" @click.stop @change="pos.setUnit(c.key, $event.target.value)"><option value="box">boîte · {{ m(boxPrice(c.productId)) }}</option><option v-for="u in PK[c.productId]" :key="u.key" :value="u.key">{{ u.name }} · {{ m(u.price) }}</option></select><span v-else-if="c.unit && c.unit !== 'box'" class="pill lime" style="margin-left:4px">{{ c.unitName }}</span><span v-if="yes(c.prescriptionRequired)" class="tag-rx">Rx</span><span v-if="c.drugList" class="tag-rx" style="background:var(--danger)">Liste {{ c.drugList }}</span>
            <span class="pRow">
              <button v-if="pos.canEditPrice" type="button" class="pBtn" :class="{ on: c.priceEdited }" :aria-label="'Modifier le prix de ' + c.name + ', actuellement ' + m(c.price) + (c.unitName ? ' le ' + c.unitName : ' la boîte')" title="Modifier le prix" @click.stop="editLine(c)"><AppIcon name="edit" :size="11" />{{ m(c.price) }}<span v-if="c.unitName" class="pU">/{{ c.unitName }}</span></button>
              <span v-else class="pBtn off" title="Modification du prix réservée au droit « Modifier les prix »"><AppIcon name="lock" :size="10" />{{ m(c.price) }}</span>
              <template v-if="!c.priceEdited && c.promo">
                <s class="pOld" :title="'Prix normal : ' + m(c.promo.base)"><span class="srOnly">prix normal </span>{{ m(c.promo.base) }}</s>
                <span class="pTag promo" :title="c.promo.name">Promo -{{ c.promo.pct }} %</span>
              </template>
              <template v-if="c.priceEdited">
                <s class="pOld" :title="'Prix catalogue : ' + m(c.listPrice)"><span class="srOnly">prix catalogue </span>{{ m(c.listPrice) }}</s>
                <span class="pTag">Prix modifié</span>
                <button type="button" class="pUndo" :aria-label="'Rétablir le prix catalogue de ' + c.name" title="Rétablir le prix catalogue" @click.stop="pos.resetPrice(c.key)"><AppIcon name="refresh" :size="10" />Rétablir</button>
              </template>
            </span>
            <small v-if="c.priceEdited && c.priceNote" class="edited">Motif : {{ c.priceNote }}</small>
            <small v-if="lotsOfLine(c)" style="color:var(--muted)">{{ lotsOfLine(c) }}</small>
            <small v-if="c.outOfStock" style="color:var(--warn-ink)">Vendu au-delà du stock : stock négatif, régularisé à la saisie du BL</small>
            <small v-if="pos.countingLots[c.productId]" style="color:var(--warn-ink)">⚠ Lot en cours d'inventaire · prévenez {{ pos.countingLots[c.productId].counter }}</small>
            <small v-if="num(c.itemDiscount)">Remise ligne : {{ m(c.itemDiscount) }}</small>
            <small v-if="pos.insurerId && !c.reimbursable" style="color:var(--warn-ink)">Non pris en charge</small></div>
          <div class="qtyCtl">
            <button @click="pos.setQty(c.key, -1)"><AppIcon name="minus" :size="12" /></button>
            <span class="qv">{{ c.qty }}</span>
            <button @click="pos.setQty(c.key, 1)"><AppIcon name="plus" :size="12" /></button>
          </div>
          <button type="button" class="lp" :class="{ edited: c.priceEdited }" :aria-label="'Montant de la ligne ' + m(c.qty * c.price - num(c.itemDiscount)) + ' : modifier le prix ou la remise'" title="Modifier le prix ou faire une remise" @click="editLine(c)">{{ m(c.qty * c.price - num(c.itemDiscount)) }}<AppIcon name="edit" :size="10" class="lpIc" /></button>
        </div>
      </div>
      <div v-if="pos.editedLines.length" class="priceNotice" role="status">
        <AppIcon name="edit" :size="14" />
        <span><b>{{ pos.editedLines.length }} prix modifié{{ pos.editedLines.length > 1 ? 's' : '' }}</b> ·
          tracé{{ pos.editedLines.length > 1 ? 's' : '' }} sur la facture · le propriétaire est prévenu</span>
      </div>
      <div class="cartTotals">
        <div v-if="yes(s.AllowDiscount)" class="tRow">
          <span class="tl">Remise
            <select v-model="pos.discountType"><option value="Percent">%</option><option value="Amount">Montant</option></select></span>
          <input v-model.number="pos.discountValue" type="number" min="0" step="any">
        </div>
        <div v-if="hasDiscount && yes(s.DiscountReasonRequired)" class="tRow"><span class="tl">Motif de la remise *</span>
          <select v-model="pos.discountReason" style="max-width:180px"><option value="">Choisir...</option><option v-for="r in discountReasons" :key="r" :value="r">{{ r }}</option></select></div>
        <div class="tRow"><span class="tl">Sous-total</span><b>{{ m(t.subtotal) }}</b></div>
        <div v-if="t.discount" class="tRow"><span class="tl">Remise appliquée</span><b style="color:var(--danger)">-{{ m(t.discount) }}</b></div>
        <div v-if="yes(s.TaxEnabled)" class="tRow"><span class="tl">{{ String(s.PricesIncludeTax ?? 'YES').toUpperCase() !== 'NO' ? 'dont ' : '' }}{{ s.TaxName || 'Taxe' }} <span class="pill lime">{{ taxLabel }}</span></span><b>{{ m(t.tax) }}</b></div>
        <div v-if="yes(s.ServiceChargeEnabled)" class="tRow"><span class="tl">Frais de livraison</span><input v-model.number="pos.serviceCharge" type="number" min="0" step="any"></div>
        <div class="tRow grand"><span class="tl">Total<button v-if="off.online" type="button" class="btn ghost sm quoteBtn" title="Facture proforma (devis) : aucun stock ne bouge" @click="makeQuote"><AppIcon name="bill" :size="13" />Proforma</button></span><span>{{ m(t.total) }}</span></div>

        <!-- Tiers payant : IPM / assurance / mutuelle -->
        <div v-if="pos.insurers.length" class="tRow tp">
          <span class="tl"><AppIcon name="shield" :size="14" />Tiers payant</span>
          <select :value="pos.insurerId" @change="pos.setInsurer($event.target.value)">
            <option value="">Aucun</option>
            <option v-for="i in pos.insurers" :key="i.InsurerID" :value="i.InsurerID">{{ i.Name }} ({{ i.Type }})</option>
          </select>
        </div>
        <template v-if="pos.insurerId">
          <div class="tRow"><span class="tl">Prise en charge</span><span class="rowFlex" style="gap:4px"><input v-model.number="pos.coverageRate" type="number" min="0" max="100" step="1" style="width:62px"> %</span></div>
          <div class="tRow"><span class="tl">Part assureur</span><b style="color:var(--infoc)">-{{ m(t.insurerShare) }}</b></div>
          <div class="tRow grand"><span class="tl">Part patient</span><span>{{ m(t.patientShare) }}</span></div>
        </template>

        <!-- Montant remis et monnaie, visibles avant la validation -->
        <div class="cashBox cashDuo">
          <label class="cbCell"><span class="tl"><AppIcon name="wallet" :size="13" />Montant encaissé</span>
            <input v-model="pos.received" type="number" min="0" step="any" placeholder="0" class="recv" @focus="$event.target.select()"></label>
          <div class="cbCell changeRow" :class="{ neg: pos.change !== null && pos.change < 0 }">
            <span class="tl">{{ pos.change !== null && pos.change < 0 ? 'Reste à payer' : 'Monnaie à rendre' }}</span>
            <b>{{ pos.change === null ? '-' : m(Math.abs(pos.change)) }}</b>
          </div>
        </div>
      </div>
      <div class="cartBtns">
        <div class="btnLine">
          <button class="btn danger" title="Annuler la commande (touche Alt seule)" @click="cancelOrder"><AppIcon name="x" :size="15" />Annuler</button>
          <button v-if="!pos.cart.length && pos.heldCount" class="btn secondary" title="Reprendre une vente en attente" @click="heldModal = true"><AppIcon name="hold" :size="15" />En attente<span class="pill" style="margin-left:4px">{{ pos.heldCount }}</span></button>
          <button v-else class="btn secondary" title="Mettre en attente (touche Alt Gr seule)" @click="holdOrder"><AppIcon name="pause" :size="15" />{{ session.permissions.canCash === false ? 'Envoyer à la caisse' : 'En attente' }}</button>
          <template v-if="session.permissions.canCash !== false">
            <button v-if="needShift" class="payBtn openShiftBtn" title="Aucune caisse ouverte dans la pharmacie : ouvrez-la pour encaisser" @click="shiftOpen = { resumePay: pos.cart.length > 0 }"><AppIcon name="play" :size="17" /><span class="pbTxt"><b>Ouvrir</b><small>une caisse</small></span></button>
            <button v-else class="payBtn" title="Valider et encaisser (touche Ctrl seule, Ctrl à nouveau pour valider ; F4)" @click="openPay"><AppIcon name="check" :size="17" /><span class="pbTxt"><b>Valider</b><small>{{ m(t.patientShare) }}</small></span></button>
          </template>
        </div>
        <div v-if="session.permissions.canCash === false" class="fHint" style="text-align:center;margin:4px 0 0">Vous préparez le panier, un vendeur l'encaisse.</div>
      </div>
    </div>
  </div>

  <ProductModal v-if="productModal" :product="productDraft" @close="productModal = false; productDraft = null" @saved="onProductSaved" />
  <PhoneScannerModal v-if="phoneModal" @close="phoneModal = false" />
  <HeldOrdersModal v-if="heldModal" @close="heldModal = false" />
  <CustomerPickModal v-if="customerModal" @close="customerModal = false" />
  <PayModal v-if="payModal" ref="payEl" @close="payModal = false" @paid="onPaid" @open-shift="payModal = false; shiftOpen = { resumePay: true }" @hold="payModal = false; holdOrder()" @quote="payModal = false; makeQuote()" />
  <BillSuccessModal v-if="lastSale" :sale="lastSale" @close="lastSale = null" />
  <QuotePreviewModal v-if="quotePreview" :quote="quotePreview" from-pos @close="quotePreview = null" @clear="quotePreview = null; pos.resetCart()" />
  <ShiftOpenModal v-if="shiftOpen" @close="shiftOpen = null" @opened="onShiftOpened" />
  <ShiftCloseModal v-if="shiftClose" :shift="shiftClose" @close="shiftClose = null" @closed="onShiftClosed" @bl="(sid) => { shiftClose = null; endModal = { sessionId: sid, tab: 'bl' }; }" />
  <SessionEndModal v-if="endModal" :session-id="endModal.sessionId" :initial-tab="endModal.tab" @close="onEndClosed" />
  <ShiftSummaryModal v-if="shiftSummary" :id="shiftSummary" @close="shiftSummary = null" />
  <SubstitutesModal v-if="subsFor" :product="subsFor" :list="subsList" @close="subsFor = null" @add="addSub" @request="requestProduct(subsFor); subsFor = null" />
  <ReserveModal v-if="reserveFor" :product="reserveFor" @close="reserveFor = null" />
  <StockControlModal v-if="ctlModal" @close="ctlModal = false" />
  <CartDetailModal v-if="detailModal" :can-cash="session.permissions.canCash !== false && !needShift" @close="detailModal = false" @pay="detailModal = false; openPay()" @edit-line="editLine" />
  <CameraScanModal v-if="camModal" @close="camModal = false" @code="onCamCode" />
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount, watch, shallowRef, markRaw, toRaw } from 'vue';
import AppIcon from '../components/AppIcon.vue';
import ProductImage from '../components/ProductImage.vue';
import ProductModal from '../components/ProductModal.vue';
import HeldOrdersModal from '../components/pos/HeldOrdersModal.vue';
import CustomerPickModal from '../components/pos/CustomerPickModal.vue';
import PayModal from '../components/pos/PayModal.vue';
import BillSuccessModal from '../components/pos/BillSuccessModal.vue';
import QuotePreviewModal from '../components/QuotePreviewModal.vue';
import PhoneScannerModal from '../components/pos/PhoneScannerModal.vue';
import PosDayBar from '../components/pos/PosDayBar.vue';
import CounterBar from '../components/pos/CounterBar.vue';
import ShiftOpenModal from '../components/shifts/ShiftOpenModal.vue';
import ShiftCloseModal from '../components/shifts/ShiftCloseModal.vue';
import ShiftSummaryModal from '../components/shifts/ShiftSummaryModal.vue';
import SubstitutesModal from '../components/pos/SubstitutesModal.vue';
import ReserveModal from '../components/pos/ReserveModal.vue';
import StockControlModal from '../components/pos/StockControlModal.vue';
import SessionEndModal from '../components/pos/SessionEndModal.vue';
import CartDetailModal from '../components/pos/CartDetailModal.vue';
import CameraScanModal from '../components/pos/CameraScanModal.vue';
import { buildDciIndex, substituteCount, substitutesOf } from '../utils/substitutes.js';
import { useScanner } from '../stores/scanner.js';
import { ICONS } from '../utils/icons.js';
import { usePos } from '../stores/pos.js';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api, java } from '../api.js';
import { useOffline } from '../stores/offline.js';
import { fold, searchWords, matchesAll } from '../utils/search.js';
import { packLevels, unitInfo, describeStock, stockLabel } from '../utils/packaging.js';
import { money, num, yes, fmtNum, fmtDate, daysUntil, r2, COUNTER_ORDER_TYPE } from '../utils/format.js';

const pos = usePos();
const session = useSession();
const ui = useUi();
const s = computed(() => session.settings || {});
const m = (v) => money(v, s.value);
const t = computed(() => pos.totals);
const searchEl = ref(null);
const gridEl = ref(null);
const hi = ref(-1); // article surligné au clavier dans la grille (-1 : aucun)
const cartSel = ref(''); // ligne du panier choisie avec Page↑ / Page↓ (Suppr la retire)
const kbHelp = ref(false);
const limit = ref(60);
const productModal = ref(false);
const heldModal = ref(false);
const customerModal = ref(false);
const payModal = ref(false);
const lastSale = ref(null);
const phoneModal = ref(false);
const quotePreview = ref(null);
const productDraft = ref(null);
const dayBar = ref(null);
const shiftOpen = ref(null); // { resumePay } : ouverture demandée depuis l'encaissement -> on y revient ensuite
const shiftClose = ref(null); // session figée au clic : la fenêtre reste montée quand pos.openShift passe à null
const shiftSummary = ref(null);
const payEl = ref(null);
const subsFor = ref(null);
const subsList = ref([]);
const reserveFor = ref(null);
const ctlModal = ref(false);
/** Fin de caisse (commande des ventes, BL de la caisse) : { sessionId, tab, summary } ; summary = résumé à afficher ensuite. */
const endModal = ref(null);
const detailModal = ref(false);
const camModal = ref(false);
// aucune caisse ouverte : le bouton « Ouvrir une caisse » remplace « Valider » (hors ligne, la vente reste possible)
const needShift = computed(() => !pos.openShift && session.canWrite('shifts'));
const perms = computed(() => (session.permissions && session.permissions.javaPermissions) || []);
const hasPerm = (...k) => session.isAdmin || k.some((x) => perms.value.includes(x));
const canControl = computed(() => hasPerm('pos:sell', 'inventory:count', 'stock:adjust'));
const canEnd = computed(() => hasPerm('pos:sell', 'purchase:manage'));
const owner = computed(() => session.isAdmin || (session.user && session.user.role === 'Manager'));
const dayRefresh = () => setTimeout(() => dayBar.value && dayBar.value.refresh(true), 800);
function onShiftOpened() {
  const resume = shiftOpen.value && shiftOpen.value.resumePay;
  shiftOpen.value = null;
  dayRefresh();
  if (resume && pos.cart.length) payModal.value = true;
}
async function onShiftClosed(id, uuid) {
  shiftClose.value = null;
  dayRefresh();
  // après la clôture : proposer de commander les produits vendus pendant la caisse (bon de commande préparé)
  if (uuid && canEnd.value && off.online) {
    const go = await ui.ask({ title: 'Commander les produits vendus ?', icon: 'cart',
      message: 'Un bon de commande peut être préparé avec les boîtes vendues pendant cette caisse, chez leur dernier fournisseur (stock maximum respecté, déjà commandé déduit).',
      buttons: [{ label: 'Plus tard', value: false, cls: 'secondary' }, { label: 'Préparer la commande', value: true, cls: 'primary' }] });
    if (go) { endModal.value = { sessionId: uuid, tab: 'restock', summary: owner.value ? id : null }; return; }
  }
  if (owner.value) shiftSummary.value = id;
}
function onEndClosed() {
  const s = endModal.value && endModal.value.summary;
  endModal.value = null;
  if (s) shiftSummary.value = s;
}
const scanner = useScanner();
const off = useOffline();
const toFix = (p) => num(p.SellingPrice) <= 0 && !(p.ProductType === 'Service' || p.ProductType === 'Prestation');
// conditionnements vendables au détail (plaquette, sachet, comprimé...) de chaque produit
const boxPrice = (id) => { const p = pos.product(id); return p ? Number(p.SellingPrice) || 0 : 0; };
const PK = computed(() => Object.fromEntries(pos.products.map((p) => [p.ProductID, packLevels(p).map((l, i) => unitInfo(p, 'L' + (i + 1)))])));
/** Badge de stock : boîtes entières, « + » si une boîte est ouverte (détail au survol). */
function stockShort(p) {
  const v = num(p.CurrentStock);
  if (!packLevels(p).length || Math.abs(v - Math.round(v)) < 1e-6) return fmtNum(v);
  return Math.floor(v + 1e-6) + '+';
}
const hasDiscount = computed(() => num(pos.discountValue) > 0 || pos.cart.some((c) => num(c.itemDiscount) > 0));
const discountReasons = computed(() => session.listOpts('Discount Reason', ['Fidélité', 'Personnel', 'Geste commercial', 'Produit abîmé', 'Accord du propriétaire']));
function needReason() {
  if (hasDiscount.value && yes(s.value.DiscountReasonRequired) && !pos.discountReason) { ui.toast('Choisissez le motif de la remise.', true); return true; }
  return false;
}
async function makeQuote() {
  if (!pos.cart.length) { ui.toast('Le panier est vide.', true); return; }
  if (needReason()) return;
  const r = await ui.run('Création de la proforma...', () => api.post('/quotes', pos.payload()));
  if (!r) return;
  quotePreview.value = r.quote;
}
// produit inconnu scanné par le téléphone : fiche pré-remplie avec le code-barres
function newFromCode(code) { productDraft.value = { Barcode: code }; productModal.value = true; scanner.dismissUnknown(code); }

onMounted(async () => {
  if (!pos.loaded) { try { await pos.load(); } catch (e) { ui.error(e); } }
  document.addEventListener('keydown', onKey, true);
  document.addEventListener('keyup', onKeyUp, true);
  window.addEventListener('blur', onBlur);
});
onBeforeUnmount(() => {
  document.removeEventListener('keydown', onKey, true);
  document.removeEventListener('keyup', onKeyUp, true);
  window.removeEventListener('blur', onBlur);
});
/*
 * Recherche rapide : chaque article a son texte de recherche calculé une fois par chargement du catalogue (minuscules,
 * sans accents, nom + DCI + code + code-barres + laboratoire...), hors réactivité. Une frappe ne parcourt plus que des
 * chaînes simples (quelques ms pour 7 000 articles) au lieu de relire chaque champ de chaque article. La saisie est
 * prise en compte après une courte pause (120 ms) ; Entrée (code-barres) agit tout de suite.
 */
const SEARCH_FIELDS = ['ProductName', 'DCI', 'ProductCode', 'Barcode', 'Brand', 'Category', 'SubCategory', 'SizeVolume'];
const searchIndex = shallowRef([]);
let codeIndex = new Map();
watch([() => pos.products, () => pos.products.length], () => {
  const codes = new Map();
  searchIndex.value = markRaw(pos.products.map((p) => {
    const r = toRaw(p);
    [r.Barcode, r.ProductCode].forEach((c) => { const k = String(c || '').trim().toLowerCase(); if (k && !codes.has(k)) codes.set(k, p); });
    return { p, cat: r.Category, hay: fold(SEARCH_FIELDS.map((k) => r[k] || '').join(' ')) };
  }));
  codeIndex = codes;
}, { immediate: true });
const query = ref(String(pos.search || '').trim());
let queryTimer = null;
watch(() => pos.search, (v) => {
  limit.value = 60;
  clearTimeout(queryTimer);
  const q = String(v || '').trim();
  if (!q) { query.value = ''; return; }
  queryTimer = setTimeout(() => { query.value = q; }, 120);
});
onBeforeUnmount(() => clearTimeout(queryTimer));

// les comptoirs se choisissent dans leur barre (CounterBar) ; hors ligne, dans la liste comme avant
const orderTypes = computed(() => session.listOpts('Order Type', ['Vente directe', 'Comptoir', 'Livraison', 'Retrait']).filter((o) => !off.online || o !== COUNTER_ORDER_TYPE));
const catButtons = computed(() => [{ CategoryName: 'Tous', Icon: 'layers' }, ...pos.categories]);
const visible = computed(() => {
  // recherche mot par mot, dans n'importe quel ordre et sans accents (« aclav 1g » trouve « ACLAV SACHET 1G/125MG »)
  const words = searchWords(query.value);
  const cat = pos.category;
  const out = [];
  for (const x of searchIndex.value) {
    if (cat !== 'Tous' && x.cat !== cat) continue;
    if (words.length && !matchesAll(x.hay, words)) continue;
    out.push(x.p);
  }
  // articles en stock d'abord : le catalogue de base compte des milliers d'articles jamais reçus
  const inStock = (p) => num(toRaw(p).CurrentStock) > 0;
  return out.sort((a, b) => inStock(b) - inStock(a));
});
const shownProducts = computed(() => visible.value.slice(0, limit.value));
const taxLabel = computed(() => {
  const rates = [...new Set(pos.cart.map((c) => (c.taxRate === null || c.taxRate === undefined || c.taxRate === '' ? num(s.value.DefaultTaxRate) : num(c.taxRate))))];
  return rates.length > 1 ? 'taux mixtes' : (rates.length ? rates[0] : num(s.value.DefaultTaxRate)) + ' %';
});

const isOut = (p) => yes(p.StockTracking) && num(p.CurrentStock) <= 0 && !yes(s.value.AllowNegativeStock);
/** Répartit les boîtes du panier sur les lots dans l'ordre FEFO (péremption la plus proche d'abord). */
function allocate(p) {
  let need = pos.qtyInCart[p.ProductID] || 0;
  return (p.Lots || []).map((l) => {
    const take = Math.min(num(l.Qty), need);
    need = Math.round((need - take) * 10000) / 10000;
    return { ...l, take, rest: Math.round((num(l.Qty) - take) * 10000) / 10000 };
  });
}
function fefo(p) {
  if (!yes(p.StockTracking) || !(p.Lots || []).length) return null;
  const lots = allocate(p);
  const i = lots.findIndex((l) => l.rest > 0.00001);
  if (i === -1) return { lotNo: '', exp: 'tout est dans le panier', rest: 0, more: 0, cls: 'out', title: '' };
  const l = lots[i];
  const d = daysUntil(l.ExpiryDate);
  return { lotNo: l.LotNo || 'sans n°', exp: l.ExpiryDate ? l.ExpiryDate.slice(5, 7) + '/' + l.ExpiryDate.slice(2, 4) : '', rest: l.rest, restTxt: packLevels(p).length ? describeStock(p, l.rest) : fmtNum(l.rest), more: lots.length - i - 1, cls: d !== null && d <= 90 ? 'near' : '',
    title: 'Lots dans l\'ordre FEFO :\n' + lots.slice(i).map((x) => `${x.ExpiryDate ? 'Exp. ' + x.ExpiryDate : 'sans date'} · reste ${packLevels(p).length ? describeStock(p, x.rest) : fmtNum(x.rest)}`).join('\n') };
}
// lot FEFO des seuls articles affichés (pas des milliers du catalogue) : recalculé au changement de panier ou d'affichage
const F = computed(() => Object.fromEntries(shownProducts.value.map((p) => [p.ProductID, fefo(p)])));
/** Ligne du panier : lots pris (FEFO) et ce qui reste dans le lot en cours. */
function lotsOfLine(c) {
  const p = pos.product(c.productId);
  if (!p || !(p.Lots || []).length) return '';
  const lots = allocate(p).filter((l) => l.take > 0);
  if (!lots.length) return '';
  const last = lots[lots.length - 1];
  const fx = (v) => (packLevels(p).length ? describeStock(p, v) : fmtNum(v));
  const ex = (l) => (l.ExpiryDate ? 'exp. ' + l.ExpiryDate.slice(5, 7) + '/' + l.ExpiryDate.slice(2, 4) : 'sans date');
  return 'FEFO : ' + lots.map((l) => `${ex(l)} ×${fx(l.take)}`).join(', ') + ` · reste ${fx(last.rest)}`;
}
function expiry(p) {
  const d = daysUntil(p.ExpiryDate);
  if (d === null) return null;
  if (d < 0) return { cls: 'exp', txt: 'PÉRIMÉ' };
  if (d <= num(s.value.NearExpiryDays || 90)) return { cls: 'near', txt: 'Exp. ' + d + ' j' };
  return null;
}

/* ----- clavier dans la recherche : flèches pour parcourir la grille, Entrée pour ajouter l'article surligné ----- */
watch([query, () => pos.category], () => { hi.value = -1; });
function gridCols() {
  const cards = gridEl.value ? gridEl.value.querySelectorAll('.prodCard') : [];
  if (cards.length < 2) return 1;
  const top = cards[0].offsetTop;
  let n = 0;
  for (const c of cards) { if (c.offsetTop !== top) break; n++; }
  return Math.max(1, n);
}
function setHi(i) {
  hi.value = i;
  if (i < 0) return;
  // fin de la page affichée : on charge la suite
  if (i >= shownProducts.value.length - 1 && visible.value.length > limit.value) limit.value += 60;
  requestAnimationFrame(() => { const el = gridEl.value && gridEl.value.querySelector('[data-i="' + i + '"]'); if (el) el.scrollIntoView({ block: 'nearest' }); });
}
function onSearchKey(e) {
  const n = shownProducts.value.length;
  const k = e.key;
  if (k === 'Enter') {
    e.preventDefault();
    if (hi.value >= 0 && hi.value < n) { const p = shownProducts.value[hi.value]; cardClick(p); pos.search = ''; hi.value = -1; return; }
    barcodeHit(); return;
  }
  if (k === 'Escape') { if (hi.value >= 0) hi.value = -1; else if (pos.search) pos.search = ''; else return; e.preventDefault(); return; }
  if (!n || e.ctrlKey || e.altKey || e.metaKey || e.shiftKey) return;
  const cols = gridCols();
  if (k === 'ArrowDown') { e.preventDefault(); setHi(hi.value < 0 ? 0 : Math.min(n - 1, hi.value + cols)); }
  else if (k === 'ArrowUp') { if (hi.value < 0) return; e.preventDefault(); setHi(hi.value - cols < 0 ? -1 : hi.value - cols); }
  else if (k === 'ArrowRight' && hi.value >= 0) { e.preventDefault(); setHi(Math.min(n - 1, hi.value + 1)); }
  else if (k === 'ArrowLeft' && hi.value >= 0) { e.preventDefault(); setHi(hi.value - 1); }
}
/** Suppr / F8 : retire la ligne choisie (Page↑ / Page↓), sinon la dernière ligne du panier. */
function removeSelLine() {
  const cart = pos.cart;
  if (!cart.length) return;
  const i = Math.max(0, cart.findIndex((c) => c.key === cartSel.value));
  const line = cart.findIndex((c) => c.key === cartSel.value) >= 0 ? cart[i] : cart[cart.length - 1];
  const at = cart.indexOf(line);
  pos.removeLine(line.key);
  const rest = pos.cart;
  cartSel.value = cartSel.value && rest.length ? rest[Math.min(at, rest.length - 1)].key : '';
  ui.toast('« ' + line.name + ' » retiré du panier.');
}
function moveCartSel(d) {
  const cart = pos.cart;
  if (!cart.length) return;
  const cur = cart.findIndex((c) => c.key === cartSel.value);
  const i = cur < 0 ? (d > 0 ? 0 : cart.length - 1) : Math.min(cart.length - 1, Math.max(0, cur + d));
  cartSel.value = cart[i].key;
  requestAnimationFrame(() => { const el = document.querySelector('.cartRow.kbSel'); if (el) el.scrollIntoView({ block: 'nearest' }); });
}

function barcodeHit() {
  const q = String(pos.search || '').trim().toLowerCase();
  if (!q) return;
  // Entrée : pas d'attente de la pause de saisie
  clearTimeout(queryTimer);
  query.value = String(pos.search || '').trim();
  const hit = codeIndex.get(q);
  if (hit) { pos.addToCart(hit.ProductID); pos.search = ''; searchEl.value && searchEl.value.focus(); }
  else if (visible.value.length === 1) { pos.addToCart(visible.value[0].ProductID); pos.search = ''; }
}

/** Caméra : le code lu passe par le même chemin que le lecteur de codes-barres. */
function onCamCode(code) {
  camModal.value = false;
  pos.search = code;
  barcodeHit();
  if (pos.search) ui.toast('Aucun produit avec le code ' + code + ' : vérifiez la fiche ou cherchez par le nom.', true);
}

/* recherche vocale (Chrome, Edge, Safari) : la phrase dictée remplit la recherche */
const SR = typeof window !== 'undefined' ? (window.SpeechRecognition || window.webkitSpeechRecognition) : null;
const voiceOk = !!SR;
const listening = ref(false);
let rec = null;
function voice() {
  if (listening.value && rec) { rec.stop(); return; }
  try {
    rec = new SR();
    rec.lang = 'fr-FR';
    rec.interimResults = true;
    rec.maxAlternatives = 1;
    rec.onresult = (e) => {
      const txt = Array.from(e.results).map((r) => r[0].transcript).join(' ').trim();
      pos.search = txt.replace(/[.,;!?]+$/, '');
    };
    rec.onerror = (e) => { if (e.error === 'not-allowed') ui.toast('Micro refusé : autorisez le micro dans le navigateur.', true); };
    rec.onend = () => { listening.value = false; rec = null; searchEl.value && searchEl.value.focus(); };
    listening.value = true;
    rec.start();
  } catch (e) { listening.value = false; ui.toast('Recherche vocale indisponible sur ce navigateur.', true); }
}
onBeforeUnmount(() => { if (rec) rec.abort(); });


// valeurs proposées par défaut (pour aller vite) : erreur de prix catalogue, corrigée sur la fiche article
const PRICE_REASONS = ['Erreur de prix catalogue', 'Prix étiquette', 'Prix négocié', 'Geste commercial', 'Alignement sur la concurrence'];
const SCOPE_SALE = 'Cette vente seulement';
const SCOPE_CATALOG = 'Cette vente et la fiche article (nouveau prix catalogue)';

/**
 * Modifier le prix d'une ligne (et/ou sa remise). Réservé au droit « Modifier les prix » : le prix modifié vaut pour
 * cette vente, le prix catalogue reste sur la ligne, le motif est tracé et le propriétaire est prévenu. Par défaut, le
 * nouveau prix est enregistré sur la fiche article (historique des prix ; le titulaire est prévenu aussi).
 */
async function editLine(c) {
  const unitLabel = c.unitName || 'boîte';
  const p = pos.product(c.productId) || {};
  const pk = unitInfo(p, c.unit || 'box');
  const cost = pk && num(p.PurchasePrice) > 0 ? Math.round(num(p.PurchasePrice) / (pk.perBox || 1)) : 0;
  const fields = [];
  if (pos.canEditPrice) {
    fields.push({ key: 'price', label: 'Prix unitaire (' + unitLabel + ')', type: 'number', value: c.price,
      hint: 'Prix catalogue : ' + m(c.listPrice) + (cost ? ' · prix d\'achat : ' + m(cost) : '') + ' · le propriétaire est prévenu de chaque prix modifié' });
    fields.push({ key: 'note', label: 'Motif du prix modifié', value: c.priceNote || PRICE_REASONS[0], options: PRICE_REASONS, placeholder: 'Ex. prix étiquette' });
    if (off.online && (!c.unit || c.unit === 'box' || c.unit === 'L1')) fields.push({ key: 'scope', label: 'Appliquer à', type: 'select', value: SCOPE_CATALOG, options: [SCOPE_CATALOG, SCOPE_SALE] });
  }
  if (yes(s.value.AllowDiscount)) fields.push({ key: 'disc', label: 'Remise sur la ligne (montant)', type: 'number', value: c.itemDiscount || 0 });
  if (!fields.length) { ui.toast('Modification du prix réservée au droit « Modifier les prix » ; remises non autorisées.', true); return; }
  const why = pos.canEditPrice ? '' : ' · modification du prix réservée au droit « Modifier les prix »';
  const intro = 'Quantité ' + fmtNum(c.qty) + ' ' + unitLabel + (c.qty > 1 ? 's' : '') + why;
  let f = null;
  let warn = '';
  // la fenêtre se rouvre avec la saisie conservée tant que le prix ou le motif manque
  for (;;) {
    f = await ui.form({ title: c.name, icon: 'edit', okLabel: 'Appliquer', fields, message: warn ? intro + '<br><b style="color:var(--danger)">' + warn + '</b>' : intro });
    if (!f) return;
    fields.forEach((x) => { if (f[x.key] !== undefined) x.value = f[x.key]; });
    warn = '';
    if (f.price !== undefined && String(f.price).trim() !== '') {
      if (Number.isNaN(Number(f.price)) || Number(f.price) < 0) warn = 'Prix invalide.';
      else if (Math.abs(Math.round(num(f.price)) - num(c.listPrice)) > 0.001 && !String(f.note || '').trim()) warn = 'Indiquez le motif du prix modifié : il figure sur la facture et au tableau de bord.';
    }
    if (!warn) break;
  }
  if (f.price !== undefined && String(f.price).trim() !== '') {
    const np = Math.round(num(f.price));
    const note = String(f.note || '').trim();
    if (Math.abs(np - num(c.listPrice)) > 0.001) {
      if (cost && np < cost && !(await ui.confirm('Prix sous le prix d\'achat', 'Le prix saisi (<b>' + m(np) + '</b>) est inférieur au prix d\'achat (<b>' + m(cost) + '</b>). Vendre à perte ?', 'Oui, appliquer'))) return;
      if (f.scope === SCOPE_CATALOG) {
        const r = await ui.run('Nouveau prix de l\'article...', () => api.put('/products/' + encodeURIComponent(c.productId) + '/sale-price', { price: np, unit: c.unit || 'box', reason: note }));
        if (!r) return;
        pos.applyCatalogPrice(c.productId, c.unit || 'box', np);
        ui.toast('Nouveau prix catalogue de ' + c.name + ' : ' + m(np) + '.');
      } else {
        pos.setPrice(c.key, np, note);
      }
    } else {
      pos.setPrice(c.key, np, '');
    }
  }
  if (f.disc !== undefined) {
    const n = r2(f.disc);
    if (n < 0 || n > c.qty * c.price) { ui.toast('Remise invalide.', true); return; }
    c.itemDiscount = n;
  }
}

async function cancelOrder() {
  const leave = () => { pos.resetCart(); if (pos.needsCounter) pos.orderType = pos.defaultType(); };
  if (!pos.cart.length && !pos.sourceOrderId) { leave(); return; }
  const msg = pos.sourceOrderId ? `Annuler la commande reprise ${pos.tableNumber ? 'du comptoir <b>' + pos.tableNumber + '</b>' : ''} et vider le panier ?` : 'Retirer tous les articles du panier ?';
  if (!(await ui.confirm('Annuler la commande', msg, 'Oui, annuler', true))) return;
  if (pos.sourceOrderId) {
    const reasons = session.listOpts('Void Reason', ['Client a renoncé']);
    const reason = await ui.prompt('Motif d\'annulation', 'Motif', reasons[0], { options: reasons });
    if (reason === null) return;
    const ok = await ui.run('Annulation...', async () => {
      const r = await api.post('/orders/' + encodeURIComponent(pos.sourceOrderId) + '/cancel', { reason });
      pos.heldOrders = r.heldOrders;
      return true;
    });
    if (!ok) return;
    pos.invalidate();
    ui.toast('Commande annulée.');
  }
  leave();
  if (!pos.loaded) await pos.load();
}

async function holdOrder() {
  if (!pos.cart.length) { ui.toast('Le panier est vide.', true); return; }
  if (pos.needsCounter && !pos.tableNumber) { ui.toast('Choisissez un comptoir pour ce type de commande.', true); return; }
  if (needReason()) return;
  // Correction : on peut désormais renoncer (l'ancienne version mettait en attente même sur « Annuler »)
  const choice = await ui.ask({
    title: 'Mettre en attente', icon: 'hold',
    message: 'Enregistrer cette commande' + (pos.needsCounter ? ` sur le comptoir <b>${pos.tableNumber}</b>` : '') + ' ?<br>Vous pouvez aussi envoyer un ticket à la file de dispensation.',
    buttons: [{ label: 'Retour', value: null, cls: 'ghost' }, { label: 'En attente', value: 'hold', cls: 'secondary' }, { label: 'En attente + ticket', value: 'kot', cls: 'primary' }]
  });
  if (!choice) return;
  await ui.run('Enregistrement...', async () => {
    const r = await api.post('/orders/hold', pos.payload({ sendKot: choice === 'kot', orderId: pos.sourceOrderId }));
    pos.heldOrders = r.heldOrders;
    ui.toast(`Commande ${r.orderId} enregistrée${r.kotNumbers.length ? ' | Ticket : ' + r.kotNumbers.join(', ') : ''}.`);
    pos.resetCart();
    if (pos.needsCounter) pos.orderType = pos.defaultType();
    await pos.load(true);
  });
}

function openPay() {
  if (!pos.cart.length) { ui.toast('Le panier est vide.', true); return; }
  if (needReason()) return;
  if (pos.needsCounter && !pos.tableNumber) { ui.toast('Choisissez un comptoir pour ce type de commande.', true); return; }
  payModal.value = true;
}

function onPaid(r) {
  payModal.value = false;
  pos.applySale(r.items);
  if (pos.sourceOrderId) pos.heldOrders = pos.heldOrders.filter((o) => o.OrderID !== pos.sourceOrderId);
  const wasCounter = !!pos.sourceOrderId;
  pos.resetCart();
  // client du comptoir servi : on revient à la vente directe, les autres comptoirs gardent leur panier
  if (pos.needsCounter) pos.orderType = pos.defaultType();
  if (wasCounter) pos.load(true).catch(() => {});
  lastSale.value = r;
  dayRefresh();
}

async function onProductSaved() {
  productModal.value = false;
  productDraft.value = null;
  await ui.run('Actualisation...', () => pos.load(true));
}

/* ---------- équivalents (même DCI), produits demandés, réserve ---------- */
const dciIdx = shallowRef(new Map());
watch([() => pos.products, () => pos.products.length], () => { dciIdx.value = markRaw(buildDciIndex(pos.products.map((p) => toRaw(p)))); }, { immediate: true });
const subN = (p) => substituteCount(p, dciIdx.value);
const isOutStock = (p) => yes(p.StockTracking) && num(p.CurrentStock) <= 0;
function openSubs(p) { subsList.value = substitutesOf(pos.product(p.ProductID) || p, dciIdx.value).map((x) => ({ ...x, p: pos.product(x.p.ProductID) || x.p })); subsFor.value = p; }
/** Clic sur une carte épuisée qui a des équivalents en stock : on les propose au lieu d'un refus. */
function cardClick(p) {
  if (isOut(p) && subN(p)) {
    const list = substitutesOf(p, dciIdx.value);
    if (list.some((x) => x.inStock)) { openSubs(p); return; }
  }
  pos.addToCart(p.ProductID);
}
function addSub(id) { pos.addToCart(id); subsFor.value = null; }
async function requestProduct(p) {
  const name = String(p.ProductName || '').trim();
  if (!name) return;
  const r = await ui.run('Enregistrement de la demande...', () => java.post('/product-requests', { productId: p.ProductID || null, productName: name, qty: 1 }));
  if (r) { ui.toast('« ' + name + ' » noté dans les produits demandés' + (r.qty > 1 ? ' (' + r.qty + ' demandes)' : '') + '.'); if (!p.ProductID) pos.search = ''; }
}
const canReserve = (p) => off.online && yes(p.StockTracking) && hasPerm('stock:adjust', 'stock:decondition', 'inventory:count', 'pos:sell') && (num(p.Reserve) > 0 || num(p.CurrentStock) >= 1);
function stockShortQty(p, v) {
  v = num(v);
  if (!packLevels(p).length || Math.abs(v - Math.round(v)) < 1e-6) return fmtNum(Math.round(v * 100) / 100);
  return Math.floor(v + 1e-6) + '+';
}

/*
 * Raccourcis de la caisse (touche seule, appuyée puis relâchée sans autre touche) :
 *   Ctrl = encaisser, Ctrl à nouveau = valider le paiement ; Alt = annuler (ou fermer l'encaissement) ;
 *   Alt Gr = mettre en attente ; « + », F2 ou « / » = aller à la recherche produits ; F4 = encaisser.
 * Alt Gr arrive sous Windows comme Ctrl + Alt quasi simultanés (ou AltGraph / AltRight) : il est reconnu à part.
 */
let mod = null;
const isMod = (k) => k === 'Control' || k === 'Alt' || k === 'AltGraph';
const modalsOpen = () => (window.__modalStack || []).length > 0 || !!ui.dialog;
function toSearch() {
  if (modalsOpen()) return;
  const i = searchEl.value;
  if (i) { i.focus(); i.select(); }
}
const onKey = (e) => {
  const tag = (e.target && e.target.tagName) || '';
  const typing = /INPUT|TEXTAREA|SELECT/.test(tag) || (e.target && e.target.isContentEditable);
  if (e.key === 'F4' && pos.cart.length && !modalsOpen()) { e.preventDefault(); openPay(); return; }
  // Suppr (champ de recherche vide ou hors d'un champ) ou F8 : retirer une ligne du panier
  if ((e.key === 'Delete' || e.key === 'F8') && pos.cart.length && !modalsOpen() && !e.ctrlKey && !e.altKey) {
    const inSearch = e.target === searchEl.value;
    if (e.key === 'F8' || !typing || (inSearch && !String(pos.search || '').length)) { e.preventDefault(); if (mod) mod.clean = false; removeSelLine(); return; }
  }
  if ((e.key === 'PageUp' || e.key === 'PageDown') && pos.cart.length && !modalsOpen() && (!typing || e.target === searchEl.value)) {
    e.preventDefault(); if (mod) mod.clean = false; moveCartSel(e.key === 'PageDown' ? 1 : -1); return;
  }
  if (e.key === 'F2' || ((e.key === '/' || e.key === '+') && !typing && !e.ctrlKey && !e.metaKey && !e.altKey)) {
    if (modalsOpen()) return;
    e.preventDefault(); toSearch(); return;
  }
  if (!isMod(e.key)) { if (mod) mod.clean = false; return; }
  if (e.key !== 'Control') e.preventDefault(); // Alt seul ouvrirait le menu du navigateur
  if (e.repeat) { if (mod) mod.clean = false; return; }
  if (!mod) mod = { key: e.key, t: Date.now(), clean: true, altgr: e.key === 'AltGraph' || e.code === 'AltRight' };
  else if (e.key === 'AltGraph' || e.code === 'AltRight' || (e.key === 'Alt' && mod.key === 'Control' && Date.now() - mod.t < 60)) mod.altgr = true;
  else mod.clean = false;
};
const onKeyUp = (e) => {
  if (!isMod(e.key)) return;
  if (e.key !== 'Control') e.preventDefault();
  const m0 = mod; mod = null;
  if (!m0 || !m0.clean || Date.now() - m0.t > 900) return;
  const pay = payModal.value;
  // une autre fenêtre ouverte (ou une boîte de dialogue) : les raccourcis ne s'appliquent pas
  const stack = (window.__modalStack || []).length;
  if (ui.dialog || (stack && !(pay && stack === 1))) return;
  if (m0.altgr) { if (pos.cart.length && !pay) holdOrder(); return; }
  if (m0.key === 'Control') {
    if (pay) { if (payEl.value && !payEl.value.busy) payEl.value.confirm(); }
    else if (pos.cart.length && session.permissions.canCash !== false) openPay();
  } else if (m0.key === 'Alt') {
    if (pay) payModal.value = false;
    else if (pos.cart.length || pos.sourceOrderId) cancelOrder();
  }
};
const onBlur = () => { mod = null; };
</script>

<style scoped>
.cntHint { font-size: 12px; color: var(--muted); padding: 4px 0; }
/* prix d'une ligne : bouton visible (crayon), prix catalogue barré, badge et retour au prix catalogue */
.pRow { display: flex; flex-wrap: wrap; align-items: center; gap: 4px; margin-top: 3px; }
.pBtn { display: inline-flex; align-items: center; gap: 3px; min-height: 24px; padding: 1px 7px; border: 1px dashed var(--line2); border-radius: 7px; background: var(--card); color: var(--ink); font: inherit; font-size: 11px; font-weight: 700; cursor: pointer; }
.pBtn:hover, .pBtn:focus-visible { border-style: solid; border-color: var(--price); color: var(--price); }
.pBtn.on { border-style: solid; border-color: var(--warn-ink); color: var(--warn-ink); background: var(--warn-bg); }
.pBtn.off { cursor: default; color: var(--muted); border-style: solid; }
.pU { font-weight: 500; color: var(--muted); }
.pOld { font-size: 10.5px; color: var(--muted); }
.pTag { padding: 1px 6px; border-radius: 999px; background: var(--warn-bg); color: var(--warn-ink); border: 1px solid var(--warn-ink); font-size: 9.5px; font-weight: 800; letter-spacing: .2px; text-transform: uppercase; }
.pTag.promo { background: #fee2e2; color: #b91c1c; border-color: #b91c1c; }
.pUndo { display: inline-flex; align-items: center; gap: 2px; min-height: 24px; padding: 0 6px; border: none; border-radius: 6px; background: none; color: var(--brand); font: inherit; font-size: 10.5px; font-weight: 700; text-decoration: underline; cursor: pointer; }
.pUndo:hover, .pUndo:focus-visible { background: var(--softer); }
.cartRow .lp { display: inline-flex; align-items: center; justify-content: flex-end; gap: 3px; border: none; background: none; padding: 4px 2px; border-radius: 7px; font: inherit; font-weight: 700; font-size: 13px; color: inherit; }
.cartRow .lp:focus-visible { outline: 2px solid var(--brand); outline-offset: 1px; }
.cartRow .lp.edited { color: var(--warn-ink); }
.lpIc { opacity: .45; flex: none; }
.cartRow .lp:hover .lpIc, .cartRow .lp:focus-visible .lpIc { opacity: 1; }
.priceNotice { display: flex; align-items: center; gap: 7px; margin: 6px 12px 0; padding: 6px 10px; border-radius: 9px; background: var(--warn-bg); border: 1px solid var(--warn-ink); color: var(--ink); font-size: 11.5px; }
.priceNotice :deep(svg) { color: var(--warn-ink); flex: none; }
.eTip { display: flex; align-items: center; justify-content: center; gap: 4px; margin-top: 6px; color: var(--muted); }
.tp select { width: auto; max-width: 190px; padding: 5px 7px; border-radius: 8px; font-size: 12.5px; }
.edited { color: var(--infoc) !important; font-weight: 700 !important; }
.cashBox { background: var(--softer); border: 1px solid var(--line); border-radius: 12px; padding: 9px 10px; margin-top: 8px; display: grid; gap: 7px; }
.cashBox .recv { width: 110px !important; font-size: 15px !important; font-weight: 800; text-align: right; }
.quick { display: flex; gap: 5px; flex-wrap: wrap; }
.quick button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 8px; padding: 4px 8px; font-size: 11.5px; font-weight: 700; }
.changeRow b { font-family: 'Sora', sans-serif; font-size: 17px; color: var(--price); }
.changeRow.neg b, .changeRow.neg .tl { color: var(--danger); }
.phoneBtn { min-height: 40px; border-radius: 99px; }
/* recherche en grand (image, voix), outils juste dessous */
.bigSearch { max-width: none; margin: 10px 0 0; display: flex; align-items: center; flex: none; }
.bigSearch input { padding: 14px 140px 14px 46px; font-size: 15.5px; border-radius: 14px; border: 1.5px solid var(--line2); box-shadow: 0 2px 8px rgba(0, 0, 0, .04); }
.bigSearch input:focus { border-color: var(--brand); }
.bigSearch .lead { left: 16px; }
.bigSearch .goBtn { width: 40px; height: 40px; border-radius: 11px; right: 6px; }
.sIcon { position: absolute; top: 50%; transform: translateY(-50%); width: 38px; height: 38px; border-radius: 10px; border: 1px solid var(--line2); background: var(--card); color: var(--ink); display: flex; align-items: center; justify-content: center; cursor: pointer; }
.sIcon:hover { color: var(--brand); border-color: var(--brand); }
.bigSearch .sIcon { right: 50px; }
.bigSearch .sIcon.cam { right: 94px; }
.bigSearch .sIcon.cam.solo { right: 50px; }
.sIcon.rec { background: var(--danger); color: #fff; border-color: var(--danger); animation: recPulse 1.2s infinite; }
@keyframes recPulse { 50% { opacity: .6; } }
.posTools { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin: 8px 0 10px; }
.posTools .heldChip { padding: 7px 13px; font-size: 12.5px; cursor: pointer; }
.posTools .heldChip.on { background: var(--brand); color: var(--brand-ink); }
.prodCard.kbHi { border-color: var(--brand); box-shadow: 0 0 0 3px color-mix(in srgb, var(--brand) 30%, transparent); transform: translateY(-2px); }
.cartRow.kbSel { background: var(--softer); box-shadow: inset 3px 0 0 var(--brand); }
.kbChip { background: var(--softer) !important; color: var(--ink) !important; }
.kbChip.on { background: var(--brand) !important; color: var(--brand-ink) !important; }
.kbHelp { display: flex; flex-wrap: wrap; gap: 6px 14px; margin: -4px 0 10px; padding: 8px 12px; border: 1px solid var(--line); border-radius: 10px; background: var(--card); font-size: 12px; color: var(--muted); }
.kbHelp kbd { display: inline-block; min-width: 18px; padding: 1px 5px; border: 1px solid var(--line2); border-bottom-width: 2px; border-radius: 5px; background: var(--softer); color: var(--ink); font: 700 11px/1.4 inherit; text-align: center; }
.voiceHint { font-size: 12.5px; font-weight: 700; color: var(--danger); }
/* panier : détail, proforma à côté du total, boutons sur une ligne */
.rxWarn { display: flex; gap: 8px; align-items: flex-start; margin: 8px 12px 0; padding: 8px 10px; border-radius: 10px; background: var(--warn-bg); border: 1px solid var(--warn-ink); color: var(--ink); font-size: 11.5px; line-height: 1.35; }
.rxWarn :deep(svg) { color: var(--warn-ink); flex: none; margin-top: 1px; }
.ccArt { display: flex; align-items: center; gap: 8px; }
.detBtn { display: inline-flex; align-items: center; gap: 4px; border: 1px solid var(--line2); background: var(--card); color: var(--brand); border-radius: 7px; padding: 2px 7px; font: inherit; font-size: 10.5px; font-weight: 800; text-transform: none; letter-spacing: 0; cursor: pointer; }
.detBtn:disabled { opacity: .45; cursor: default; }
.quoteBtn { margin-left: 8px; padding: 3px 9px !important; font-size: 11.5px !important; vertical-align: middle; }
.cashDuo { grid-template-columns: 1fr 1fr; gap: 8px; }
.cbCell { display: grid; gap: 3px; margin: 0; }
.cbCell .tl { font-size: 11px; font-weight: 700; color: var(--muted); display: flex; align-items: center; gap: 4px; }
.cashDuo .recv { width: 100% !important; }
.cbCell.changeRow { align-content: start; }
.cbCell.changeRow b { line-height: 38px; }
.cartBtns { display: block !important; }
.btnLine { display: grid; grid-template-columns: auto auto 1fr; gap: 8px; align-items: stretch; }
.btnLine .btn { padding-left: 8px; padding-right: 8px; white-space: nowrap; font-size: 12.5px; gap: 4px; }
.btnLine .btn .pill { padding: 1px 6px; font-size: 11px; }
.cartBtns .btnLine .payBtn { grid-column: auto; padding: 7px 10px; white-space: nowrap; min-width: 0; justify-content: center; }
.pbTxt { display: flex; flex-direction: column; align-items: flex-start; line-height: 1.15; min-width: 0; }
.pbTxt b { font-size: 15px; }
.pbTxt small { font-size: 12px; font-weight: 700; opacity: .92; max-width: 100%; overflow: hidden; text-overflow: ellipsis; }
.openShiftBtn { background: var(--warnc, #d98a00) !important; }
.prodLot { font-size: 10.5px; color: var(--muted); margin-top: 3px; line-height: 1.3; }
.prodLot b { color: var(--ink); font-weight: 800; }
.prodLot.near, .prodLot.near b { color: var(--warn-ink); }
.prodLot.out, .prodLot.out b { color: var(--danger); }
.packRow { display: flex; gap: 4px; flex-wrap: wrap; margin-top: 5px; }
.packBtn { background: var(--brand); color: #fff; font-size: 10.5px; font-weight: 800; border-radius: 99px; padding: 3px 8px; cursor: pointer; }
.packBtn small { opacity: .85; font-weight: 600; }
.packBtn.box { background: var(--ink, #1f2937); }
.unitSel { margin-left: 4px; font-size: 11px; font-weight: 700; padding: 1px 4px; border-radius: 8px; border: 1px solid var(--line, #d0d5dd); background: #eef8d8; max-width: 150px; }
.packBtn:hover { filter: brightness(1.1); }
.unitBtn { position: absolute; left: 8px; bottom: 8px; background: var(--brand); color: #fff; font-size: 10.5px; font-weight: 800; border-radius: 99px; padding: 3px 8px; }
.resRow { font-size: 10.5px; color: var(--muted); margin-top: 2px; }
.resRow b { color: var(--brand); font-weight: 800; }
.resRow.low b:first-child { color: var(--warn-ink); }
.tagRow { display: flex; gap: 4px; justify-content: center; flex-wrap: wrap; margin-top: 4px; }
.subTag, .reqTag, .resTag { display: inline-flex; align-items: center; gap: 3px; font-size: 10px; font-weight: 800; border-radius: 6px; padding: 3px 6px; cursor: pointer; }
.subTag { background: var(--brand); color: #fff; }
.reqTag { background: var(--danger); color: #fff; }
.resTag { background: var(--softer); color: var(--brand); border: 1px solid var(--line2); }
.subTag:hover, .reqTag:hover, .resTag:hover { filter: brightness(1.08); }
.invTag { position: absolute; left: 8px; top: 34px; background: var(--warn-bg); color: var(--warn-ink); font-size: 10px; font-weight: 800; border-radius: 6px; padding: 2px 5px; }
.unknownBar { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; background: var(--warn-bg); color: var(--warn-ink); border-radius: 11px; padding: 7px 10px; margin-bottom: 8px; font-size: 13px; }
.unknownBar span { flex: 1; }
.mobileOnly { display: none; }
@media (max-width: 900px) { .mobileOnly { display: inline-flex; } }
</style>
