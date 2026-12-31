<template>
  <!-- ===== liste des inventaires ===== -->
  <template v-if="!cur">
    <PageHead title="Inventaires" sub="Comptage lot par lot, à plusieurs et à l'aveugle, pendant que la pharmacie reste ouverte.">
      <button v-if="session.canWrite('inventories')" class="btn primary" @click="openNew"><AppIcon name="plus" :size="15" />Créer un inventaire</button>
    </PageHead>
    <div class="sumChips">
      <div class="sumChip">Seuil d'alerte des écarts<b>{{ threshold }} unité(s)</b></div>
      <button v-if="session.isAdmin" class="btn ghost sm" @click="setThreshold">Modifier le seuil</button>
    </div>
    <DataTable :rows="list || []" :columns="listCols" empty-icon="layers">
      <template #cell-InvID="{ row }"><a href="#" @click.prevent="open(row.InvID)"><b>{{ row.InvID }}</b></a></template>
      <template #cell-Mode="{ row }">{{ KIND[row.Kind || 'stock'] }}</template>
      <template #cell-Scope="{ row }">{{ scopeLabel(row) }}</template>
      <template #cell-Status="{ value }"><span class="pill" :class="value === 'Validated' ? 'ok' : value === 'Cancelled' ? 'bad' : 'warn'">{{ IST[value] }}</span></template>
      <template #actions="{ row }"><button class="rowBtn" title="Ouvrir" @click="open(row.InvID)"><AppIcon name="eye" :size="14" /></button></template>
    </DataTable>
    <div class="card" style="margin-top:14px"><div class="cardBody fHint" style="line-height:1.7">
      <b>Bonnes pratiques.</b> Un ou plusieurs rayons par personne, les lettres pour partager un grand rayon. Scanner une boîte puis taper la quantité du lot.
      Compter les produits qui se vendent beaucoup à l'ouverture ou à la fermeture. Un même lot en rayon et en réserve : deux comptages qui s'additionnent.
      Un inventaire partiel ne touche qu'aux articles comptés : on peut faire un rayon par jour. Un article compté prend exactement la quantité comptée, tous lots confondus : comptez-en tous les lots.
    </div></div>
  </template>

  <!-- ===== un inventaire ===== -->
  <template v-else>
    <PageHead :title="cur.inventory.Title" :sub="cur.inventory.InvID + ' · ' + cur.inventory.KindLabel + (cur.inventory.Kind === 'dispensation' ? ' · délivrés du ' + fmtDate(cur.inventory.PeriodFrom) + ' au ' + fmtDate(cur.inventory.PeriodTo) : ' · ' + scopeLabel(cur.inventory))">
      <button class="btn ghost" @click="close"><AppIcon name="x" :size="15" />Liste</button>
      <button class="btn secondary" @click="exportXlsx"><AppIcon name="download" :size="15" />Excel</button>
      <button v-if="st === 'Validated' && cur.owner && canW && !cur.inventory.Imported" class="btn secondary" @click="resume"><AppIcon name="refresh" :size="15" />Reprendre l'inventaire</button>
      <button v-if="st === 'Validated' && cur.owner" class="btn primary" @click="openReport(false)"><AppIcon name="doc" :size="15" />Rapport d'inventaire</button>
      <template v-if="canW">
        <button v-if="st === 'Draft'" class="btn primary" @click="act('start', 'Démarrer le comptage', 'Le stock de chaque lot est noté maintenant (« Début ») ; les rayons comptés sont verrouillés jusqu\'à la fin.')"><AppIcon name="play" :size="15" />Démarrer le comptage</button>
        <template v-if="st === 'Counting'">
          <button class="btn teal" @click="showQr"><AppIcon name="users" :size="15" />Ajouter des compteurs</button>
          <button class="btn secondary" @click="countHere"><AppIcon name="pos" :size="15" />Compter avec ce poste</button>
          <button class="btn secondary" @click="declare"><AppIcon name="plus" :size="15" />Déclarer un lot</button>
          <button class="btn secondary" @click="unknownForm"><AppIcon name="alert" :size="15" />Produit inconnu</button>
          <button class="btn primary" @click="finish"><AppIcon name="check" :size="15" />Terminer le comptage</button>
        </template>
      </template>
      <template v-if="cur.owner">
        <button v-if="st === 'ToValidate'" class="btn secondary" @click="act('reopen', 'Rouvrir le comptage', 'L\'équipe pourra de nouveau compter.')"><AppIcon name="refresh" :size="15" />Rouvrir</button>
        <button v-if="st === 'ToValidate' || st === 'Counting'" class="btn primary" @click="validateOpen = true"><AppIcon name="check" :size="15" />{{ resuming ? 'Valider la reprise' : 'Valider et corriger le stock' }}</button>
        <button v-if="resuming" class="btn danger" @click="act('cancel', 'Annuler la reprise', 'Les comptages faits pendant la reprise sont retirés ; l\'inventaire redevient validé, sans toucher au stock. Les fiches créées restent au catalogue.', true)"><AppIcon name="x" :size="15" />Annuler la reprise</button>
        <button v-else-if="['Draft', 'Counting', 'ToValidate'].includes(st)" class="btn danger" @click="act('cancel', 'Annuler l\'inventaire', 'Il est fermé sans toucher au stock ; les téléphones sont déconnectés.', true)"><AppIcon name="x" :size="15" />Annuler</button>
      </template>
    </PageHead>

    <div class="sumChips">
      <div class="sumChip">État<b>{{ resuming ? 'Reprise en cours' : IST[st] }}</b></div>
      <div class="sumChip">Lots<b>{{ cur.summary.lots }}</b></div>
      <div class="sumChip">Comptés<b>{{ cur.summary.counted }} / {{ cur.summary.lots }}</b></div>
      <div v-if="cur.inventory.Mode === 'check'" class="sumChip">Lots attendus trouvés<b>{{ cur.summary.found }} / {{ cur.summary.expectedFound }}</b></div>
      <template v-if="cur.owner && cur.inventory.Mode === 'count'">
        <template v-if="st !== 'Validated'">
          <div class="sumChip">Écarts au-delà du seuil<b :style="{ color: cur.summary.overThreshold ? 'var(--danger)' : '' }">{{ cur.summary.overThreshold }}</b></div>
          <div class="sumChip">Ventes à classer<b :style="{ color: cur.summary.pendingDecisions ? 'var(--warnc)' : '' }">{{ cur.summary.pendingDecisions }}</b></div>
        </template>
        <div class="sumChip">Écart de valeur<b :style="{ color: cur.summary.gapValue < 0 ? 'var(--danger)' : 'var(--price)' }">{{ m(cur.summary.gapValue) }}</b></div>
      </template>
      <div v-if="cur.inventory.qrActive" class="sumChip">QR code<b style="color:var(--price)">actif</b></div>
      <div v-if="cur.inventory.DefaultExpiry && ['Draft', 'Counting', 'ToValidate'].includes(st)" class="sumChip" title="Proposée aux compteurs quand le lot n'a pas de date connue ; ils l'ajustent en lisant la boîte">Péremption proposée<b>{{ monthTxt(cur.inventory.DefaultExpiry) }}</b></div>
      <button v-if="canW && cur.inventory.DefaultExpiry && ['Draft', 'Counting', 'ToValidate'].includes(st)" class="btn ghost sm" @click="setDefaultExpiry">Modifier</button>
    </div>

    <!-- reprise d'un inventaire validé -->
    <div v-if="resuming" class="card mb14" style="border-color:var(--primary)"><div class="cardBody" style="line-height:1.6">
      <b>Reprise de l'inventaire validé le {{ whenTxt(cur.inventory.ValidatedAt) }}</b>
      <p class="fHint" style="margin:4px 0 0">Comptez ce qui n'a pas encore été compté : articles créés depuis la validation, produits inconnus devenus des fiches, boîtes oubliées. Les comptages déjà validés ne se modifient plus.
        À la validation de la reprise, <b>un article compté pour la première fois prend la quantité comptée</b> ; <b>pour un article déjà compté, les boîtes saisies s'ajoutent</b> à son stock du moment (les ventes et réceptions faites depuis sont gardées). Les articles non comptés pendant la reprise ne changent pas.</p>
    </div></div>

    <!-- compteurs -->
    <div v-if="cur.counters.length" class="card mb14">
      <div class="cardHead"><h3><AppIcon name="users" :size="16" /> Compteurs</h3></div>
      <div class="cardBody counters">
        <div v-for="c in cur.counters" :key="c.CounterID" class="counter" :class="{ off: c.Disconnected === 'YES' }">
          <div><b>{{ c.Name }}</b> <small>{{ c.Via === 'pc' ? '(ordinateur)' : '(téléphone)' }}</small></div>
          <div class="fHint" style="margin:2px 0">{{ c.entries }} comptage(s) · vu à {{ (c.LastSeen || '').slice(11, 16) }}<span v-if="c.current"> · compte : {{ c.current }}</span></div>
          <div v-if="c.zones.length || c.RangeFrom" class="fHint" style="margin:0">Part : {{ c.zones.join(', ') }} {{ c.RangeFrom || c.RangeTo ? '(' + (c.RangeFrom || 'A') + ' à ' + (c.RangeTo || 'Z') + ')' : '' }} · {{ c.partCounted }} / {{ c.partTotal }} lot(s) compté(s)</div>
          <div v-if="c.Finished === 'YES'" class="pill ok" style="margin-top:4px">✓ A terminé</div>
          <div v-if="c.Disconnected !== 'YES' && canW && st === 'Counting'" class="rowFlex" style="margin-top:6px;gap:5px">
            <button class="btn ghost sm" @click="part(c)">Rayons</button>
            <button v-if="c.Via === 'phone'" class="btn ghost sm" @click="disconnect(c)">Déconnecter</button>
          </div>
        </div>
      </div>
    </div>

    <!-- produits inconnus -->
    <div v-if="cur.unknowns.some((u) => u.Status === 'Pending')" class="card mb14" style="border-color:var(--warnc)">
      <div class="cardHead"><h3><AppIcon name="alert" :size="16" /> Produits inconnus du logiciel</h3></div>
      <div class="cardBody">
        <div v-for="u in cur.unknowns.filter((x) => x.Status === 'Pending')" :key="u.UnkID" class="tRow" style="flex-wrap:wrap;gap:6px">
          <span class="tl"><b>{{ u.Name || '(sans nom)' }}</b> · code {{ u.Barcode || '-' }} · lot {{ u.LotNo || '-' }} {{ u.ExpiryDate }} · {{ fmtNum(u.Qty) }} boîte(s) · {{ u.Zone }} · signalé par {{ u.CounterName }}</span>
          <span v-if="cur.owner" class="rowFlex" style="gap:5px"><template v-if="st !== 'Validated'"><button class="btn secondary sm" @click="resolve(u, 'link')">Associer à une fiche</button><button class="btn primary sm" @click="resolve(u, 'create')">Créer la fiche</button></template><button class="btn ghost sm" @click="resolve(u, 'dismiss')">Écarter</button></span>
        </div>
        <div v-if="st === 'Validated' && cur.owner" class="rowFlex" style="gap:8px;margin-top:8px;flex-wrap:wrap">
          <span class="fHint" style="margin:0">Inventaire validé : reprenez-le pour créer ces fiches (ou les associer à une fiche existante) et ajouter leur comptage au stock.</span>
          <button v-if="canW && !cur.inventory.Imported" class="btn primary sm" @click="resume"><AppIcon name="refresh" :size="14" />Reprendre l'inventaire</button>
        </div>
      </div>
    </div>

    <!-- garde-fou : comptages en double -->
    <div v-if="(cur.duplicates || []).length && cur.inventory.Status !== 'Validated'" class="card mb14" style="border-color:var(--warnc)">
      <div class="cardBody rowFlex" style="gap:10px;flex-wrap:wrap">
        <span class="tl"><b>⚠ {{ cur.duplicates.length }} article(s) compté(s) plusieurs fois</b> : même lot, même date et même quantité, ou même compteur au même rayon. Retirez les saisies en double avant de valider (ex. un compteur qui a rouvert le lien et recompté les mêmes boîtes).</span>
        <button class="btn secondary sm" @click="filter = 'dups'">Voir les lignes</button>
        <button v-if="cur.owner && canW" class="btn primary sm" @click="validateOpen = true">Vérifier les doublons</button>
      </div>
    </div>

    <!-- inventaire validé : résultat (attendu au moment de la validation, compté, écart) -->
    <div v-if="hasResults" class="seg mb14">
      <button type="button" :class="{ on: view === 'results' }" @click="view = 'results'">Résultat ({{ cur.resultRows.length }})</button>
      <button type="button" :class="{ on: view === 'counts' }" @click="view = 'counts'">Comptages ({{ cur.items.length }})</button>
    </div>
    <DataTable v-if="hasResults && view === 'results'" :rows="cur.resultRows" :columns="resultCols" row-key="key" :per="50" empty-icon="layers" empty-text="Aucun article corrigé."
      :export-name="'Resultat_' + cur.inventory.InvID" :export-title="'Résultat de l\'inventaire ' + cur.inventory.InvID">
      <template #cell-ProductName="{ row }"><b>{{ row.ProductName }}</b><small class="sub" style="display:block">{{ lotLine(row) }}</small></template>
      <template #cell-gap="{ row }"><b :style="{ color: row.gap < 0 ? 'var(--danger)' : row.gap > 0 ? 'var(--price)' : '' }">{{ row.gap > 0 ? '+' : '' }}{{ qn(row, row.gap, true) || '0' }}</b></template>
    </DataTable>

    <!-- lots -->
    <template v-if="!hasResults || view === 'counts'">
    <!-- avancement du comptage (toute l'équipe, relu toutes les 5 s) -->
    <div v-if="cur.summary.lots" class="invProgress">
      <span><b>{{ cur.summary.counted }}</b> / {{ cur.summary.lots }} lots comptés</span>
      <div class="bar"><span :style="{ width: Math.round((cur.summary.counted / cur.summary.lots) * 100) + '%' }"></span></div>
      <b>{{ Math.round((cur.summary.counted / cur.summary.lots) * 100) }} %</b>
    </div>
    <div ref="tableTop" class="rowFlex" style="margin-bottom:8px;gap:6px;flex-wrap:wrap">
      <input v-model="q" type="text" placeholder="Médicament, lot, rayon..." style="max-width:260px">
      <button v-for="(l, k) in FILTERS" :key="k" class="btn sm" :class="filter === k ? 'primary' : 'ghost'" @click="filter = k">{{ l }} <span class="fCount">{{ filterCounts[k] }}</span></button>
      <span style="flex:1"></span>
      <span class="fHint" style="margin:0">{{ shown.length }} lot(s)</span>
    </div>
    <div v-if="shown.length > PER_OPTS[0]" class="invPager" style="margin:0 0 8px">
      <button class="btn secondary sm" :disabled="page <= 1" title="Première page" @click="goPage(1)">«</button>
      <button class="btn secondary" :disabled="page <= 1" @click="goPage(page - 1)">‹ Précédent</button>
      <span class="pgInfo"><span class="pgLine">Page <select v-model.number="page" aria-label="Aller à la page"><option v-for="n in pageCount" :key="n" :value="n">{{ n }}</option></select> / {{ pageCount }}</span>
        <small>lots {{ (page - 1) * per + 1 }} à {{ Math.min(page * per, shown.length) }} sur {{ shown.length }}</small></span>
      <button class="btn primary" :disabled="page >= pageCount" @click="goPage(page + 1)">Suivant ›</button>
      <button class="btn secondary sm" :disabled="page >= pageCount" title="Dernière page" @click="goPage(pageCount)">»</button>
      <label class="pgPer">Lots par page <select v-model.number="per"><option v-for="n in PER_OPTS" :key="n" :value="n">{{ n }}</option></select></label>
    </div>
    <div class="tScroll"><table class="dt compact invTbl">
      <thead><tr><th style="width:28px"></th><th>Médicament</th>
        <template v-if="gapCols"><th class="num">Attendu</th></template>
        <th class="num">{{ cur.inventory.Mode === 'check' ? 'Constat' : 'Compté' }}</th><th v-if="gapCols" class="num">Écart</th><th>Par</th><th v-if="canCount"></th></tr></thead>
      <tbody>
        <template v-for="it in pageRows" :key="it.ItemID">
          <tr :class="{ gapRow: gapCols && it.gap !== null && Math.abs(it.gap) > cur.summary.threshold }">
            <td><button class="rowBtn" :title="openRows[it.ItemID] ? 'Masquer les comptages' : 'Voir les comptages'" @click="toggle(it.ItemID)">{{ openRows[it.ItemID] ? '▾' : '▸' }}</button></td>
            <td class="dtMain"><b>{{ it.ProductName }}</b><span v-if="it.Declared === 'YES'" class="pill warn" style="margin-left:4px">Déclaré</span><span v-if="it.otherZone" class="pill" style="margin-left:4px">Trouvé en {{ it.otherZone }}</span><span v-if="dupItems.has(it.ItemID)" class="pill bad" style="margin-left:4px" title="Compté plusieurs fois : à vérifier avant la validation">Doublon ?</span>
              <small class="sub" style="display:block">{{ lotLine(it) }}</small></td>
            <template v-if="gapCols"><td class="num" :title="'Stock du lot au début : ' + (qn(it, it.StartQty) || '0')">{{ it.pendingSales.length ? '⚠ ' : '' }}{{ qn(it, it.expected) || '0' }}</td></template>
            <td class="num"><b v-if="cur.inventory.Mode === 'check'">{{ it.constat || '-' }}</b><b v-else>{{ it.counted === null ? '-' : qn(it, it.counted) || '0' }}</b></td>
            <td v-if="gapCols" class="num"><b v-if="it.gap !== null" :style="{ color: it.gap < 0 ? 'var(--danger)' : it.gap > 0 ? 'var(--price)' : '' }">{{ it.gap > 0 ? '+' : '' }}{{ qn(it, it.gap, true) || '0' }}</b></td>
            <td style="font-size:12px">{{ (it.countedBy || []).join(', ') }}</td>
            <td v-if="canCount" style="white-space:nowrap;text-align:right"><button class="btn ghost sm" @click="count(it)">{{ it.counted === null ? 'Compter' : '+ Ajouter' }}</button></td>
          </tr>
          <tr v-if="openRows[it.ItemID]" class="detail"><td></td><td :colspan="nCols - 1">
            <div v-if="!it.entries.length" class="fHint">Pas encore compté.</div>
            <div v-for="e in it.entries" :key="e.EntryID" class="tRow">
              <span class="tl">{{ qn(it, e.Qty) || '0' }} · {{ e.Zone || 'sans rayon' }} · {{ e.CounterName }} · {{ (e.CountedAt || '').slice(11, 16) }}<template v-if="e.ExpiryDate"> · pér. {{ monthTxt(e.ExpiryDate) }}</template><small v-for="(hh, i) in JSON.parse(e.History || '[]')" :key="i" style="display:block;color:var(--muted)">{{ hh.action }} {{ hh.from }} → {{ hh.to }} par {{ hh.by }} à {{ hh.at.slice(11, 16) }}</small></span>
              <span v-if="e.Locked === 'YES'" class="pill ok" title="Compté avant la reprise : déjà appliqué au stock">validé</span>
              <span v-else-if="canCount" class="rowFlex" style="gap:4px"><button class="btn ghost sm" @click="change(e, 'correct')">Corriger</button><button class="btn ghost sm" @click="change(e, 'recount')">Recompter</button></span>
            </div>
            <div v-for="ps in (it.pendingSales || [])" :key="ps.ledgerId" class="tRow" style="color:var(--warn-ink)">
              <span class="tl">⚠ {{ fmtNum(ps.qty) }} vendu(s) à {{ ps.at.slice(11, 16) }} ({{ ps.ref }}) pendant le comptage</span>
              <span v-if="cur.owner" class="rowFlex" style="gap:4px"><button class="btn ghost sm" @click="decide(ps, 'before')">Avant</button><button class="btn ghost sm" @click="decide(ps, 'after')">Après</button></span>
            </div>
          </td></tr>
        </template>
        <tr v-if="!shown.length"><td :colspan="nCols"><div class="empty">Aucun lot.</div></td></tr>
      </tbody>
    </table></div>
    <div v-if="shown.length > PER_OPTS[0]" class="invPager" style="margin-top:10px">
      <button class="btn secondary sm" :disabled="page <= 1" title="Première page" @click="goPage(1, true)">«</button>
      <button class="btn secondary" :disabled="page <= 1" @click="goPage(page - 1, true)">‹ Précédent</button>
      <span class="pgInfo"><span class="pgLine">Page <select v-model.number="page" aria-label="Aller à la page"><option v-for="n in pageCount" :key="n" :value="n">{{ n }}</option></select> / {{ pageCount }}</span>
        <small>lots {{ (page - 1) * per + 1 }} à {{ Math.min(page * per, shown.length) }} sur {{ shown.length }}</small></span>
      <button class="btn primary" :disabled="page >= pageCount" @click="goPage(page + 1, true)">Suivant ›</button>
      <button class="btn secondary sm" :disabled="page >= pageCount" title="Dernière page" @click="goPage(pageCount, true)">»</button>
      <label class="pgPer">Lots par page <select v-model.number="per"><option v-for="n in PER_OPTS" :key="n" :value="n">{{ n }}</option></select></label>
    </div>
    </template>
  </template>

  <!-- nouvel inventaire -->
  <AppModal v-if="nw" title="Créer un inventaire" icon="layers" @close="nw = null">
    <label class="fLab">Type d'inventaire</label>
    <div class="kinds">
      <button v-for="(d, k) in KIND_INFO" :key="k" type="button" class="kind" :class="{ on: nw.kind === k }" @click="nw.kind = k">
        <AppIcon :name="d.icon" :size="20" /><b>{{ KIND[k] }}</b><small>{{ d.txt }}</small>
      </button>
    </div>
    <div class="fGrid">
      <template v-if="nw.kind === 'stock'">
        <div class="field full"><label>Périmètre</label><select v-model="nw.scope"><option value="global">Global (tous les médicaments suivis en stock)</option><option value="zones">Partiel (par rayon)</option></select></div>
      </template>
      <template v-if="nw.kind === 'dispensation'">
        <div class="field"><label>Délivrés du</label><input v-model="nw.periodFrom" type="date"></div>
        <div class="field"><label>au</label><input v-model="nw.periodTo" type="date"></div>
      </template>
      <div v-if="nw.kind === 'opening'" class="field full"><label>Périmètre</label><select v-model="nw.scope"><option value="global">Tout le catalogue (même jamais reçu)</option><option value="zones">Par rayon</option></select></div>
      <div class="field full"><label>Nom</label><input v-model="nw.title" type="text" :placeholder="KIND[nw.kind] + ' du ' + fmtDate(new Date().toISOString().slice(0, 10))"></div>
      <div class="field full"><label>Péremption proposée aux compteurs</label><input v-model="nw.defaultExpiry" type="month">
        <small class="fHint">Préremplie à chaque comptage quand le lot n'a pas de date connue : le compteur l'ajuste en lisant la boîte. Le lot prend la date saisie à la validation.</small></div>
    </div>
    <p class="fHint">{{ KIND_INFO[nw.kind].more }}</p>
    <template v-if="nw.scope === 'zones' && nw.kind !== 'dispensation'">
      <input v-model="zq" type="text" placeholder="Rechercher un rayon..." style="margin:6px 0">
      <div class="zoneList">
        <div v-for="g in zoneGroups" :key="g.prefix">
          <label class="zg"><input type="checkbox" :checked="g.zones.every((z) => nw.zones.includes(z))" @change="toggleGroup(g, $event.target.checked)"> <b>{{ g.prefix }}</b> <small>({{ g.zones.length }})</small></label>
          <label v-for="z in g.zones" :key="z" class="zi"><input v-model="nw.zones" type="checkbox" :value="z"> {{ z }}</label>
        </div>
      </div>
      <label class="switch" style="margin-top:8px"><input v-model="nw.includeNoZone" type="checkbox"><span class="tr"></span>Inclure les médicaments « sans rayon »</label>
      <p class="fHint">{{ nw.zones.length }} rayon(s) choisi(s) · {{ zoneProducts }} médicament(s)</p>
    </template>
    <template #footer><button class="btn primary" @click="create"><AppIcon name="check" :size="15" />Créer le brouillon</button></template>
  </AppModal>

  <!-- ajouter des compteurs : un QR code commun, chaque téléphone relié reçoit sa part (rayons, lettres) -->
  <AppModal v-if="qr" title="Ajouter des compteurs" icon="users" size="lg" @close="closeQr">
    <div class="qrGrid">
      <div class="qrBox">
        <img :src="qr.img" alt="QR code de l'inventaire">
        <ol>
          <li>Faites scanner ce QR code, ou envoyez le lien par WhatsApp.</li>
          <li>Le compteur ouvre le lien, tape son prénom et son nom, puis compte : <b>scan du code-barres</b>, <b>voix</b> ou <b>recherche</b>.</li>
          <li>Chaque comptage arrive ici aussitôt. Donnez à chacun ses rayons pour vous répartir le travail.</li>
        </ol>
        <a class="qrUrl" :href="qr.url" target="_blank" rel="noopener">{{ qr.url.split('?')[0] }}</a>
        <div class="waRow">
          <input v-model="waTo" type="tel" placeholder="Numéro WhatsApp du compteur" aria-label="Numéro WhatsApp du compteur">
          <button class="btn wa" :disabled="!waTo" @click="sendWa"><AppIcon name="whatsapp" :size="15" />Envoyer le lien</button>
        </div>
        <div class="rowFlex" style="gap:6px;justify-content:center;flex-wrap:wrap">
          <button class="btn ghost sm" @click="copyLink"><AppIcon name="copy" :size="13" />Copier le lien</button>
          <a class="btn ghost sm" :href="qr.url" target="_blank" rel="noopener"><AppIcon name="pos" :size="13" />Ouvrir sur ce poste</a>
        </div>
        <p class="fHint" style="text-align:center">QR code valable 7 jours{{ cur && cur.inventory.qrExpiresAt ? ' (jusqu\'au ' + fmtDateTime(cur.inventory.qrExpiresAt) + ')' : '' }}, au nom de {{ session.user.name || session.user.username }}.
          En afficher un nouveau remplace l'ancien sans déconnecter les téléphones déjà reliés. Un téléphone relié le reste, même après « J'ai terminé » : il peut reprendre et corriger ses comptages jusqu'à ce que vous le déconnectiez, ou que l'inventaire soit validé ou annulé (tous les téléphones sont alors déconnectés). Le compteur ne voit jamais le stock attendu.</p>
      </div>
      <div class="phList">
        <h4><AppIcon name="users" :size="15" /> Téléphones reliés <span class="pill">{{ phones.length }}</span></h4>
        <div v-if="!phones.length" class="waiting"><span class="spin"></span>En attente d'un téléphone…</div>
        <div v-for="p in phones" :key="p.CounterID" class="phItem">
          <div class="phTop"><b>{{ p.Name }}</b><span v-if="p.Finished === 'YES'" class="pill ok">✓ a terminé</span><span v-else class="pill">{{ p.entries || 0 }} comptage(s)</span></div>
          <div class="fHint" style="margin:2px 0 6px">{{ p.zones && p.zones.length ? 'Rayons : ' + p.zones.join(', ') : 'Tous les rayons' }}{{ p.RangeFrom || p.RangeTo ? ' · produits de ' + (p.RangeFrom || 'A') + ' à ' + (p.RangeTo || 'Z') : '' }}{{ p.current ? ' · compte : ' + p.current : '' }}</div>
          <div class="rowFlex" style="gap:5px"><button class="btn secondary sm" @click="part(p)"><AppIcon name="layers" :size="13" />Rayons</button><button class="btn ghost sm" @click="disconnect(p)">Déconnecter</button></div>
        </div>
      </div>
    </div>
    <template #footer>
      <button class="btn secondary" :disabled="!phones.length" @click="disconnectPhones"><AppIcon name="x" :size="15" />Déconnecter les téléphones</button>
      <button class="btn ghost" @click="disableQr">Désactiver le lien</button>
      <button class="btn primary" @click="closeQr">Fermer</button>
    </template>
  </AppModal>

  <!-- validation -->
  <AppModal v-if="validateOpen && cur" :title="resuming ? 'Valider la reprise de l\'inventaire' : 'Valider et corriger le stock'" icon="check" size="lg" @close="validateOpen = false">
    <p v-if="stillCounting.length" class="dlgText" style="color:var(--danger)"><b>{{ stillCounting.join(', ') }}</b> n'a pas encore indiqué avoir terminé : vérifiez que ses comptages sont bien arrivés (compteurs en haut de la page) avant de valider.</p>
    <template v-if="resuming">
      <p class="dlgText"><b>Seuls les comptages faits pendant la reprise sont appliqués.</b> Un article compté pour la première fois prend la quantité comptée (ses lots non comptés passent à zéro) ; pour un article déjà compté et validé, les boîtes saisies s'ajoutent à son stock du moment. Les articles non comptés pendant la reprise ne changent pas, même en inventaire de démarrage. Le rapport d'inventaire est recalculé.</p>
      <div class="sumChips"><div class="sumChip">Articles comptés pendant la reprise<b>{{ resumeProducts }}</b></div><div class="sumChip">Écarts au-delà du seuil<b>{{ cur.summary.overThreshold }}</b></div></div>
    </template>
    <template v-else>
    <p class="dlgText"><b>Chaque article compté prend exactement la quantité comptée</b> : c'est comme si on le remettait à zéro avant d'ajouter les comptages. Ses lots non comptés (et un stock négatif) passent à zéro ; les articles non comptés ne changent pas. Aucun lot n'est créé pour un article qui en a déjà un. La validation est définitive.</p>
    <p class="dlgText">Péremptions lues sur les boîtes : les boîtes vont sur le lot de leur date, sinon sur un lot sans date (qui la prend), sinon sur le lot de la date la plus proche, qui garde la date la plus proche. Tous les téléphones compteurs sont déconnectés.</p>
    <p v-if="cur.summary.zeroUncounted" class="dlgText" style="color:var(--danger)"><b>Inventaire de démarrage (ou global de l'ancienne version) : chaque lot en stock qui n'a pas été compté passe à zéro.</b></p>
    <div class="sumChips"><div class="sumChip">Lots comptés<b>{{ cur.summary.counted }}</b></div><div class="sumChip">Non comptés ({{ cur.summary.zeroUncounted ? 'mis à zéro' : 'inchangés' }})<b>{{ cur.summary.toCount }}</b></div>
      <div v-if="cur.inventory.Mode === 'count'" class="sumChip">Écarts au-delà du seuil<b>{{ cur.summary.overThreshold }}</b></div><div class="sumChip">Ventes sans décision (comptées « avant »)<b>{{ cur.summary.pendingDecisions }}</b></div></div>
    </template>
    <div v-if="cur.summary.rackChanges.length" class="card" style="margin:10px 0"><div class="cardBody">
      <b>Trouvés dans un autre rayon que celui de leur fiche</b>
      <label v-for="rc in cur.summary.rackChanges" :key="rc.productId" class="switch" style="display:flex;margin-top:6px"><input v-model="rackSel" type="checkbox" :value="rc.productId"><span class="tr"></span>{{ rc.name }} : {{ rc.from || 'sans rayon' }} → {{ rc.to }}</label>
    </div></div>
    <div v-if="dups.length" class="card" style="margin:10px 0;border-color:var(--warnc)"><div class="cardBody">
      <b>⚠ {{ dups.length }} article(s) compté(s) plusieurs fois</b>
      <p class="dlgText" style="margin:6px 0">Les saisies d'un même article s'additionnent. Si ce sont les mêmes boîtes comptées deux fois, retirez la saisie en trop ; si les boîtes étaient à deux endroits, gardez-les et confirmez plus bas.</p>
      <div class="partly">
        <div v-for="g in dups" :key="g.kind + g.itemId + g.counts[0].id" class="partlyRow">
          <b>{{ g.name }} <small>· lot {{ g.lotNo || 'sans n°' }}{{ g.expiryDate ? ' · ' + monthTxt(g.expiryDate) : '' }}</small></b>
          <small>{{ g.kind === 'EXACT' ? 'Même quantité saisie ' + g.counts.length + ' fois' : 'Même compteur, même rayon, quantités différentes' }} :
            {{ g.counts.map((x) => qn(g, x.qty) + ' par ' + x.by + ' à ' + (x.at || '').slice(11, 16) + (x.zone ? ' (' + x.zone + ')' : '')).join(' ; ') }}</small>
          <span v-if="canW" class="rowFlex" style="gap:5px;margin-top:4px">
            <template v-if="g.counts.some((x) => lockedIds.has(x.id))"><small>Comptage déjà validé : il reste.</small><button class="btn secondary sm" @click="removeDup(g, 'resume')">Retirer la saisie de la reprise</button></template>
            <button v-else-if="g.kind === 'EXACT'" class="btn secondary sm" @click="removeDup(g, 'first')">Retirer le doublon (garder 1 saisie)</button>
            <template v-else><button class="btn secondary sm" @click="removeDup(g, 'last')">Garder la dernière saisie</button><button class="btn ghost sm" @click="removeDup(g, 'first')">Garder la première</button></template>
          </span>
        </div>
      </div>
      <label class="switch" style="display:flex;margin-top:8px"><input v-model="confirmDups" type="checkbox"><span class="tr"></span>Les saisies restantes sont réelles (boîtes à plusieurs endroits) : les additionner</label>
    </div></div>
    <div v-if="partly.length" class="card" style="margin:10px 0"><div class="cardBody">
      <b>{{ partly.length }} article(s) compté(s) sur une partie de leurs lots</b>
      <p class="dlgText" style="margin:6px 0">Un lot en stock de ces articles n'a pas été compté : il passera à zéro (l'article prend la quantité comptée). Souvent, toutes les boîtes ont été saisies sur un seul lot (exemple : lot de reprise sans date et lot du BL daté). Recomptez-les avant de valider si vous avez un doute.</p>
      <div class="partly">
        <div v-for="x in partly.slice(0, partlyAll ? partly.length : 8)" :key="x.productId" class="partlyRow"><b>{{ x.name }}</b><small>Compté : {{ x.counted }}</small><small>Non compté : {{ x.rest }}</small></div>
      </div>
      <button v-if="partly.length > 8" class="btn ghost sm" @click="partlyAll = !partlyAll">{{ partlyAll ? 'Réduire la liste' : 'Voir les ' + partly.length + ' articles' }}</button>
      <p class="fHint" style="margin:6px 0 0">Lots non comptés remis à zéro : {{ partlyLots }} lot(s) sur {{ partly.length }} article(s).</p>
    </div></div>
    <!-- rapport d'inventaire : premier inventaire global, chiffres notés dans l'ancien logiciel (facultatifs) -->
    <div v-if="reportBase && reportBase.legacyAsked" class="card" style="margin:10px 0"><div class="cardBody">
      <b>Chiffres de l'ancien logiciel (facultatif)</b>
      <p class="dlgText" style="margin:6px 0">Premier inventaire global de la pharmacie : notez les totaux affichés par l'ancien logiciel. Le rapport d'inventaire les compare au stock compté. Vous pourrez aussi les noter ou les corriger après la validation.</p>
      <div class="legGrid">
        <label>Ancien logiciel<input v-model="legacy.software" type="text" maxlength="80" placeholder="ex : IGS v1 ou autre logiciel"></label>
        <label>Nombre de variétés<input v-model="legacy.varieties" type="number" min="0" step="1"></label>
        <label>Quantité totale du stock<input v-model="legacy.quantity" type="number" min="0" step="any"></label>
        <label>Prix public total (PPU)<input v-model="legacy.publicValue" type="number" min="0" step="1"></label>
        <label>Prix de cession total (PCU)<input v-model="legacy.costValue" type="number" min="0" step="1"></label>
        <label>Remarque<input v-model="legacy.note" type="text" maxlength="500" placeholder="ex. relevé du 30/11"></label>
      </div>
    </div></div>
    <p v-else-if="reportBase && reportBase.previous" class="fHint">Le rapport d'inventaire comparera ce stock à celui de « {{ reportBase.previous.name }} », validé le {{ fmtDate(reportBase.previous.closedOn) }}.</p>
    <label v-if="cur.summary.overThreshold" class="switch"><input v-model="confirmGaps" type="checkbox"><span class="tr"></span>J'ai vérifié les produits dont l'écart dépasse le seuil</label>
    <template #footer><button class="btn primary" :disabled="dups.length > 0 && !confirmDups" :title="dups.length && !confirmDups ? 'Retirez les doublons ou confirmez-les' : ''" @click="validate"><AppIcon name="check" :size="15" />Valider</button></template>
  </AppModal>

  <!-- rapport d'inventaire : résumé, puis PDF (au format des rapports, pour le comptable) -->
  <!-- produit inconnu : fiche créée depuis l'inventaire (préremplie), puis associée : son comptage rejoint l'inventaire -->
  <ProductModal v-if="newFor" :prefill="newFor.prefill" @close="newFor = null" @saved="unknownCreated" />

  <AppModal v-if="rep" title="Rapport d'inventaire" icon="doc" size="lg" @close="rep = null">
    <p v-if="rep.justValidated" class="dlgText"><b>Inventaire validé.</b> Le rapport reste disponible sur cet inventaire (bouton « Rapport d'inventaire ») : vous pouvez le retélécharger quand vous voulez.</p>
    <p class="fHint" style="margin:0 0 8px">{{ rep.data.campaign.name }} · {{ rep.data.campaign.kindLabel }} · {{ rep.data.campaign.scopeLabel }}</p>
    <div class="repGrid">
      <div v-for="k in repKpis" :key="k.l" class="repKpi"><small>{{ k.l }}</small><b :style="{ color: k.bad ? 'var(--danger)' : '' }">{{ k.v }}</b><small>{{ k.s }}</small></div>
    </div>
    <h4 class="repH">Dates de péremption</h4>
    <div v-for="b in repFig.expiry.buckets" :key="b.key" class="expRow">
      <span>{{ b.label }}</span>
      <span class="expBar"><i :style="{ width: expWidth(b) + '%', background: EXP_COLOR[b.key] || 'var(--brand)' }"></i></span>
      <span class="num">{{ pctTxt(expPct(b)) }}</span>
      <span class="num fHint" style="margin:0">{{ b.lots }} lot(s) · {{ m(b.cost) }}</span>
    </div>
    <p class="fHint" style="margin:6px 0 0">{{ expiryLine }}</p>
    <template v-if="repCmp.source !== 'PARTIAL' && repCmp.source !== 'IMPORTED'">
      <h4 class="repH">{{ repCmp.source === 'LEGACY' ? 'Comparaison avec l\'ancien logiciel' : repCmp.source === 'INVENTORY' ? 'Comparaison avec le dernier inventaire global' : 'Comparaison' }}</h4>
      <p v-if="repCmp.source === 'NONE'" class="fHint" style="margin:0">Premier inventaire global : pas d'inventaire global précédent, et les chiffres de l'ancien logiciel ne sont pas notés.</p>
      <div v-else class="tScroll"><table class="dt compact">
        <thead><tr><th></th><th class="num">Cet inventaire</th><th class="num">{{ repCmp.source === 'LEGACY' ? repCmp.name : repCmp.name + (repCmp.closedOn ? ' (' + fmtDate(repCmp.closedOn) + ')' : '') }}</th><th class="num">Écart</th></tr></thead>
        <tbody><tr v-for="r in repCmp.rows" :key="r.key"><td>{{ r.label }}</td><td class="num">{{ cmpVal(r, r.current) }}</td><td class="num">{{ r.previous === null ? 'non noté' : cmpVal(r, r.previous) }}</td>
          <td class="num"><b :style="{ color: r.delta > 0 ? 'var(--price)' : r.delta < 0 ? 'var(--danger)' : '' }">{{ r.delta === null ? '-' : (r.delta > 0 ? '+' : '') + cmpVal(r, r.delta) + (r.deltaPct === null ? '' : ' (' + (r.deltaPct > 0 ? '+' : '') + pctTxt(r.deltaPct) + ')') }}</b></td></tr></tbody>
      </table></div>
      <button v-if="rep.base && rep.base.legacyAsked && canW" class="btn ghost sm" style="margin-top:6px" @click="editLegacy"><AppIcon name="edit" :size="14" />{{ repCmp.source === 'LEGACY' ? 'Modifier' : 'Noter' }} les chiffres de l'ancien logiciel</button>
    </template>
    <p v-if="repFig.basis === 'COUNTS'" class="fHint" style="margin:8px 0 0">Inventaire repris de l'ancien logiciel : chiffres calculés sur les comptages repris, aux prix actuels des articles (pas d'écarts ni de comparaison).</p>
    <p v-else-if="repFig.pricesAt === 'NOW'" class="fHint" style="margin:8px 0 0">Inventaire validé avant la mise en place du rapport : valeurs calculées aux prix actuels des articles.</p>
    <template #footer>
      <button class="btn secondary" @click="viewPdf"><AppIcon name="eye" :size="15" />Voir le PDF</button>
      <button class="btn secondary" @click="dlPdf"><AppIcon name="download" :size="15" />Télécharger</button>
      <button class="btn secondary" @click="mailPdf"><AppIcon name="mail" :size="15" />E-mail</button>
      <button class="btn wa" @click="waReport"><AppIcon name="whatsapp" :size="15" />WhatsApp</button>
    </template>
  </AppModal>
  <div v-if="pdfUrl" class="pdfBack" @mousedown.self="closePdf"><div class="pdfModal">
    <div class="pdfHead"><b>Rapport d'inventaire</b><span class="rowFlex" style="gap:6px"><button class="btn sm secondary" @click="printPdf"><AppIcon name="print" :size="14" />Imprimer</button><button class="btn sm secondary" @click="closePdf">Fermer</button></span></div>
    <iframe :src="pdfUrl" title="Rapport d'inventaire"></iframe>
  </div></div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount, watch } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import DataTable from '../components/DataTable.vue';
import ProductModal from '../components/ProductModal.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { useScanner } from '../stores/scanner.js';
import { api, fetchBlob } from '../api.js';
import { downloadBlob } from '../utils/share.js';
import { money, num, fmtNum, fmtDate } from '../utils/format.js';
import { stockLabel } from '../utils/packaging.js';
import { exportObjects } from '../utils/excel.js';

const KIND = { stock: 'Inventaire de stock', dispensation: 'Inventaire de dispensation', opening: 'Inventaire de démarrage' };
const KIND_INFO = {
  stock: { icon: 'box', txt: 'Compter le stock, tout ou par rayon', more: 'Comptage lot par lot à l\'aveugle : seul l\'écart de chaque lot compté est appliqué à la validation, qui signale les articles comptés sur une partie de leurs lots.' },
  dispensation: { icon: 'kot', txt: 'Seulement les médicaments délivrés', more: 'Ne propose que les médicaments vendus sur la période (aujourd\'hui par défaut) : idéal pour contrôler chaque soir ce qui a été dispensé.' },
  opening: { icon: 'play', txt: 'Stock de départ de la pharmacie', more: 'Tout le catalogue, même les fiches jamais reçues : le stock compté devient le stock de départ. Pas de limite de téléphones ni de seuil d\'écart à confirmer.' }
};
const SCOPE = { global: 'Global', zones: 'Partiel (rayons)', today: 'Ventes du jour' };
const IST = { Draft: 'Brouillon', Counting: 'En cours', ToValidate: 'À valider', Validated: 'Validé', Cancelled: 'Annulé' };
const session = useSession();
const pos = usePos();
const ui = useUi();
const scanner = useScanner();
const m = (v) => money(v, session.settings);
const list = ref(null);
const threshold = ref(5);
const cur = ref(null);
const nw = ref(null);
const zones = ref([]);
const zq = ref('');
const qr = ref(null);
const q = ref('');
const filter = ref('all');
const openRows = ref({});
// tableau des lots : page par page (un inventaire global compte des milliers de lots) ; nombre par page gardé sur le poste
const PER_OPTS = [25, 50, 100, 200];
const per = ref((() => { try { const n = Number(localStorage.getItem('igs-inv-per')); return PER_OPTS.includes(n) ? n : 50; } catch (e) { return 50; } })());
const page = ref(1);
const tableTop = ref(null);
const view = ref('results');
const hasResults = computed(() => !!(cur.value && st.value === 'Validated' && (cur.value.resultRows || []).length));
// attendu et écart : pour le titulaire pendant le comptage ; après la validation, voir « Résultat »
const gapCols = computed(() => !!(cur.value && cur.value.owner && cur.value.inventory.Mode === 'count' && st.value !== 'Validated'));
const nCols = computed(() => 4 + (gapCols.value ? 2 : 0) + (canCount.value ? 1 : 0));
const lotLine = (it) => ['Lot ' + (it.LotNo || '-'), it.ExpiryDate ? 'pér. ' + fmtDate(it.ExpiryDate) : 'sans date', ...(it.Zone !== undefined ? [it.Zone || 'sans rayon'] : [])].join(' · ');
const resultCols = [
  { key: 'ProductName', label: 'Médicament' },
  { key: 'expected', label: 'Attendu', num: true, format: (v, r) => qn(r, v) || '0' },
  { key: 'counted', label: 'Compté', num: true, format: (v, r) => qn(r, v) || '0' },
  { key: 'gap', label: 'Écart', num: true, format: (v, r) => (v > 0 ? '+' : '') + (qn(r, v, true) || '0') },
  { key: 'value', label: 'Valeur', num: true, format: (v) => m(v) }
];
const validateOpen = ref(false);
/** Compteurs reliés (téléphone ou poste) qui n'ont pas indiqué avoir terminé : des comptages peuvent encore être sur l'appareil. */
const stillCounting = computed(() => (cur.value ? cur.value.counters.filter((c) => c.Disconnected !== 'YES' && c.Finished !== 'YES').map((c) => c.Name) : []));
const confirmGaps = ref(false);
const rackSel = ref([]);
// comptages en double : à retirer, ou à confirmer (boîtes à plusieurs endroits) avant la validation
const confirmDups = ref(false);
const dups = computed(() => (cur.value && cur.value.duplicates) || []);
const dupItems = computed(() => new Set(dups.value.map((g) => g.itemId)));
// reprise : comptages déjà validés (ils ne se retirent plus)
const lockedIds = computed(() => new Set((cur.value ? cur.value.items : []).flatMap((it) => it.entries.filter((e) => e.Locked === 'YES').map((e) => e.EntryID))));
const partlyAll = ref(false);
const partly = computed(() => (cur.value && cur.value.summary.partlyCounted) || []);
const partlyLots = computed(() => partly.value.reduce((a, x) => a + (Number(x.restLots) || 0), 0));
let timer = null;
const canW = computed(() => session.canWrite('inventories'));
const st = computed(() => (cur.value ? cur.value.inventory.Status : ''));
// reprise d'un inventaire validé en cours : seuls les nouveaux comptages seront appliqués
const resuming = computed(() => !!(cur.value && cur.value.inventory.Resuming));
const resumeProducts = computed(() => (cur.value ? new Set(cur.value.items.filter((it) => it.entries.some((x) => x.Locked !== 'YES')).map((it) => it.ProductID)).size : 0));
// « 26/12/2026 à 22:53 » (date et heure de la validation)
const whenTxt = (v) => (v ? fmtDate(String(v).slice(0, 10)) + ' à ' + String(v).slice(11, 16) : '');
const canCount = computed(() => canW.value && ['Counting', 'ToValidate'].includes(st.value) && (st.value === 'Counting' || cur.value.owner));
const pageCount = computed(() => Math.max(1, Math.ceil(shown.value.length / per.value)));
const pageRows = computed(() => shown.value.slice((page.value - 1) * per.value, page.value * per.value));
watch([q, filter, per, () => cur.value && cur.value.inventory.InvID], () => { page.value = 1; });
watch(per, (n) => { try { localStorage.setItem('igs-inv-per', String(n)); } catch (e) { /* stockage indisponible */ } });
/** Page demandée ; depuis la barre du bas, retour en haut du tableau. */
function goPage(n, fromBottom) {
  page.value = Math.max(1, Math.min(n, pageCount.value));
  if (fromBottom && tableTop.value) tableTop.value.scrollIntoView({ behavior: 'smooth', block: 'start' });
}
const FILTERS = computed(() => (cur.value && cur.value.inventory.Mode === 'check' ? { all: 'Tous', todo: 'À compter', done: 'Vus', check: 'À vérifier' }
  : { all: 'Tous', todo: 'À compter', done: 'Comptés', gaps: 'Écarts', ...(dups.value.length ? { dups: 'Doublons ?' } : {}) }));
/** Quantité sans virgule : boîtes entières + boîte entamée (unités au détail). */
/** Quantité sans virgule ; move : écart ou ventes pendant le comptage (« 1 boîte + 9 plaquettes »), pas un stock. */
const qn = (it, v, move = false) => (v === null || v === undefined || v === '' ? '' : stockLabel(it, v, { bare: true, move }));
const listCols = [{ key: 'InvID', label: 'N°' }, { key: 'Title', label: 'Nom' }, { key: 'Mode', label: 'Type' }, { key: 'Scope', label: 'Périmètre' }, { key: 'CreatedAt', label: 'Créé', format: fmtDate }, { key: 'Counted', label: 'Comptages', num: true }, { key: 'Status', label: 'État' }];
function scopeLabel(row) {
  if (row.Kind === 'dispensation') return 'Délivrés du ' + fmtDate(row.PeriodFrom) + ' au ' + fmtDate(row.PeriodTo);
  if (row.Scope !== 'zones') return row.Kind === 'opening' ? 'Tout le catalogue' : 'Global';
  const z = JSON.parse(row.ZonesJSON || '[]');
  return 'Rayons : ' + [...z, ...(row.IncludeNoZone === 'YES' ? ['sans rayon'] : [])].join(', ');
}
const waTo = ref('');
function sendWa() {
  const n = String(waTo.value || '').replace(/[^0-9]/g, '');
  const num2 = n.length === 9 ? '221' + n : n;
  const txt = 'Inventaire ' + (cur.value ? cur.value.inventory.Title : '') + ' : ouvrez ce lien pour compter avec votre téléphone (tapez votre prénom et votre nom) :\n' + qr.value.url;
  window.open('https://wa.me/' + num2 + '?text=' + encodeURIComponent(txt), '_blank', 'noopener');
}
async function copyLink() { try { await navigator.clipboard.writeText(qr.value.url); ui.toast('Lien copié.'); } catch (e) { ui.toast('Copie impossible : sélectionnez le lien.', true); } }
const fmtDateTime = (v) => { const d = new Date(v); return Number.isNaN(d.getTime()) ? '' : d.toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' }); };
/** 2028-12-31 -> « 12/2028 » (les boîtes portent le mois et l'année). */
const monthTxt = (v) => (v && v.length >= 7 ? v.slice(5, 7) + '/' + v.slice(0, 4) : '');
/** Fin du mois, dans 24 mois (AAAA-MM) : péremption proposée par défaut. */
const defaultMonth = () => { const d = new Date(); d.setDate(1); d.setMonth(d.getMonth() + 24); return d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0'); };
/** Mois saisi : la date exacte du lot est gardée si le mois n'a pas changé (AAAA-MM sinon : fin du mois). */
const expiryValue = (month, base) => (!month ? '' : base && base.slice(0, 7) === month ? base : month);
const inFilter = (it, k) => k === 'all' || (k === 'todo' && it.counted === null) || (k === 'done' && it.counted !== null)
  || (k === 'gaps' && it.gap !== null && it.gap !== undefined && Math.abs(it.gap) > 0)
  || (k === 'check' && it.constat && it.constat !== 'Trouvé')
  || (k === 'dups' && dupItems.value.has(it.ItemID));
const searched = computed(() => {
  if (!cur.value) return [];
  const t = q.value.toLowerCase();
  return t ? cur.value.items.filter((it) => [it.ProductName, it.LotNo, it.Zone].join(' ').toLowerCase().includes(t)) : cur.value.items;
});
const shown = computed(() => searched.value.filter((it) => inFilter(it, filter.value)));
/** Nombre de lots de chaque filtre (avec la recherche en cours) : « À compter 138 ». */
const filterCounts = computed(() => Object.fromEntries(Object.keys(FILTERS.value).map((k) => [k, searched.value.filter((it) => inFilter(it, k)).length])));
// « À compter » se vide au fil des comptages (relus toutes les 5 s) : la page reste dans les bornes
// (après « shown » : un watch lit sa source tout de suite)
watch(pageCount, (n) => { if (page.value > n) page.value = n; });
const zoneGroups = computed(() => {
  const g = {};
  zones.value.filter((z) => !zq.value || z.toLowerCase().includes(zq.value.toLowerCase())).forEach((z) => { const p = z.split(/[-\s]/)[0]; (g[p] = g[p] || []).push(z); });
  return Object.entries(g).map(([prefix, zs]) => ({ prefix, zones: zs }));
});
const zoneProducts = computed(() => (nw.value ? pos.products.filter((p) => p.StockTracking === 'YES' && (p.RackLocation ? nw.value.zones.includes(p.RackLocation) : nw.value.includeNoZone)).length : 0));

async function loadList() { const r = await ui.run('Chargement...', () => api.get('/inventories')); if (r) { list.value = r.rows; threshold.value = r.threshold; } }
async function open(id, quiet) {
  const r = quiet ? await api.get('/inventories/' + encodeURIComponent(id)).catch(() => null) : await ui.run('Chargement...', () => api.get('/inventories/' + encodeURIComponent(id)));
  if (r) cur.value = r;
}
function close() { cur.value = null; loadList(); }
watch(st, (v) => { clearInterval(timer); if (v === 'Counting') timer = setInterval(() => cur.value && open(cur.value.inventory.InvID, true), 5000); });
onBeforeUnmount(() => clearInterval(timer));

async function openNew() {
  await ui.run('Chargement...', async () => { await pos.ensureCatalog(); zones.value = (await api.get('/zones')).rows.map((z) => z.Name); });
  const today = new Date().toISOString().slice(0, 10);
  nw.value = { kind: 'stock', mode: 'count', scope: 'global', title: '', zones: [], includeNoZone: false, periodFrom: today, periodTo: today, defaultExpiry: defaultMonth() };
}
function toggleGroup(g, on) { nw.value.zones = on ? [...new Set([...nw.value.zones, ...g.zones])] : nw.value.zones.filter((z) => !g.zones.includes(z)); }
async function create() {
  const r = await ui.run('Création...', () => api.post('/inventories', nw.value));
  if (!r) return;
  nw.value = null;
  // créer puis démarrer tout de suite : le QR code peut être affiché aussitôt
  if (await ui.confirm('Inventaire ' + r.invId, `${r.preview} médicament(s) dans ce périmètre. Démarrer le comptage maintenant ? Le stock de chaque lot est noté au démarrage.`, 'Démarrer')) {
    await ui.run('Démarrage...', () => api.post(`/inventories/${encodeURIComponent(r.invId)}/start`, {}));
    await open(r.invId);
    showQr();
  } else open(r.invId);
}
async function act(what, title, msg, danger) {
  if (!(await ui.confirm(title, msg, title, danger))) return;
  const ok = await ui.run('...', async () => { await api.post(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/${what}`, {}); return true; });
  if (ok) open(cur.value.inventory.InvID);
}
async function finish() {
  const s = cur.value.summary;
  const pending = stillCounting.value;
  const msg = `${s.toCount} lot(s) non compté(s) ${s.zeroUncounted ? '<b>passeront à zéro</b> à la validation (inventaire de démarrage)' : 'resteront inchangés, sauf ceux d\'un article compté (il prend la quantité comptée)'}.` + (pending.length ? `<br><b>${pending.join(', ')}</b> n'a pas encore indiqué avoir terminé : des comptages peuvent encore être sur son téléphone.` : '');
  act('finish', 'Terminer le comptage', msg);
}
async function showQr() {
  const r = await ui.run('QR code...', () => api.post(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/qr`, {}));
  if (!r) return;
  const url = scanner.phoneUrl(r.lanUrls) + '/inventaire?t=' + r.token;
  const QR = await import('qrcode');
  qr.value = { url, img: await QR.toDataURL(url, { margin: 1, width: 280, color: { dark: '#1B475D', light: '#FFFFFF' } }) };
  open(cur.value.inventory.InvID, true);
}
const phones = ref([]);
let phTimer = null;
async function pollPhones() { if (!cur.value) return; try { phones.value = (await api.get(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/phones`)).rows; } catch (e) { /* réseau */ } }
watch(qr, (v) => { clearInterval(phTimer); if (v) { pollPhones(); phTimer = setInterval(pollPhones, 3000); } });
onBeforeUnmount(() => clearInterval(phTimer));
function closeQr() { qr.value = null; if (cur.value) open(cur.value.inventory.InvID, true); }
async function disconnectPhones() {
  if (!(await ui.confirm('Déconnecter', 'Déconnecter tous les téléphones et désactiver le QR code ? Les comptages déjà reçus sont conservés.', 'Déconnecter', true))) return;
  await ui.run('...', () => api.post(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/phones/disconnect`, {}));
  qr.value = null; open(cur.value.inventory.InvID, true);
}
/** Ce téléphone (membre connecté) compte directement, sans scanner de QR code. */
async function countHere() {
  const id = cur.value.inventory.InvID;
  // jeton déjà gardé par ce poste : réutilisé, pour ne pas déconnecter un autre poste qui compte sous le même compte
  let previousToken = null;
  try { previousToken = (JSON.parse(localStorage.getItem('pharmapos-inv-self-' + id) || 'null') || {}).counterToken || null; } catch (e) { /* stockage indisponible */ }
  const r = await ui.run('Préparation...', () => api.post(`/inventories/${encodeURIComponent(id)}/join-self`, { previousToken }));
  if (!r) return;
  try { localStorage.setItem('pharmapos-inv-self-' + id, JSON.stringify({ counterToken: r.counterToken, name: r.name })); } catch (e) { /* stockage indisponible */ }
  location.href = '/inventaire?self=' + encodeURIComponent(id);
}
async function disableQr() {
  if (!(await ui.confirm('Désactiver le lien', 'Le QR code et le lien ne fonctionneront plus pour de nouveaux téléphones. Les téléphones déjà reliés continuent de compter.', 'Désactiver'))) return;
  await ui.run('...', () => api.del(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/qr`)); qr.value = null; open(cur.value.inventory.InvID, true);
}
async function count(it) {
  // déjà compté : prévenir avant d'ajouter une saisie (sinon les mêmes boîtes comptent deux fois)
  if (it.entries.length && cur.value.inventory.Mode !== 'check') {
    const prev = it.entries.map((e) => `${qn(it, e.Qty)} par ${e.CounterName || '?'} à ${(e.CountedAt || '').slice(11, 16)}`).join('<br>');
    const validated = it.entries.some((e) => e.Locked === 'YES');
    const tip = validated ? 'Comptage déjà validé : comptez seulement les boîtes trouvées en plus, elles s\'ajoutent à son stock à la validation de la reprise.'
      : 'Mêmes boîtes ? Utilisez « Recompter » sur la saisie existante. Ajoutez un comptage seulement pour des boîtes rangées ailleurs.';
    if (!(await ui.confirm('Déjà compté', `<b>${it.ProductName}</b> (lot ${it.LotNo || '-'}) est déjà compté :<br>${prev}<br><br>${tip}`, validated ? 'Ajouter des boîtes en plus' : 'Ajouter (autre emplacement)'))) return;
  }
  // péremption préremplie : date du lot, sinon celle proposée pour l'inventaire ; ajustable à la lecture de la boîte
  const base = it.ExpiryDate || cur.value.inventory.DefaultExpiry || '';
  const f = await ui.form({ title: it.ProductName, icon: 'layers', okLabel: 'Valider', message: `Lot ${it.LotNo || '-'} · ${it.ExpiryDate || 'sans date'}. ${cur.value.inventory.Mode === 'check' ? '1 = présent, 0 = vérifié absent.' : 'Nombre de boîtes (0 = vérifié, absent). Ce comptage s\'ajoute à ceux des autres zones.'}`,
    fields: [{ key: 'qty', label: cur.value.inventory.Mode === 'check' ? 'Présent ?' : 'Boîtes', type: 'number', value: 1 },
      { key: 'exp', label: 'Péremption lue sur la boîte', type: 'month', value: base.slice(0, 7), hint: it.ExpiryDate ? '' : 'Lot sans date connue : date proposée par défaut, à ajuster.' },
      { key: 'zone', label: 'Zone', type: 'text', value: it.Zone, options: zones.value }] });
  if (!f || f.qty === '') return;
  const ok = await ui.run('Enregistrement...', async () => { await api.post(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/entries`, { itemId: it.ItemID, qty: num(f.qty), zone: f.zone, expiryDate: expiryValue(f.exp, base) }); return true; });
  if (ok) open(cur.value.inventory.InvID, true);
}
async function change(e, mode) {
  const f = await ui.form({ title: mode === 'recount' ? 'Recompter' : 'Corriger', icon: 'edit', okLabel: 'Enregistrer',
    message: mode === 'recount' ? 'Nouveau comptage maintenant.' : 'Erreur de saisie (l\'heure d\'origine est gardée).',
    fields: [{ key: 'qty', label: 'Boîtes', type: 'number', value: e.Qty }, { key: 'exp', label: 'Péremption lue sur la boîte', type: 'month', value: (e.ExpiryDate || '').slice(0, 7) }] });
  if (!f || f.qty === '') return;
  const ok = await ui.run('...', async () => { await api.put(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/entries/${e.EntryID}`, { qty: num(f.qty), mode, expiryDate: expiryValue(f.exp, e.ExpiryDate) }); return true; });
  if (ok) open(cur.value.inventory.InvID, true);
}
async function setDefaultExpiry() {
  const v = await ui.prompt('Péremption proposée', 'Mois et année proposés aux compteurs quand le lot n\'a pas de date connue (déjà comptés : inchangés)', cur.value.inventory.DefaultExpiry.slice(0, 7), { type: 'month' });
  if (v === null) return;
  const ok = await ui.run('...', async () => { await api.put(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/default-expiry`, { defaultExpiry: v }); return true; });
  if (ok) open(cur.value.inventory.InvID, true);
}
async function decide(ps, decision) {
  await ui.run('...', () => api.post(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/decision`, { ledgerId: ps.ledgerId, decision }));
  open(cur.value.inventory.InvID, true);
}
async function declare() {
  await pos.ensureCatalog();
  const names = pos.products.filter((p) => p.StockTracking === 'YES').map((p) => p.ProductName);
  const f = await ui.form({ title: 'Déclarer un lot trouvé', icon: 'plus', okLabel: 'Ajouter', message: 'Une boîte dont le lot n\'est pas dans la liste : il rejoint l\'inventaire ; inconnu du stock, il sera créé à la validation.',
    fields: [{ key: 'name', label: 'Médicament', type: 'text', value: '', options: names }, { key: 'lotNo', label: 'N° de lot (facultatif)', type: 'text', value: '' }, { key: 'exp', label: 'Péremption', type: 'date', value: '' }] });
  if (!f) return;
  const p = pos.products.find((x) => x.ProductName === f.name);
  if (!p) { ui.toast('Choisissez un médicament de la liste.', true); return; }
  const ok = await ui.run('...', async () => { await api.post(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/lots`, { productId: p.ProductID, lotNo: f.lotNo, expiryDate: f.exp }); return true; });
  if (ok) open(cur.value.inventory.InvID, true);
}
async function unknownForm() {
  const f = await ui.form({ title: 'Signaler un produit inconnu', icon: 'alert', okLabel: 'Signaler', fields: [{ key: 'name', label: 'Nom lu sur la boîte', type: 'text', value: '' }, { key: 'barcode', label: 'Code-barres', type: 'text', value: '' }, { key: 'lotNo', label: 'Lot', type: 'text', value: '' }, { key: 'expiryDate', label: 'Péremption', type: 'date', value: '' }, { key: 'qty', label: 'Boîtes', type: 'number', value: 1 }, { key: 'zone', label: 'Zone', type: 'text', value: '', options: zones.value }] });
  if (!f) return;
  const ok = await ui.run('...', async () => { await api.post(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/unknowns`, f); return true; });
  if (ok) open(cur.value.inventory.InvID, true);
}
const sameName = (a, b) => String(a || '').trim().toLowerCase().replace(/\s+/g, ' ') === String(b || '').trim().toLowerCase().replace(/\s+/g, ' ');
async function resolve(u, action) {
  let body = { action };
  if (action === 'link') {
    await pos.ensureCatalog();
    // fiche du même nom (créée depuis, par exemple) proposée d'office
    const same = pos.products.find((p) => sameName(p.ProductName, u.Name));
    const f = await ui.form({ title: 'Associer ' + (u.Name || u.Barcode), icon: 'check', okLabel: 'Associer', message: 'Le code lu devient un code de cette fiche et le comptage rejoint l\'inventaire.', fields: [{ key: 'name', label: 'Fiche existante', type: 'text', value: same ? same.ProductName : '', options: pos.products.map((p) => p.ProductName) }] });
    if (!f) return;
    const p = pos.products.find((x) => x.ProductName === f.name);
    if (!p) { ui.toast('Choisissez une fiche de la liste.', true); return; }
    body.productId = p.ProductID;
  }
  if (action === 'create') {
    await pos.ensureCatalog();
    const same = pos.products.find((p) => sameName(p.ProductName, u.Name));
    if (same && !(await ui.confirm('Fiche déjà au catalogue', `« <b>${same.ProductName}</b> » existe déjà. Créer quand même une nouvelle fiche ? (Sinon, choisissez « Associer à une fiche ».)`, 'Créer quand même'))) return;
    // fiche complète, préremplie avec ce que le compteur a lu ; pas de stock initial : il vient du comptage
    newFor.value = { unknown: u, prefill: { source: 'inventory', ProductName: u.Name || '', Barcode: u.Barcode || '', RackLocation: u.Zone || '', refQuery: u.Name || u.Barcode || '' } };
    return;
  }
  const ok = await ui.run('...', async () => { await api.post(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/unknowns/${u.UnkID}`, body); return true; });
  if (ok) { pos.invalidate(); open(cur.value.inventory.InvID, true); }
}
// fiche créée depuis l'inventaire : associée au produit signalé, son comptage rejoint l'inventaire
const newFor = ref(null);
async function unknownCreated(r) {
  const u = newFor.value && newFor.value.unknown;
  newFor.value = null;
  const pid = r && r.product && r.product.ProductID;
  if (!u || !pid) return;
  const ok = await ui.run('...', async () => { await api.post(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/unknowns/${u.UnkID}`, { action: 'link', productId: pid }); return true; });
  if (ok) ui.toast(`Fiche « ${r.product.ProductName} » créée : ${fmtNum(u.Qty)} boîte(s) ajoutée(s) à l'inventaire.`);
  pos.invalidate();
  open(cur.value.inventory.InvID, true);
}
// reprendre un inventaire validé : il repasse en comptage, seuls les nouveaux comptages seront appliqués
async function resume() {
  const msg = 'L\'inventaire repasse en comptage pour ajouter ce qui n\'a pas été compté (articles créés depuis, produits inconnus à créer ou associer, boîtes oubliées). Les comptages déjà validés ne se modifient plus.<br><br>'
    + 'À la validation de la reprise : <b>un article compté pour la première fois prend la quantité comptée</b> ; <b>pour un article déjà compté, les boîtes saisies s\'ajoutent</b> à son stock du moment (les ventes faites depuis sont gardées). Rien d\'autre ne change, même en inventaire de démarrage.';
  if (!(await ui.confirm('Reprendre l\'inventaire', msg, 'Reprendre'))) return;
  const ok = await ui.run('...', async () => { await api.post(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/resume`, {}); return true; });
  if (ok) { ui.toast('Inventaire repris : ajoutez les comptages, puis validez la reprise.'); open(cur.value.inventory.InvID); }
}
async function part(c) {
  const all = zones.value.length ? zones.value : (await api.get('/zones')).rows.map((z) => z.Name);
  zones.value = all;
  const f = await ui.form({ title: 'Part de ' + c.Name, icon: 'layers', okLabel: 'Enregistrer', message: 'Rayons séparés par des virgules ; les lettres partagent un grand rayon par ordre alphabétique. Sans rayon ni lettres, le compteur choisit lui-même où il compte.<br><small>Rayons : ' + all.join(', ') + '</small>',
    fields: [{ key: 'zones', label: 'Rayons', type: 'text', value: c.zones.join(', ') }, { key: 'from', label: 'Produits de', type: 'text', value: c.RangeFrom, placeholder: 'A' }, { key: 'to', label: 'à', type: 'text', value: c.RangeTo, placeholder: 'D' }] });
  if (!f) return;
  const zs = f.zones.split(',').map((x) => x.trim()).filter(Boolean);
  const ok = await ui.run('...', async () => { await api.post(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/counters/${c.CounterID}/part`, { zones: zs, rangeFrom: f.from, rangeTo: f.to }); return true; });
  if (ok) { open(cur.value.inventory.InvID, true); if (qr.value) pollPhones(); }
}
async function disconnect(c) {
  if (!(await ui.confirm('Déconnecter', `Retirer le téléphone de <b>${c.Name}</b> ? Ses comptages déjà reçus sont conservés.`, 'Déconnecter', true))) return;
  await ui.run('...', () => api.del(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/counters/${c.CounterID}`));
  open(cur.value.inventory.InvID, true);
  if (qr.value) pollPhones();
}
async function validate() {
  const changes = cur.value.summary.rackChanges.filter((rc) => rackSel.value.includes(rc.productId));
  const id = cur.value.inventory.InvID;
  const r = await ui.run('Validation...', () => api.post(`/inventories/${encodeURIComponent(id)}/validate`, { confirmGaps: confirmGaps.value, rackChanges: changes, confirmDuplicates: confirmDups.value,
    legacy: reportBase.value && reportBase.value.legacyAsked ? legacy.value : null }));
  if (r) {
    validateOpen.value = false; ui.toast(resuming.value ? 'Reprise validée : les nouveaux comptages sont au stock.' : `Inventaire validé : ${r.corrected} lot(s) corrigé(s).`); pos.invalidate();
    await open(id);
    // le résumé et le rapport s'affichent tout de suite ; ils restent disponibles sur l'inventaire validé
    openReport(true);
  }
}
// rapport d'inventaire : chiffres de l'ancien logiciel proposés au premier inventaire global
const reportBase = ref(null);
const emptyLegacy = () => ({ software: '', varieties: '', quantity: '', publicValue: '', costValue: '', note: '' });
const legacy = ref(emptyLegacy());
const fromLegacy = (l) => ({ ...emptyLegacy(), ...Object.fromEntries(Object.entries(l || {}).filter(([k]) => k in emptyLegacy()).map(([k, v]) => [k, v ?? ''])) });
watch(validateOpen, (v) => {
  if (v && cur.value) {
    rackSel.value = cur.value.summary.rackChanges.map((x) => x.productId); confirmGaps.value = false; confirmDups.value = false; partlyAll.value = false;
    reportBase.value = null; legacy.value = emptyLegacy();
    api.get(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/report-base`).then((b) => { reportBase.value = b; legacy.value = fromLegacy(b.legacy); }).catch(() => {});
  }
});

// ---------------------------------------------------------------- rapport d'inventaire
const rep = ref(null);
const repFig = computed(() => (rep.value ? rep.value.data.figures : {}));
const repCmp = computed(() => (rep.value ? rep.value.data.comparison : {}));
const EXP_COLOR = { EXPIRED: '#b91c1c', M3: '#ea580c', M6: '#d97706', NONE: '#9ca3af' };
const pctTxt = (v) => (v === null || v === undefined ? '-' : String(Math.round(Number(v) * 10) / 10).replace('.', ',') + ' %');
const byValue = computed(() => Number(repFig.value.costValue) > 0);
const expPct = (b) => (byValue.value ? b.pctValue : b.pctQty);
const expWidth = (b) => {
  const max = Math.max(0, ...repFig.value.expiry.buckets.map((x) => Number(expPct(x)) || 0));
  return max > 0 ? Math.round(((Number(expPct(b)) || 0) / max) * 100) : 0;
};
const repKpis = computed(() => {
  const f = repFig.value;
  const e = f.expiry || {};
  return [
    { l: 'Comptages', v: fmtNum(f.entries), s: f.counters + ' compteur(s)' },
    { l: 'Variétés de produits', v: fmtNum(f.varieties), s: fmtNum(f.lots) + ' lot(s) compté(s)' },
    { l: 'Boîtes comptées', v: fmtNum(f.boxes), s: f.looseUnits ? 'et ' + fmtNum(f.looseUnits) + ' unité(s) au détail' : 'boîtes entières' },
    { l: 'Prix public total (PPU)', v: m(f.publicValue), s: f.publicHt !== f.publicValue ? 'HT ' + m(f.publicHt) : 'prix de vente' },
    { l: 'Prix de cession total (PCU)', v: m(f.costValue), s: 'prix d\'achat' },
    { l: 'Marge estimée', v: m(f.margin), s: f.marginRate === null ? 'si tout est vendu' : pctTxt(f.marginRate) + ' du prix public HT', bad: f.margin < 0 },
    { l: 'Coefficient', v: f.coefficient === null ? '-' : String(f.coefficient).replace('.', ','), s: 'prix public / prix de cession' },
    { l: 'Péremption sous 6 mois', v: pctTxt(e.within6Pct), s: fmtNum(e.within6Lots) + ' lot(s) · ' + m(e.within6Cost), bad: Number(e.within6Pct) >= 20 }
  ];
});
const expiryLine = computed(() => {
  const e = repFig.value.expiry || {};
  return [e.expiredLots ? e.expiredLots + ' lot(s) déjà périmé(s) (' + m(e.expiredCost) + ')' : '', e.nextExpiry ? 'prochaine péremption le ' + fmtDate(e.nextExpiry) : '',
    e.averageMonths !== null && e.averageMonths !== undefined ? 'durée de vie restante moyenne ' + String(e.averageMonths).replace('.', ',') + ' mois' : '',
    e.undatedLots ? e.undatedLots + ' lot(s) sans date' : ''].filter(Boolean).join(' · ');
});
const cmpVal = (r, v) => (r.money ? m(v) : fmtNum(Math.round(Number(v) * 10) / 10));
async function openReport(justValidated) {
  const id = encodeURIComponent(cur.value.inventory.InvID);
  const r = await ui.run('Rapport d\'inventaire...', () => Promise.all([api.get(`/inventories/${id}/report`), api.get(`/inventories/${id}/report-base`).catch(() => null)]));
  if (r) rep.value = { data: r[0], base: r[1], justValidated: !!justValidated };
}
async function editLegacy() {
  const l = fromLegacy(rep.value.data.legacy);
  const f = await ui.form({ title: 'Chiffres de l\'ancien logiciel', icon: 'edit', okLabel: 'Enregistrer',
    message: 'Totaux affichés par l\'ancien logiciel de la pharmacie, comparés au stock compté dans le rapport. Tout vider : les chiffres sont retirés.',
    fields: [
      { key: 'software', label: 'Ancien logiciel', value: l.software, placeholder: 'ex : IGS v1 ou autre logiciel' },
      { key: 'varieties', label: 'Nombre de variétés', value: l.varieties, type: 'number' },
      { key: 'quantity', label: 'Quantité totale du stock', value: l.quantity, type: 'number' },
      { key: 'publicValue', label: 'Prix public total (PPU)', value: l.publicValue, type: 'number' },
      { key: 'costValue', label: 'Prix de cession total (PCU)', value: l.costValue, type: 'number' },
      { key: 'note', label: 'Remarque', value: l.note }
    ] });
  if (!f) return;
  const ok = await ui.run('Enregistrement...', async () => { await api.put(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/legacy-figures`, f); return true; });
  if (ok) { ui.toast('Chiffres de l\'ancien logiciel enregistrés.'); openReport(rep.value.justValidated); }
}
const pdfPath = () => '/inventories/' + cur.value.inventory.InvUUID + '/report/pdf';
const pdfName = () => 'Rapport_inventaire_' + cur.value.inventory.InvID + '.pdf';
const pdfUrl = ref('');
function closePdf() { if (pdfUrl.value) URL.revokeObjectURL(pdfUrl.value); pdfUrl.value = ''; }
async function viewPdf() {
  const blob = await ui.run('Préparation du PDF...', () => fetchBlob(pdfPath()));
  if (blob) { closePdf(); pdfUrl.value = URL.createObjectURL(blob); }
}
function printPdf() {
  const w = window.open(pdfUrl.value, '_blank');
  if (w) w.addEventListener('load', () => { try { w.print(); } catch (e) { /* le lecteur PDF imprime lui-même */ } });
}
async function dlPdf() {
  const blob = await ui.run('Préparation du PDF...', () => fetchBlob(pdfPath()));
  if (blob) downloadBlob(blob, pdfName());
}
const MAIL_KEY = 'igs-inv-report-mail';
async function mailPdf() {
  let last = '';
  try { last = localStorage.getItem(MAIL_KEY) || ''; } catch (e) { /* stockage indisponible */ }
  const f = await ui.form({ title: 'Envoyer le rapport par e-mail', icon: 'mail', okLabel: 'Envoyer',
    message: 'Le PDF part en pièce jointe, au nom de la pharmacie (le destinataire peut répondre directement).',
    fields: [{ key: 'to', label: 'Adresse e-mail (le comptable, par exemple)', value: last, type: 'email', required: true },
      { key: 'message', label: 'Message (facultatif)', value: '', type: 'textarea' }] });
  if (!f) return;
  const r = await ui.run('Envoi...', () => api.post(`/inventories/${encodeURIComponent(cur.value.inventory.InvID)}/report-email`, f));
  if (r) { try { localStorage.setItem(MAIL_KEY, f.to); } catch (e) { /* stockage indisponible */ } ui.toast('Rapport envoyé à ' + f.to + '.'); }
}
function waReport() {
  const path = pdfPath();
  const name = pdfName();
  ui.sendPdf({ title: 'Rapport d\'inventaire par WhatsApp', make: async () => ({ blob: await fetchBlob(path), name }), phone: '',
    caption: 'Rapport d\'inventaire · ' + cur.value.inventory.Title + ' · ' + (session.settings.BusinessName || ''), ref: 'inventory-' + cur.value.inventory.InvUUID });
}
onBeforeUnmount(closePdf);
/** Doublon : garde la première (ou la dernière) saisie du groupe, retire les autres (tracé dans le journal). */
async function removeDup(g, keep) {
  const drop = keep === 'resume' ? g.counts.filter((x) => !lockedIds.value.has(x.id)) : keep === 'last' ? g.counts.slice(0, -1) : g.counts.slice(1);
  const what = drop.map((x) => qn(g, x.qty) + ' par ' + x.by + ' à ' + (x.at || '').slice(11, 16)).join(', ');
  if (!(await ui.confirm('Retirer ' + drop.length + ' saisie(s)', `<b>${g.name}</b> : retirer ${what} ? La saisie gardée compte seule.`, 'Retirer', true))) return;
  const id = encodeURIComponent(cur.value.inventory.InvID);
  const ok = await ui.run('...', async () => { for (const x of drop) await api.del(`/inventories/${id}/entries/${x.id}`); return true; });
  if (ok) { ui.toast('Doublon retiré.'); open(cur.value.inventory.InvID, true); }
}
function toggle(id) { openRows.value = { ...openRows.value, [id]: !openRows.value[id] }; }
async function setThreshold() {
  const v = await ui.prompt('Seuil d\'alerte', 'Nombre d\'unités au-delà duquel l\'écart d\'un produit doit être confirmé avant la validation', threshold.value, { type: 'number' });
  if (v === null) return;
  const ok = await ui.run('...', async () => { await api.put('/settings', { InventoryAlertThreshold: String(num(v) || 5) }); return true; });
  if (ok) loadList();
}
function exportXlsx() {
  const owner = cur.value.owner;
  const rows = cur.value.items.map((it) => ({ Médicament: it.ProductName, Lot: it.LotNo, Péremption: it.ExpiryDate, Rayon: it.Zone,
    ...(owner ? { Début: it.StartQty, Avant: it.before, Pendant: it.during, Après: it.after, Attendu: it.expected } : {}),
    Compté: it.counted, ...(owner ? { Écart: it.gap } : {}), Constat: it.constat, Comptages: it.entries.map((e) => `${e.Qty} ${e.Zone} ${e.CounterName} ${e.CountedAt}${e.ExpiryDate ? ' pér. ' + monthTxt(e.ExpiryDate) : ''}`).join(' | ') }));
  exportObjects('Inventaire_' + cur.value.inventory.InvID, Object.keys(rows[0] || { Médicament: '' }), rows);
}
onMounted(() => { loadList(); api.get('/zones').then((r) => { zones.value = r.rows.map((z) => z.Name); }).catch(() => {}); });
</script>

<style scoped>
.partly { max-height: 220px; overflow: auto; margin: 4px 0; }
.legGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(200px, 1fr)); gap: 8px; margin-top: 6px; }
.legGrid label { display: grid; gap: 4px; font-size: 12px; font-weight: 700; color: var(--muted); }
.repGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(165px, 1fr)); gap: 8px; }
.repKpi { border: 1px solid var(--line); border-radius: 10px; padding: 8px 10px; display: grid; gap: 2px; background: var(--softer); }
.repKpi small { color: var(--muted); font-size: 11.5px; }
.repKpi b { font-size: 16px; }
.repH { margin: 14px 0 6px; font-size: 13.5px; }
.expRow { display: grid; grid-template-columns: 120px 1fr 60px 150px; gap: 8px; align-items: center; font-size: 12.5px; padding: 2px 0; }
.expBar { height: 10px; background: var(--softer); border-radius: 5px; overflow: hidden; }
.expBar i { display: block; height: 100%; border-radius: 5px; }
.expRow .num { text-align: right; }
@media (max-width: 560px) { .expRow { grid-template-columns: 95px 1fr 52px; } .expRow > :last-child { display: none; } }
.pdfBack { position: fixed; inset: 0; background: rgba(15, 23, 42, .45); z-index: 80; display: grid; place-items: center; padding: 16px; }
.pdfModal { width: min(980px, 100%); height: 92vh; background: var(--card, #fff); border-radius: 12px; padding: 12px; display: flex; flex-direction: column; gap: 8px; }
.pdfHead { display: flex; justify-content: space-between; align-items: center; }
.pdfModal iframe { flex: 1; width: 100%; border: 1px solid var(--line); border-radius: 8px; }
.partlyRow { display: flex; flex-direction: column; padding: 5px 0; border-bottom: 1px solid var(--line, #e5e7eb); }
.partlyRow small { color: var(--muted, #6b7280); }
.fLab { display: block; font-size: 12px; font-weight: 700; color: var(--muted); margin-bottom: 6px; }
.kinds { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; margin-bottom: 12px; }
.kind { display: grid; gap: 4px; justify-items: start; text-align: left; border: 1.5px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 12px; padding: 10px; }
.kind small { color: var(--muted); font-size: 11.5px; }
.kind.on { border-color: var(--brand); background: var(--softer); box-shadow: 0 0 0 2px var(--brand) inset; }
@media (max-width: 560px) { .kinds { grid-template-columns: 1fr; } }
.qrGrid { display: grid; grid-template-columns: minmax(0, 1.1fr) minmax(0, 1fr); gap: 16px; align-items: start; }
@media (max-width: 760px) { .qrGrid { grid-template-columns: 1fr; } }
.phList { border: 1px solid var(--line); border-radius: 14px; padding: 12px; background: var(--softer); display: grid; gap: 8px; align-content: start; min-height: 200px; }
.phList h4 { margin: 0; display: flex; align-items: center; gap: 6px; }
.phItem { background: var(--card); border: 1px solid var(--line); border-radius: 11px; padding: 9px 10px; }
.phTop { display: flex; justify-content: space-between; gap: 6px; align-items: center; }
.waRow { display: flex; gap: 6px; width: 100%; }
.waRow input { flex: 1; min-width: 0; }
.btn.wa { background: #25D366; color: #fff; border-color: #25D366; }
.qrBox { display: grid; justify-items: center; gap: 10px; text-align: left; }
.qrBox img { width: 220px; height: 220px; border-radius: 12px; border: 1px solid var(--line); padding: 6px; background: #fff; }
.qrBox ol { margin: 0; padding-left: 20px; font-size: 13.5px; line-height: 1.6; justify-self: stretch; }
.qrUrl { font-size: 12.5px; color: var(--muted); word-break: break-all; }
.waiting { display: flex; gap: 8px; align-items: center; color: var(--muted); font-size: 13px; }
.spin { width: 14px; height: 14px; border: 2px solid var(--line2); border-top-color: var(--brand); border-radius: 50%; animation: sp 0.8s linear infinite; }
@keyframes sp { to { transform: rotate(360deg); } }
.phonesOk { display: flex; gap: 6px; flex-wrap: wrap; align-items: center; justify-content: center; }
.counters { display: grid; grid-template-columns: repeat(auto-fill, minmax(230px, 1fr)); gap: 10px; }
.counter { border: 1px solid var(--line); border-radius: 12px; padding: 9px 11px; background: var(--softer); }
.counter.off { opacity: .5; }
.gapRow td { background: rgba(176, 87, 60, .07); }
.detail td { background: var(--softer); }
.invTbl td.num { white-space: normal; min-width: 70px; }
.invTbl small.sub { margin-top: 2px; }
.invPager { display: flex; align-items: center; justify-content: center; gap: 8px; flex-wrap: wrap; padding: 8px 10px; border: 1px solid var(--line); border-radius: 12px; background: var(--card); }
.invPager .pgInfo { font-size: 13.5px; text-align: center; line-height: 1.3; min-width: 170px; }
.invPager .pgLine { display: inline-flex; align-items: center; gap: 6px; white-space: nowrap; font-weight: 700; }
.invPager .pgInfo small { display: block; color: var(--muted); font-size: 12px; }
.invPager select { width: auto; padding: 4px 6px; font-weight: 700; min-width: 64px; }
.invPager .pgPer { display: inline-flex; align-items: center; gap: 6px; font-size: 12.5px; color: var(--muted); margin-left: 6px; white-space: nowrap; }
.fCount { display: inline-block; min-width: 18px; padding: 0 6px; margin-left: 3px; border-radius: 99px; background: rgba(0, 0, 0, .08); font-size: 11.5px; }
.invProgress { display: flex; align-items: center; gap: 10px; margin-bottom: 10px; font-size: 13.5px; }
.invProgress .bar { flex: 1; height: 9px; border-radius: 99px; background: var(--line); overflow: hidden; }
.invProgress .bar span { display: block; height: 100%; background: var(--price); transition: width .3s; }
.seg { display: inline-flex; border: 1px solid var(--line2); border-radius: 10px; overflow: hidden; }
.seg button { border: none; background: var(--card); padding: 7px 11px; font: inherit; font-size: 12.5px; font-weight: 700; color: var(--muted); cursor: pointer; }
.seg button.on { background: var(--brand); color: #fff; }
.zoneList { max-height: 260px; overflow: auto; border: 1px solid var(--line); border-radius: 10px; padding: 8px; display: grid; gap: 4px; }
.zg { display: block; font-size: 13px; }
.zi { display: inline-flex; gap: 4px; margin: 2px 10px 2px 18px; font-size: 12.5px; }
</style>
