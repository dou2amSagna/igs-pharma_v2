<template>
  <!-- ===================== Tous les dépôts (titulaire) ===================== -->
  <template v-if="!sel">
    <PageHead title="Dépôts" sub="Chaque dépôt a son stock, sa caisse et ses ventes, tenus par son gérant. Vous voyez et contrôlez tout ; le gérant ne voit que son dépôt.">
      <button v-if="me.manager" class="btn primary" @click="editDepot(null)"><AppIcon name="plus" :size="15" />Nouveau dépôt</button>
      <button class="btn secondary" @click="loadCards"><AppIcon name="refresh" :size="15" />Actualiser</button>
    </PageHead>
    <div v-if="!cards" class="skel" style="height:260px"></div>
    <div v-else-if="!cards.length" class="card"><div class="cardBody">
      <p v-if="me.manager" style="margin:0">Aucun dépôt pour l'instant. Créez-en un, puis créez le compte de son gérant dans Administration › Utilisateurs (profil « Gérant de dépôt ») et rattachez-le au dépôt depuis sa fiche.</p>
      <p v-else style="margin:0">Votre compte n'est rattaché à aucun dépôt : demandez au titulaire de vous rattacher au vôtre.</p>
    </div></div>
    <template v-else>
      <div class="kpiGrid">
        <div class="kpi"><div class="kLabel">Ventes du mois (dépôts)</div><div class="kVal">{{ m(sumCards('revenue')) }}</div><div class="kSub">{{ sumCards('salesCount') }} vente(s) · marge {{ m(sumCards('margin')) }}</div></div>
        <div class="kpi"><div class="kLabel">Espèces à verser</div><div class="kVal">{{ m(sumCards('cashDue')) }}</div><div class="kSub">{{ sumCards('remittancesWaiting') }} versement(s) à confirmer</div></div>
        <div class="kpi"><div class="kLabel">Stock des dépôts</div><div class="kVal">{{ m(sumCards('stockValue')) }}</div><div class="kSub">prix public · coût {{ m(sumCards('stockCost')) }}</div></div>
        <div class="kpi"><div class="kLabel">À traiter</div><div class="kVal">{{ sumCards('requestsWaiting') + sumCards('returnsWaiting') }}</div><div class="kSub">demande(s) et retour(s) de stock</div></div>
      </div>
      <div class="dpCards">
        <button v-for="c in cards" :key="c.depot.id" class="dpCard" @click="open(c.depot.id)">
          <div class="rowFlex" style="justify-content:space-between;align-items:flex-start;gap:8px">
            <div><h4>{{ c.depot.name }} <small>({{ c.depot.code }})</small></h4><small>{{ c.depot.address || '—' }}</small><br><small>Gérant : {{ managersOf(c.depot) }}</small></div>
            <span class="pill" :class="!c.depot.active ? 'bad' : c.stats.session ? 'ok' : ''">{{ !c.depot.active ? 'Désactivé' : c.stats.session ? 'Caisse ouverte' : 'Caisse fermée' }}</span>
          </div>
          <div class="dpNums">
            <div><b>{{ m(c.stats.revenue) }}</b><span>ce mois · {{ c.stats.salesCount }} vente(s)</span></div>
            <div><b>{{ m(c.stats.stockValue) }}</b><span>stock (prix public)</span></div>
            <div><b :style="{ color: c.stats.cashDue ? 'var(--warn-ink)' : '' }">{{ m(c.stats.cashDue) }}</b><span>espèces à verser</span></div>
            <div><b :style="{ color: c.stats.lowStock ? 'var(--bad-ink)' : '' }">{{ c.stats.lowStock }}</b><span>produit(s) presque épuisé(s)</span></div>
          </div>
          <div class="rowFlex" style="gap:6px;flex-wrap:wrap;margin-top:10px">
            <span v-if="c.stats.requestsWaiting" class="pill warn">{{ c.stats.requestsWaiting }} demande(s)</span>
            <span v-if="c.stats.returnsWaiting" class="pill warn">{{ c.stats.returnsWaiting }} retour(s)</span>
            <span v-if="c.stats.sendsWaiting" class="pill">{{ c.stats.sendsWaiting }} envoi(s) non reçu(s)</span>
            <span v-if="c.stats.remittancesWaiting" class="pill warn">{{ c.stats.remittancesWaiting }} versement(s)</span>
          </div>
        </button>
      </div>
      <div v-if="me.manager && (todo.length || remWaiting.length)" class="card" style="margin-top:16px">
        <div class="cardHead"><h3>À traiter</h3></div>
        <div class="tableWrap"><table class="dt"><thead><tr><th>Dépôt</th><th>Objet</th><th>Date</th><th>Détail</th><th></th></tr></thead><tbody>
          <tr v-for="t in todo" :key="t.id"><td>{{ t.depotName }}</td><td><b>{{ t.number }}</b> · {{ KIND[t.kind] }}</td><td>{{ dt(t.createdAt) }}</td><td>{{ linesText(t) }}</td>
            <td class="rowFlex" style="gap:6px;justify-content:flex-end">
              <button v-if="t.kind === 'REQUEST'" class="btn primary sm" @click="serve(t)"><AppIcon name="truck" :size="13" />Servir</button>
              <button v-if="t.kind === 'RETURN'" class="btn primary sm" @click="openReceive(t)"><AppIcon name="check" :size="13" />Réceptionner</button>
            </td></tr>
          <tr v-for="r in remWaiting" :key="r.id"><td>{{ depotName(r.depotId) }}</td><td>Versement {{ r.method }}</td><td>{{ dt(r.declaredAt) }}</td><td>{{ m(r.amount) }}{{ r.reference ? ' · réf. ' + r.reference : '' }} · {{ r.declaredBy }}</td>
            <td style="text-align:right"><button class="btn primary sm" @click="confirmRem(r)"><AppIcon name="check" :size="13" />Confirmer la réception</button></td></tr>
        </tbody></table></div>
      </div>
    </template>
  </template>

  <!-- ===================== Un dépôt ===================== -->
  <template v-else>
    <div class="dpHead">
      <button v-if="me.manager" class="btn ghost sm" @click="sel = ''; loadCards()">← Tous les dépôts</button>
      <div style="flex:1;min-width:200px">
        <h2 style="margin:0">{{ D ? D.name : 'Dépôt' }} <small v-if="D" style="color:var(--muted)">({{ D.code }})</small></h2>
        <small v-if="D" style="color:var(--muted)">{{ [D.address, D.phone].filter(Boolean).join(' · ') }} · gérant : {{ managersOf(D) }}</small>
      </div>
      <span class="pill" :class="D && !D.active ? 'bad' : sessionNow ? 'ok' : ''">{{ D && !D.active ? 'Dépôt désactivé' : sessionNow ? 'Caisse ouverte par ' + sessionNow.openedBy : 'Caisse fermée' }}</span>
      <button v-if="me.manager && D" class="btn secondary sm" @click="editDepot(D)"><AppIcon name="edit" :size="14" />Fiche du dépôt</button>
    </div>
    <div class="tabs" style="margin:12px 0 14px;display:flex;gap:6px;flex-wrap:wrap">
      <button v-for="t in TABS" :key="t.k" :class="{ on: tab === t.k }" @click="tab = t.k">{{ t.l }}<span v-if="t.k === 'trf' && trfBadge" class="pill warn" style="margin-left:6px">{{ trfBadge }}</span></button>
    </div>

    <!-- ---------- CAISSE ---------- -->
    <template v-if="tab === 'caisse'">
      <div v-if="!sessionNow" class="card"><div class="cardBody">
        <p style="margin-top:0">La caisse du dépôt est fermée. Ouvrez-la avec le fond de caisse (espèces dans le tiroir) pour vendre.</p>
        <button class="btn primary" :disabled="D && !D.active" @click="openSession"><AppIcon name="drawer" :size="15" />Ouvrir la caisse</button>
      </div></div>
      <div v-else class="dpPos">
        <div class="card"><div class="cardHead"><h3>Vente au dépôt</h3><small style="color:var(--muted)"><AppIcon name="keyboard" :size="13" /> ↑ ↓ et Entrée pour ajouter · F4 encaisser · Suppr ou F8 retire la dernière ligne</small></div>
          <div class="cardBody">
            <ComboBox ref="pickBox" v-model="pick" :options="stockOpts" :free="false" placeholder="Rechercher un produit du dépôt (nom, code, code-barres)..." @pick="addToCart" />
            <div class="tableWrap" style="margin-top:10px"><table class="dt"><thead><tr><th>Produit</th><th class="num">Qté</th><th class="num">Prix</th><th class="num">Total</th><th></th></tr></thead><tbody>
              <tr v-for="(l, i) in cart" :key="l.id"><td><b>{{ l.name }}</b><br><small style="color:var(--muted)">{{ l.max }} au dépôt</small></td>
                <td class="num"><input v-model.number="l.q" type="number" min="1" :max="l.max" style="width:70px"></td>
                <td class="num">{{ m(l.pu) }}</td><td class="num"><b>{{ m(num(l.q) * l.pu) }}</b></td>
                <td><button class="rowBtn del" title="Retirer" @click="cart.splice(i, 1)"><AppIcon name="trash" :size="13" /></button></td></tr>
              <tr v-if="!cart.length"><td colspan="5" class="fHint">Ajoutez les produits vendus.</td></tr>
            </tbody></table></div>
          </div></div>
        <div class="card"><div class="cardHead"><h3>Encaissement</h3></div><div class="cardBody">
          <div class="tRow grand"><span class="tl">Total</span><span>{{ m(total) }}</span></div>
          <div class="field"><label>Mode de paiement</label><select v-model="mode"><option v-for="(l, k) in MODE" :key="k" :value="k">{{ l }}</option></select></div>
          <div v-if="mode === 'CASH'" class="field"><label>Montant reçu</label><input v-model="recu" type="number" min="0" :placeholder="String(total)"></div>
          <div v-if="mode === 'CASH' && num(recu) > total" class="tRow"><span class="tl">Monnaie à rendre</span><b>{{ m(num(recu) - total) }}</b></div>
          <div class="field"><label>Client {{ mode === 'CREDIT' ? '*' : '(facultatif)' }}</label><input v-model="client" type="text" placeholder="Nom du client"></div>
          <button class="btn primary" style="width:100%" :disabled="!cart.length" @click="pay"><AppIcon name="check" :size="15" />Encaisser {{ m(total) }} (F4)</button>
          <hr style="border:none;border-top:1px solid var(--line);margin:14px 0">
          <div class="tRow"><span class="tl">Caisse {{ sessionNow.number }}</span><span>depuis {{ dt(sessionNow.openedAt) }}</span></div>
          <div class="tRow"><span class="tl">Fond de caisse</span><span>{{ m(sessionNow.openingFloat) }}</span></div>
          <div class="tRow"><span class="tl">Ventes ({{ sessionNow.totals.sales }})</span><span>{{ m(sessionNow.totals.total) }}</span></div>
          <div class="tRow"><span class="tl">dont espèces</span><span>{{ m(sessionNow.totals.cash) }}</span></div>
          <div class="tRow"><span class="tl">Dépenses · versements</span><span>{{ m(sessionNow.totals.expenses) }} · {{ m(sessionNow.totals.remittances) }}</span></div>
          <div class="tRow grand"><span class="tl">Espèces attendues</span><span>{{ m(sessionNow.totals.expectedCash) }}</span></div>
          <div class="rowFlex" style="gap:6px;flex-wrap:wrap;margin-top:10px">
            <button class="btn secondary sm" @click="newExpense"><AppIcon name="wallet" :size="13" />Dépense</button>
            <button class="btn secondary sm" @click="newRemittance"><AppIcon name="upload" :size="13" />Versement</button>
            <button class="btn danger sm" @click="closeSession"><AppIcon name="drawer" :size="13" />Fermer la caisse</button>
          </div>
        </div></div>
      </div>
    </template>

    <!-- ---------- STOCK ---------- -->
    <template v-if="tab === 'stock'">
      <div class="kpiGrid">
        <div class="kpi"><div class="kLabel">Produits en stock</div><div class="kVal">{{ stockRows.length }}</div><div class="kSub">{{ stockRows.reduce((a, r) => a + r.quantity, 0) }} boîte(s)</div></div>
        <div class="kpi"><div class="kLabel">Valeur (prix public)</div><div class="kVal">{{ m(stockRows.reduce((a, r) => a + r.quantity * r.salePrice, 0)) }}</div><div class="kSub">coût {{ m(stockRows.reduce((a, r) => a + r.quantity * r.unitCost, 0)) }}</div></div>
        <div class="kpi"><div class="kLabel">Presque épuisés</div><div class="kVal">{{ stockRows.filter((r) => r.quantity <= 3).length }}</div><div class="kSub">3 boîtes ou moins</div></div>
        <div class="kpi"><div class="kLabel">Péremption &lt; 3 mois</div><div class="kVal">{{ stockRows.filter((r) => soon(r.nextExpiry)).length }}</div><div class="kSub">à vendre ou à retourner</div></div>
      </div>
      <div class="rowFlex" style="gap:8px;flex-wrap:wrap;margin-bottom:12px">
        <button v-if="me.manager" class="btn primary" @click="newTransfer('SEND')"><AppIcon name="truck" :size="15" />Envoyer du stock au dépôt</button>
        <button class="btn secondary" @click="newTransfer('REQUEST')"><AppIcon name="plus" :size="15" />Demander du stock</button>
        <button class="btn secondary" @click="newTransfer('RETURN')"><AppIcon name="upload" :size="15" />Retourner à l'officine</button>
      </div>
      <DataTable :rows="stockRows" :columns="stockCols" :export-name="'Stock_' + (D ? D.code : 'depot')" :export-title="'Stock du dépôt ' + (D ? D.name : '')" row-key="productId" empty-icon="box">
        <template #cell-name="{ row }"><b>{{ row.name }}</b><br><small style="color:var(--muted)">{{ [row.code, row.dci].filter(Boolean).join(' · ') }}</small></template>
        <template #cell-quantity="{ value }"><b :style="{ color: value <= 3 ? 'var(--bad-ink)' : '' }">{{ value }}</b></template>
        <template #cell-nextExpiry="{ value }"><span :style="{ color: soon(value) ? 'var(--bad-ink)' : '' }">{{ d(value) }}</span></template>
        <template #actions="{ row }"><button class="rowBtn" title="Corriger le stock" @click="adjust(row)"><AppIcon name="edit" :size="14" /></button></template>
      </DataTable>
    </template>

    <!-- ---------- TRANSFERTS ---------- -->
    <template v-if="tab === 'trf'">
      <div class="rowFlex" style="gap:8px;flex-wrap:wrap;margin-bottom:12px">
        <button v-if="me.manager" class="btn primary" @click="newTransfer('SEND')"><AppIcon name="truck" :size="15" />Envoyer du stock au dépôt</button>
        <button class="btn secondary" @click="newTransfer('REQUEST')"><AppIcon name="plus" :size="15" />Demander du stock</button>
        <button class="btn secondary" @click="newTransfer('RETURN')"><AppIcon name="upload" :size="15" />Retourner à l'officine</button>
      </div>
      <DataTable :rows="transfers" :columns="trfCols" :export-name="'Transferts_' + (D ? D.code : 'depot')" row-key="id" empty-icon="truck" sort="createdAt">
        <template #cell-number="{ row }"><b>{{ row.number }}</b><br><small style="color:var(--muted)">{{ KIND[row.kind] }}</small></template>
        <template #cell-status="{ row }"><span class="pill" :class="STATUS_CLS[row.status]">{{ STATUS[row.status] }}</span></template>
        <template #actions="{ row }">
          <button class="rowBtn" title="Détail" @click="tv = row"><AppIcon name="eye" :size="14" /></button>
          <button v-if="canReceive(row)" class="rowBtn" title="Réceptionner" @click="openReceive(row)"><AppIcon name="check" :size="14" /></button>
          <button v-if="me.manager && row.kind === 'REQUEST' && row.status === 'REQUESTED'" class="rowBtn" title="Servir la demande" @click="serve(row)"><AppIcon name="truck" :size="14" /></button>
          <button v-if="canCancel(row)" class="rowBtn del" title="Annuler" @click="cancelTransfer(row)"><AppIcon name="x" :size="14" /></button>
        </template>
      </DataTable>
    </template>

    <!-- ---------- VENTES ---------- -->
    <template v-if="tab === 'ventes'">
      <div class="rowFlex" style="gap:8px;flex-wrap:wrap;margin-bottom:12px;align-items:flex-end">
        <div class="field" style="margin:0"><label>Du</label><input v-model="salesFrom" type="date"></div>
        <div class="field" style="margin:0"><label>Au</label><input v-model="salesTo" type="date"></div>
        <button class="btn secondary" @click="loadTab"><AppIcon name="refresh" :size="15" />Afficher</button>
      </div>
      <DataTable :rows="sales" :columns="saleCols" :export-name="'Ventes_' + (D ? D.code : 'depot')" :export-title="'Ventes du dépôt ' + (D ? D.name : '')" row-key="id" empty-icon="bill" sort="soldAt">
        <template #cell-number="{ row }"><b>{{ row.number }}</b><br><small style="color:var(--muted)">{{ row.lines.map((l) => l.quantity + ' × ' + l.productName).join(', ') }}</small></template>
        <template #cell-status="{ row }"><span class="pill" :class="row.status === 'VOID' ? 'bad' : 'ok'" :title="row.voidReason || ''">{{ row.status === 'VOID' ? 'Annulée' : 'Payée' }}</span></template>
        <template #actions="{ row }">
          <button class="rowBtn" title="Imprimer le ticket" @click="printSale(row)"><AppIcon name="print" :size="14" /></button>
          <button v-if="row.status === 'DONE'" class="rowBtn del" title="Annuler la vente" @click="voidSale(row)"><AppIcon name="x" :size="14" /></button>
        </template>
      </DataTable>
    </template>

    <!-- ---------- DÉPENSES ET VERSEMENTS ---------- -->
    <template v-if="tab === 'fin'">
      <div class="rowFlex" style="gap:8px;flex-wrap:wrap;margin-bottom:12px">
        <button class="btn secondary" @click="newExpense"><AppIcon name="wallet" :size="15" />Nouvelle dépense</button>
        <button class="btn secondary" @click="newRemittance"><AppIcon name="upload" :size="15" />Déclarer un versement</button>
      </div>
      <div class="card"><div class="cardHead"><h3>Versements au titulaire</h3></div>
        <div class="tableWrap"><table class="dt"><thead><tr><th>Date</th><th class="num">Montant</th><th>Moyen</th><th>Référence</th><th>Déclaré par</th><th>Réception</th></tr></thead><tbody>
          <tr v-for="r in remittances" :key="r.id"><td>{{ dt(r.declaredAt) }}</td><td class="num"><b>{{ m(r.amount) }}</b></td><td>{{ r.method }}</td><td>{{ r.reference || '—' }}</td><td>{{ r.declaredBy }}</td>
            <td><span v-if="r.confirmedAt" class="pill ok">Reçu · {{ r.confirmedBy }}</span><button v-else-if="me.manager" class="btn primary sm" @click="confirmRem(r)">Confirmer</button><span v-else class="pill warn">À confirmer</span></td></tr>
          <tr v-if="!remittances.length"><td colspan="6" class="fHint">Aucun versement.</td></tr>
        </tbody></table></div></div>
      <div class="card" style="margin-top:14px"><div class="cardHead"><h3>Dépenses du dépôt</h3><small style="color:var(--muted)">payées avec les espèces du dépôt</small></div>
        <div class="tableWrap"><table class="dt"><thead><tr><th>Date</th><th>Libellé</th><th class="num">Montant</th><th>Par</th></tr></thead><tbody>
          <tr v-for="e in expenses" :key="e.id"><td>{{ dt(e.createdAt) }}</td><td>{{ e.label }}</td><td class="num">{{ m(e.amount) }}</td><td>{{ e.createdBy }}</td></tr>
          <tr v-if="!expenses.length"><td colspan="4" class="fHint">Aucune dépense.</td></tr>
        </tbody></table></div></div>
      <div class="card" style="margin-top:14px"><div class="cardHead"><h3>Caisses</h3></div>
        <div class="tableWrap"><table class="dt"><thead><tr><th>N°</th><th>Ouverture</th><th>Fermeture</th><th class="num">Ventes</th><th class="num">Fond</th><th class="num">Attendu</th><th class="num">Compté</th><th class="num">Écart</th></tr></thead><tbody>
          <tr v-for="s in sessions" :key="s.id"><td><b>{{ s.number }}</b></td><td>{{ dt(s.openedAt) }}<br><small>{{ s.openedBy }}</small></td><td>{{ s.closedAt ? dt(s.closedAt) : 'ouverte' }}<br><small>{{ s.closedBy || '' }}</small></td>
            <td class="num">{{ s.totals ? m(s.totals.total) : '—' }}</td><td class="num">{{ m(s.openingFloat) }}</td>
            <td class="num">{{ s.expectedCash != null ? m(s.expectedCash) : s.totals ? m(s.totals.expectedCash) : '—' }}</td><td class="num">{{ s.countedCash != null ? m(s.countedCash) : '—' }}</td>
            <td class="num"><b v-if="s.countedCash != null" :style="{ color: s.countedCash - s.expectedCash ? 'var(--bad-ink)' : 'var(--ok-ink)' }">{{ m(s.countedCash - s.expectedCash) }}</b></td></tr>
          <tr v-if="!sessions.length"><td colspan="8" class="fHint">Aucune caisse.</td></tr>
        </tbody></table></div></div>
    </template>

    <!-- ---------- BILAN ---------- -->
    <template v-if="tab === 'bilan'">
      <div class="rowFlex" style="gap:8px;margin-bottom:12px">
        <select v-model="period" style="width:auto" @change="loadTab"><option value="1">Aujourd'hui</option><option value="7">7 derniers jours</option><option value="m">Ce mois</option><option value="30">30 derniers jours</option><option value="365">12 derniers mois</option></select>
      </div>
      <div v-if="!stats" class="skel" style="height:200px"></div>
      <template v-else>
        <div class="kpiGrid">
          <div class="kpi"><div class="kLabel">Chiffre d'affaires</div><div class="kVal">{{ m(stats.revenue) }}</div><div class="kSub">{{ stats.salesCount }} vente(s)</div></div>
          <div class="kpi"><div class="kLabel">Marge</div><div class="kVal">{{ m(stats.margin) }}</div><div class="kSub">au coût des lots vendus</div></div>
          <div class="kpi"><div class="kLabel">Dépenses</div><div class="kVal">{{ m(stats.expenses) }}</div><div class="kSub">écarts de caisse {{ m(stats.cashGaps) }}</div></div>
          <div class="kpi"><div class="kLabel">Espèces à verser</div><div class="kVal">{{ m(stats.cashDue) }}</div><div class="kSub">{{ stats.remittancesWaiting }} versement(s) à confirmer</div></div>
          <div class="kpi"><div class="kLabel">Stock</div><div class="kVal">{{ m(stats.stockValue) }}</div><div class="kSub">coût {{ m(stats.stockCost) }} · {{ stats.lowStock }} presque épuisé(s)</div></div>
          <div class="kpi"><div class="kLabel">Reçu de l'officine</div><div class="kVal">{{ m(stats.receivedValue) }}</div><div class="kSub">{{ stats.sendsWaiting }} envoi(s) à réceptionner</div></div>
        </div>
        <div class="dpPos">
          <div class="card"><div class="cardHead"><h3>Meilleures ventes</h3></div><div class="tableWrap"><table class="dt"><thead><tr><th>Produit</th><th class="num">Qté</th><th class="num">CA</th></tr></thead><tbody>
            <tr v-for="t in stats.top" :key="t.name"><td>{{ t.name }}</td><td class="num">{{ t.quantity }}</td><td class="num">{{ m(t.revenue) }}</td></tr>
            <tr v-if="!stats.top.length"><td colspan="3" class="fHint">Aucune vente sur la période.</td></tr></tbody></table></div></div>
          <div class="card"><div class="cardHead"><h3>Modes de paiement</h3></div><div class="cardBody">
            <div v-for="(v, k) in stats.modes" :key="k" class="tRow"><span class="tl">{{ MODE[k] || k }}</span><span>{{ m(v) }}</span></div>
            <p v-if="!Object.keys(stats.modes).length" class="fHint">Aucune vente.</p>
          </div></div>
        </div>
      </template>
    </template>

    <!-- ---------- JOURNAL ---------- -->
    <template v-if="tab === 'journal'">
      <div class="card"><div class="tableWrap"><table class="dt"><thead><tr><th>Date</th><th>Par</th><th>Opération</th></tr></thead><tbody>
        <tr v-for="(j, i) in journal" :key="i"><td style="white-space:nowrap">{{ dt(j.at) }}</td><td>{{ j.actor }}</td><td>{{ j.message }}</td></tr>
        <tr v-if="!journal.length"><td colspan="3" class="fHint">Rien pour l'instant.</td></tr>
      </tbody></table></div></div>
    </template>
  </template>

  <!-- ===================== Fenêtres ===================== -->
  <AppModal v-if="tf" :title="TF_TITLE[tf.kind]" icon="truck" size="lg" @close="tf = null">
    <p class="fHint" style="margin-top:0">{{ TF_HELP[tf.kind] }}</p>
    <div class="field"><label>Ajouter un produit</label><ComboBox v-model="tf.pick" :options="tfOpts" :free="false" :placeholder="tf.kind === 'RETURN' ? 'Produit du stock du dépôt...' : 'Produit de l\'officine (nom, code)...'" @pick="tfAdd" /></div>
    <div class="tableWrap"><table class="dt"><thead><tr><th>Produit</th><th class="num">{{ tf.kind === 'REQUEST' ? 'À l\'officine' : 'Disponible' }}</th><th class="num">Quantité (boîtes)</th><th></th></tr></thead><tbody>
      <tr v-for="(l, i) in tf.lines" :key="l.id"><td><b>{{ l.name }}</b></td><td class="num">{{ l.max }}</td>
        <td class="num"><input v-model.number="l.q" type="number" min="1" style="width:80px" :style="{ borderColor: tf.kind !== 'REQUEST' && num(l.q) > l.max ? 'var(--bad-ink)' : '' }"></td>
        <td><button class="rowBtn del" @click="tf.lines.splice(i, 1)"><AppIcon name="trash" :size="13" /></button></td></tr>
      <tr v-if="!tf.lines.length"><td colspan="4" class="fHint">Ajoutez les produits.</td></tr>
    </tbody></table></div>
    <div class="field" style="margin-top:8px"><label>Note</label><input v-model="tf.note" type="text" placeholder="ex. livré par le coursier"></div>
    <template #footer><button class="btn primary" :disabled="!tf.lines.length" @click="tfSave"><AppIcon name="check" :size="15" />{{ TF_OK[tf.kind] }}</button></template>
  </AppModal>

  <AppModal v-if="rc" :title="'Réceptionner ' + rc.t.number" icon="check" size="lg" @close="rc = null">
    <p class="fHint" style="margin-top:0">{{ rc.t.kind === 'SEND' ? 'Comptez ce qui est arrivé au dépôt. Une quantité inférieure est notée comme écart, visible du titulaire.' : 'Comptez ce qui est revenu à l\'officine : les boîtes rentrent dans le stock de l\'officine sur leurs lots.' }}</p>
    <div class="tableWrap"><table class="dt"><thead><tr><th>Produit</th><th>Lots</th><th class="num">Envoyé</th><th class="num">Reçu</th></tr></thead><tbody>
      <tr v-for="l in rc.lines" :key="l.id"><td><b>{{ l.name }}</b></td><td><small>{{ lotsText(l.lots) }}</small></td><td class="num">{{ l.q }}</td>
        <td class="num"><input v-model.number="l.r" type="number" min="0" :max="l.q" style="width:80px"></td></tr>
    </tbody></table></div>
    <div class="field" style="margin-top:8px"><label>Note</label><input v-model="rc.note" type="text" placeholder="ex. 1 boîte abîmée"></div>
    <template #footer><button class="btn primary" @click="receive"><AppIcon name="check" :size="15" />Valider la réception</button></template>
  </AppModal>

  <AppModal v-if="tv" :title="tv.number + ' · ' + KIND[tv.kind]" icon="truck" size="lg" @close="tv = null">
    <p style="margin-top:0"><span class="pill" :class="STATUS_CLS[tv.status]">{{ STATUS[tv.status] }}</span> · {{ tv.depotName }} · créé le {{ dt(tv.createdAt) }} par {{ tv.createdBy }}<template v-if="tv.receivedAt"> · {{ tv.status === 'CANCELLED' ? 'annulé' : 'reçu' }} le {{ dt(tv.receivedAt) }} par {{ tv.receivedBy }}</template></p>
    <p v-if="tv.note" class="fHint">Note : {{ tv.note }}</p><p v-if="tv.receiveNote" class="fHint">{{ tv.status === 'CANCELLED' ? 'Motif' : 'Réception' }} : {{ tv.receiveNote }}</p>
    <div class="tableWrap"><table class="dt"><thead><tr><th>Produit</th><th>Lots</th><th class="num">Quantité</th><th class="num">Reçu</th></tr></thead><tbody>
      <tr v-for="l in tv.lines" :key="l.id"><td>{{ l.productName }}</td><td><small>{{ lotsText(l.lots) }}</small></td><td class="num">{{ l.quantity }}</td>
        <td class="num" :style="{ color: l.receivedQty != null && l.receivedQty !== l.quantity ? 'var(--bad-ink)' : '' }">{{ l.receivedQty ?? '—' }}</td></tr>
    </tbody></table></div>
    <p class="fHint">Valeur au prix public : {{ m(tv.value) }}</p>
  </AppModal>
</template>

<script setup>
import { ref, computed, watch, onMounted, onBeforeUnmount } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import ComboBox from '../components/ComboBox.vue';
import DataTable from '../components/DataTable.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { java } from '../api.js';
import { money, num, fmtNum } from '../utils/format.js';
import { stockLabel } from '../utils/packaging.js';
import { printHtml, receiptCss } from '../utils/print.js';

const MODE = { CASH: 'Espèces', WAVE: 'Wave', ORANGE_MONEY: 'Orange Money', CARD: 'Carte bancaire', CREDIT: 'Crédit' };
const KIND = { SEND: 'Envoi au dépôt', RETURN: 'Retour à l\'officine', REQUEST: 'Demande du dépôt' };
const STATUS = { SENT: 'Envoyé', RECEIVED: 'Reçu', RECEIVED_GAP: 'Reçu avec écart', REQUESTED: 'Demandée', SERVED: 'Servie', CANCELLED: 'Annulé' };
const STATUS_CLS = { SENT: 'warn', REQUESTED: 'warn', RECEIVED: 'ok', SERVED: 'ok', RECEIVED_GAP: 'bad', CANCELLED: '' };
const TF_TITLE = { SEND: 'Envoyer du stock de l\'officine vers le dépôt', REQUEST: 'Demander du stock à l\'officine', RETURN: 'Retourner du stock à l\'officine' };
const TF_HELP = {
  SEND: 'Le stock quitte l\'officine maintenant (lots qui périment le plus tôt d\'abord) ; il entre au dépôt quand le gérant le réceptionne.',
  REQUEST: 'Le titulaire reçoit la demande et envoie le stock ; rien ne bouge avant l\'envoi.',
  RETURN: 'Le stock quitte le dépôt maintenant ; il rentre à l\'officine quand le titulaire le réceptionne.'
};
const TF_OK = { SEND: 'Valider l\'envoi', REQUEST: 'Envoyer la demande', RETURN: 'Valider le retour' };
const REM_METHODS = ['Wave', 'Orange Money', 'Remis en main propre', 'Dépôt bancaire'];

const session = useSession();
const pos = usePos();
const ui = useUi();
const m = (v) => money(v, session.settings);
const dt = (v) => (v ? new Date(v).toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', year: '2-digit', hour: '2-digit', minute: '2-digit' }) : '—');
const d = (v) => (v ? String(v).slice(0, 10).split('-').reverse().join('/') : '—');
const iso = (days) => { const x = new Date(); x.setDate(x.getDate() + days); return x.toISOString().slice(0, 10); };
const soon = (v) => !!v && new Date(v) < new Date(Date.now() + 90 * 864e5);

const me = ref({ manager: false, depotId: null });
const cards = ref(null);
const sel = ref('');
const tab = ref('bilan');
const allTransfers = ref([]);
const allRemittances = ref([]);

const stats = ref(null);
const period = ref('m');
const stockRows = ref([]);
const transfers = ref([]);
const sessionNow = ref(null);
const sessions = ref([]);
const sales = ref([]);
const salesFrom = ref(iso(-30));
const salesTo = ref(iso(0));
const expenses = ref([]);
const remittances = ref([]);
const journal = ref([]);

const cart = ref([]);
const pick = ref('');
const pickBox = ref(null);
const client = ref('');
const mode = ref('CASH');
const recu = ref('');
const tf = ref(null);
const rc = ref(null);
const tv = ref(null);

const TABS = computed(() => [
  { k: 'caisse', l: 'Caisse' }, { k: 'stock', l: 'Stock' }, { k: 'trf', l: 'Transferts' }, { k: 'ventes', l: 'Ventes' },
  { k: 'fin', l: 'Dépenses et versements' }, { k: 'bilan', l: 'Bilan' }, { k: 'journal', l: 'Journal' }
]);
const D = computed(() => ((cards.value || []).find((c) => c.depot.id === sel.value) || {}).depot || null);
const total = computed(() => cart.value.reduce((a, l) => a + num(l.q) * l.pu, 0));
const todo = computed(() => allTransfers.value.filter((t) => (t.kind === 'REQUEST' && t.status === 'REQUESTED') || (t.kind === 'RETURN' && t.status === 'SENT')));
const remWaiting = computed(() => allRemittances.value.filter((r) => !r.confirmedAt));
const trfBadge = computed(() => transfers.value.filter((t) => canReceive(t) || (me.value.manager && t.kind === 'REQUEST' && t.status === 'REQUESTED')).length);
const stockOpts = computed(() => stockRows.value.map((r) => ({ label: `${r.name}${r.code ? ' · ' + r.code : ''}${r.barcode ? ' · ' + r.barcode : ''} — ${r.quantity} en stock · ${m(r.salePrice)}`, row: r })));
const tfOpts = computed(() => {
  if (!tf.value) return [];
  if (tf.value.kind === 'RETURN') return stockRows.value.map((r) => ({ label: `${r.name}${r.code ? ' · ' + r.code : ''} — ${r.quantity} au dépôt`, row: { id: r.productId, name: r.name, max: r.quantity } }));
  return pos.products.filter((p) => p.Status !== 'Inactive').map((p) => ({ label: `${p.ProductName}${p.ProductCode ? ' · ' + p.ProductCode : ''} — ${stockLabel(p, p.CurrentStock)} à l'officine`, row: { id: p.ProductID, name: p.ProductName, max: Math.max(0, Math.floor(num(p.CurrentStock))) } }));
});

const stockCols = [
  { key: 'name', label: 'Produit', value: (r) => r.name },
  { key: 'code', label: 'Code' },
  { key: 'quantity', label: 'Stock (boîtes)', num: true },
  { key: 'nextExpiry', label: 'Prochaine péremption', format: (v) => d(v) },
  { key: 'lots', label: 'Lots', format: (v) => lotsText(v), filter: false },
  { key: 'salePrice', label: 'Prix public', num: true, format: (v) => m(v) },
  { key: 'unitCost', label: 'Prix de cession', num: true, format: (v) => m(v) },
  { key: 'value', label: 'Valeur (prix public)', num: true, format: (v, r) => m(r.quantity * r.salePrice), value: (r) => r.quantity * r.salePrice }
];
const trfCols = [
  { key: 'number', label: 'N°', value: (r) => r.number + ' · ' + KIND[r.kind] },
  { key: 'createdAt', label: 'Date', format: (v) => dt(v) },
  { key: 'lines', label: 'Produits', format: (v, r) => linesText(r), filter: false },
  { key: 'createdBy', label: 'Par' },
  { key: 'value', label: 'Valeur', num: true, format: (v) => m(v) },
  { key: 'status', label: 'État', value: (r) => STATUS[r.status] }
];
const saleCols = [
  { key: 'number', label: 'N°', value: (r) => r.number },
  { key: 'soldAt', label: 'Date', format: (v) => dt(v) },
  { key: 'soldBy', label: 'Vendeur' },
  { key: 'customerName', label: 'Client', format: (v) => v || '—' },
  { key: 'paymentMode', label: 'Paiement', format: (v) => MODE[v] || v },
  { key: 'total', label: 'Total', num: true, format: (v) => m(v) },
  { key: 'status', label: 'État', value: (r) => (r.status === 'VOID' ? 'Annulée' : 'Payée') }
];

function sumCards(k) { return (cards.value || []).reduce((a, c) => a + num(c.stats[k]), 0); }
function managersOf(dep) { return (dep.managers || []).map((x) => x.name).join(', ') || dep.managerName || '—'; }
function depotName(id) { return ((cards.value || []).find((c) => c.depot.id === id) || { depot: {} }).depot.name || ''; }
function lotsText(lots) { return (lots || []).map((l) => (l.lot || 'sans lot') + (l.expiry ? ' (' + d(l.expiry) + ')' : '') + ' × ' + l.qty).join(', ') || '—'; }
function linesText(t) { return t.lines.length + ' produit(s) · ' + t.lines.reduce((a, l) => a + (l.receivedQty ?? l.quantity), 0) + ' boîte(s)'; }
function canReceive(t) { return t.status === 'SENT' && (t.kind === 'SEND' || (t.kind === 'RETURN' && me.value.manager)); }
function canCancel(t) {
  if (t.kind === 'REQUEST') return t.status === 'REQUESTED';
  if (t.kind === 'SEND') return t.status === 'SENT' && me.value.manager;
  return t.kind === 'RETURN' && t.status === 'SENT';
}
function periodFrom(p) {
  const x = new Date();
  if (p === 'm') return iso(-(x.getDate() - 1));
  return iso(-(Number(p) - 1));
}

async function loadCards() {
  try {
    const [mm, cc] = await Promise.all([java.get('/depots/me'), java.get('/depots')]);
    me.value = mm || { manager: false };
    cards.value = cc || [];
    if (!me.value.manager) {
      sel.value = me.value.depotId || '';
      if (sel.value && tab.value === 'bilan') tab.value = 'caisse';
    } else {
      const [t, r] = await Promise.all([java.get('/depots/transfers', { limit: 300 }), java.get('/depots/remittances')]);
      allTransfers.value = t || [];
      allRemittances.value = r || [];
    }
  } catch (e) { ui.error(e); cards.value = []; }
}

function open(id) { sel.value = id; tab.value = 'bilan'; }

async function loadTab() {
  const id = sel.value;
  if (!id) return;
  try {
    const sess = java.get(`/depots/${id}/session`).then((s) => { sessionNow.value = s || null; });
    if (tab.value === 'bilan') { stats.value = null; stats.value = await java.get(`/depots/${id}/overview`, { from: periodFrom(period.value) }); }
    else if (tab.value === 'caisse' || tab.value === 'stock') stockRows.value = await java.get(`/depots/${id}/stock`);
    else if (tab.value === 'trf') transfers.value = await java.get('/depots/transfers', { depotId: id, limit: 300 });
    else if (tab.value === 'ventes') sales.value = await java.get(`/depots/${id}/sales`, { from: salesFrom.value, to: salesTo.value });
    else if (tab.value === 'fin') {
      [sessions.value, expenses.value, remittances.value] = await Promise.all([java.get(`/depots/${id}/sessions`), java.get(`/depots/${id}/expenses`), java.get('/depots/remittances', { depotId: id })]);
    } else if (tab.value === 'journal') journal.value = await java.get(`/depots/${id}/journal`);
    await sess;
  } catch (e) { ui.error(e); }
}
watch([sel, tab], loadTab);

// ---------------------------------------------------------------- fiche du dépôt
async function editDepot(dep) {
  const cands = await java.get('/depots/candidates').catch(() => []);
  const current = dep && dep.managers && dep.managers[0] ? dep.managers[0].userId : '';
  const opts = [{ value: '', label: '— aucun compte rattaché —' }, ...cands.map((c) => ({ value: c.userId, label: c.name + ' (' + c.username + ')' + (c.depotId && (!dep || c.depotId !== dep.id) ? ' · déjà au ' + depotName(c.depotId) : '') }))];
  const r = await ui.form({
    title: dep ? 'Fiche du dépôt' : 'Nouveau dépôt',
    message: dep ? 'Désactiver un dépôt bloque son gérant ; ses données restent consultables ici.' : 'Le dépôt aura son propre stock, sa caisse et ses ventes. Le compte du gérant se crée dans Administration › Utilisateurs (profil « Gérant de dépôt »).',
    icon: 'store',
    fields: [
      { key: 'name', label: 'Nom du dépôt *', value: dep ? dep.name : '' },
      { key: 'address', label: 'Adresse', value: dep ? dep.address || '' : '' },
      { key: 'phone', label: 'Téléphone', value: dep ? dep.phone || '' : '' },
      { key: 'manager', label: 'Compte du gérant', type: 'select', options: opts, value: current },
      { key: 'managerName', label: 'Nom du gérant (affiché)', value: dep ? dep.managerName || '' : '' },
      { key: 'notes', label: 'Notes', type: 'textarea', value: dep ? dep.notes || '' : '' },
      ...(dep ? [{ key: 'active', label: 'État', type: 'select', options: [{ value: 'yes', label: 'Actif' }, { value: 'no', label: 'Désactivé' }], value: dep.active ? 'yes' : 'no' }] : [])
    ],
    okLabel: dep ? 'Enregistrer' : 'Créer le dépôt'
  });
  if (!r) return;
  if (!String(r.name || '').trim()) return ui.toast('Donnez un nom au dépôt.', true);
  const body = { name: r.name, address: r.address, phone: r.phone, managerName: r.managerName, notes: r.notes, active: dep ? r.active === 'yes' : true, managerUserIds: r.manager ? [r.manager] : [] };
  const saved = await ui.run('Enregistrement...', () => (dep ? java.put(`/depots/${dep.id}`, body) : java.post('/depots', body)));
  if (!saved) return;
  ui.toast(dep ? 'Dépôt enregistré.' : 'Dépôt créé : envoyez-lui son premier stock depuis l\'officine.');
  await loadCards();
  if (!dep) { sel.value = saved.id; tab.value = 'stock'; } else loadTab();
}

// ---------------------------------------------------------------- caisse
function addToCart(o) {
  const r = o && o.row ? o.row : o;
  if (!r) return;
  const l = cart.value.find((x) => x.id === r.productId);
  if (l) {
    if (num(l.q) >= r.quantity) { ui.toast('Stock du dépôt insuffisant (' + r.quantity + ').', true); return; }
    l.q = num(l.q) + 1;
  } else cart.value.push({ id: r.productId, name: r.name, q: 1, pu: r.salePrice, max: r.quantity });
  pick.value = '';
}

async function pay() {
  if (!cart.value.length) return;
  for (const l of cart.value) {
    if (!(num(l.q) > 0)) return ui.toast('Quantité invalide pour ' + l.name + '.', true);
    if (num(l.q) > l.max) return ui.toast('Stock du dépôt insuffisant pour ' + l.name + ' (' + l.max + ').', true);
  }
  if (mode.value === 'CREDIT' && !client.value.trim()) return ui.toast('Indiquez le client pour une vente à crédit.', true);
  const paid = mode.value === 'CASH' ? (recu.value === '' || recu.value == null ? total.value : num(recu.value)) : null;
  if (mode.value === 'CASH' && paid < total.value) return ui.toast('Montant reçu insuffisant.', true);
  const s = await ui.run('Encaissement...', () => java.post(`/depots/${sel.value}/sales`, { lines: cart.value.map((l) => ({ productId: l.id, quantity: num(l.q) })), customerName: client.value, paymentMode: mode.value, paid }));
  if (!s) return;
  cart.value = []; client.value = ''; recu.value = ''; mode.value = 'CASH';
  loadTab();
  const change = s.paymentMode === 'CASH' ? s.paid - s.total : 0;
  const again = await ui.ask({ title: 'Vente ' + s.number + ' enregistrée', message: 'Total ' + m(s.total) + ' · ' + MODE[s.paymentMode] + (change > 0 ? ' · monnaie à rendre ' + m(change) : ''), icon: 'check', buttons: [{ label: 'Fermer', value: false, cls: 'secondary' }, { label: 'Imprimer le ticket', value: true, cls: 'primary' }] });
  if (again) printSale(s);
}

async function openSession() {
  const r = await ui.form({ title: 'Ouvrir la caisse du dépôt', message: 'Comptez les espèces présentes dans le tiroir.', icon: 'drawer', fields: [{ key: 'f', label: 'Fond de caisse (FCFA)', type: 'number', value: 10000 }], okLabel: 'Ouvrir la caisse' });
  if (!r) return;
  const s = await ui.run('Ouverture...', () => java.post(`/depots/${sel.value}/session/open`, { openingFloat: Math.max(0, Math.round(num(r.f))) }));
  if (s) { sessionNow.value = s; ui.toast('Caisse du dépôt ouverte.'); loadTab(); }
}

async function closeSession() {
  const s = sessionNow.value;
  if (!s) return;
  const t = s.totals;
  const r = await ui.form({
    title: 'Fermer la caisse ' + s.number, icon: 'drawer',
    message: 'Attendu dans le tiroir : ' + m(t.expectedCash) + ' (fond ' + m(s.openingFloat) + ' + espèces ' + m(t.cash) + ' − dépenses ' + m(t.expenses) + ' − versements ' + m(t.remittances) + '). Wave ' + m(t.wave) + ', Orange Money ' + m(t.orangeMoney) + ', carte ' + m(t.card) + ', crédit ' + m(t.credit) + '.',
    fields: [{ key: 'c', label: 'Espèces comptées dans le tiroir', type: 'number', value: t.expectedCash }], okLabel: 'Fermer la caisse'
  });
  if (!r) return;
  const counted = Math.max(0, Math.round(num(r.c)));
  const done = await ui.run('Fermeture...', () => java.post(`/depots/${sel.value}/session/close`, { countedCash: counted }));
  if (!done) return;
  const diff = counted - t.expectedCash;
  ui.toast(diff ? 'Caisse fermée avec un écart de ' + m(diff) + '.' : 'Caisse fermée, sans écart.', !!diff);
  sessionNow.value = null;
  loadTab();
}

async function newExpense() {
  const r = await ui.form({ title: 'Dépense du dépôt', message: 'Payée avec les espèces du dépôt : elle est déduite des espèces à verser au titulaire.', icon: 'wallet', fields: [{ key: 'label', label: 'Libellé *' }, { key: 'amount', label: 'Montant (FCFA) *', type: 'number' }] });
  if (!r) return;
  const amount = Math.round(num(r.amount));
  if (!String(r.label || '').trim() || amount <= 0) return ui.toast('Libellé et montant obligatoires.', true);
  if (await ui.run('Enregistrement...', () => java.post(`/depots/${sel.value}/expenses`, { label: r.label, amount }))) { ui.toast('Dépense enregistrée.'); loadTab(); }
}

async function newRemittance() {
  const st = await java.get(`/depots/${sel.value}/overview`).catch(() => null);
  const due = st ? st.cashDue : 0;
  const r = await ui.form({
    title: 'Déclarer un versement au titulaire', icon: 'upload',
    message: 'Espèces à verser actuellement : ' + m(due) + '.' + (me.value.manager ? '' : ' Le titulaire confirmera la réception.'),
    fields: [{ key: 'amount', label: 'Montant versé (FCFA) *', type: 'number', value: due || '' }, { key: 'method', label: 'Moyen', type: 'select', options: REM_METHODS, value: 'Wave' }, { key: 'reference', label: 'Référence (n° de transaction, bordereau...)' }],
    okLabel: 'Déclarer'
  });
  if (!r) return;
  const amount = Math.round(num(r.amount));
  if (amount <= 0) return ui.toast('Montant invalide.', true);
  if (await ui.run('Enregistrement...', () => java.post(`/depots/${sel.value}/remittances`, { amount, method: r.method, reference: r.reference }))) {
    ui.toast(me.value.manager ? 'Versement enregistré.' : 'Versement déclaré : le titulaire doit le confirmer.');
    loadTab();
  }
}

async function confirmRem(r) {
  if (!(await ui.confirm('Confirmer le versement', 'Vous avez bien reçu ' + m(r.amount) + ' (' + r.method + (r.reference ? ', réf. ' + r.reference : '') + ') ?', 'Confirmer la réception'))) return;
  if (await ui.run('Confirmation...', () => java.post(`/depots/remittances/${r.id}/confirm`))) {
    ui.toast('Versement confirmé.');
    if (sel.value) loadTab(); else loadCards();
  }
}

// ---------------------------------------------------------------- stock
async function adjust(row) {
  const r = await ui.form({
    title: 'Corriger le stock : ' + row.name, icon: 'edit',
    message: 'Stock actuel du dépôt : ' + row.quantity + ' boîte(s). La correction est notée au journal avec votre nom.',
    fields: [{ key: 'q', label: 'Quantité comptée (boîtes)', type: 'number', value: row.quantity }, { key: 'why', label: 'Motif', type: 'select', options: ['Inventaire', 'Casse', 'Périmé', 'Erreur de saisie', 'Autre'], value: 'Inventaire' }]
  });
  if (!r) return;
  const q = Math.round(num(r.q));
  if (q < 0 || q === row.quantity) return;
  const rows = await ui.run('Correction...', () => java.post(`/depots/${sel.value}/stock/adjust`, { productId: row.productId, countedQty: q, reason: r.why }));
  if (rows) { stockRows.value = rows; ui.toast('Stock corrigé.'); }
}

// ---------------------------------------------------------------- transferts
async function newTransfer(kind, pre, requestId, depotId) {
  if (depotId) sel.value = depotId;
  if (kind === 'RETURN') stockRows.value = await java.get(`/depots/${sel.value}/stock`).catch(() => []);
  else await pos.ensureCatalog();
  tf.value = { kind, lines: pre || [], note: requestId ? 'Demande servie' : '', requestId: requestId || null, pick: '' };
}

function tfAdd(o) {
  const r = o && o.row;
  if (!r || tf.value.lines.some((l) => l.id === r.id)) { tf.value.pick = ''; return; }
  if (tf.value.kind !== 'REQUEST' && r.max <= 0) { ui.toast('Plus de stock disponible pour ' + r.name + '.', true); return; }
  tf.value.lines.push({ ...r, q: tf.value.kind === 'REQUEST' ? 10 : Math.max(1, Math.min(r.max, 10)) });
  tf.value.pick = '';
}

async function tfSave() {
  const F = tf.value;
  const lines = F.lines.filter((l) => num(l.q) > 0);
  if (!lines.length) return ui.toast('Indiquez des quantités.', true);
  if (F.kind !== 'REQUEST') {
    const over = lines.find((l) => num(l.q) > l.max);
    if (over) return ui.toast((F.kind === 'SEND' ? 'Stock de l\'officine' : 'Stock du dépôt') + ' insuffisant pour ' + over.name + ' (' + over.max + ').', true);
  }
  const path = { SEND: 'send', REQUEST: 'request', RETURN: 'return' }[F.kind];
  const t = await ui.run('Enregistrement...', () => java.post(`/depots/${sel.value}/transfers/${path}`, { lines: lines.map((l) => ({ productId: l.id, quantity: Math.round(num(l.q)) })), note: F.note, requestId: F.requestId }));
  if (!t) return;
  tf.value = null;
  if (F.kind === 'SEND') pos.invalidate();
  ui.toast({ SEND: 'Transfert ' + t.number + ' envoyé : le gérant du dépôt le réceptionnera.', REQUEST: 'Demande ' + t.number + ' envoyée au titulaire.', RETURN: 'Retour ' + t.number + ' enregistré : l\'officine le réceptionnera.' }[F.kind]);
  if (tab.value !== 'trf') tab.value = 'trf'; else loadTab();
  if (me.value.manager) loadCards();
}

async function serve(t) {
  await pos.ensureCatalog();
  const lines = t.lines.map((l) => {
    const p = pos.productMap.get(String(l.productId));
    const max = p ? Math.max(0, Math.floor(num(p.CurrentStock))) : 0;
    return { id: l.productId, name: l.productName, max, q: Math.min(l.quantity, max) };
  });
  if (sel.value !== t.depotId) sel.value = t.depotId;
  tf.value = { kind: 'SEND', lines, note: 'Demande ' + t.number, requestId: t.id, pick: '' };
}

function openReceive(t) {
  rc.value = { t, note: '', lines: t.lines.map((l) => ({ id: l.id, name: l.productName, q: l.quantity, r: l.quantity, lots: l.lots })) };
}

async function receive() {
  const R = rc.value;
  const bad = R.lines.find((l) => num(l.r) < 0 || num(l.r) > l.q);
  if (bad) return ui.toast('Quantité reçue invalide pour ' + bad.name + ' (0 à ' + bad.q + ').', true);
  const t = await ui.run('Réception...', () => java.post(`/depots/transfers/${R.t.id}/receive`, { lines: R.lines.map((l) => ({ lineId: l.id, receivedQty: Math.round(num(l.r)) })), note: R.note }));
  if (!t) return;
  rc.value = null;
  if (t.kind === 'RETURN') pos.invalidate();
  ui.toast(t.status === 'RECEIVED_GAP' ? 'Réception enregistrée avec écart (visible du titulaire).' : 'Réception enregistrée.', t.status === 'RECEIVED_GAP');
  if (sel.value) loadTab();
  if (me.value.manager) loadCards();
}

async function cancelTransfer(t) {
  const why = await ui.prompt('Annuler ' + t.number, t.kind === 'SEND' ? 'Motif (le stock revient à l\'officine)' : t.kind === 'RETURN' ? 'Motif (le stock revient au dépôt)' : 'Motif', '', { okLabel: 'Annuler le transfert' });
  if (why === null) return;
  if (await ui.run('Annulation...', () => java.post(`/depots/transfers/${t.id}/cancel`, { reason: why }))) {
    if (t.kind === 'SEND') pos.invalidate();
    ui.toast(t.number + ' annulé.');
    loadTab();
  }
}

// ---------------------------------------------------------------- ventes
async function voidSale(s) {
  const why = await ui.prompt('Annuler la vente ' + s.number, 'Motif (obligatoire) : les produits reviennent dans le stock du dépôt', '', { okLabel: 'Annuler la vente' });
  if (why === null) return;
  if (String(why).trim().length < 3) return ui.toast('Indiquez le motif.', true);
  if (await ui.run('Annulation...', () => java.post(`/depots/sales/${s.id}/void`, { reason: why }))) { ui.toast('Vente annulée.'); loadTab(); }
}

function printSale(s) {
  const st = session.settings || {};
  const dep = D.value || {};
  const esc = (t) => String(t ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(s.number)}</title><style>${receiptCss('3 inch')}</style></head><body>` +
    `<div class="c biz"><h1>${esc(st.BusinessName)}</h1><p>${esc(dep.name)}</p><p>${esc([dep.address, dep.phone].filter(Boolean).join(' · '))}</p></div><hr>` +
    `<p style="margin:2px 0">Ticket <b>${esc(s.number)}</b><br>${esc(dt(s.soldAt))} · ${esc(s.soldBy)}${s.customerName ? '<br>Client : ' + esc(s.customerName) : ''}</p><hr>` +
    `<table>${s.lines.map((l) => `<tr><td>${l.quantity} x ${esc(l.productName)}</td><td class="num">${esc(m(l.quantity * l.unitPrice))}</td></tr>`).join('')}</table><hr>` +
    `<table><tr class="grand"><td>TOTAL</td><td class="num">${esc(m(s.total))}</td></tr><tr><td>${esc(MODE[s.paymentMode] || s.paymentMode)}</td><td class="num">${esc(m(s.paymentMode === 'CASH' ? s.paid : s.total))}</td></tr>` +
    (s.paymentMode === 'CASH' && s.paid > s.total ? `<tr><td>Monnaie rendue</td><td class="num">${esc(m(s.paid - s.total))}</td></tr>` : '') + '</table>' +
    (s.status === 'VOID' ? '<hr><div class="c"><b>VENTE ANNULÉE</b></div>' : '') +
    '<div class="c foot">Merci de votre visite</div></body></html>';
  printHtml(html);
}

// ---------------------------------------------------------------- clavier (caisse)
function onKey(e) {
  // mêmes touches que la caisse de l'officine (F9 reste au tiroir-caisse)
  if (!sel.value || tab.value !== 'caisse' || !sessionNow.value || tf.value || rc.value || tv.value || ui.dialog || (window.__modalStack || []).length) return;
  if (e.key === 'F4') { e.preventDefault(); pay(); return; }
  if ((e.key === 'Delete' || e.key === 'F8') && cart.value.length) {
    const t = e.target;
    if (e.key === 'Delete' && t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA') && t.value) return;
    e.preventDefault();
    cart.value.pop();
  }
}
onMounted(() => { loadCards(); window.addEventListener('keydown', onKey); });
onBeforeUnmount(() => window.removeEventListener('keydown', onKey));
</script>

<style scoped>
.dpCards{display:grid;grid-template-columns:repeat(auto-fill,minmax(280px,1fr));gap:14px}
.dpCard{background:var(--card);border:1px solid var(--line);border-radius:16px;padding:16px;cursor:pointer;box-shadow:var(--shadow-sm);transition:.15s;text-align:left;font:inherit;color:inherit}
.dpCard:hover{border-color:var(--brand);transform:translateY(-1px)}
.dpCard h4{margin:0 0 2px;font-size:16px}
.dpCard small{color:var(--muted)}
.dpNums{display:grid;grid-template-columns:1fr 1fr;gap:10px;margin-top:12px}
.dpNums b{display:block;font-size:15px}
.dpNums span{font-size:11.5px;color:var(--muted)}
.dpHead{display:flex;gap:10px;align-items:center;flex-wrap:wrap}
.dpPos{display:grid;grid-template-columns:minmax(0,1.6fr) minmax(280px,1fr);gap:14px;align-items:start}
@media (max-width:900px){.dpPos{grid-template-columns:1fr}}
</style>
