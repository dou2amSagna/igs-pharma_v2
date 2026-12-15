<template>
  <PageHead title="Boutique en ligne" sub="Vos clients commandent depuis leur téléphone ; vous confirmez, préparez, puis encaissez à la caisse. Le lien se partage par WhatsApp.">
    <span v-if="cfg" class="dpOpen" :class="open ? 'on' : 'off'">{{ open ? 'Boutique ouverte' : 'Boutique fermée' }}</span>
    <button v-if="cfg" class="btn secondary" @click="openShop"><AppIcon name="eye" :size="15" />Voir la boutique</button>
    <a v-if="cfg" class="btn waBtn" :href="'https://wa.me/?text=' + encodeURIComponent(shareText)" target="_blank" rel="noopener"><AppIcon name="whatsapp" :size="15" />Partager sur WhatsApp</a>
  </PageHead>
  <div class="tabs">
    <button :class="{ on: tab === 'cmd' }" @click="tab = 'cmd'">Commandes<span v-if="fresh" class="pfBadge">{{ fresh }}</span></button>
    <button v-if="canEdit" :class="{ on: tab === 'prod' }" @click="tab = 'prod'">Produits en ligne ({{ pubCount }})</button>
    <button v-if="canEdit" :class="{ on: tab === 'cfg' }" @click="tab = 'cfg'">Réglages et partage</button>
  </div>

  <template v-if="tab === 'cmd'">
    <div class="dpModes" style="margin-bottom:12px"><button v-for="f in FILTERS" :key="f[0]" :class="{ on: of === f[0] }" @click="of = f[0]; loadOrders()">{{ f[1] }}</button></div>
    <div v-if="!orders" class="skel" style="height:220px"></div>
    <div v-else class="shOrds"><div v-for="o in orders" :key="o.uuid" class="shOrd" :class="{ new: o.status === 'Nouvelle' }">
      <div class="shOrdHead"><b>{{ o.id }}</b><span class="shSt" :class="o.status">{{ o.status }}</span></div>
      <small style="color:var(--muted)">{{ when(o.at) }} · {{ o.mode === 'Livraison' ? '🛵 Livraison' + (o.zone ? ' · ' + o.zone : '') : '🏪 Retrait' }}</small>
      <div class="shPayTag" :class="[payCls(o.pay), { ok: o.paid, sig: !o.paid && o.paySig }]"><span :class="'pm ' + payCls(o.pay)">{{ payIc(o.pay) }}</span><b>{{ o.pay }}</b><span>{{ o.paid ? '✓ payé' + (o.paidRef ? ' · ' + o.paidRef : '') : o.paySig ? 'paiement signalé' + (o.paySig.ref ? ' · réf. ' + o.paySig.ref : '') + ' : à vérifier' : /Esp/.test(o.pay) ? 'à encaisser ' + (o.mode === 'Livraison' ? 'par le livreur' : 'au retrait') : 'en attente de paiement' }}</span></div>
      <div><b>{{ o.name }}</b> · <a :href="'tel:' + o.phone">{{ o.phone }}</a><br v-if="o.addr"><small v-if="o.addr">{{ o.addr }}</small><br v-if="o.note"><small v-if="o.note" style="color:var(--muted)">« {{ o.note }} »</small></div>
      <div style="font-size:13px"><div v-for="l in o.items" :key="l.id" style="display:flex;justify-content:space-between;gap:8px"><span>{{ l.q }} × {{ l.name }}</span><span>{{ m(l.q * l.price) }}</span></div><div v-if="o.fee" style="display:flex;justify-content:space-between"><span>Livraison</span><span>{{ m(o.fee) }}</span></div><div style="display:flex;justify-content:space-between;font-weight:800;border-top:1px dashed var(--line);margin-top:4px;padding-top:4px"><span>Total</span><span>{{ m(o.total) }}</span></div></div>
      <small v-if="o.bill" style="color:#17784A;font-weight:700">Encaissée : {{ o.bill }}</small><small v-if="o.why" style="color:var(--danger)">Motif : {{ o.why }}</small>
      <div style="display:flex;gap:6px;flex-wrap:wrap;margin-top:4px">
        <template v-if="o.status === 'Nouvelle'"><button class="btn primary sm" @click="setStatus(o, 'Confirmée')">Confirmer</button><button class="btn ghost sm" style="color:var(--danger)" @click="cancel(o)">Refuser</button></template>
        <button v-if="o.status === 'Confirmée'" class="btn primary sm" @click="setStatus(o, 'Prête')">Commande prête</button>
        <button v-if="o.status === 'Prête'" class="btn primary sm" @click="setStatus(o, o.mode === 'Livraison' ? 'Livrée' : 'Retirée')">{{ o.mode === 'Livraison' ? 'Livrée' : 'Retirée' }}</button>
        <button v-if="!o.paid && o.status !== 'Annulée' && o.status !== 'Nouvelle'" class="btn secondary sm" @click="markPaid(o)">✓ Paiement reçu</button>
        <button v-if="!o.bill && o.status !== 'Annulée' && o.status !== 'Nouvelle' && session.has('pos')" class="btn secondary sm" @click="toPos(o)"><AppIcon name="pos" :size="13" />Encaisser à la caisse</button>
        <a class="btn waBtn sm" :href="'https://wa.me/' + waNum(o.phone) + '?text=' + encodeURIComponent(msg(o))" target="_blank" rel="noopener"><AppIcon name="whatsapp" :size="13" />Écrire au client</a>
        <button v-if="o.status !== 'Nouvelle' && o.status !== 'Annulée' && !['Livrée', 'Retirée'].includes(o.status)" class="btn ghost sm" style="color:var(--danger)" @click="cancel(o)">Annuler</button>
      </div>
    </div></div>
    <div v-if="orders && !orders.length" class="card"><div class="cardBody"><p style="margin:0" class="fHint">Aucune commande{{ of === 'cours' ? ' en cours' : '' }}. Partagez le lien de la boutique pour recevoir vos premières commandes.</p></div></div>
  </template>

  <template v-if="tab === 'prod' && canEdit">
    <div class="card"><div class="cardHead"><h3>Produits proposés en ligne</h3><div style="display:flex;gap:6px;flex-wrap:wrap;align-items:center"><input v-model="pq" type="search" placeholder="Rechercher" style="width:180px" @input="searchProducts"><select v-model="pf" style="width:auto" @change="loadProducts(0)"><option value="pub">En ligne</option><option value="sellable">Hors ordonnance</option><option value="all">Tous les produits</option><option v-for="c in prodCats" :key="c.id" :value="'c:' + c.id">{{ c.name }} ({{ c.count }})</option></select><button class="btn secondary sm" @click="publishShown(true)">Mettre en ligne la liste affichée</button><button class="btn ghost sm" @click="publishShown(false)">Retirer la liste affichée</button></div></div>
      <p class="fHint" style="margin:0 14px 8px">Les médicaments sur ordonnance ou d'une liste ne peuvent pas être vendus en ligne. Le client voit « Disponible », « Bientôt épuisé » ou « Épuisé », jamais le stock exact. La photo est celle de la fiche article (Produits).</p>
      <div class="tableWrap"><table class="dt"><thead><tr><th>En ligne</th><th>Produit</th><th>Catégorie</th><th class="num">Stock</th><th class="num">Prix</th><th class="num">Prix promo</th><th>Description courte</th></tr></thead><tbody>
        <tr v-for="p in prods" :key="p.id" :style="p.rx ? 'opacity:.55' : ''"><td><label class="dFld" :title="p.rx ? 'Médicament sur ordonnance : vente en ligne interdite' : ''"><input type="checkbox" :checked="p.published && !p.rx" :disabled="p.rx" @change="saveProduct(p, { published: $event.target.checked })"></label></td>
          <td><b>{{ p.name }}</b><small v-if="p.rx" style="display:block;color:var(--danger)">sur ordonnance</small><small v-else-if="!p.photo" style="display:block;color:var(--muted)">sans photo</small></td><td>{{ p.category }}</td><td class="num">{{ fmtNum(p.stock) }}</td><td class="num">{{ m(p.price) }}</td>
          <td class="num"><input type="number" min="0" :value="p.promoPrice || ''" placeholder="—" style="width:90px;text-align:right" :disabled="p.rx" @change="promo(p, $event.target)"></td>
          <td><input type="text" :value="p.description || ''" maxlength="90" placeholder="ex. Boîte de 30 comprimés" style="min-width:200px" :disabled="p.rx" @change="saveProduct(p, { description: $event.target.value.trim() })"></td></tr>
        <tr v-if="!prods.length"><td colspan="7" class="fHint">{{ prodBusy ? 'Chargement…' : 'Aucun produit.' }}</td></tr></tbody></table></div>
      <div v-if="prodTotal > PAGE" class="cardBody" style="display:flex;gap:8px;align-items:center;justify-content:flex-end"><small class="fHint">{{ prodPage * PAGE + 1 }}–{{ Math.min(prodTotal, (prodPage + 1) * PAGE) }} sur {{ prodTotal }}</small><button class="btn ghost sm" :disabled="prodPage === 0" @click="loadProducts(prodPage - 1)">‹ Précédents</button><button class="btn ghost sm" :disabled="(prodPage + 1) * PAGE >= prodTotal" @click="loadProducts(prodPage + 1)">Suivants ›</button></div></div>
  </template>

  <template v-if="tab === 'cfg' && canEdit && cfg">
    <div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(340px,1fr));gap:14px;align-items:start">
      <div class="card"><div class="cardHead"><h3>Réglages</h3></div><div class="cardBody">
        <label class="dFld" style="font-weight:700"><input v-model="open" type="checkbox" @change="save">Boutique ouverte aux commandes</label>
        <div class="fGrid" style="margin-top:8px">
          <div class="field" style="grid-column:1/-1"><label>Nom affiché</label><input v-model="cfg.title" type="text" maxlength="80" @change="save"></div>
          <div class="field" style="grid-column:1/-1"><label>Phrase d'accueil</label><input v-model="cfg.tagline" type="text" maxlength="160" @change="save"></div>
          <div class="field"><label>Adresse du lien</label><input v-model="slug" type="text" maxlength="40" @change="slug = shopSlug(slug); save()"></div>
          <div class="field"><label>Couleur</label><input v-model="cfg.color" type="color" @change="save"></div>
          <div class="field"><label>WhatsApp des commandes</label><input v-model="cfg.wa" type="tel" maxlength="30" @change="save"></div>
          <div class="field"><label>Horaires affichés</label><input v-model="cfg.hours" type="text" maxlength="80" @change="save"></div>
        </div>
        <div class="lhSec">Retrait et livraison</div>
        <label class="dFld"><input v-model="cfg.pickup" type="checkbox" @change="save">Retrait à la pharmacie</label><label class="dFld"><input v-model="cfg.delivery" type="checkbox" @change="save">Livraison</label>
        <template v-if="cfg.delivery"><div class="fGrid"><div class="field"><label>{{ cfg.zoneFees.length ? 'Tarif par défaut (inutilisé : tarifs par quartier)' : 'Frais de livraison (FCFA)' }}</label><input v-model.number="cfg.fee" type="number" min="0" :disabled="cfg.zoneFees.length > 0" @change="save"></div><div class="field"><label>Livraison offerte dès (FCFA, 0 = jamais)</label><input v-model.number="cfg.freeFrom" type="number" min="0" @change="save"></div></div>
          <div class="field"><label>Tarif par quartier (facultatif : le client choisit son quartier)</label>
            <div v-for="(z, i) in cfg.zoneFees" :key="i" style="display:flex;gap:6px;margin-bottom:6px"><input v-model="z.n" type="text" maxlength="40" placeholder="Quartier" style="flex:2" @change="save"><input v-model.number="z.fee" type="number" min="0" placeholder="Frais" style="flex:1;text-align:right" @change="save"><button class="btn ghost sm" title="Retirer" @click="cfg.zoneFees.splice(i, 1); save()"><AppIcon name="x" :size="14" /></button></div>
            <button class="btn secondary sm" @click="cfg.zoneFees.push({ n: '', fee: cfg.fee || 1000 })"><AppIcon name="plus" :size="14" />Ajouter un quartier</button></div>
          <div v-if="!cfg.zoneFees.length" class="field"><label>Zones livrées (texte affiché)</label><input v-model="cfg.zones" type="text" maxlength="160" placeholder="ex. Plateau, Médina, Fann" @change="save"></div></template>
        <div class="lhSec">Paiement</div>
        <div class="shPayCfg"><label class="dFld" style="font-weight:700"><input v-model="cfg.cash" type="checkbox" @change="save"><span class="pm cash">💵</span>Espèces au retrait ou à la livraison (livraison comprise)</label></div>
        <div class="shPayCfg"><label class="dFld" style="font-weight:700"><input v-model="cfg.wave" type="checkbox" @change="save"><span class="pm wave">🐧</span>Wave</label>
          <div v-if="cfg.wave" class="fGrid"><div class="field" style="grid-column:1/-1"><label>Lien de paiement Wave marchand (Wave Business)</label><input v-model="cfg.waveLink" type="url" placeholder="https://pay.wave.com/m/…" @change="cfg.waveLink = shopHttps(String(cfg.waveLink).trim()); save()"><small class="fHint">Le montant de la commande, livraison comprise, est ajouté au lien : le client n'a qu'à valider dans Wave.</small></div><div class="field"><label>Numéro Wave (si pas de lien)</label><input v-model="cfg.waveNum" type="tel" maxlength="30" @change="save"></div></div></div>
        <div class="shPayCfg"><label class="dFld" style="font-weight:700"><input v-model="cfg.om" type="checkbox" @change="save"><span class="pm om">OM</span>Orange Money</label>
          <div v-if="cfg.om" class="fGrid"><div class="field"><label>Code marchand</label><input v-model="cfg.omCode" type="text" inputmode="numeric" maxlength="20" placeholder="ex. 512345" @change="save"></div><div class="field"><label>Numéro (si pas de code marchand)</label><input v-model="cfg.omNum" type="tel" maxlength="30" @change="save"></div><div class="field" style="grid-column:1/-1"><label>Lien de paiement Max it (facultatif)</label><input v-model="cfg.omLink" type="url" placeholder="https://…" @change="cfg.omLink = shopHttps(String(cfg.omLink).trim()); save()"></div></div></div>
        <div class="field"><label>Moment du paiement mobile</label><select v-model="cfg.payWhen" @change="save"><option value="confirm">Après confirmation de la pharmacie (conseillé)</option><option value="now">Dès la commande</option></select></div>
        <div class="fGrid"><div class="field"><label>Commande minimum (FCFA)</label><input v-model.number="cfg.minOrder" type="number" min="0" @change="save"></div></div>
        <div class="field"><label>Message affiché aux clients</label><input v-model="cfg.note" type="text" maxlength="200" placeholder="ex. Livraison en 2 h dans Dakar" @change="save"></div>
      </div></div>
      <div style="display:flex;flex-direction:column;gap:14px;min-width:0"><div class="card"><div class="cardHead"><h3>Apparence de la boutique</h3><button class="btn secondary sm" @click="openShop"><AppIcon name="eye" :size="14" />Voir le résultat</button></div><div class="cardBody">
        <div class="lhSec" style="margin-top:0">Photo de couverture</div>
        <div class="shCovPrev" :class="[cover ? '' : 'pat-' + (cfg.pattern || 'none'), 'th-' + (cfg.theme || 'moderne')]" :style="covStyle"><span>{{ cfg.title }}</span><small>{{ cfg.tagline }}</small></div>
        <div style="display:flex;gap:6px;flex-wrap:wrap;margin:8px 0"><label class="btn secondary sm" style="cursor:pointer"><AppIcon name="upload" :size="14" />{{ cover ? 'Changer la photo' : 'Choisir une photo' }}<input type="file" accept="image/*" hidden @change="coverFile"></label><button v-if="cover" class="btn ghost sm" style="color:var(--danger)" @click="cover = ''; save(true)">Retirer la photo</button></div>
        <p class="fHint" style="margin:0 0 8px">Photo de la devanture, du comptoir ou de l'équipe. Elle est recadrée et allégée automatiquement. Le logo est celui de la pharmacie (Paramètres).</p>
        <div v-if="cover" class="fGrid"><div class="field"><label>Cadrage vertical</label><input v-model.number="cfg.coverY" type="range" min="0" max="100" @change="save"></div><div class="field"><label>Assombrir (lisibilité du texte)</label><input v-model.number="cfg.coverDim" type="range" min="0" max="80" @change="save"></div></div>
        <div v-else class="field"><label>Motif du bandeau (sans photo)</label><div class="shChips"><button v-for="p in SHOP_PATTERNS" :key="p[0]" :class="{ on: (cfg.pattern || '') === p[0] }" @click="cfg.pattern = p[0]; save()">{{ p[1] }}</button></div></div>
        <div class="lhSec">Thème</div>
        <div class="shThemes"><button v-for="t in SHOP_THEMES" :key="t.k" :class="['shTh', 'th-' + t.k, { on: (cfg.theme || 'moderne') === t.k }]" :style="{ '--shc': cfg.color, '--sac': cfg.accent }" @click="cfg.theme = t.k; save()"><span class="shThPrev"><i class="h"></i><i class="c"></i><i class="c"></i><i class="b"></i></span><b>{{ t.l }}</b><small>{{ t.d }}</small></button></div>
        <div class="lhSec">Couleurs</div>
        <div class="shPals"><button v-for="p in SHOP_PALETTES" :key="p[0]" :title="p[0]" :class="{ on: cfg.color.toLowerCase() === p[1].toLowerCase() && (cfg.accent || '').toLowerCase() === p[2].toLowerCase() }" @click="cfg.color = p[1]; cfg.accent = p[2]; save()"><i :style="{ background: p[1] }"></i><i :style="{ background: p[2] }"></i><small>{{ p[0] }}</small></button></div>
        <div class="fGrid" style="margin-top:8px"><div class="field"><label>Couleur principale</label><input v-model="cfg.color" type="color" @change="save"></div><div class="field"><label>Couleur des promotions et badges</label><input v-model="cfg.accent" type="color" @change="save"></div></div>
        <div class="lhSec">Style</div>
        <div class="fGrid"><div class="field"><label>Coins</label><div class="shChips"><button :class="{ on: cfg.radius !== 'carre' }" @click="cfg.radius = 'arrondi'; save()">Arrondis</button><button :class="{ on: cfg.radius === 'carre' }" @click="cfg.radius = 'carre'; save()">Droits</button></div></div>
          <div class="field"><label>Produits</label><div class="shChips"><button :class="{ on: cfg.layout !== 'liste' }" @click="cfg.layout = 'grille'; save()">Grille</button><button :class="{ on: cfg.layout === 'liste' }" @click="cfg.layout = 'liste'; save()">Liste</button></div></div>
          <div class="field" style="grid-column:1/-1"><label>Police des titres</label><div class="shChips"><button :class="{ on: (cfg.font || 'moderne') === 'moderne' }" @click="cfg.font = 'moderne'; save()">Moderne</button><button :class="{ on: cfg.font === 'elegante' }" style="font-family:Georgia,serif" @click="cfg.font = 'elegante'; save()">Élégante</button><button :class="{ on: cfg.font === 'arrondie' }" style="font-family:ui-rounded,'Nunito','Varela Round',system-ui" @click="cfg.font = 'arrondie'; save()">Arrondie</button></div></div></div>
      </div></div>
      <div class="card"><div class="cardHead"><h3>Partager la boutique</h3></div><div class="cardBody" style="text-align:center">
        <img v-if="qr" :src="qr" alt="QR code de la boutique" style="width:190px;height:190px">
        <div style="font-size:13px;word-break:break-all;background:var(--th-bg,#f4f6f8);border-radius:10px;padding:8px 10px;margin:8px 0">{{ url }}</div>
        <div style="display:flex;gap:6px;flex-wrap:wrap;justify-content:center"><a class="btn waBtn" :href="'https://wa.me/?text=' + encodeURIComponent(shareText)" target="_blank" rel="noopener"><AppIcon name="whatsapp" :size="15" />Envoyer par WhatsApp</a><button class="btn secondary" @click="copy"><AppIcon name="copy" :size="15" />Copier le lien</button><button class="btn secondary" @click="poster"><AppIcon name="print" :size="15" />Affiche avec QR code</button><button class="btn secondary" @click="openShop"><AppIcon name="eye" :size="15" />Voir la boutique</button></div>
        <p class="fHint" style="margin:10px 0 0">Publiez le lien en statut WhatsApp, collez-le dans vos groupes, ou imprimez l'affiche pour le comptoir.</p></div></div></div>
    </div>
  </template>
</template>

<script setup>
/** Boutique en ligne, côté pharmacie : commandes, produits en ligne, réglages, apparence et partage (repris d'IGS en ligne). */
import { ref, computed, onMounted, onBeforeUnmount, watch } from 'vue';
import { useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { java } from '../api.js';
import { fmtNum } from '../utils/format.js';
import { printHtml } from '../utils/print.js';
import { SHOP_THEMES, SHOP_PALETTES, SHOP_PATTERNS, shopHttps, shopSlug, shopMoney, shopPayUrl, shopUrl, waNum, payIc, payCls } from '../utils/shop.js';
import '../assets/shop.css';

const FILTERS = [['cours', 'En cours'], ['all', 'Toutes'], ['fin', 'Livrées et retirées'], ['ann', 'Annulées']];
const PAGE = 50;
const session = useSession();
const pos = usePos();
const ui = useUi();
const router = useRouter();
const m = shopMoney;
const canEdit = computed(() => session.canWrite('shop'));

const tab = ref('cmd');
const cfg = ref(null);
const slug = ref('');
const open = ref(false);
const cover = ref('');
const fresh = ref(0);
const pubCount = ref(0);

const url = computed(() => shopUrl(slug.value));
const shareText = computed(() => '🛒 ' + ((cfg.value && cfg.value.title) || session.settings.BusinessName || 'Notre pharmacie') + ' : commandez en ligne vos produits de parapharmacie et de soin' + (cfg.value && cfg.value.delivery ? ', livrés chez vous' : '') + ' 👉 ' + url.value);
const covStyle = computed(() => { const C = cfg.value, d = (C.coverDim == null ? 45 : +C.coverDim) / 100; return cover.value ? { backgroundImage: 'linear-gradient(180deg, rgba(0,0,0,' + d * 0.7 + '), rgba(0,0,0,' + d + ')), url(' + cover.value + ')', backgroundPosition: 'center ' + (C.coverY == null ? 50 : C.coverY) + '%', '--shc': C.color } : { '--shc': C.color }; });
const qr = ref('');
watch(url, async (u) => { try { const QR = await import('qrcode'); qr.value = await QR.toDataURL(u, { margin: 1, width: 380, color: { dark: '#1B475D', light: '#ffffff' } }); } catch (e) { qr.value = ''; } }, { immediate: true });

function apply(s) {
  cfg.value = { ...s.config, zoneFees: (s.config.zoneFees || []).map((z) => ({ ...z })) };
  slug.value = s.slug; open.value = s.open; cover.value = s.cover || ''; fresh.value = s.newOrders;
}
async function loadSettings() { const s = await java.get('/shop/settings').catch((e) => { ui.error(e); return null; }); if (s) apply(s); }
let saving = Promise.resolve();
/** Enregistre les réglages (la photo de couverture seulement quand elle change). */
function save(withCover = false) {
  if (!canEdit.value) return;
  const body = { slug: slug.value, open: open.value, config: { ...cfg.value, zoneFees: cfg.value.zoneFees.filter((z) => String(z.n || '').trim()) } };
  if (withCover) body.cover = cover.value;
  // l'adresse du lien et l'ouverture reviennent du serveur ; le reste de la saisie n'est pas écrasé pendant l'enregistrement
  saving = saving.then(() => java.put('/shop/settings', body).then((s) => { slug.value = s.slug; open.value = s.open; fresh.value = s.newOrders; }).catch((e) => { ui.error(e); return loadSettings(); }));
  return saving;
}
function coverFile(e) {
  const f = e.target.files && e.target.files[0]; e.target.value = '';
  if (!f) return;
  if (!/^image\//.test(f.type)) { ui.toast('Choisissez une image (JPEG ou PNG).', true); return; }
  const src = URL.createObjectURL(f), im = new Image();
  im.onload = () => {
    URL.revokeObjectURL(src);
    const R = 16 / 7; let sw = im.naturalWidth, sh = im.naturalHeight, sx = 0, sy = 0;
    if (sw / sh > R) { sw = sh * R; sx = (im.naturalWidth - sw) / 2; } else { const h2 = sw / R; sy = 0; sh = Math.min(sh, h2 * 1.6); }
    let W = Math.min(1600, Math.round(sw)), out = '';
    for (const q of [0.8, 0.7, 0.6, 0.5]) { const c = document.createElement('canvas'); c.width = W; c.height = Math.round(W * sh / sw); c.getContext('2d').drawImage(im, sx, sy, sw, sh, 0, 0, c.width, c.height); out = c.toDataURL('image/jpeg', q); if (out.length < 400000) break; W = Math.round(W * 0.8); }
    cover.value = out; if (sh > sw / R) cfg.value.coverY = 50;
    save(true).then(() => ui.toast('Photo de couverture enregistrée.'));
  };
  im.onerror = () => { URL.revokeObjectURL(src); ui.toast('Image illisible.', true); };
  im.src = src;
}
function openShop() {
  if (!open.value) ui.toast('La boutique est fermée aux commandes : ouvrez-la dans Réglages et partage.', true);
  window.open(url.value + '?apercu=1', '_blank', 'noopener');
}
async function copy() { try { await navigator.clipboard.writeText(url.value); ui.toast('Lien copié.'); } catch (e) { ui.toast('Copie impossible : sélectionnez le lien.', true); } }
function poster() {
  const esc = (x) => String(x == null ? '' : x).replace(/[<>&"]/g, (c) => ({ '<': '&lt;', '>': '&gt;', '&': '&amp;', '"': '&quot;' }[c])), C = cfg.value;
  printHtml('<!DOCTYPE html><html><head><meta charset="utf-8"><title>Affiche boutique</title><style>body{font-family:Arial,sans-serif;margin:0}@page{size:A4;margin:16mm}</style></head><body><div style="text-align:center;padding-top:30px"><div style="font-size:30px;font-weight:800;color:' + esc(C.color) + '">' + esc(C.title) + '</div><div style="font-size:18px;margin:10px 0 24px">Commandez en ligne' + (C.delivery ? ', on vous livre' : '') + ' !</div><img src="' + qr.value + '" style="width:300px;height:300px"><div style="font-size:15px;margin-top:16px">Scannez avec l\'appareil photo de votre téléphone</div><div style="font-size:13px;color:#555;margin-top:8px;word-break:break-all">' + esc(url.value) + '</div>' + (C.wa ? '<div style="font-size:16px;margin-top:18px">WhatsApp : <b>' + esc(C.wa) + '</b></div>' : '') + '</div></body></html>');
}

// ------------------------------------------------------------------ commandes
const of = ref('cours');
const orders = ref(null);
async function loadOrders() {
  const r = await java.get('/shop/orders', { filter: of.value }).catch((e) => { ui.error(e); return null; });
  if (!r) return;
  orders.value = r.orders;
  fresh.value = r.counts.Nouvelle || 0;
}
const when = (t) => new Date(t).toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' });
function replace(o) { const i = orders.value.findIndex((x) => x.uuid === o.uuid); if (i >= 0) orders.value.splice(i, 1, o); }
async function setStatus(o, st, reason) {
  const r = await ui.run('Enregistrement...', () => java.post('/shop/orders/' + o.uuid + '/status', { status: st, reason: reason || null }));
  if (!r) return;
  replace(r);
  if (st === 'Confirmée' || st === 'Prête') ui.toast('Commande ' + st.toLowerCase() + ' : prévenez le client avec « Écrire au client ».');
  loadOrders();
}
async function cancel(o) {
  const why = await ui.prompt('Refuser la commande ' + o.id, 'Motif (envoyé au client)', '', { okLabel: o.status === 'Nouvelle' ? 'Refuser' : 'Annuler la commande' });
  if (why === null) return;
  setStatus(o, 'Annulée', String(why).trim());
}
async function markPaid(o) {
  const f = await ui.form({ title: 'Paiement reçu · ' + o.id, icon: 'wallet', okLabel: 'Paiement reçu',
    message: 'Vérifiez dans votre application ' + (/Wave/.test(o.pay) ? 'Wave Business' : /Orange/.test(o.pay) ? 'Orange Money' : 'de caisse') + ' que <b>' + m(o.total) + '</b> ont bien été reçus.',
    fields: [{ key: 'ref', label: 'Référence (facultatif)', value: (o.paySig && o.paySig.ref) || '' }] });
  if (!f) return;
  const r = await ui.run('Enregistrement...', () => java.post('/shop/orders/' + o.uuid + '/paid', { reference: String(f.ref || '').trim() }));
  if (r) { replace(r); ui.toast('Paiement enregistré.'); }
}
/** Message WhatsApp au client selon l'état de la commande (avec le lien de paiement quand il faut payer). */
function msg(o) {
  const C = cfg.value || {};
  const t = { Nouvelle: 'nous avons bien reçu votre commande ' + o.id + '.', Confirmée: 'votre commande ' + o.id + ' est confirmée (' + m(o.total) + '). Nous la préparons.', Prête: o.mode === 'Livraison' ? 'votre commande ' + o.id + ' est prête et part en livraison.' : 'votre commande ' + o.id + ' est prête : vous pouvez venir la retirer.', Livrée: 'votre commande ' + o.id + ' a été livrée. Merci de votre confiance !', Retirée: 'merci d\'avoir retiré votre commande ' + o.id + ' !', Annulée: 'votre commande ' + o.id + ' ne peut pas être servie' + (o.why ? ' : ' + o.why : '') + '.' }[o.status] || '';
  const payUrl = shopPayUrl({ ...C, waveLink: shopHttps(C.waveLink), omLink: shopHttps(C.omLink) }, o.pay, o.total);
  const pay = o.paid || !['Nouvelle', 'Confirmée', 'Prête'].includes(o.status) || (o.status === 'Nouvelle' && C.payWhen !== 'now') ? ''
    : /Wave/.test(o.pay) ? (C.waveLink ? ' Payez ' + m(o.total) + ' avec Wave ici : ' + payUrl : ' Payez ' + m(o.total) + ' avec Wave au ' + C.waveNum + '.')
      : /Orange/.test(o.pay) ? ' Payez ' + m(o.total) + ' avec Orange Money' + (C.omCode ? ' : #144#391#, code marchand ' + C.omCode + '.' : ' au ' + C.omNum + '.') + (C.omLink ? ' ' + C.omLink : '')
        : o.status === 'Prête' ? ' À payer en espèces : ' + m(o.total) + (o.fee ? ' (livraison comprise).' : '.') : '';
  return 'Bonjour ' + o.name + ', ' + (C.title || session.settings.BusinessName) + ' : ' + t + pay + ' Suivi : ' + url.value;
}
/** Encaisser à la caisse : le panier reprend la commande (prix de la boutique, livraison), la vente la marque encaissée. */
async function toPos(o) {
  if (pos.cart.length) { ui.toast('Le panier de la caisse n\'est pas vide : terminez ou mettez en attente la vente en cours.', true); return; }
  const r = await ui.run('Préparation du panier...', async () => { const c = await java.post('/shop/orders/' + o.uuid + '/checkout'); await pos.load(true); return c; });
  if (!r) return;
  pos.loadShopOrder(r);
  ui.toast('Commande ' + o.id + ' chargée dans la caisse' + (r.missing ? ' (' + r.missing + ' produit(s) introuvable(s))' : '') + (o.fee ? ', avec la livraison (' + m(o.fee) + ').' : '.'));
  router.push('/pos');
}

// ------------------------------------------------------------------ produits en ligne
const prods = ref([]);
const prodCats = ref([]);
const prodTotal = ref(0);
const prodPage = ref(0);
const prodBusy = ref(false);
const pq = ref('');
const pf = ref('pub');
async function loadProducts(page = 0) {
  prodBusy.value = true;
  const q = { q: pq.value.trim() || undefined, page, size: PAGE };
  if (pf.value.startsWith('c:')) Object.assign(q, { filter: 'all', categoryId: pf.value.slice(2) }); else q.filter = pf.value;
  const r = await java.get('/shop/products', q).catch((e) => { ui.error(e); return null; });
  prodBusy.value = false;
  if (!r) return;
  prods.value = r.items; prodTotal.value = r.total; prodPage.value = page; pubCount.value = r.published; prodCats.value = r.categories;
}
let timer = null;
function searchProducts() { clearTimeout(timer); timer = setTimeout(() => loadProducts(0), 300); }
onBeforeUnmount(() => clearTimeout(timer));
async function saveProduct(p, change) {
  const body = { published: p.published, promoPrice: p.promoPrice || null, description: p.description || '', ...change };
  try { Object.assign(p, await java.put('/shop/products/' + p.id, body)); } catch (e) { ui.error(e); }
  java.get('/shop/products', { filter: 'pub', size: 1 }).then((r) => { pubCount.value = r.published; }).catch(() => {});
}
function promo(p, input) {
  const v = Math.round(+input.value || 0);
  if (v > 0 && v >= p.price) { ui.toast('Le prix promo doit être inférieur au prix (' + m(p.price) + ').', true); input.value = p.promoPrice || ''; return; }
  saveProduct(p, { promoPrice: v > 0 ? v : null });
}
async function publishShown(on) {
  const ids = prods.value.filter((p) => !p.rx && p.published !== on).map((p) => p.id);
  if (!ids.length) { ui.toast('Rien à changer dans la liste affichée.'); return; }
  const r = await ui.run('Enregistrement...', () => java.post('/shop/products/publish', { ids, published: on }));
  if (r) { ui.toast(r.updated + ' produit(s) ' + (on ? 'mis en ligne' : 'retiré(s) de la boutique') + '.'); loadProducts(prodPage.value); }
}

watch(tab, (t) => { if (t === 'prod' && !prods.value.length) loadProducts(0); if (t === 'cmd') loadOrders(); });
onMounted(async () => {
  await loadSettings();
  loadOrders();
  if (canEdit.value) java.get('/shop/products', { filter: 'pub', size: 1 }).then((r) => { pubCount.value = r.published; }).catch(() => {});
});
</script>
