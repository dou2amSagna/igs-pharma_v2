<template>
  <div class="cxPage">
    <div class="cxTop"><h1>Commercial</h1><button class="cxBtn" @click="reload"><AppIcon name="refresh" :size="13" />Actualiser</button></div>
    <p class="cxSub">Devis proforma et factures de DIXIT Groupe, au modèle des documents IGS Pharma : nouvelles pharmacies et pharmacies connectées,
      mensualités, relances et mises en demeure (contrat, articles 6 et 12), contrat à remplir à la main ou par questionnaire, CGU-CGV et offre
      commerciale. Chaque document se télécharge en PDF ou part par e-mail avec ses pièces jointes.</p>
    <div class="cxTabs"><button v-for="t in tabs" :key="t.k" :class="{ on: tab === t.k }" @click="tab = t.k; loadTab()">{{ t.l }}</button></div>

    <!-- ===================================================== devis et factures -->
    <div v-if="tab === 'QUOTE' || tab === 'INVOICE'" class="cxCard">
      <div class="cxFilters">
        <input v-model="q" type="search" placeholder="Rechercher : numéro, pharmacie, objet…" @keyup.enter="loadList">
        <select v-model="fStatus" @change="loadList"><option value="">Tous les statuts</option>
          <option v-if="tab === 'INVOICE'" value="UNPAID">À régler</option><option v-for="s in statusOptions" :key="s" :value="s">{{ ST[s] }}</option></select>
        <button class="cxBtn" @click="loadList">Rechercher</button>
        <span style="flex:1"></span>
        <button v-if="tab === 'QUOTE' || canSub" class="cxBtn primary" @click="newSheet(tab)"><AppIcon name="plus" :size="13" />{{ tab === 'QUOTE' ? 'Nouveau devis' : 'Nouvelle facture' }}</button>
      </div>
      <div class="cxScroll"><table class="cxTable"><thead><tr><th>Numéro</th><th>Date</th><th>Pharmacie</th><th>Objet</th><th class="r">Montant</th><th>Statut</th><th></th></tr></thead>
        <tbody><tr v-for="r in list" :key="r.id" class="click" @click="openDoc(r.id)">
          <td class="cxMono"><b>{{ r.number }}</b><small v-if="r.refNumber">{{ r.kind === 'INVOICE' ? 'devis ' : '' }}{{ r.refNumber }}</small></td>
          <td>{{ fdate(r.issueDate) }}</td>
          <td><b>{{ r.pharmacie }}</b><small>{{ r.tenantCode || 'Nouvelle pharmacie' }}</small></td>
          <td>{{ r.object }}<small v-if="r.origin === 'MONTHLY'">Mensualité</small><small v-else-if="r.origin === 'PAYMENT'">Paiement d'abonnement</small></td>
          <td class="r">{{ money(r.total) }}<small v-if="r.kind === 'INVOICE' && r.paid && r.paid < r.total">payé {{ money(r.paid) }}</small></td>
          <td><span class="cxPill" :class="pillCls(r)">{{ statusLbl(r) }}</span><small v-if="r.sentAt">envoyé le {{ fd(dt(r.sentAt)) }}</small></td>
          <td><div class="cxRowBtns" @click.stop><button class="cxBtn sm" @click="viewPdf(r)">PDF</button><button class="cxBtn sm" :disabled="r.kind === 'INVOICE' && !canSub" @click="openMail([r.id])">E-mail</button></div></td></tr>
          <tr v-if="!list.length"><td colspan="7" class="cxEmpty">{{ loading ? 'Chargement…' : 'Aucun document.' }}</td></tr></tbody></table></div>
    </div>

    <!-- ===================================================== mensualités -->
    <div v-if="tab === 'MONTHLY'" class="cxCard">
      <div class="cxFilters">
        <label class="cxMuted">Mois facturé</label><input v-model="period" type="month" @change="loadMonthly">
        <span style="flex:1"></span>
        <button class="cxBtn primary" :disabled="!canSub || !picked.length" @click="genMonthly">Établir {{ picked.length }} facture(s)</button>
      </div>
      <p class="cxSub">Pharmacies en activité avec une mensualité (hors démonstration). Une seule facture par pharmacie et par mois. « Payé d'avance » :
        l'échéance de la pharmacie couvre déjà ce mois (paiement encaissé dans Pharmacies › Abonnement), elle n'est pas cochée d'office.</p>
      <div class="cxScroll"><table class="cxTable"><thead><tr><th style="width:30px"><input type="checkbox" :checked="allPicked" @change="pickAll($event.target.checked)"></th><th>Pharmacie</th><th>Formule</th><th class="r">Mensualité</th><th>Payé jusqu'au</th><th>Facture du mois</th></tr></thead>
        <tbody><tr v-for="c in monthly" :key="c.tenantId">
          <td><input v-model="picked" type="checkbox" :value="c.tenantId" :disabled="!!c.invoiced"></td>
          <td><b>{{ c.name }}</b><small>{{ c.code }}{{ c.email ? ' · ' + c.email : ' · sans e-mail' }}</small></td>
          <td>{{ c.plan === 'PREMIUM' ? 'Premium' : 'Pro' }}</td><td class="r">{{ money(c.fee) }}</td>
          <td>{{ c.paidUntil ? fdate(c.paidUntil) : 'non renseigné' }} <span v-if="c.covered" class="cxPill ok">Payé d'avance</span></td>
          <td><span v-if="c.invoiced" class="cxPill info">{{ c.invoiced }}</span><span v-else class="cxMuted">à établir</span></td></tr>
          <tr v-if="!monthly.length"><td colspan="6" class="cxEmpty">{{ loading ? 'Chargement…' : 'Aucune pharmacie avec une mensualité.' }}</td></tr></tbody></table></div>
      <template v-if="created.length">
        <h2 style="font-size:15px;margin:16px 0 6px">Factures établies</h2>
        <div class="cxFilters"><span class="cxMuted">{{ created.length }} facture(s). Envoi groupé : e-mail de la fiche de chaque pharmacie, texte proposé.</span><span style="flex:1"></span>
          <button class="cxBtn primary" :disabled="sendingAll" @click="sendAll">{{ sendingAll ? 'Envoi…' : 'Envoyer toutes par e-mail' }}</button></div>
        <table class="cxTable"><tbody><tr v-for="r in created" :key="r.id"><td class="cxMono"><b>{{ r.number }}</b></td><td>{{ r.pharmacie }}<small>{{ r.email || 'sans e-mail' }}</small></td><td class="r">{{ money(r.total) }}</td>
          <td><span class="cxPill" :class="r.sentAt ? 'ok' : ''">{{ r.sentAt ? 'Envoyée' : 'À envoyer' }}</span></td>
          <td><div class="cxRowBtns"><button class="cxBtn sm" @click="viewPdf(r)">PDF</button><button class="cxBtn sm" @click="openMail([r.id])">E-mail</button></div></td></tr></tbody></table>
      </template>
    </div>

    <!-- ===================================================== relances et mises en demeure -->
    <div v-if="tab === 'DUNNING'" class="cxCard">
      <p class="cxSub">Contrat, article 6 : une facture impayée est relancée ; restée sans effet pendant quinze jours, la relance permet de suspendre
        l'accès (aucune donnée supprimée). Article 12 : la mise en demeure laisse trente jours avant une résiliation pour manquement grave.
        Les factures apparaissent ici {{ issuer.relanceJours || 10 }} jours après leur date (réglable dans Réglages). La pharmacie retrouve ces courriers dans son espace Administration.</p>
      <template v-if="dun">
        <h2 style="font-size:15px;margin:6px 0">Factures à relancer ({{ dun.toRemind.length }})</h2>
        <table class="cxTable"><thead><tr><th>Facture</th><th>Date</th><th>Pharmacie</th><th class="r">Reste dû</th><th></th></tr></thead>
          <tbody><tr v-for="r in dun.toRemind" :key="r.id"><td class="cxMono"><b>{{ r.number }}</b></td><td>{{ fdate(r.issueDate) }}</td><td>{{ r.pharmacie }}<small>{{ r.tenantCode || 'Nouvelle pharmacie' }}</small></td>
            <td class="r">{{ money(r.total - r.paid) }}</td><td><div class="cxRowBtns"><button class="cxBtn sm" @click="viewPdf(r)">Facture</button><button class="cxBtn sm primary" :disabled="!canSub" @click="makeLetter('REMINDER', r)">Établir la relance</button></div></td></tr>
            <tr v-if="!dun.toRemind.length"><td colspan="5" class="cxEmpty">Aucune facture à relancer.</td></tr></tbody></table>
        <h2 style="font-size:15px;margin:16px 0 6px">Relances restées sans effet depuis 15 jours ({{ dun.toNotice.length }})</h2>
        <table class="cxTable"><thead><tr><th>Facture</th><th>Date</th><th>Pharmacie</th><th class="r">Reste dû</th><th></th></tr></thead>
          <tbody><tr v-for="r in dun.toNotice" :key="r.id"><td class="cxMono"><b>{{ r.number }}</b></td><td>{{ fdate(r.issueDate) }}</td><td>{{ r.pharmacie }}<small>{{ r.tenantCode || 'Nouvelle pharmacie' }}</small></td>
            <td class="r">{{ money(r.total - r.paid) }}</td><td><div class="cxRowBtns"><button class="cxBtn sm" @click="viewPdf(r)">Facture</button><button class="cxBtn sm danger" :disabled="!canSub" @click="makeLetter('FORMAL_NOTICE', r)">Établir la mise en demeure</button></div></td></tr>
            <tr v-if="!dun.toNotice.length"><td colspan="5" class="cxEmpty">Aucune mise en demeure à envoyer.</td></tr></tbody></table>
        <h2 style="font-size:15px;margin:16px 0 6px">Courriers établis</h2>
        <table class="cxTable"><thead><tr><th>Numéro</th><th>Date</th><th>Pharmacie</th><th>Objet</th><th class="r">Montant</th><th>Statut</th><th></th></tr></thead>
          <tbody><tr v-for="r in dun.letters" :key="r.id" class="click" @click="openDoc(r.id)"><td class="cxMono"><b>{{ r.number }}</b><small>{{ r.kind === 'REMINDER' ? 'Relance' : 'Mise en demeure' }}</small></td><td>{{ fdate(r.issueDate) }}</td>
            <td>{{ r.pharmacie }}</td><td>{{ r.object }}</td><td class="r">{{ money(r.total) }}</td><td><span class="cxPill" :class="pillCls(r)">{{ statusLbl(r) }}</span></td>
            <td><div class="cxRowBtns" @click.stop><button class="cxBtn sm" @click="viewPdf(r)">PDF</button><button class="cxBtn sm" :disabled="!canSub" @click="openMail([r.id])">E-mail</button></div></td></tr>
            <tr v-if="!dun.letters.length"><td colspan="7" class="cxEmpty">Aucun courrier.</td></tr></tbody></table>
      </template>
      <div v-else class="skel" style="height:200px"></div>
    </div>

    <!-- ===================================================== contrats -->
    <div v-if="tab === 'CONTRACT'" class="cxCard">
      <div class="cxFilters">
        <span class="cxMuted">Le contrat d'abonnement et ses annexes 1 à 7 (CGV, CGU, niveaux de service, données personnelles, fiche d'ouverture, procès-verbal).</span>
        <span style="flex:1"></span>
        <button class="cxBtn" @click="libPdf('contrat-vierge')">Modèle à remplir à la main (PDF)</button>
        <button class="cxBtn primary" @click="newContract()"><AppIcon name="plus" :size="13" />Remplir le questionnaire</button>
      </div>
      <div class="cxScroll"><table class="cxTable"><thead><tr><th>Référence</th><th>Date</th><th>Pharmacie</th><th>Établi par</th><th>Statut</th><th></th></tr></thead>
        <tbody><tr v-for="r in list" :key="r.id"><td class="cxMono"><b>{{ r.number }}</b><small v-if="r.refNumber">devis {{ r.refNumber }}</small></td><td>{{ fdate(r.issueDate) }}</td>
          <td><b>{{ r.pharmacie }}</b><small>{{ r.tenantCode || 'Nouvelle pharmacie' }}</small></td><td>{{ r.createdBy }}</td><td><span class="cxPill" :class="pillCls(r)">{{ statusLbl(r) }}</span></td>
          <td><div class="cxRowBtns"><button class="cxBtn sm" @click="viewPdf(r)">PDF</button><button class="cxBtn sm" @click="downloadDoc(r)">Télécharger</button><button class="cxBtn sm" @click="openMail([r.id])">E-mail</button></div></td></tr>
          <tr v-if="!list.length"><td colspan="6" class="cxEmpty">{{ loading ? 'Chargement…' : 'Aucun contrat rempli par questionnaire.' }}</td></tr></tbody></table></div>
    </div>

    <!-- ===================================================== documents -->
    <div v-if="tab === 'LIBRARY'" class="cxCard">
      <div class="cxFilters"><span class="cxMuted">Documents à télécharger ou à envoyer à une pharmacie. Les modèles portent les coordonnées de DIXIT Groupe des Réglages.</span><span style="flex:1"></span>
        <button class="cxBtn primary" @click="openMail([], ['offre', 'cgu-cgv', 'contrat-vierge'])"><AppIcon name="mail" :size="13" />Envoyer la présentation à une pharmacie</button></div>
      <div class="libGrid">
        <div v-for="l in library" :key="l.key" class="libItem">
          <b>{{ l.title }}</b><span class="cxMuted">{{ l.description }}</span>
          <div class="cxRowBtns"><button class="cxBtn sm" @click="libPdf(l.key, true)">Aperçu</button><button class="cxBtn sm" @click="libPdf(l.key)">Télécharger</button><button class="cxBtn sm" @click="openMail([], [l.key])">E-mail</button></div>
        </div>
      </div>
      <p class="cxSub" style="margin-top:12px">Prix de la croix de pharmacie : {{ croixRange }} F CFA selon le modèle et ses caractéristiques, prix indicatif confirmé une fois la croix choisie.</p>
    </div>

    <!-- ===================================================== réglages -->
    <div v-if="tab === 'SETTINGS' && sf" class="cxCard">
      <p class="cxSub">Coordonnées imprimées sur les devis, factures, courriers et contrats, tarifs de référence et prochains numéros.
        Un champ vide reste en pointillés sur les documents. {{ isAdmin ? '' : 'Modification réservée aux super-administrateurs.' }}</p>
      <h2 style="font-size:15px;margin:6px 0">DIXIT Groupe</h2>
      <div class="cxForm three">
        <div v-for="f in ISSUER_FIELDS" :key="f[0]" class="field" :class="{ full: f[2] === 'full' }"><label>{{ f[1] }}</label>
          <input v-model="sf.issuer[f[0]]" :type="f[2] === 'number' ? 'number' : 'text'" :disabled="!isAdmin"></div>
      </div>
      <h2 style="font-size:15px;margin:16px 0 6px">Tarifs de référence (F CFA)</h2>
      <div class="cxForm three">
        <div class="field"><label>Frais d'adhésion</label><input v-model.number="sf.prices.adhesion" type="number" :disabled="!isAdmin"></div>
        <div class="field"><label>Assistance à l'inventaire</label><input v-model.number="sf.prices.inventaire" type="number" :disabled="!isAdmin"></div>
        <div class="field"><label>Formule Pro, par mois</label><input v-model.number="sf.prices.pro" type="number" :disabled="!isAdmin"></div>
        <div class="field"><label>Formule Premium, par mois</label><input v-model.number="sf.prices.premium" type="number" :disabled="!isAdmin"></div>
        <div v-for="m in sf.prices.materiel" :key="m.k" class="field"><label>{{ m.label }}{{ m.min ? ' (prix proposé)' : '' }}</label><input v-model.number="m.pu" type="number" :disabled="!isAdmin">
          <span v-if="m.min" class="minmax">de <input v-model.number="m.min" type="number" :disabled="!isAdmin"> à <input v-model.number="m.max" type="number" :disabled="!isAdmin"></span></div>
      </div>
      <h2 style="font-size:15px;margin:16px 0 6px">Prochains numéros ({{ sf.year }})</h2>
      <div class="cxForm three">
        <div v-for="k in ['PF', 'FA', 'RL', 'MD', 'CT']" :key="k" class="field"><label>{{ PREFIX[k] }} ({{ k }}-{{ sf.year }}-…)</label><input v-model.number="sf.next[k]" type="number" min="1" :disabled="!isAdmin"></div>
      </div>
      <div class="cxModalFoot" style="justify-content:flex-start"><button class="cxBtn primary" :disabled="!isAdmin" @click="saveSettings">Enregistrer les réglages</button></div>
    </div>

    <!-- ===================================================== saisie d'un devis ou d'une facture -->
    <div v-if="ed" class="cxModalBack" @mousedown.self="ed = null"><div class="cxModal" style="width:min(980px, 100%)">
      <h2>{{ ed.id ? 'Modifier ' + ed.number : ed.kind === 'QUOTE' ? 'Nouveau devis proforma' : 'Nouvelle facture' }}</h2>
      <div class="cxForm three">
        <div class="field full"><label>Destinataire</label><select v-model="ed.tenantId" @change="pickClient"><option value="">Nouvelle pharmacie (saisie ci-dessous)</option>
          <option v-for="c in clients" :key="c.id" :value="c.id">{{ c.name }} ({{ c.code }})</option></select></div>
        <div class="field"><label>Pharmacie</label><input v-model="ed.client.pharmacie" maxlength="160"></div>
        <div class="field"><label>Titulaire</label><input v-model="ed.client.titulaire" maxlength="160" placeholder="Dr …"></div>
        <div class="field"><label>Téléphone</label><input v-model="ed.client.tel" maxlength="60"></div>
        <div class="field"><label>Adresse</label><input v-model="ed.client.adresse" maxlength="300"></div>
        <div class="field"><label>Ville</label><input v-model="ed.client.ville" maxlength="100"></div>
        <div class="field"><label>E-mail</label><input v-model="ed.client.email" type="email" maxlength="160"></div>
        <div class="field"><label>NINEA</label><input v-model="ed.client.ninea" maxlength="40"></div>
        <div class="field"><label>RCCM</label><input v-model="ed.client.rccm" maxlength="60"></div>
        <div class="field"><label>Date</label><input v-model="ed.issueDate" type="date"></div>
        <div class="field full"><label>Objet (vide : proposé d'après les lignes)</label><input v-model="ed.object" maxlength="300"></div>
      </div>
      <h3 class="edH">Mise en service et abonnement</h3>
      <div class="cxForm three">
        <label class="cxChk"><input v-model="ed.offer.adhesion" type="checkbox"> Frais d'adhésion ({{ money(prices.adhesion) }})</label>
        <label class="cxChk"><input v-model="ed.offer.inventaire" type="checkbox"> Assistance à l'inventaire ({{ money(prices.inventaire) }})</label>
        <span></span>
        <div class="field"><label>Formule</label><select v-model="ed.offer.formule"><option value="">Sans abonnement</option><option value="PRO">Pro ({{ money(prices.pro) }} par mois)</option><option value="PREMIUM">Premium ({{ money(prices.premium) }} par mois)</option></select></div>
        <div class="field"><label>Mois compris</label><input v-model.number="ed.offer.mois" type="number" min="0" max="36" :disabled="!ed.offer.formule"></div>
        <div class="field"><label>Prix mensuel (vide : tarif)</label><input v-model.number="ed.offer.prixFormule" type="number" min="0" :disabled="!ed.offer.formule" :placeholder="String(planPrice)"></div>
        <div v-if="ed.kind === 'INVOICE'" class="field full"><label>Période facturée (texte, facultatif)</label><input v-model="ed.offer.periode" maxlength="80" placeholder="ex. janvier 2027"></div>
      </div>
      <h3 class="edH">Matériel en option</h3>
      <table class="cxTable"><thead><tr><th>Article</th><th style="width:90px">Qté</th><th style="width:150px" class="r">Prix unitaire</th><th class="r" style="width:120px">Montant</th></tr></thead>
        <tbody><tr v-for="m in prices.materiel" :key="m.k"><td><b>{{ m.label }}</b><small>{{ m.detail }}</small><small v-if="m.min" class="warnTxt">Prix indicatif de {{ num(m.min) }} à {{ num(m.max) }} F CFA selon le modèle, à confirmer au choix de la croix.</small></td>
          <td><input v-model.number="ed.offer.materiel[m.k]" type="number" min="0" max="50" class="mini"></td>
          <td class="r"><input v-if="m.min" v-model.number="ed.offer.prixMateriel[m.k]" type="number" :min="m.min" :max="m.max" class="mini" style="width:110px"><span v-else>{{ num(m.pu) }}</span></td>
          <td class="r">{{ num((ed.offer.materiel[m.k] || 0) * matPrice(m)) }}</td></tr></tbody></table>
      <h3 class="edH">Autres prestations</h3>
      <table class="cxTable"><tbody><tr v-for="(l, i) in ed.offer.libres" :key="i"><td><input v-model="l.label" maxlength="200" placeholder="Désignation" style="width:100%"></td>
        <td style="width:90px"><input v-model.number="l.q" type="number" min="1" class="mini"></td><td style="width:150px"><input v-model.number="l.pu" type="number" min="0" class="mini" style="width:120px" placeholder="Prix"></td>
        <td style="width:40px"><button class="cxBtn sm" @click="ed.offer.libres.splice(i, 1)">×</button></td></tr></tbody></table>
      <button class="cxLink" @click="ed.offer.libres.push({ label: '', q: 1, pu: 0 })">+ Ajouter une ligne</button>
      <div class="cxForm three" style="margin-top:10px">
        <div class="field"><label>Remise (F CFA)</label><input v-model.number="ed.offer.remise" type="number" min="0"></div>
        <div class="field"><label>TVA (%)</label><input v-model.number="ed.offer.tva" type="number" min="0" max="30" step="0.5"></div>
        <div v-if="ed.kind === 'QUOTE'" class="field"><label>Validité (jours)</label><input v-model.number="ed.offer.validite" type="number" min="1" max="365"></div>
      </div>
      <div class="totBox"><span>Sous-total {{ money(totals.sub) }}<template v-if="totals.remise"> · remise {{ money(totals.remise) }}</template><template v-if="totals.tva"> · TVA {{ money(totals.tva) }}</template></span><b>Total {{ money(totals.ttc) }}</b></div>
      <div class="cxModalFoot"><button class="cxBtn" @click="ed = null">Annuler</button><button class="cxBtn" @click="previewSheet">Aperçu PDF</button><button class="cxBtn primary" @click="saveSheet">Enregistrer</button></div>
    </div></div>

    <!-- ===================================================== fiche d'un document -->
    <div v-if="doc" class="cxModalBack" @mousedown.self="doc = null"><div class="cxModal" style="width:min(820px, 100%)">
      <h2>{{ KIND[doc.kind] }} {{ doc.number }} <span class="cxPill" :class="pillCls(doc)">{{ statusLbl(doc) }}</span></h2>
      <p class="cxSub"><b>{{ doc.client.pharmacie }}</b>{{ doc.tenantCode ? ' (' + doc.tenantCode + ')' : ', nouvelle pharmacie' }} · {{ fdate(doc.issueDate) }} · {{ doc.object }}
        <template v-if="doc.refNumber"> · {{ doc.kind === 'INVOICE' ? 'devis' : 'référence' }} {{ doc.refNumber }}</template>
        <template v-if="doc.cancelReason"><br>Annulé : {{ doc.cancelReason }}</template></p>
      <table v-if="doc.lines.length" class="cxTable"><tbody><template v-for="g in doc.lines" :key="g.group"><tr><td colspan="4" class="grpRow">{{ g.group }}</td></tr>
        <tr v-for="(l, i) in g.items" :key="g.group + i"><td>{{ l.label }}</td><td class="r">{{ l.q }}{{ l.unit ? ' ' + l.unit : '' }}</td><td class="r">{{ num(l.pu) }}</td><td class="r">{{ num(l.q * l.pu) }}</td></tr></template></tbody></table>
      <div v-if="doc.kind !== 'CONTRACT'" class="totBox"><span>{{ doc.kind === 'INVOICE' ? 'Payé ' + money(doc.paid) + ' · reste ' + money(Math.max(0, doc.total - doc.paid)) : '' }}</span><b>Total {{ money(doc.total) }}</b></div>
      <div v-if="doc.payments.length"><h3 class="edH">Paiements</h3><table class="cxTable"><tbody><tr v-for="p in doc.payments" :key="p.id"><td>{{ fdate(p.paidOn) }}</td><td>{{ p.method }}</td><td>{{ p.reference || '' }}</td><td class="r">{{ money(p.amount) }}</td><td><small>{{ p.createdBy }}</small></td></tr></tbody></table></div>
      <div v-if="payF" class="cxForm three payForm">
        <div class="field"><label>Montant (reste {{ money(doc.total - doc.paid) }})</label><input v-model.number="payF.amount" type="number" min="1"></div>
        <div class="field"><label>Moyen</label><select v-model="payF.method"><option v-for="m in METHODS" :key="m">{{ m }}</option></select></div>
        <div class="field"><label>Date</label><input v-model="payF.paidOn" type="date"></div>
        <div class="field full"><label>Référence</label><input v-model="payF.reference" maxlength="120" placeholder="n° de transaction, de chèque…"></div>
        <p class="cxSub full">Facture réglée d'une pharmacie connectée : son abonnement est prolongé des mois facturés (Pharmacies › Abonnement).</p>
        <div class="full cxRowBtns"><button class="cxBtn" @click="payF = null">Fermer</button><button class="cxBtn primary" @click="savePay">Enregistrer le paiement</button></div>
      </div>
      <div v-if="doc.sends.length"><h3 class="edH">Envois</h3><table class="cxTable"><tbody><tr v-for="s in doc.sends" :key="s.id"><td>{{ fd(dt(s.createdAt)) }}</td><td>{{ s.to }}</td><td>{{ s.subject }}</td>
        <td><span class="cxPill" :class="/FAILED/.test(s.mailStatus || '') ? 'bad' : /SENT/.test(s.mailStatus || '') ? 'ok' : 'warn'">{{ /FAILED/.test(s.mailStatus || '') ? 'Échec' : /SENT/.test(s.mailStatus || '') ? 'Parti' : 'En file' }}</span></td><td><small>{{ s.sentBy }}</small></td></tr></tbody></table></div>
      <div class="cxModalFoot docFoot">
        <button v-if="canEditDoc" class="cxBtn danger" @click="cancelDoc">Annuler le document</button>
        <span style="flex:1"></span>
        <button class="cxBtn" @click="viewPdf(doc)">Aperçu</button>
        <button class="cxBtn" @click="downloadDoc(doc)">Télécharger</button>
        <button v-if="canEditDoc && ['QUOTE', 'INVOICE'].includes(doc.kind) && !doc.paid" class="cxBtn" @click="editDoc">Modifier</button>
        <button v-if="doc.kind === 'QUOTE' && doc.status !== 'CANCELLED'" class="cxBtn" @click="newContract(doc.id)">Contrat</button>
        <button v-if="doc.kind === 'QUOTE' && canSub && ['ISSUED', 'SENT'].includes(doc.status)" class="cxBtn" @click="toInvoice">Transformer en facture</button>
        <button v-if="doc.kind === 'INVOICE' && canSub && ['ISSUED', 'SENT', 'PARTIAL'].includes(doc.status)" class="cxBtn" @click="payF = { amount: doc.total - doc.paid, method: 'Wave', paidOn: today(), reference: '' }">Paiement</button>
        <button class="cxBtn primary" :disabled="['INVOICE', 'REMINDER', 'FORMAL_NOTICE'].includes(doc.kind) && !canSub" @click="openMail([doc.id])"><AppIcon name="mail" :size="13" />Envoyer</button>
      </div>
    </div></div>

    <!-- ===================================================== questionnaire du contrat -->
    <div v-if="ct" class="cxModalBack" @mousedown.self="ct = null"><div class="cxModal" style="width:min(980px, 100%)">
      <h2>Contrat d'abonnement : questionnaire</h2>
      <p class="cxSub">Chaque réponse est écrite dans le contrat ; une question laissée vide reste en pointillés, à compléter à la main avant la signature.</p>
      <div class="cxForm three">
        <div class="field"><label>Reprendre un devis</label><select v-model="ct.quoteId" @change="prefill"><option value="">Aucun</option><option v-for="d in quotes" :key="d.id" :value="d.id">{{ d.number }} · {{ d.pharmacie }}</option></select></div>
        <div class="field"><label>Pharmacie connectée</label><select v-model="ct.tenantId" @change="prefill"><option value="">Nouvelle pharmacie</option><option v-for="c in clients" :key="c.id" :value="c.id">{{ c.name }} ({{ c.code }})</option></select></div>
      </div>
      <h3 class="edH">Le client</h3>
      <div class="cxForm three">
        <div class="field"><label>Pharmacie (enseigne)</label><input v-model="ct.a.pharmacie" maxlength="160"></div>
        <div class="field"><label>Pharmacien titulaire (sans « Docteur »)</label><input v-model="ct.a.titulaire" maxlength="160"></div>
        <div class="field"><label>Exploitation</label><select v-model="ct.a.exploitation"><option :value="null">À cocher à la main</option><option value="PROPRE">En nom propre</option><option value="SOCIETE">Société</option></select></div>
        <div v-if="ct.a.exploitation === 'SOCIETE'" class="field"><label>Forme et capital de la société</label><input v-model="ct.a.societe" maxlength="160"></div>
        <div class="field"><label>Arrêté d'autorisation n°</label><input v-model="ct.a.arreteNumero" maxlength="60"></div>
        <div class="field"><label>Du</label><input v-model="ct.a.arreteDate" type="date"></div>
        <div class="field full"><label>Adresse</label><input v-model="ct.a.adresse" maxlength="300"></div>
        <div class="field"><label>NINEA</label><input v-model="ct.a.ninea" maxlength="40"></div>
        <div class="field"><label>RCCM</label><input v-model="ct.a.rccm" maxlength="60"></div>
        <div class="field"><label>Téléphone</label><input v-model="ct.a.tel" maxlength="60"></div>
        <div class="field"><label>E-mail</label><input v-model="ct.a.email" type="email" maxlength="160"></div>
      </div>
      <h3 class="edH">L'offre souscrite (annexe 1)</h3>
      <div class="cxForm three">
        <div class="field"><label>Devis proforma accepté n°</label><input v-model="ct.a.devisNumero" maxlength="30"></div>
        <div class="field"><label>Formule</label><select v-model="ct.a.formule"><option :value="null">À cocher à la main</option><option value="PRO">Pro</option><option value="PREMIUM">Premium</option></select></div>
        <div class="field"><label>Mois payés à la signature</label><input v-model.number="ct.a.mois" type="number" min="0" max="36"></div>
        <div class="field"><label>Assistance à l'inventaire</label><select v-model="ct.a.inventaire"><option :value="null">À cocher à la main</option><option :value="true">Oui</option><option :value="false">Non</option></select></div>
        <div class="field"><label>Matériel, montant du devis (F CFA)</label><input v-model.number="ct.a.materielMontant" type="number" min="0"></div>
        <div class="field"><label>Remise (F CFA)</label><input v-model.number="ct.a.remise" type="number" min="0"></div>
        <div class="field"><label>Autre prestation</label><input v-model="ct.a.autreLibelle" maxlength="160"></div>
        <div class="field"><label>Prix unitaire</label><input v-model.number="ct.a.autrePrix" type="number" min="0"></div>
        <div class="field"><label>Quantité</label><input v-model.number="ct.a.autreQte" type="number" min="0"></div>
        <div class="field"><label>Périodicité</label><select v-model="ct.a.periodicite"><option :value="null">À cocher à la main</option><option value="MENSUELLE">Mensuelle</option><option value="TRIMESTRIELLE">Trimestrielle</option><option value="ANNUELLE">Annuelle</option></select></div>
        <div class="field"><label>Première échéance</label><input v-model="ct.a.premiereEcheance" type="date"></div>
        <div class="field"><label>E-mail de facturation</label><input v-model="ct.a.emailFacturation" type="email" maxlength="160"></div>
        <div class="field"><label>Postes prévus</label><input v-model.number="ct.a.postes" type="number" min="0"></div>
        <div class="field"><label>Utilisateurs prévus</label><input v-model.number="ct.a.utilisateurs" type="number" min="0"></div>
        <div class="field"><label>Délai de livraison du matériel (jours)</label><input v-model.number="ct.a.delaiMateriel" type="number" min="0"></div>
      </div>
      <h3 class="edH">Fiche d'ouverture (annexe 6)</h3>
      <div class="cxForm three">
        <div class="field full"><label>Horaires d'ouverture et jours de garde</label><input v-model="ct.a.horaires" maxlength="200"></div>
        <div class="field"><label>Ancien logiciel</label><input v-model="ct.a.ancienLogiciel" maxlength="120"></div>
        <div class="field"><label>Mise en service souhaitée</label><input v-model="ct.a.dateMiseEnService" type="date"></div>
        <div class="field"><label>Inventaire souhaité</label><input v-model="ct.a.dateInventaire" type="date"></div>
        <div class="field full"><label>Grossistes habituels</label><div class="chkRow"><label v-for="g in GROSSISTES" :key="g" class="cxChk"><input v-model="ct.a.grossistes" type="checkbox" :value="g"> {{ g }}</label>
          <input v-model="ct.autre" placeholder="autre" maxlength="40" style="width:140px"></div></div>
      </div>
      <h3 class="edH">Signature</h3>
      <div class="cxForm three">
        <div class="field"><label>Fait à</label><input v-model="ct.a.faitA" maxlength="80"></div>
        <div class="field"><label>Le</label><input v-model="ct.a.faitLe" type="date"></div>
      </div>
      <div class="cxModalFoot"><button class="cxBtn" @click="ct = null">Annuler</button><button class="cxBtn" @click="previewContract">Aperçu PDF</button><button class="cxBtn primary" @click="saveContract">Enregistrer le contrat</button></div>
    </div></div>

    <!-- ===================================================== e-mail -->
    <div v-if="mail" class="cxModalBack" @mousedown.self="mail = null"><div class="cxModal" style="width:min(760px, 100%)">
      <h2>Envoyer par e-mail</h2>
      <div class="cxForm">
        <div class="field full"><label>Destinataires (séparés par des virgules)</label><input v-model="mail.to" placeholder="pharmacie@exemple.sn"></div>
        <div class="field full"><label>Objet</label><input v-model="mail.subject" maxlength="300"></div>
        <div class="field full"><label>Message (une ligne vide sépare les paragraphes ; votre nom et les coordonnées de DIXIT Groupe sont ajoutés en signature)</label><textarea v-model="mail.body" rows="11"></textarea></div>
        <div class="field full"><label>Pièces jointes (PDF)</label><div class="attList"><label v-for="a in mail.attachments" :key="a.key" class="cxChk"><input v-model="a.checked" type="checkbox"> {{ a.label }}</label></div></div>
      </div>
      <p class="cxSub">Envoyé au nom de « DIXIT Groupe · IGS Pharma » ; les réponses arrivent à votre adresse e-mail de la console.</p>
      <div class="cxModalFoot"><button class="cxBtn" @click="mail = null">Annuler</button><button class="cxBtn primary" :disabled="mailBusy" @click="sendMail">{{ mailBusy ? 'Envoi…' : 'Envoyer' }}</button></div>
    </div></div>

    <!-- ===================================================== aperçu PDF -->
    <div v-if="pdfUrl" class="cxModalBack" @mousedown.self="closePdf"><div class="cxModal pdfModal">
      <div class="cxTop" style="margin:0 0 8px"><h2 style="margin:0">{{ pdfTitle }}</h2><button class="cxBtn" @click="closePdf">Fermer</button></div>
      <iframe :src="pdfUrl" title="Aperçu du document"></iframe>
    </div></div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { cj, cdownload } from '../../utils/consoleApi.js';
import { dt } from '../../backend/mappers.js';
import { money, num, fd, fdate } from './fmt.js';

const props = defineProps({ me: { type: Object, default: null } });
const ui = useUi();
const role = computed(() => (props.me && props.me.roleCode) || '');
const canSub = computed(() => ['SUPER_ADMIN', 'CONFIGURATOR', 'SALES'].includes(role.value));
const isAdmin = computed(() => role.value === 'SUPER_ADMIN');

const tabs = computed(() => [
  { k: 'QUOTE', l: 'Devis' }, { k: 'INVOICE', l: 'Factures' },
  ...(canSub.value ? [{ k: 'MONTHLY', l: 'Mensualités' }, { k: 'DUNNING', l: 'Relances et mises en demeure' }] : []),
  { k: 'CONTRACT', l: 'Contrats' }, { k: 'LIBRARY', l: 'Documents' }, { k: 'SETTINGS', l: 'Réglages' }
]);
const KIND = { QUOTE: 'Devis proforma', INVOICE: 'Facture', REMINDER: 'Relance', FORMAL_NOTICE: 'Mise en demeure', CONTRACT: 'Contrat' };
const ST = { ISSUED: 'Établi', SENT: 'Envoyé', ACCEPTED: 'Accepté', PARTIAL: 'Réglé en partie', PAID: 'Réglé', CANCELLED: 'Annulé' };
const PREFIX = { PF: 'Devis proforma', FA: 'Facture', RL: 'Relance', MD: 'Mise en demeure', CT: 'Contrat' };
const METHODS = ['Wave', 'Orange Money', 'Free Money', 'Espèces', 'Virement', 'Chèque'];
const GROSSISTES = ['Laborex', 'Sodipharm', 'Ubipharm', 'Duopharm'];
const ISSUER_FIELDS = [
  ['nom', 'Raison sociale'], ['forme', 'Forme et capital', 'full'], ['adresse', 'Siège (adresse)', 'full'], ['rccm', 'RCCM'], ['ninea', 'NINEA'],
  ['tel', 'Téléphone'], ['tel2', 'Téléphone 2'], ['email', 'E-mail'], ['site', 'Site'], ['mentionTva', 'Mention TVA'], ['banque', 'Banque'],
  ['iban', 'IBAN ou RIB'], ['bic', 'Code BIC'], ['titulaireCompte', 'Titulaire du compte'], ['wave', 'Numéro Wave'], ['om', 'Numéro Orange Money'],
  ['signataire', 'Signataire (nom)'], ['fonction', 'Fonction du signataire'], ['delai', 'Mise en service (jours ouvrés)', 'number'],
  ['relanceJours', 'Relance proposée après (jours)', 'number'], ['supportEmail', 'E-mail du support'], ['lignePrioritaire', 'Ligne prioritaire (Premium)']
];

const tab = ref('QUOTE'), loading = ref(false), list = ref([]), q = ref(''), fStatus = ref('');
const settings = ref(null), clients = ref([]), library = ref([]), quotes = ref([]);
const issuer = computed(() => (settings.value && settings.value.issuer) || {});
const prices = computed(() => (settings.value && settings.value.prices) || { adhesion: 0, inventaire: 0, pro: 0, premium: 0, materiel: [] });
const croixRange = computed(() => { const c = (prices.value.materiel || []).find((m) => m.k === 'croix'); return c ? num(c.min) + ' à ' + num(c.max) : '400 000 à 600 000'; });
const statusOptions = computed(() => (tab.value === 'QUOTE' ? ['ISSUED', 'SENT', 'ACCEPTED', 'CANCELLED'] : ['ISSUED', 'SENT', 'PARTIAL', 'PAID', 'CANCELLED']));
const today = () => { const d = new Date(); return new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 10); };

function statusLbl(r) {
  if (r.kind === 'INVOICE' && ['ISSUED', 'SENT'].includes(r.status)) return r.overdue ? 'En retard' : r.status === 'SENT' ? 'Envoyée, à régler' : 'À régler';
  if (r.kind === 'INVOICE') return { PARTIAL: 'Réglée en partie', PAID: 'Réglée', CANCELLED: 'Annulée' }[r.status] || ST[r.status];
  return ST[r.status] || r.status;
}
function pillCls(r) {
  if (r.status === 'CANCELLED') return 'bad';
  if (r.status === 'PAID' || r.status === 'ACCEPTED') return 'ok';
  if (r.kind === 'INVOICE' && r.overdue) return 'bad';
  if (r.status === 'PARTIAL' || (r.kind === 'INVOICE')) return 'warn';
  return r.status === 'SENT' ? 'info' : '';
}

async function loadBase() {
  try {
    const [s, c, l] = await Promise.all([cj.get('/commercial/settings'), cj.get('/commercial/clients'), cj.get('/commercial/library')]);
    settings.value = s; clients.value = c; library.value = l;
  } catch (e) { ui.error(e); }
}
async function loadList() {
  const kind = tab.value === 'CONTRACT' ? 'CONTRACT' : tab.value;
  loading.value = true;
  try { list.value = await cj.get('/commercial/documents', { kind, status: fStatus.value || undefined, q: q.value || undefined }); } catch (e) { list.value = []; ui.error(e); } finally { loading.value = false; }
}
async function loadTab() {
  fStatus.value = '';
  if (['QUOTE', 'INVOICE', 'CONTRACT'].includes(tab.value)) await loadList();
  if (tab.value === 'MONTHLY') await loadMonthly();
  if (tab.value === 'DUNNING') await loadDunning();
  if (tab.value === 'SETTINGS') sf.value = settings.value ? JSON.parse(JSON.stringify(settings.value)) : null;
}
async function reload() { await loadBase(); await loadTab(); }

/* ---------------------------------------------------------------- PDF */
const pdfUrl = ref(''), pdfTitle = ref('');
function showBlob(blob, title) { closePdf(); pdfUrl.value = URL.createObjectURL(blob); pdfTitle.value = title; }
function closePdf() { if (pdfUrl.value) URL.revokeObjectURL(pdfUrl.value); pdfUrl.value = ''; }
async function viewPdf(r) {
  try { const res = await ui.run('Préparation du PDF…', () => cj.get('/commercial/documents/' + r.id + '/pdf')); if (res) showBlob(await res.blob(), (KIND[r.kind] || '') + ' ' + r.number); } catch (e) { ui.error(e); }
}
function downloadDoc(r) { cdownload('/commercial/documents/' + r.id + '/pdf', r.number + '.pdf').catch((e) => ui.error(e)); }
async function libPdf(key, preview = false) {
  const item = library.value.find((l) => l.key === key) || { title: 'Document', file: key + '.pdf' };
  try {
    if (!preview) { await cdownload('/commercial/library/' + key, item.file); return; }
    const res = await ui.run('Préparation du PDF…', () => cj.get('/commercial/library/' + key));
    if (res) showBlob(await res.blob(), item.title);
  } catch (e) { ui.error(e); }
}

/* ---------------------------------------------------------------- saisie d'un devis ou d'une facture */
const ed = ref(null);
const blankOffer = () => ({ adhesion: true, inventaire: false, formule: 'PRO', mois: 1, prixFormule: null, periode: '', materiel: {}, prixMateriel: {}, libres: [], remise: 0, tva: 0, validite: 30 });
function withCroix(o) { (prices.value.materiel || []).forEach((m) => { if (m.min && !o.prixMateriel[m.k]) o.prixMateriel[m.k] = m.pu; }); return o; }
function newSheet(kind) {
  const offer = withCroix(blankOffer());
  if (kind === 'INVOICE') { offer.adhesion = false; }
  ed.value = { id: null, kind, tenantId: '', client: { pharmacie: '', titulaire: '', adresse: '', ville: '', tel: '', email: '', ninea: '', rccm: '' }, issueDate: today(), object: '', offer };
}
function pickClient() {
  const c = clients.value.find((x) => x.id === ed.value.tenantId);
  if (!c) return;
  ed.value.client = { pharmacie: c.name || '', titulaire: c.titulaire || '', adresse: c.address || '', ville: c.city || '', tel: c.phone || '', email: c.email || '', ninea: c.ninea || '', rccm: c.rccm || '' };
  if (ed.value.kind === 'INVOICE' && c.plan && c.plan.toUpperCase() !== 'DEMO') {
    ed.value.offer.formule = c.plan.toLowerCase() === 'premium' ? 'PREMIUM' : 'PRO';
    if (Number(c.fee) > 0) ed.value.offer.prixFormule = Number(c.fee);
  }
}
const planPrice = computed(() => (ed.value && ed.value.offer.formule === 'PREMIUM' ? prices.value.premium : prices.value.pro));
const matPrice = (m) => (m.min ? Number(ed.value.offer.prixMateriel[m.k]) || m.pu : m.pu);
const totals = computed(() => {
  if (!ed.value) return { sub: 0, remise: 0, tva: 0, ttc: 0 };
  const o = ed.value.offer, p = prices.value;
  let sub = (o.adhesion ? p.adhesion : 0) + (o.inventaire ? p.inventaire : 0);
  if (o.formule && o.mois > 0) sub += o.mois * (Number(o.prixFormule) > 0 ? Number(o.prixFormule) : planPrice.value);
  (p.materiel || []).forEach((m) => { sub += (Number(o.materiel[m.k]) || 0) * matPrice(m); });
  o.libres.forEach((l) => { if (l.label) sub += (Number(l.q) || 1) * (Number(l.pu) || 0); });
  const remise = Math.min(sub, Math.max(0, Number(o.remise) || 0)), ht = sub - remise, tva = Math.round(ht * (Number(o.tva) || 0) / 100);
  return { sub, remise, tva, ttc: ht + tva };
});
function sheetBody() {
  const e = ed.value, o = e.offer;
  const materiel = {}; Object.entries(o.materiel).forEach(([k, v]) => { if (Number(v) > 0) materiel[k] = Number(v); });
  return {
    kind: e.kind, tenantId: e.tenantId || null, client: e.client, issueDate: e.issueDate || null, object: e.object || null,
    offer: { adhesion: !!o.adhesion, inventaire: !!o.inventaire, formule: o.formule || null, mois: o.formule ? Number(o.mois) || 0 : 0,
      prixFormule: Number(o.prixFormule) > 0 ? Number(o.prixFormule) : null, periode: o.periode || null, materiel, prixMateriel: o.prixMateriel,
      libres: o.libres.filter((l) => l.label), remise: Number(o.remise) || 0, tva: Number(o.tva) || 0, validite: Number(o.validite) || 30 }
  };
}
async function previewSheet() {
  try { const res = await ui.run('Aperçu…', () => cj.post('/commercial/preview', sheetBody())); if (res) showBlob(await res.blob(), 'Aperçu'); } catch (e) { ui.error(e); }
}
async function saveSheet() {
  const body = sheetBody();
  try {
    const d = await ui.run('Enregistrement…', () => (ed.value.id ? cj.put('/commercial/documents/' + ed.value.id, body) : cj.post('/commercial/documents', body)));
    if (!d) return;
    ui.toast(`${KIND[d.kind]} ${d.number} enregistré : ${money(d.total)}.`);
    ed.value = null; tab.value = d.kind; await loadList(); doc.value = d;
  } catch (e) { ui.error(e); }
}

/* ---------------------------------------------------------------- fiche d'un document */
const doc = ref(null), payF = ref(null);
const canEditDoc = computed(() => doc.value && !['CANCELLED', 'PAID', 'ACCEPTED'].includes(doc.value.status) && !doc.value.paid && (['QUOTE', 'CONTRACT'].includes(doc.value.kind) || canSub.value));
async function openDoc(id) { payF.value = null; try { doc.value = await cj.get('/commercial/documents/' + id); } catch (e) { ui.error(e); } }
function editDoc() {
  const d = doc.value, o = (d.content && d.content.offer) || blankOffer();
  ed.value = { id: d.id, number: d.number, kind: d.kind, tenantId: d.tenantId || '', client: { ...d.client }, issueDate: d.issueDate, object: d.object,
    offer: withCroix({ ...blankOffer(), ...o, materiel: { ...(o.materiel || {}) }, prixMateriel: { ...(o.prixMateriel || {}) }, libres: (o.libres || []).map((l) => ({ ...l })), formule: o.formule || '' }) };
  doc.value = null;
}
async function toInvoice() {
  try { const d = await ui.run('…', () => cj.post('/commercial/documents/' + doc.value.id + '/invoice')); if (d) { ui.toast(`Facture ${d.number} établie d'après le devis.`); doc.value = d; tab.value = 'INVOICE'; loadList(); } } catch (e) { ui.error(e); }
}
async function savePay() {
  try {
    const d = await ui.run('…', () => cj.post('/commercial/documents/' + doc.value.id + '/payments', { amount: Number(payF.value.amount), method: payF.value.method, paidOn: payF.value.paidOn || null, reference: payF.value.reference || null }));
    if (d) { ui.toast(d.status === 'PAID' ? `Facture ${d.number} réglée.` : `Paiement enregistré : reste ${money(d.total - d.paid)}.`); doc.value = d; payF.value = null; loadTab(); }
  } catch (e) { ui.error(e); }
}
async function cancelDoc() {
  const reason = await ui.prompt(`Annuler ${KIND[doc.value.kind].toLowerCase()} ${doc.value.number}`, 'Motif (gardé sur le document)', '', { required: true, okLabel: 'Annuler le document' });
  if (!reason) return;
  try { const d = await ui.run('…', () => cj.post('/commercial/documents/' + doc.value.id + '/cancel', { reason })); if (d) { doc.value = d; ui.toast(`${KIND[d.kind]} ${d.number} annulé.`); loadTab(); } } catch (e) { ui.error(e); }
}

/* ---------------------------------------------------------------- mensualités */
const nextMonth = () => { const d = new Date(); d.setDate(1); d.setMonth(d.getMonth() + 1); return d.toISOString().slice(0, 7); };
const period = ref(nextMonth()), monthly = ref([]), picked = ref([]), created = ref([]), sendingAll = ref(false);
const allPicked = computed(() => monthly.value.filter((c) => !c.invoiced).length > 0 && monthly.value.filter((c) => !c.invoiced).every((c) => picked.value.includes(c.tenantId)));
function pickAll(on) { picked.value = on ? monthly.value.filter((c) => !c.invoiced).map((c) => c.tenantId) : []; }
async function loadMonthly() {
  loading.value = true;
  try { monthly.value = await cj.get('/commercial/monthly', { period: period.value }); picked.value = monthly.value.filter((c) => !c.invoiced && !c.covered).map((c) => c.tenantId); } catch (e) { monthly.value = []; ui.error(e); } finally { loading.value = false; }
}
async function genMonthly() {
  try {
    const r = await ui.run('Établissement des factures…', () => cj.post('/commercial/monthly', { period: period.value, tenantIds: picked.value }));
    if (!r) return;
    created.value = r; ui.toast(`${r.length} facture(s) de mensualité établie(s).`); loadMonthly();
  } catch (e) { ui.error(e); }
}
async function sendAll() {
  sendingAll.value = true; let ok = 0, skip = 0;
  try {
    for (const r of created.value) {
      if (r.sentAt) continue;
      const d = await cj.get('/commercial/mail/draft?documentIds=' + r.id);
      if (!d.to.length) { skip++; continue; }
      await cj.post('/commercial/mail', { to: d.to, subject: d.subject, body: d.body, documentIds: d.attachments.filter((a) => a.checked && !a.key.startsWith('lib:')).map((a) => a.key), library: [] });
      r.sentAt = new Date().toISOString(); ok++;
    }
    ui.toast(`${ok} facture(s) envoyée(s)${skip ? ', ' + skip + ' sans e-mail sur la fiche' : ''}.`);
  } catch (e) { ui.error(e); } finally { sendingAll.value = false; }
}

/* ---------------------------------------------------------------- relances */
const dun = ref(null);
async function loadDunning() { dun.value = null; try { dun.value = await cj.get('/commercial/dunning'); } catch (e) { ui.error(e); } }
async function makeLetter(kind, r) {
  try {
    const d = await ui.run('…', () => cj.post('/commercial/letters', { kind, invoiceIds: [r.id] }));
    if (d) { ui.toast(`${KIND[d.kind]} ${d.number} établie.`); await loadDunning(); openMail([d.id]); }
  } catch (e) { ui.error(e); }
}

/* ---------------------------------------------------------------- contrats */
const ct = ref(null);
const blankAnswers = () => ({ pharmacie: '', titulaire: '', exploitation: null, societe: '', arreteNumero: '', arreteDate: null, adresse: '', ninea: '', rccm: '', tel: '', email: '',
  devisNumero: '', formule: null, inventaire: null, mois: null, materielMontant: null, autreLibelle: '', autrePrix: null, autreQte: null, remise: null, periodicite: null,
  premiereEcheance: null, postes: null, utilisateurs: null, emailFacturation: '', delaiMateriel: null, faitA: 'Dakar', faitLe: today(), horaires: '', ancienLogiciel: '',
  grossistes: [], dateMiseEnService: null, dateInventaire: null });
async function newContract(quoteId = '') {
  doc.value = null;
  try { quotes.value = await cj.get('/commercial/documents', { kind: 'QUOTE' }); } catch (e) { quotes.value = []; }
  ct.value = { quoteId, tenantId: '', a: blankAnswers(), autre: '' };
  tab.value = 'CONTRACT'; loadList();
  if (quoteId) prefill();
}
async function prefill() {
  try {
    const a = await cj.get('/commercial/contracts/prefill', { quoteId: ct.value.quoteId || undefined, tenantId: ct.value.tenantId || undefined });
    const g = a.grossistes || [];
    ct.value.a = { ...blankAnswers(), ...Object.fromEntries(Object.entries(a).filter(([, v]) => v !== null && v !== undefined)), grossistes: g.filter((x) => GROSSISTES.includes(x)) };
    ct.value.a.titulaire = (ct.value.a.titulaire || '').replace(/^(docteur|dr\.?)\s+/i, '');
  } catch (e) { ui.error(e); }
}
function contractBody() {
  const a = { ...ct.value.a, grossistes: [...ct.value.a.grossistes, ...(ct.value.autre ? [ct.value.autre] : [])] };
  Object.keys(a).forEach((k) => { if (a[k] === '') a[k] = null; });
  if (a.titulaire) a.titulaire = a.titulaire.replace(/^(docteur|dr\.?)\s+/i, '');
  return { quoteId: ct.value.quoteId || null, tenantId: ct.value.tenantId || null, answers: a };
}
async function previewContract() {
  try { const res = await ui.run('Aperçu du contrat…', () => cj.post('/commercial/contracts/preview', contractBody())); if (res) showBlob(await res.blob(), 'Contrat (aperçu)'); } catch (e) { ui.error(e); }
}
async function saveContract() {
  try {
    const d = await ui.run('Enregistrement…', () => cj.post('/commercial/contracts', contractBody()));
    if (!d) return;
    ui.toast(`Contrat ${d.number} enregistré.`); ct.value = null; await loadList(); downloadDoc(d);
  } catch (e) { ui.error(e); }
}

/* ---------------------------------------------------------------- e-mail */
const mail = ref(null), mailBusy = ref(false);
async function openMail(documentIds, lib = []) {
  const qs = [...documentIds.map((id) => 'documentIds=' + id), ...lib.map((k) => 'library=' + k)].join('&');
  try {
    const d = await cj.get('/commercial/mail/draft' + (qs ? '?' + qs : ''));
    mail.value = { to: d.to.join(', '), subject: d.subject, body: d.body, attachments: d.attachments.map((a) => ({ ...a })), tenantId: (doc.value && doc.value.tenantId) || null };
    doc.value = null;
  } catch (e) { ui.error(e); }
}
async function sendMail() {
  const to = mail.value.to.split(/[,;\s]+/).map((s) => s.trim()).filter(Boolean);
  if (!to.length) { ui.toast('Indiquez au moins un destinataire.', true); return; }
  const att = mail.value.attachments.filter((a) => a.checked);
  mailBusy.value = true;
  try {
    const r = await cj.post('/commercial/mail', { to, subject: mail.value.subject, body: mail.value.body, tenantId: mail.value.tenantId,
      documentIds: att.filter((a) => !a.key.startsWith('lib:')).map((a) => a.key), library: att.filter((a) => a.key.startsWith('lib:')).map((a) => a.key.slice(4)) });
    ui.toast(`E-mail mis en file pour ${to.join(', ')} (${r.attachments.length} pièce(s) jointe(s)).`); mail.value = null; loadTab();
  } catch (e) { ui.error(e); } finally { mailBusy.value = false; }
}

/* ---------------------------------------------------------------- réglages */
const sf = ref(null);
async function saveSettings() {
  try {
    const s = await ui.run('Enregistrement…', () => cj.put('/commercial/settings', { issuer: sf.value.issuer, prices: sf.value.prices, next: sf.value.next }));
    if (s) { settings.value = s; sf.value = JSON.parse(JSON.stringify(s)); ui.toast('Réglages enregistrés.'); }
  } catch (e) { ui.error(e); }
}

onMounted(async () => { await loadBase(); await loadTab(); });
onBeforeUnmount(closePdf);
</script>

<style scoped>
.cxForm.three { grid-template-columns: repeat(3, minmax(0, 1fr)); }
@media (max-width: 860px) { .cxForm.three { grid-template-columns: 1fr; } }
.edH { font-size: 13px; margin: 14px 0 6px; color: #1B2559; text-transform: uppercase; letter-spacing: .6px; }
.mini { width: 70px; }
.totBox { display: flex; justify-content: space-between; align-items: center; gap: 10px; margin: 12px 0 4px; padding: 10px 14px; border-radius: 10px; background: #f3eee3; color: #1B2559; }
.totBox b { font-size: 16px; }
.warnTxt { color: #8a5a00 !important; }
.grpRow { background: #f3eee3; font-weight: 700; font-size: 11.5px; text-transform: uppercase; letter-spacing: .5px; color: #1B2559; }
.libGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(260px, 1fr)); gap: 12px; }
.libItem { border: 1px solid #e3eaec; border-radius: 12px; padding: 14px; display: grid; gap: 6px; align-content: start; background: #fff; }
.libItem b { color: #1B2559; }
.attList, .chkRow { display: flex; flex-wrap: wrap; gap: 6px 16px; align-items: center; }
.minmax { display: flex; gap: 6px; align-items: center; font-size: 11.5px; color: #6b7c82; margin-top: 4px; }
.minmax input { width: 90px; }
.payForm { margin-top: 10px; padding: 10px; border: 1px solid #e3eaec; border-radius: 10px; }
.docFoot { flex-wrap: wrap; }
.pdfModal { width: min(1000px, 100%); height: 92vh; display: flex; flex-direction: column; }
.pdfModal iframe { flex: 1; width: 100%; border: 1px solid #e3eaec; border-radius: 8px; }
.cxTable small { display: block; color: #6b7c82; font-size: 11.5px; }
.cxTable td.cxMono, .cxTable td.r { white-space: nowrap; }
.cxTable .cxRowBtns { flex-wrap: nowrap; justify-content: flex-end; }
</style>
