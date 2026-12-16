<template>
  <PageHead title="Relances et vœux WhatsApp" sub="Relancez les clients qui doivent régulariser un prêt, et envoyez des vœux ou des annonces personnalisés à vos clients, un par un ou en groupe." />
  <div class="tabs admTabs mb14"><button :class="{ on: tab === 'rel' }" @click="tab = 'rel'">Relances des prêts<span v-if="debtors.length" class="pfBadge">{{ debtors.length }}</span></button><button :class="{ on: tab === 'fete' }" @click="openFete">Vœux et messages</button><button :class="{ on: tab === 'cts' }" @click="tab = 'cts'">Contacts ({{ contacts.length }})</button><button :class="{ on: tab === 'hist' }" @click="tab = 'hist'">Historique ({{ campaigns.length }})</button></div>

  <!-- relances -->
  <template v-if="tab === 'rel'">
    <div class="slSum"><span class="sumChip">Clients à relancer<b>{{ debtors.length }}</b></span><span class="sumChip">Total dû<b style="color:var(--danger)">{{ m(debt.total) }}</b></span><span class="sumChip">Échus<b>{{ debtors.filter((x) => x.lateDays > 0).length }}</b><small>{{ m(debtors.filter((x) => x.lateDays > 0).reduce((a, x) => a + x.rest, 0)) }}</small></span><span class="sumChip">Délai de paiement<b>{{ debt.dueDays }} j</b></span></div>
    <div class="mgGrid">
      <div class="card"><div class="cardHead"><h3>Clients qui doivent régulariser</h3><div class="shChips"><button v-for="x in [['all', 'Tous'], ['late', 'Échus'], ['old', 'Pas relancés depuis 7 j']]" :key="x[0]" :class="{ on: rf === x[0] }" @click="rf = x[0]">{{ x[1] }}</button></div></div>
        <div class="tScroll"><table class="dt mgT"><thead><tr><th><input type="checkbox" :checked="relRows.length && relRows.filter((x) => x.phone).every((x) => rsel[x.customerId])" @change="relRows.forEach((x) => { if (x.phone) rsel[x.customerId] = $event.target.checked; })"></th><th>Client</th><th class="num">Reste dû</th><th>Échéance</th><th>Dernière relance</th><th></th></tr></thead>
          <tbody><tr v-if="!relRows.length"><td colspan="6" class="empty">{{ loaded ? 'Aucun client à relancer.' : 'Chargement...' }}</td></tr>
            <tr v-for="x in relRows" :key="x.customerId" :class="{ mgNo: !x.phone }"><td><input v-model="rsel[x.customerId]" type="checkbox" :disabled="!x.phone"></td>
              <td><b>{{ x.name }}</b><small>{{ x.phone || 'pas de téléphone' }} · {{ x.bons.map((b) => b.number).join(', ') }}</small></td>
              <td class="num"><b style="color:var(--danger)">{{ m(x.rest) }}</b></td>
              <td>{{ fd(x.dueDate) }}<br><span v-if="x.lateDays > 0" class="pill bad">échu depuis {{ x.lateDays }} j</span><span v-else-if="x.lateDays === 0" class="pill warn">aujourd'hui</span><span v-else class="pill">dans {{ -x.lateDays }} j</span></td>
              <td><small>{{ x.lastReminderAt ? fdt(x.lastReminderAt) + ' (' + x.reminders + ')' : 'jamais' }}</small></td>
              <td><a v-if="x.phone && canWrite" class="rowBtn" title="Relancer sur WhatsApp" :href="waLink(x.phone, fill(rtext, relCtx(x)))" target="_blank" rel="noopener" @click="remindOne(x)"><AppIcon name="whatsapp" :size="15" /></a></td></tr></tbody></table></div></div>
      <div class="card mgEd"><div class="cardHead"><h3>Message de relance</h3></div><div class="cardBody">
        <div class="shChips"><button v-for="t in MG_REL" :key="t.k" :class="{ on: rtpl === t.k }" @click="rtpl = t.k; rtext = t.t">{{ t.l }}</button></div>
        <textarea v-model="rtext" rows="7" class="mgTa"></textarea>
        <div class="mgVars"><button v-for="v in ['client', 'prenom', 'montant', 'bons', 'echeance', 'echeance_txt', 'retard', 'lien_wave', 'pharmacie', 'tel']" :key="v" @click="rtext += ' {' + v + '}'">{{ '{' + v + '}' }}</button></div>
        <div v-if="relSel.length" class="mgPrev"><small>Aperçu pour {{ relSel[0].name }}</small><div>{{ fill(rtext, relCtx(relSel[0])) }}</div></div>
        <button class="btn waBtn" style="width:100%;margin-top:10px" :disabled="!relSel.length || !canWrite" @click="start('rel')"><AppIcon name="whatsapp" :size="15" />Relancer {{ relSel.length }} client(s) sur WhatsApp</button>
        <button v-if="caps.autoReminders" class="btn secondary" style="width:100%;margin-top:6px" :disabled="!relSel.length || !canWrite" @click="start('rel', true)">Envoi automatique (WhatsApp Business)</button>
        <p class="fHint" style="margin:8px 0 0">Les montants, les numéros de bon et l'échéance sont remplis pour chaque client. Chaque relance est notée sur le compte du client (Clients › Fiche client).{{ caps.autoReminders ? '' : ' L\'envoi automatique demande WhatsApp Business et l\'envoi « Relance de crédit » actif (Paramètres › WhatsApp).' }}</p>
      </div></div>
    </div>
  </template>

  <!-- vœux -->
  <template v-if="tab === 'fete'">
    <div class="mgOcc"><button v-for="t in MG_FETES" :key="t.k" :class="{ on: ftpl === t.k, soon: soon(t) }" @click="pickFete(t)"><span>{{ t.e }}</span><b>{{ t.l }}</b><small>{{ soon(t) ? 'bientôt · ' + t.d : t.d || '' }}</small></button></div>
    <div class="mgGrid">
      <div class="card"><div class="cardHead"><h3>Destinataires <small style="font-weight:500;color:var(--muted)">{{ feteSel.length }} choisi(s)</small></h3>
          <div class="shChips"><button v-for="x in [['all', 'Tous'], ['m3', 'Clients des 3 derniers mois'], ['m12', 'Des 12 derniers mois'], ['cred', 'Clients à crédit']]" :key="x[0]" :class="{ on: ff === x[0] }" @click="ff = x[0]">{{ x[1] }}</button></div></div>
        <div class="cardBody" style="padding-bottom:0"><div class="slSearch"><AppIcon name="search" :size="16" /><input v-model="fq" type="search" placeholder="Chercher un client"></div></div>
        <div class="tScroll" style="max-height:520px"><table class="dt mgT"><thead><tr><th><input type="checkbox" :checked="feteRows.length && feteRows.filter((x) => x.phoneOk && !x.optOut).every((x) => fsel[x.key])" @change="feteRows.forEach((x) => { if (x.phoneOk && !x.optOut) fsel[x.key] = $event.target.checked; })"></th><th>Client</th><th>Téléphone</th><th>Dernier achat</th></tr></thead>
          <tbody><tr v-if="!feteRows.length"><td colspan="4" class="empty">Aucun client. Ajoutez des contacts dans l'onglet Contacts.</td></tr>
            <tr v-for="x in feteRows.slice(0, 1500)" :key="x.key" :class="{ mgNo: !x.phoneOk || x.optOut }"><td><input v-model="fsel[x.key]" type="checkbox" :disabled="!x.phoneOk || x.optOut"></td><td><b>{{ x.name }}</b><small v-if="x.optOut" style="color:var(--danger)">ne souhaite plus de messages</small><small v-else-if="x.source === 'SHOP'">boutique en ligne</small><small v-else-if="x.sales12m">{{ x.sales12m }} achat(s) sur 12 mois</small></td><td>{{ x.phone || '—' }}</td><td>{{ x.lastSaleAt ? fd(x.lastSaleAt) : '—' }}</td></tr></tbody></table></div></div>
      <div class="card mgEd"><div class="cardHead"><h3>Message</h3></div><div class="cardBody">
        <textarea v-model="ftext" rows="8" class="mgTa"></textarea>
        <div class="mgVars"><button v-for="v in ['prenom', 'client', 'pharmacie', 'annee', 'tel', 'adresse']" :key="v" @click="ftext += ' {' + v + '}'">{{ '{' + v + '}' }}</button></div>
        <label style="display:flex;gap:8px;align-items:center;margin-top:6px"><input v-model="stopLine" type="checkbox"> Ajouter « Répondez STOP pour ne plus recevoir nos messages »</label>
        <div v-if="feteSel.length" class="mgPrev"><small>Aperçu pour {{ feteSel[0].name }}</small><div>{{ feteText(feteSel[0]) }}</div></div>
        <button class="btn waBtn" style="width:100%;margin-top:10px" :disabled="!feteSel.length || !ftext.trim() || !canWrite" @click="start('fete')"><AppIcon name="whatsapp" :size="15" />Envoyer à {{ feteSel.length }} client(s)</button>
        <button v-if="caps.autoGreetings" class="btn secondary" style="width:100%;margin-top:6px" :disabled="!feteSel.length || !ftext.trim() || !canWrite" @click="start('fete', true)">Envoi automatique (WhatsApp Business, texte seul)</button>
        <div style="display:flex;gap:6px;margin-top:6px"><button class="btn ghost sm" style="flex:1" :disabled="!feteSel.length" @click="copyNums">Copier les numéros</button><button class="btn ghost sm" style="flex:1" :disabled="!feteSel.length" @click="csv">Exporter (CSV)</button></div>
        <p class="fHint" style="margin:8px 0 0">« Copier les numéros » sert à créer une liste de diffusion dans WhatsApp Business (un seul message, sans prénom). L'envoi un par un garde le prénom de chaque client. Les clients qui ont répondu STOP ne reçoivent pas les vœux.</p>
      </div></div>
    </div>
    <div class="card poStudio"><div class="cardHead"><h3>🎨 Affiche ou vidéo à joindre</h3><div class="shChips"><button v-for="x in [['none', 'Sans pièce jointe'], ['poster', 'Affiche générée'], ['image', 'Mon image'], ['video', 'Ma vidéo']]" :key="x[0]" :class="{ on: po.kind === x[0] }" @click="poKind(x[0])">{{ x[1] }}</button></div></div>
      <div v-if="po.kind === 'poster'" class="cardBody poGrid">
        <div class="poLeft"><canvas ref="poCv" class="poCv" :class="'f-' + po.fmt"></canvas>
          <div class="poBtns"><button class="btn secondary sm" @click="poDownload"><AppIcon name="download" :size="14" />Télécharger</button><button class="btn secondary sm" @click="poCopy"><AppIcon name="copy" :size="14" />Copier l'image</button><button v-if="canShare" class="btn waBtn sm" @click="poShare"><AppIcon name="whatsapp" :size="14" />Partager</button></div>
          <p class="fHint" style="margin:6px 0 0">Format « Statut WhatsApp » pour publier en statut ; « Carré » pour l'envoyer aux clients.</p></div>
        <div class="poRight">
          <div class="field"><label>Thème</label><select v-model="po.occ" @change="po.title = ''; po.sub = ''"><option v-for="(o, k) in PO_OCC" :key="k" :value="k">{{ o.l }}</option></select></div>
          <label class="poLbl">Modèle</label>
          <div class="poThumbs"><button v-for="x in PO_STYLES" :key="x.k" :class="{ on: po.style === x.k }" @click="po.style = x.k"><img v-if="thumbs[po.occ + '|' + x.k]" :src="thumbs[po.occ + '|' + x.k]" alt=""><span v-else class="poPh"></span><small>{{ x.l }}</small></button></div>
          <button class="btn ghost sm" style="margin-top:6px" @click="gallery">🖼️ Voir toutes les affiches ({{ Object.keys(PO_OCC).length * PO_STYLES.length }})</button>
          <label class="poLbl">Format</label><div class="shChips"><button v-for="(f, k) in PO_FMT" :key="k" :class="{ on: po.fmt === k }" @click="po.fmt = k">{{ f.l }}</button></div>
          <label class="poLbl">Couleurs</label><div class="poPals"><button :class="{ on: po.pal < 0 }" title="Couleurs du thème" @click="po.pal = -1"><i v-for="(c, i) in PO_OCC[po.occ].pal.slice(0, 3)" :key="i" :style="{ background: c }"></i></button><button v-for="(p, i) in palettes" :key="i" :class="{ on: po.pal === i }" :title="p.l" @click="po.pal = i"><i v-for="(c, j) in p.c.slice(0, 3)" :key="j" :style="{ background: c }"></i></button></div>
          <div class="fGrid" style="margin-top:8px"><div class="field" style="grid-column:1/-1"><label>Titre</label><input v-model="po.title" type="text" :placeholder="PO_OCC[po.occ].title.replace('{annee}', base().annee)"></div>
            <div class="field" style="grid-column:1/-1"><label>Sous-titre</label><input v-model="po.sub" type="text" :placeholder="PO_OCC[po.occ].sub"></div>
            <div class="field" style="grid-column:1/-1"><label>Petit message (facultatif)</label><input v-model="po.msg" type="text" maxlength="140" placeholder="ex. -10 % sur la parapharmacie jusqu'au 31"></div></div>
          <div class="poOpts"><label class="dFld"><input v-model="po.logo" type="checkbox"> Logo</label><label class="dFld"><input v-model="po.tel" type="checkbox"> Téléphone</label><label class="dFld"><input v-model="po.addr" type="checkbox"> Adresse</label><label class="dFld" :title="shopLink ? '' : 'Boutique en ligne fermée'"><input v-model="po.qr" type="checkbox" :disabled="!shopLink"> QR de la boutique</label><label class="dFld"><input v-model="po.perso" type="checkbox"> Prénom de chaque client sur l'affiche</label></div>
          <div class="poOpts"><label class="btn secondary sm" style="cursor:pointer"><AppIcon name="camera" :size="14" />{{ po.photo ? 'Changer la photo' : 'Ajouter une photo (modèle Photo)' }}<input type="file" accept="image/*" hidden @change="poPhotoFile"></label><button v-if="po.photo" class="btn ghost sm" @click="po.photo = ''">Retirer la photo</button></div>
        </div>
      </div>
      <div v-else-if="po.kind === 'image'" class="cardBody poMedia"><img v-if="po.img" :src="po.img" alt="" class="poCv"><label class="btn secondary" style="cursor:pointer"><AppIcon name="upload" :size="15" />{{ po.img ? 'Changer l\'image' : 'Choisir une image (affiche, flyer, photo)' }}<input type="file" accept="image/jpeg,image/png,image/webp" hidden @change="poImgFile"></label><p class="fHint" style="margin:0">JPEG ou PNG. L'image est allégée automatiquement pour WhatsApp.</p></div>
      <div v-else-if="po.kind === 'video'" class="cardBody poMedia"><video v-if="po.vid" :src="po.vid" controls class="poCv" style="max-height:360px"></video><label class="btn secondary" style="cursor:pointer"><AppIcon name="video" :size="15" />{{ po.vid ? 'Changer la vidéo' : 'Choisir une vidéo MP4' }}<input type="file" accept="video/mp4" hidden @change="poVidFile"></label><p class="fHint" style="margin:0">MP4, 16 Mo au plus (limite de WhatsApp). La vidéo reste sur ce poste le temps de l'envoi.</p></div>
      <div v-else class="cardBody"><p class="fHint" style="margin:0">Le message part en texte seul. Choisissez « Affiche générée » pour une affiche toute prête aux couleurs de la fête, avec votre logo.</p></div>
    </div>
    <div v-if="gal" class="poGalBg" @click.self="gal = false"><div class="poGal"><div class="poGalHead"><h3>Toutes les affiches</h3><button class="rowBtn" @click="gal = false"><AppIcon name="x" :size="16" /></button></div>
      <div class="poGalBody"><section v-for="(o, k) in PO_OCC" :key="k"><h4>{{ o.l }}</h4><div class="poThumbs"><button v-for="x in PO_STYLES" :key="x.k" :class="{ on: po.occ === k && po.style === x.k }" @click="poPick(k, x.k)"><img v-if="thumbs[k + '|' + x.k]" :src="thumbs[k + '|' + x.k]" alt="" loading="lazy"><span v-else class="poPh"></span><small>{{ x.l }}</small></button></div></section></div></div></div>
  </template>

  <!-- contacts -->
  <template v-if="tab === 'cts'">
    <div class="mgGrid">
      <div class="card"><div class="cardHead"><h3>Clients de la pharmacie</h3><div class="slSearch" style="max-width:260px;height:36px"><AppIcon name="search" :size="15" /><input v-model="cq" type="search" placeholder="Chercher"></div></div>
        <div class="tScroll" style="max-height:560px"><table class="dt mgT"><thead><tr><th>Client</th><th>Téléphone WhatsApp</th><th>Origine</th><th>Messages</th></tr></thead>
          <tbody><tr v-if="!ctsRows.length"><td colspan="4" class="empty">Aucun contact.</td></tr>
            <tr v-for="x in ctsRows.slice(0, 1500)" :key="x.key"><td><b>{{ x.name }}</b><small v-if="x.debt">doit {{ m(x.debt) }}</small></td>
              <td><input :value="x.whatsapp || x.phone || ''" type="tel" placeholder="à compléter" style="width:150px" :disabled="!canWrite" @change="setPhone(x, $event.target.value)"></td><td><small>{{ x.source === 'SHOP' ? 'boutique en ligne' : x.sales12m ? 'ventes' : 'fiche client' }}</small></td>
              <td><label class="slTg" style="padding:0;justify-content:flex-start;gap:8px"><input type="checkbox" :checked="!x.optOut" :disabled="!canWrite" @change="setStop(x, !$event.target.checked)"><i></i><small>{{ x.optOut ? 'refusés' : 'acceptés' }}</small></label></td></tr></tbody></table></div></div>
      <div class="card mgEd"><div class="cardHead"><h3>Ajouter des contacts</h3></div><div class="cardBody">
        <p class="fHint" style="margin-top:0">Une ligne par client : <b>nom ; téléphone</b> (ou copiez deux colonnes depuis Excel).</p>
        <textarea v-model="imp" rows="8" class="mgTa" placeholder="Awa Diop ; 77 123 45 67&#10;Moussa Fall ; 76 555 44 33"></textarea>
        <button class="btn primary" style="width:100%;margin-top:8px" :disabled="!imp.trim() || !canWrite" @click="importContacts">Importer</button>
        <p class="fHint" style="margin:8px 0 0">Chaque numéro devient une fiche client (un numéro déjà connu n'est pas recréé). La liste réunit les clients enregistrés et ceux de la boutique en ligne. Un client qui a répondu « STOP » est décoché et ne reçoit plus les vœux ni les annonces.</p>
      </div></div>
    </div>
  </template>

  <!-- historique -->
  <template v-if="tab === 'hist'">
    <div class="tableWrap"><div class="tScroll"><table class="dt"><thead><tr><th>Date</th><th>Type</th><th>Message</th><th class="num">Destinataires</th><th class="num">Envoyés</th><th>Par</th></tr></thead>
      <tbody><tr v-if="!campaigns.length"><td colspan="6" class="empty">Aucun envoi pour l'instant.</td></tr>
        <tr v-for="c in campaigns" :key="c.id"><td>{{ fdt(c.createdAt) }}</td><td><span class="pill" :class="c.kind === 'REMINDER' ? 'warn' : 'ok'">{{ c.kind === 'REMINDER' ? 'Relance' : 'Vœux' }}</span><br><small>{{ c.title }}</small></td><td style="max-width:420px"><small style="white-space:pre-line">{{ c.body.slice(0, 160) }}{{ c.body.length > 160 ? '…' : '' }}</small><small v-if="c.media" style="display:block;color:var(--brand)">📎 {{ c.media }}</small></td>
          <td class="num">{{ c.recipients }}</td><td class="num"><b>{{ c.sent }}</b><small v-if="c.skipped" style="display:block;color:var(--muted)">{{ c.skipped }} passé(s)</small><small v-if="c.failed" style="display:block;color:var(--danger)">{{ c.failed }} échec(s)</small></td><td>{{ c.createdBy }}<br><small>{{ c.mode === 'AUTO' ? 'automatique' : 'un par un' }}</small></td></tr></tbody></table></div></div>
  </template>

  <!-- envoi guidé : un client après l'autre -->
  <div v-if="mq.list.length" class="mqPanel"><div class="mqHead"><b>{{ mq.kind === 'rel' ? 'Relances' : 'Envoi groupé' }} · {{ Math.min(mq.i + 1, mq.list.length) }} / {{ mq.list.length }}</b><button class="rowBtn" title="Arrêter" @click="mqStop"><AppIcon name="x" :size="15" /></button></div>
    <div class="mqBar"><i :style="{ width: (mq.i / mq.list.length) * 100 + '%' }"></i></div>
    <template v-if="mq.i < mq.list.length">
      <div class="mqWho"><span class="avAv">{{ initials(cur.name) }}</span><div><b>{{ cur.name }}</b><small>{{ cur.phone }}</small></div></div>
      <div class="mqTxt">{{ cur.text }}</div>
      <template v-if="mq.media">
        <img v-if="mq.thumb" :src="mq.thumb" class="mqThumb" alt="">
        <div class="mqBtns"><button v-if="canShare" class="btn waBtn" @click="mqShare"><AppIcon name="whatsapp" :size="15" />Partager {{ mq.media === 'video' ? 'la vidéo' : 'l\'affiche' }} et le message</button></div>
        <div class="mqBtns"><button v-if="mq.media !== 'video'" class="btn secondary sm" @click="mqCopyImg">1. Copier l'affiche</button><button v-else class="btn secondary sm" @click="mqDlVid">1. Télécharger la vidéo</button><a class="btn waBtn sm" :href="waLink(cur.phone, cur.text)" target="_blank" rel="noopener" @click="mqNext(true)">2. Ouvrir WhatsApp</a><button class="btn ghost sm" @click="mqNext(false)">Passer</button></div>
        <p class="fHint" style="margin:6px 0 0">{{ canShare ? 'Téléphone : « Partager », choisissez WhatsApp puis ' + first(cur.name) + '. ' : '' }}Ordinateur : copiez l'affiche, ouvrez WhatsApp, collez avec Ctrl+V puis envoyez. {{ canShare ? 'Puis « Client suivant ».' : '' }}</p>
        <button v-if="canShare" class="btn ghost sm" @click="mqNext(true)">Client suivant →</button>
      </template>
      <div v-else class="mqBtns"><a class="btn waBtn" :href="waLink(cur.phone, cur.text)" target="_blank" rel="noopener" @click="mqNext(true)"><AppIcon name="whatsapp" :size="15" />Envoyer à {{ first(cur.name) }}</a><button class="btn ghost sm" @click="mqNext(false)">Passer</button></div>
      <p v-if="!mq.media" class="fHint" style="margin:6px 0 0">WhatsApp s'ouvre avec le message prêt : touchez Envoyer, revenez ici, puis passez au client suivant.</p>
    </template>
    <div v-else class="mqDone"><b>✅ Terminé</b><span>{{ mq.sent }} envoyé(s){{ mq.skip ? ' · ' + mq.skip + ' passé(s)' : '' }}</span><button class="btn primary sm" @click="mqStop">Fermer</button></div>
  </div>
</template>

<script setup>
import { ref, reactive, computed, watch, nextTick, onMounted, onUnmounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { java } from '../api.js';
import { money as fmtMoney } from '../utils/format.js';
import { SHOP_PALETTES, shopHttps, shopPayUrl, shopUrl } from '../utils/shop.js';
import { qrSvg } from '../utils/invoiceDoc.js';
import { PO_FMT, PO_STYLES, PO_OCC, poMix, poDraw, MG_REL, MG_FETES } from '../utils/poster.js';

const session = useSession();
const ui = useUi();
const m = (v) => fmtMoney(v, session.settings);
const canWrite = computed(() => session.canWrite('relances'));
const fd = (iso) => (iso ? String(iso).slice(0, 10).split('-').reverse().join('/') : '');
const fdt = (iso) => (iso ? new Date(iso).toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' }) : '');
const d9 = (p) => String(p || '').replace(/\D/g, '').slice(-9);
const waNum = (p) => { let d = String(p || '').replace(/\D/g, ''); if (d.length === 9) d = '221' + d; return d; };
const waLink = (p, text) => 'https://wa.me/' + waNum(p) + (text ? '?text=' + encodeURIComponent(text) : '');
const initials = (n) => String(n || '?').split(' ').filter(Boolean).map((x) => x[0]).join('').slice(0, 2).toUpperCase();
/** Prénom pour {prenom} : « Mme Awa Diop » → Awa ; une entreprise, une IPM… garde son nom. */
function first(n) {
  const s0 = String(n || '').trim();
  if (/entreprise|soci[ée]t[ée]|sarl|\bsa\b|[ée]cole|ipm|mutuelle|groupe|clinique|cabinet|\(/i.test(s0)) return s0;
  const w = s0.replace(/^(m\.|mr|mme|mlle|madame|monsieur|dr|pr)\s+/i, '').split(/\s+/)[0] || s0;
  return w.charAt(0).toUpperCase() + w.slice(1).toLowerCase();
}

const tab = ref('rel');
const loaded = ref(false);
const caps = ref({ whatsappReady: false, autoReminders: false, autoGreetings: false, dueDays: 30, pharmacy: '', phone: '', address: '' });
const debt = ref({ dueDays: 30, total: 0, late: 0, rows: [] });
const contacts = ref([]);
const campaigns = ref([]);
const shopCfg = ref(null);
const shopLink = ref('');

async function load() {
  const r = await ui.run('Chargement...', () => Promise.all([
    java.get('/marketing/capabilities'), java.get('/marketing/debtors'), java.get('/marketing/contacts'), java.get('/marketing/campaigns'),
    java.get('/shop/settings').catch(() => null)
  ]));
  loaded.value = true;
  if (!r) return;
  [caps.value, debt.value, contacts.value, campaigns.value] = r;
  if (r[4]) { shopCfg.value = r[4].config || {}; shopLink.value = r[4].open && r[4].slug ? shopUrl(r[4].slug) : ''; }
}
const reloadLists = () => Promise.all([java.get('/marketing/debtors'), java.get('/marketing/contacts'), java.get('/marketing/campaigns')])
  .then(([a, b, c]) => { debt.value = a; contacts.value = b; campaigns.value = c; }).catch(() => {});

/* ---------------------------------------------------------------- variables des messages */
function base() {
  const S = session.settings;
  const A = String(caps.value.address || S.Address || '').split(' - ');
  const dec = new Date().getMonth() === 11;
  return { pharmacie: caps.value.pharmacy || S.BusinessName || '', tel: caps.value.phone || A[1] || S.Phone || '', adresse: A[0] || '', annee: String(new Date().getFullYear() + (dec ? 1 : 0)) };
}
const fill = (t, ctx) => String(t || '').replace(/\{([a-z_]+)\}/g, (all, k) => (ctx[k] !== undefined ? ctx[k] : all)).replace(/[ \t]+\n/g, '\n').trim();

/* ---------------------------------------------------------------- relances */
const debtors = computed(() => debt.value.rows || []);
const rf = ref('all');
const rsel = ref({});
const rtpl = ref('doux');
const rtext = ref(MG_REL[0].t);
const relRows = computed(() => debtors.value.filter((x) => rf.value === 'all' || (rf.value === 'late' && x.lateDays > 0)
  || (rf.value === 'old' && (!x.lastReminderAt || new Date(x.lastReminderAt).getTime() < Date.now() - 7 * 864e5))));
const relSel = computed(() => debtors.value.filter((x) => rsel.value[x.customerId] && x.phone));
function relCtx(x) {
  const wave = shopCfg.value && shopCfg.value.waveLink ? shopPayUrl({ waveLink: shopHttps(shopCfg.value.waveLink) }, 'Wave', x.rest) : '';
  const late = Number(x.lateDays) || 0;
  return Object.assign(base(), {
    client: x.name, prenom: first(x.name), montant: m(x.rest), bons: x.bons.map((b) => b.number).filter(Boolean).join(', '), echeance: fd(x.dueDate), retard: String(Math.max(0, late)),
    echeance_txt: late > 0 ? 'est échu depuis le ' + fd(x.dueDate) + ' (' + late + ' jour' + (late > 1 ? 's' : '') + ' de retard)' : late === 0 ? 'arrive à échéance aujourd\'hui' : 'arrive à échéance le ' + fd(x.dueDate),
    lien_wave: wave ? 'Paiement Wave : ' + wave : 'Paiement possible par Wave ou Orange Money.'
  });
}
function remindOne(x) {
  java.post('/marketing/reminders', { customerId: x.customerId, channel: 'WHATSAPP', amount: x.rest })
    .then(() => { x.reminders += 1; x.lastReminderAt = new Date().toISOString(); }).catch((e) => ui.error(e));
}

/* ---------------------------------------------------------------- vœux */
const ftpl = ref('merci');
const ftext = ref(MG_FETES.find((t) => t.k === 'merci').t);
const ff = ref('all');
const fq = ref('');
const fsel = ref({});
const stopLine = ref(true);
const keyOf = (c) => c.id || 'shop:' + d9(c.whatsapp || c.phone);
const rows = computed(() => contacts.value.map((c) => ({ ...c, key: keyOf(c), phone: c.whatsapp || c.phone || '', phoneOk: d9(c.whatsapp || c.phone).length === 9 })));
const feteRows = computed(() => {
  const t = fq.value.trim().toLowerCase();
  const lim = (mo) => Date.now() - mo * 30 * 864e5;
  return rows.value.filter((x) => (!t || (x.name + ' ' + x.phone).toLowerCase().includes(t))
    && (ff.value === 'all' || (ff.value === 'm3' && x.lastSaleAt && new Date(x.lastSaleAt).getTime() >= lim(3)) || (ff.value === 'm12' && x.lastSaleAt && new Date(x.lastSaleAt).getTime() >= lim(12)) || (ff.value === 'cred' && x.debt > 0)))
    .sort((a, b) => String(b.lastSaleAt || '').localeCompare(String(a.lastSaleAt || '')) || a.name.localeCompare(b.name, 'fr'));
});
const feteSel = computed(() => rows.value.filter((x) => fsel.value[x.key] && x.phoneOk && !x.optOut));
const feteText = (x) => fill(ftext.value, Object.assign(base(), { client: x.name, prenom: first(x.name) })) + (stopLine.value ? '\n\nRépondez STOP pour ne plus recevoir nos messages.' : '');
function soon(t) {
  if (!t.md) return false;
  const dd = new Date();
  let x = new Date(dd.getFullYear() + '-' + t.md + 'T12:00');
  if (x < dd - 864e5) x = new Date(dd.getFullYear() + 1 + '-' + t.md + 'T12:00');
  return (x - dd) / 864e5 <= 21;
}
function pickFete(t) {
  ftpl.value = t.k;
  ftext.value = t.t;
  if (PO_OCC[t.k]) { po.occ = t.k; po.title = ''; po.sub = ''; }
}
function openFete() { tab.value = 'fete'; if (po.kind === 'poster') nextTick(() => { poRender(); poThumbs(); }); }
async function copyNums() {
  try { await navigator.clipboard.writeText(feteSel.value.map((x) => '+' + waNum(x.phone)).join('\n')); ui.toast(feteSel.value.length + ' numéro(s) copiés.'); } catch (e) { ui.toast('Copie impossible.', true); }
}
function csv() {
  const L = [['Nom', 'Téléphone', 'Message'], ...feteSel.value.map((x) => [x.name, '+' + waNum(x.phone), feteText(x)])];
  const txt = '﻿' + L.map((r) => r.map((v) => '"' + String(v).replace(/"/g, '""') + '"').join(';')).join('\r\n');
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([txt], { type: 'text/csv' }));
  a.download = 'clients-whatsapp.csv';
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 2000);
}

/* ---------------------------------------------------------------- envoi (guidé ou automatique) */
const mq = reactive({ list: [], i: 0, kind: '', sent: 0, skip: 0, cid: '', media: '', thumb: '' });
const cur = computed(() => mq.list[mq.i] || {});
/** Les clients de la boutique en ligne pas encore enregistrés deviennent des fiches clients (une campagne vise des fiches). */
async function withIds(list) {
  const miss = list.filter((x) => !x.id);
  if (!miss.length) return list;
  await java.post('/marketing/contacts/import', { text: miss.map((x) => x.name.replace(/[;,\t]/g, ' ') + ' ; ' + x.phone).join('\n') });
  contacts.value = await java.get('/marketing/contacts');
  const byPhone = new Map(contacts.value.filter((c) => c.id).map((c) => [d9(c.whatsapp || c.phone), c.id]));
  return list.map((x) => ({ ...x, id: x.id || byPhone.get(d9(x.phone)) || null })).filter((x) => x.id);
}
async function start(kind, auto = false) {
  const rel = kind === 'rel';
  let src = rel ? relSel.value.map((x) => ({ id: x.customerId, name: x.name, phone: x.phone, text: fill(rtext.value, relCtx(x)) })) : feteSel.value.map((x) => ({ id: x.id, name: x.name, phone: x.phone, text: feteText(x) }));
  if (!src.length) return;
  if (src.length > 3000) { ui.toast('3 000 clients au plus par envoi : affinez la liste.', true); return; }
  const title = rel ? (MG_REL.find((x) => x.k === rtpl.value) || {}).l || 'Relance' : (MG_FETES.find((x) => x.k === ftpl.value) || {}).l || 'Message';
  const media = !rel && !auto && ((po.kind === 'poster') || (po.kind === 'image' && po.img) || (po.kind === 'video' && vidFile)) ? (po.kind === 'video' ? 'video' : 'image') : '';
  const mediaLabel = media ? (po.kind === 'poster' ? 'Affiche « ' + PO_OCC[po.occ].l + ' · ' + (PO_STYLES.find((x) => x.k === po.style) || {}).l + ' »' : media === 'video' ? 'Vidéo' : 'Image') : null;
  if (auto && !(await ui.confirm('Envoi automatique', `${src.length} message(s) partiront du WhatsApp Business de la pharmacie${!rel && po.kind !== 'none' ? ' (texte seul, sans la pièce jointe)' : ''}. Continuer ?`, 'Envoyer'))) return;
  const c = await ui.run(auto ? 'Envoi...' : 'Préparation...', async () => {
    if (!rel) src = await withIds(src);
    return java.post('/marketing/campaigns', { kind: rel ? 'REMINDER' : 'GREETING', title, body: rel ? rtext.value : ftext.value, media: mediaLabel, mode: auto ? 'AUTO' : 'GUIDED',
      recipients: src.map((x) => ({ customerId: x.id, text: x.text.slice(0, 3800) })) });
  });
  if (!c) return;
  campaigns.value = [c, ...campaigns.value.filter((x) => x.id !== c.id)];
  if (auto) {
    ui.toast(c.sent + ' message(s) envoyé(s)' + (c.skipped ? ', ' + c.skipped + ' passé(s)' : '') + (c.failed ? ', ' + c.failed + ' échec(s)' : '') + '.');
    if (rel) rsel.value = {}; else fsel.value = {};
    reloadLists();
    return;
  }
  Object.assign(mq, { list: src, i: 0, kind, sent: 0, skip: 0, cid: c.id, media, thumb: '' });
  mqThumbUp();
}
function mqNext(sent) {
  const it = mq.list[mq.i];
  if (!it) return;
  java.post('/marketing/campaigns/' + mq.cid + '/progress', { customerId: it.id, status: sent ? 'SENT' : 'SKIPPED' }).catch(() => {});
  if (sent) mq.sent++; else mq.skip++;
  if (mq.kind === 'rel') delete rsel.value[it.id]; else delete fsel.value[it.id];
  // laisse WhatsApp s'ouvrir avant de passer au client suivant
  setTimeout(() => { mq.i++; mqThumbUp(); }, sent ? 400 : 0);
}
function mqStop() {
  if (mq.thumb) URL.revokeObjectURL(mq.thumb);
  Object.assign(mq, { list: [], i: 0, thumb: '' });
  reloadLists();
}

/* ---------------------------------------------------------------- studio d'affiches */
const PO_DEF = () => ({ kind: 'none', occ: 'merci', style: 'elegant', fmt: 'carre', title: '', sub: '', msg: '', logo: true, tel: true, addr: false, qr: false, perso: false, pal: -1, photo: '', img: '', vid: '', badge: '' });
const po = reactive(PO_DEF());
const poCv = ref(null);
const thumbs = reactive({});
const gal = ref(false);
let vidFile = null;
const palettes = SHOP_PALETTES.map((p) => ({ l: p[0], c: [p[1], poMix(p[1], '#000000', 0.35), p[2], poMix(p[1], '#ffffff', 0.92)] }));
const canShare = (() => { try { return !!(navigator.canShare && navigator.canShare({ files: [new File([new Blob(['x'], { type: 'image/jpeg' })], 'a.jpg', { type: 'image/jpeg' })] })); } catch (e) { return false; } })();
const imgs = {};
function img(k, src) {
  if (!src) return null;
  if (imgs[k] && imgs[k].src0 === src) return imgs[k].im;
  const im = new Image();
  im.crossOrigin = 'anonymous';
  im.onload = () => poRender();
  im.src = src;
  imgs[k] = { src0: src, im };
  return im;
}
const absUrl = (u) => (u && u.startsWith('/') ? location.origin + u : u);
function poOpts(extra) {
  const b = base();
  const logo = po.logo ? img('logo', absUrl(session.settings.LogoImageURL)) : null;
  const qr = po.qr && shopLink.value ? img('qr', 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(qrSvg(shopLink.value, 300))) : null;
  return Object.assign({ occ: po.occ, style: po.style, fmt: po.fmt, title: po.title || '', sub: po.sub || undefined, msg: po.msg, year: b.annee, name: b.pharmacie, tel: po.tel ? b.tel : '', addr: po.addr ? b.adresse : '',
    logo: logo && logo.complete && logo.naturalWidth ? logo : null, photo: img('photo', po.photo), qr: qr && qr.complete ? qr : null, badge: po.badge || '', pal: po.pal >= 0 ? palettes[po.pal].c : null }, extra || {});
}
function poRender() {
  const cv = poCv.value;
  if (!cv || po.kind !== 'poster' || tab.value !== 'fete') return;
  try { poDraw(cv, poOpts()); } catch (e) { console.error(e); }
}
let thumbTimer = null;
function poThumbs(all) {
  const keys = all ? Object.keys(PO_OCC) : [po.occ];
  const jobs = [];
  keys.forEach((k) => PO_STYLES.forEach((x) => jobs.push([k, x.k])));
  const big = document.createElement('canvas');
  const sm = document.createElement('canvas');
  const fm = PO_FMT[po.fmt];
  sm.width = 220;
  sm.height = Math.round((220 * fm.h) / fm.w);
  clearTimeout(thumbTimer);
  const run = () => {
    const t0 = Date.now();
    while (jobs.length && Date.now() - t0 < 60) {
      const [k, st] = jobs.shift();
      try {
        poDraw(big, poOpts({ occ: k, style: st, title: k === po.occ ? po.title : '', sub: k === po.occ ? po.sub || undefined : undefined, msg: '', qr: null }));
        const c = sm.getContext('2d');
        c.clearRect(0, 0, sm.width, sm.height);
        c.drawImage(big, 0, 0, sm.width, sm.height);
        thumbs[k + '|' + st] = sm.toDataURL('image/jpeg', 0.8);
      } catch (e) { /* aperçu manqué : la vignette reste grise */ }
    }
    if (jobs.length) thumbTimer = setTimeout(run, 0);
  };
  run();
}
function poKind(k) {
  po.kind = k;
  if (k === 'poster') { if (PO_OCC[ftpl.value]) po.occ = ftpl.value; nextTick(() => { poRender(); poThumbs(); }); }
}
function poPick(k, st) { Object.assign(po, { occ: k, style: st, title: '', sub: '' }); gal.value = false; nextTick(poRender); }
function gallery() { gal.value = true; poThumbs(true); }
const poName = () => 'affiche-' + po.occ + '-' + po.style + '.jpg';
function poBlob(extra, type) {
  return new Promise((res, rej) => { const cv = document.createElement('canvas'); poDraw(cv, poOpts(extra)); cv.toBlob((b) => (b ? res(b) : rej(new Error('Affiche impossible'))), type || 'image/jpeg', 0.92); });
}
async function poDownload() { const b = await poBlob(); const a = document.createElement('a'); a.href = URL.createObjectURL(b); a.download = poName(); a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 3000); }
async function poCopy() {
  try { const b = await poBlob(null, 'image/png'); await navigator.clipboard.write([new ClipboardItem({ 'image/png': b })]); ui.toast('Affiche copiée : collez-la dans WhatsApp avec Ctrl+V.'); } catch (e) { ui.toast('Copie d\'image impossible sur ce navigateur : utilisez Télécharger.', true); }
}
async function poShare() {
  try { const b = await poBlob(); await navigator.share({ files: [new File([b], poName(), { type: 'image/jpeg' })], text: ftext.value ? fill(ftext.value, Object.assign(base(), { prenom: '', client: '' })).replace(/\s+!/, ' !') : '' }); } catch (e) { if (e.name !== 'AbortError') ui.toast('Partage impossible : ' + e.message, true); }
}
function shrink(f, max, cb) {
  const u = URL.createObjectURL(f);
  const im = new Image();
  im.onload = () => { URL.revokeObjectURL(u); const r = Math.min(1, max / Math.max(im.width, im.height)); const c = document.createElement('canvas'); c.width = Math.round(im.width * r); c.height = Math.round(im.height * r); c.getContext('2d').drawImage(im, 0, 0, c.width, c.height); cb(c.toDataURL('image/jpeg', 0.86)); };
  im.onerror = () => { URL.revokeObjectURL(u); ui.toast('Image illisible.', true); };
  im.src = u;
}
function poPhotoFile(e) { const f = e.target.files && e.target.files[0]; e.target.value = ''; if (f) shrink(f, 1600, (d) => { po.photo = d; po.style = 'photo'; }); }
function poImgFile(e) { const f = e.target.files && e.target.files[0]; e.target.value = ''; if (f) shrink(f, 1600, (d) => { po.img = d; }); }
function poVidFile(e) {
  const f = e.target.files && e.target.files[0];
  e.target.value = '';
  if (!f) return;
  if (f.size > 16 * 1024 * 1024) { ui.toast('Vidéo trop lourde : 16 Mo au plus pour WhatsApp.', true); return; }
  if (po.vid) URL.revokeObjectURL(po.vid);
  vidFile = f;
  po.vid = URL.createObjectURL(f);
}
/** Pièce jointe d'un destinataire : affiche (personnalisée ou non), image importée ou vidéo. */
async function mqFile(it) {
  if (po.kind === 'video' && vidFile) return vidFile;
  if (po.kind === 'image' && po.img) { const b = await (await fetch(po.img)).blob(); return new File([b], 'image.jpg', { type: 'image/jpeg' }); }
  if (po.kind === 'poster') { const b = await poBlob(po.perso ? { prenom: first(it.name) } : {}); return new File([b], poName(), { type: 'image/jpeg' }); }
  return null;
}
async function mqThumbUp() {
  if (mq.thumb) URL.revokeObjectURL(mq.thumb);
  mq.thumb = '';
  const it = mq.list[mq.i];
  if (!mq.media || !it || mq.media === 'video') return;
  try { mq.thumb = URL.createObjectURL(await mqFile(it)); } catch (e) { mq.thumb = ''; }
}
async function mqShare() { const it = mq.list[mq.i]; try { const f = await mqFile(it); await navigator.share({ files: [f], text: it.text }); } catch (e) { if (e.name !== 'AbortError') ui.toast('Partage impossible : ' + e.message, true); } }
async function mqCopyImg() {
  const it = mq.list[mq.i];
  try {
    const f = await mqFile(it);
    const png = await new Promise((res) => { const im = new Image(); im.onload = () => { const c = document.createElement('canvas'); c.width = im.width; c.height = im.height; c.getContext('2d').drawImage(im, 0, 0); c.toBlob(res, 'image/png'); }; im.src = URL.createObjectURL(f); });
    await navigator.clipboard.write([new ClipboardItem({ 'image/png': png })]);
    ui.toast('Affiche copiée : ouvrez WhatsApp puis Ctrl+V.');
  } catch (e) { ui.toast('Copie impossible sur ce navigateur : téléchargez l\'affiche.', true); }
}
function mqDlVid() { if (!vidFile) return; const a = document.createElement('a'); a.href = po.vid; a.download = vidFile.name || 'video.mp4'; a.click(); }
let raf = 0;
watch(() => [po.kind, po.occ, po.style, po.fmt, po.title, po.sub, po.msg, po.logo, po.tel, po.addr, po.qr, po.pal, po.photo.length, po.badge, tab.value].join('|'), () => {
  cancelAnimationFrame(raf);
  raf = requestAnimationFrame(() => nextTick(poRender));
});
watch(() => [po.occ, po.fmt, po.pal, po.title, po.sub, po.logo, po.photo.length, po.kind].join('|'), () => { if (po.kind === 'poster' && tab.value === 'fete') nextTick(() => poThumbs()); });

/* ---------------------------------------------------------------- contacts */
const cq = ref('');
const imp = ref('');
const ctsRows = computed(() => { const t = cq.value.trim().toLowerCase(); return rows.value.filter((x) => !t || (x.name + ' ' + x.phone).toLowerCase().includes(t)); });
async function setPhone(x, v) {
  const phone = String(v || '').trim();
  if (!x.id) {
    if (d9(phone).length < 9) return;
    const r = await ui.run('Enregistrement...', () => java.post('/marketing/contacts/import', { text: x.name.replace(/[;,\t]/g, ' ') + ' ; ' + phone }));
    if (r) reloadLists();
    return;
  }
  const c = await ui.run('Enregistrement...', () => java.put('/marketing/contacts/' + x.id, { whatsapp: phone }));
  if (c) replaceContact(c);
}
async function setStop(x, stop) {
  if (!x.id) {
    const r = await ui.run('Enregistrement...', () => java.post('/marketing/contacts/import', { text: x.name.replace(/[;,\t]/g, ' ') + ' ; ' + x.phone, optOut: stop }));
    if (r) reloadLists();
    return;
  }
  const c = await ui.run('Enregistrement...', () => java.put('/marketing/contacts/' + x.id, { optOut: stop }));
  if (!c) return;
  replaceContact(c);
  if (stop) delete fsel.value[x.key];
  ui.toast(x.name + (stop ? ' ne recevra plus les vœux ni les annonces.' : ' accepte de nouveau les messages.'));
}
const replaceContact = (c) => { const i = contacts.value.findIndex((y) => y.id === c.id); if (i >= 0) contacts.value.splice(i, 1, c); };
async function importContacts() {
  const r = await ui.run('Import...', () => java.post('/marketing/contacts/import', { text: imp.value }));
  if (!r) return;
  imp.value = '';
  ui.toast(r.created + ' contact(s) ajouté(s)' + (r.existing ? ', ' + r.existing + ' déjà connu(s)' : '') + (r.invalid ? ', ' + r.invalid + ' ligne(s) sans numéro valable' : '') + '.');
  reloadLists();
}

onMounted(async () => {
  // « Affiche et annonce » d'une promotion : message et affiche préparés
  let ann = null;
  try { ann = JSON.parse(sessionStorage.getItem('igs.announce') || 'null'); } catch (e) { ann = null; }
  sessionStorage.removeItem('igs.announce');
  await load();
  if (ann) {
    tab.value = 'fete';
    ftpl.value = 'annonce';
    ftext.value = ann.text || '';
    Object.assign(po, ann.poster || {});
    nextTick(() => { poRender(); poThumbs(); });
  }
});
onUnmounted(() => { clearTimeout(thumbTimer); cancelAnimationFrame(raf); if (po.vid) URL.revokeObjectURL(po.vid); if (mq.thumb) URL.revokeObjectURL(mq.thumb); });
</script>
