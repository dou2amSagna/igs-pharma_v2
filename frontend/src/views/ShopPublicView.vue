<template>
<div class="shopShell" :class="rootCls" :style="{'--shc': (sh.data && sh.data.shop.color) || '#1B475D', '--sac': (sh.data && sh.data.shop.accent) || '#E8453C'}">
  <div v-if="!sh.data" class="spLoad"><div v-if="!sh.err" class="spSpin"></div><p>{{ sh.err || 'Chargement de la boutique…' }}</p><button v-if="sh.err" class="spBtn ghost" style="max-width:280px" @click="load">Réessayer</button></div>
  <template v-else>
    <div v-if="preview" class="spDemo">Aperçu : c'est la page que voient vos clients sur leur téléphone. <button @click="closePreview">↩ Revenir au logiciel</button></div>
    <header class="spTop"><div class="spWrap spTopIn">
      <button class="spBrand" @click="sh.step='shop'"><span class="spLogo"><img v-if="S.logo" :src="S.logo" alt=""><span v-else>✚</span></span><span style="min-width:0"><b>{{ S.title }}</b><small><i class="spDot" :class="{off:!S.open}"></i>{{ S.open ? 'Commandes ouvertes' : 'Commandes fermées' }}</small></span></button>
      <label v-if="sh.step==='shop'" class="spSearch"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><circle cx="11" cy="11" r="7"/><path d="m20 20-3.5-3.5"/></svg><input v-model="sh.q" type="search" enterkeyhint="search" placeholder="Rechercher un produit…"></label>
      <button class="spIco" title="Suivre ma commande" aria-label="Suivre ma commande" @click="sh.step='track'"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 8 12 3 3 8v8l9 5 9-5V8z"/><path d="m3 8 9 5 9-5M12 13v8"/></svg></button>
      <button class="spIco" title="Mon panier" aria-label="Mon panier" @click="sh.cart.length && (sh.step='cart', sh.err='')"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M6 7h12l1 13H5L6 7z"/><path d="M9 7a3 3 0 0 1 6 0"/></svg><span v-if="count" class="spBadge">{{ count }}</span></button>
    </div></header>

    <template v-if="sh.step==='shop'">
      <section class="spHero" :class="[S.cover ? 'hasCover' : S.pattern ? 'pat-' + S.pattern : '']" :style="S.cover ? {backgroundImage: 'linear-gradient(180deg, rgba(0,0,0,' + (S.coverDim/100*0.7) + '), rgba(0,0,0,' + (S.coverDim/100) + ')), url(' + S.cover + ')', backgroundPosition: 'center ' + S.coverY + '%'} : null"><div class="spWrap">
        <span v-if="S.theme==='vitrine'" class="spHeroLogo"><img v-if="S.logo" :src="S.logo" alt=""><b v-else>✚</b></span>
        <span class="spKick">Commande en ligne</span>
        <h1>{{ S.tagline || 'Vos produits de santé et de bien-être, sans vous déplacer' }}</h1>
        <p v-if="S.address">📍 {{ S.address }}<span v-if="S.hours"> · {{ S.hours }}</span></p>
        <div class="spActs"><a v-if="S.wa" class="wa" :href="'https://wa.me/'+waNum(S.wa)" target="_blank" rel="noopener">💬 WhatsApp</a><a v-if="S.phone" :href="'tel:'+S.phone">📞 Appeler</a><a v-if="S.map" :href="S.map" target="_blank" rel="noopener">🧭 Itinéraire</a><button @click="sh.step='track'">📦 Ma commande</button></div>
      </div></section>
      <div class="spWrap">
        <div class="spPerks"><div v-if="S.delivery"><span>🛵</span><b>Livraison</b><small>{{ feeTxt }}</small></div><div v-if="S.pickup"><span>🏪</span><b>Retrait gratuit</b><small>à la pharmacie</small></div><div v-if="S.wave || S.om"><span>📱</span><b>Paiement mobile</b><small>{{ [S.wave && 'Wave', S.om && 'Orange Money'].filter(Boolean).join(' · ') }}</small></div><div><span>👩‍⚕️</span><b>Conseil</b><small>de votre pharmacien</small></div></div>
        <div v-if="!S.open" class="spAlert">⏸️ <span>La boutique ne prend pas de commandes pour le moment. Écrivez à la pharmacie sur WhatsApp.</span></div>
        <div v-if="S.note" class="spNote">✨ <span>{{ S.note }}</span></div>
        <nav class="spCats"><button :class="{on:!sh.cat}" @click="sh.cat=''"><span>🛍️</span>Tout</button><button v-for="c in cats" :key="c" :class="{on:sh.cat===c}" @click="sh.cat=c"><span>{{ catIc(c) }}</span>{{ c }}</button></nav>
        <section v-if="promos.length && !sh.q && !sh.cat" class="spSec"><div class="spSecHead"><h2>🔥 Promotions</h2><small>{{ promos.length }} offre(s)</small></div>
          <div class="spRail"><article v-for="p in promos" :key="'pr'+p.id" class="spCard" :class="{out:p.av==='out'}">
            <div class="spImg" :style="p.img ? null : {background: grad(p.cat)}"><img v-if="p.img" :src="p.img" :alt="p.name" loading="lazy"><span v-else class="spEmo">{{ catIc(p.cat) }}</span>
              <em v-if="p.was" class="spPromo">-{{ Math.round(100 - 100 * p.price / p.was) }} %</em><em v-if="p.av!=='ok'" class="spStock" :class="p.av">{{ p.av==='low' ? 'Bientôt épuisé' : 'Épuisé' }}</em></div>
            <div class="spInfo"><small class="spCat">{{ p.cat }}</small><h3>{{ p.name }}</h3><p v-if="p.desc">{{ p.desc }}</p>
              <div class="spBuy"><div class="spPrice"><b>{{ m(p.price) }}</b><s v-if="p.was">{{ m(p.was) }}</s></div>
                <div v-if="qty(p.id)" class="spStep"><button aria-label="Retirer" @click="add(p,-1)">−</button><b>{{ qty(p.id) }}</b><button aria-label="Ajouter" @click="add(p,1)">+</button></div>
                <button v-else class="spPlus" aria-label="Ajouter au panier" :disabled="p.av==='out' || !S.open" @click="add(p,1)">+</button></div></div>
          </article></div></section>
        <section class="spSec"><div class="spSecHead"><h2>{{ sh.cat || (sh.q ? 'Résultats' : 'Tous les produits') }}</h2><small>{{ items.length }} produit(s)</small></div>
          <div class="spGrid"><article v-for="p in items" :key="p.id" class="spCard" :class="{out:p.av==='out'}">
            <div class="spImg" :style="p.img ? null : {background: grad(p.cat)}"><img v-if="p.img" :src="p.img" :alt="p.name" loading="lazy"><span v-else class="spEmo">{{ catIc(p.cat) }}</span>
              <em v-if="p.was" class="spPromo">-{{ Math.round(100 - 100 * p.price / p.was) }} %</em><em v-if="p.av!=='ok'" class="spStock" :class="p.av">{{ p.av==='low' ? 'Bientôt épuisé' : 'Épuisé' }}</em></div>
            <div class="spInfo"><small class="spCat">{{ p.cat }}</small><h3>{{ p.name }}</h3><p v-if="p.desc">{{ p.desc }}</p>
              <div class="spBuy"><div class="spPrice"><b>{{ m(p.price) }}</b><s v-if="p.was">{{ m(p.was) }}</s></div>
                <div v-if="qty(p.id)" class="spStep"><button aria-label="Retirer" @click="add(p,-1)">−</button><b>{{ qty(p.id) }}</b><button aria-label="Ajouter" @click="add(p,1)">+</button></div>
                <button v-else class="spPlus" aria-label="Ajouter au panier" :disabled="p.av==='out' || !S.open" @click="add(p,1)">+</button></div></div>
          </article></div>
          <div v-if="!items.length" class="spEmpty"><div>🔍</div><p>{{ (sh.data.items || []).length ? 'Aucun produit ne correspond à votre recherche.' : 'La pharmacie n\'a pas encore mis de produits en ligne.' }}</p><button v-if="sh.q || sh.cat" @click="sh.q='';sh.cat=''">Voir tous les produits</button></div></section>
      </div>
    </template>

    <main v-else-if="sh.step==='cart'" class="spWrap">
      <button class="spBack" @click="sh.step='shop'">← Continuer mes achats</button>
      <h1 class="spH1">Finaliser ma commande</h1>
      <div class="spCoGrid">
        <div class="spCoMain">
          <section class="spBox"><h2><i>1</i>Retrait ou livraison</h2>
            <div class="spOpts two"><button v-if="S.pickup" class="spOpt" :class="{on:sh.f.mode==='Retrait'}" @click="sh.f.mode='Retrait'"><span>🏪</span><b>Retrait</b><small>à la pharmacie · gratuit</small></button><button v-if="S.delivery" class="spOpt" :class="{on:sh.f.mode==='Livraison'}" @click="sh.f.mode='Livraison'"><span>🛵</span><b>Livraison</b><small>{{ zones.length ? (sh.f.zone ? sh.f.zone + ' · ' + (fee ? m(fee) : 'offerte') : 'selon le quartier') : (fee ? m(fee) : 'offerte') + (S.zones ? ' · ' + S.zones : '') }}</small></button></div>
            <div v-if="sh.f.mode==='Livraison' && zones.length" class="spF" style="margin-top:12px"><label>Quartier de livraison</label><div class="spZones"><button v-for="z in zones" :key="z.n" :class="{on:sh.f.zone===z.n}" @click="sh.f.zone=z.n;sh.err=''"><b>{{ z.n }}</b><small>{{ S.freeFrom && sub >= S.freeFrom ? 'offerte' : m(z.fee) }}</small></button></div></div>
            <div v-if="sh.f.mode==='Livraison'" class="spF" style="margin-top:12px"><label>Adresse de livraison</label><textarea v-model="sh.f.addr" rows="2" autocomplete="street-address" placeholder="Quartier, rue, point de repère"></textarea></div></section>
          <section class="spBox"><h2><i>2</i>Vos coordonnées</h2>
            <div class="spF2"><div class="spF"><label>Prénom et nom</label><input v-model="sh.f.name" autocomplete="name" placeholder="ex. Awa Ndiaye"></div><div class="spF"><label>Téléphone (WhatsApp)</label><input v-model="sh.f.phone" type="tel" inputmode="tel" autocomplete="tel" placeholder="77 123 45 67"></div></div>
            <div class="spF"><label>Remarque (facultatif)</label><input v-model="sh.f.note" maxlength="200" placeholder="ex. sonner au 2e étage"></div></section>
          <section class="spBox"><h2><i>3</i>Paiement</h2>
            <div class="spOpts"><button v-for="p in pays" :key="p" class="spOpt" :class="{on:sh.f.pay===p}" @click="sh.f.pay=p"><span :class="'pm ' + payCls(p)">{{ payIc(p) }}</span><b>{{ p }}</b><small>{{ payHint(p) }}</small></button></div></section>
        </div>
        <aside class="spBox spSum"><h2>Mon panier<small>{{ count }} article(s)</small></h2>
          <div v-for="l in sh.cart" :key="l.id" class="spLine"><span class="spThumb" :style="l.img ? null : {background: grad(l.cat)}"><img v-if="l.img" :src="l.img" alt=""><template v-else>{{ catIc(l.cat) }}</template></span><div style="min-width:0"><b>{{ l.name }}</b><small>{{ m(l.q * l.price) }}</small></div><div class="spStep sm"><button aria-label="Retirer" @click="add(l,-1)">−</button><b>{{ l.q }}</b><button aria-label="Ajouter" @click="add(l,1)">+</button></div></div>
          <div style="margin-top:8px"><div class="spRow"><span>Sous-total</span><b>{{ m(sub) }}</b></div><div v-if="sh.f.mode==='Livraison'" class="spRow"><span>Livraison{{ sh.f.zone ? ' · ' + sh.f.zone : '' }}</span><b>{{ zones.length && !sh.f.zone ? 'choisir le quartier' : fee ? m(fee) : 'offerte' }}</b></div></div>
          <div class="spTot"><span>Total à payer</span><span>{{ m(total) }}</span></div>
          <p v-if="sh.f.pay && !/Esp/.test(sh.f.pay)" class="spLegal" style="margin-top:4px;text-align:right">{{ S.payWhen==='now' ? 'Vous payez ce montant avec ' + sh.f.pay + ' juste après la commande.' : 'Vous payez ce montant avec ' + sh.f.pay + ' dès que la pharmacie confirme.' }}</p>
          <p v-if="S.minOrder && sub < S.minOrder" class="spErr">Commande minimum : {{ m(S.minOrder) }}.</p>
          <p v-if="sh.err" class="spErr">{{ sh.err }}</p>
          <button class="spBtn" :disabled="sh.busy || !sh.cart.length" @click="send">{{ sh.busy ? 'Envoi…' : 'Passer la commande' }}</button>
          <p class="spLegal">La pharmacie vous confirme la commande par téléphone ou WhatsApp. Les médicaments sur ordonnance ne sont pas vendus en ligne.</p></aside>
      </div>
    </main>

    <main v-else-if="sh.step==='done'" class="spWrap"><div class="spDone">
      <div class="spCheck"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"><path d="m5 12.5 4.5 4.5L19 7.5"/></svg></div>
      <h1>Merci {{ String(sh.done.name).split(' ')[0] }} !</h1><p>Votre commande <b>{{ sh.done.id }}</b> est envoyée. La pharmacie vous confirme au <b>{{ sh.done.phone }}</b>.</p>
      <div class="spBox" style="text-align:left"><ol class="spTl"><li v-for="(x, i) in steps(sh.done.mode)" :key="x" :class="{done: i <= stepIdx(sh.done.status), cur: i === stepIdx(sh.done.status)}"><i></i><span>{{ x }}</span></li></ol>
        <div class="spSum" style="margin-top:10px"><div v-for="l in sh.done.items" :key="l.id" class="spRow"><span>{{ l.q }} × {{ l.name }}</span><b>{{ m(l.q * l.price) }}</b></div><div v-if="sh.done.fee" class="spRow"><span>Livraison{{ sh.done.zone ? ' · ' + sh.done.zone : '' }}</span><b>{{ m(sh.done.fee) }}</b></div><div class="spTot"><span>Total</span><span>{{ m(sh.done.total) }}</span></div></div></div>
      <ShopPayBox :o="sh.done" />
      <a v-if="S.wa" class="spBtn wa" :href="'https://wa.me/'+waNum(S.wa)+'?text='+encodeURIComponent(doneText)" target="_blank" rel="noopener">💬 Prévenir la pharmacie sur WhatsApp</a>
      <button class="spBtn ghost" @click="sh.step='shop'">Retour à la boutique</button></div></main>

    <main v-else-if="sh.step==='track'" class="spWrap" style="max-width:560px">
      <button class="spBack" @click="sh.step='shop'">← Retour à la boutique</button><h1 class="spH1">Suivre ma commande</h1>
      <section class="spBox"><div class="spF"><label>Numéro de commande</label><input v-model="sh.t.id" autocapitalize="characters" placeholder="ex. BTQ-0012"></div><div class="spF"><label>Téléphone utilisé pour la commande</label><input v-model="sh.t.phone" type="tel" inputmode="tel" placeholder="77 123 45 67"></div>
        <button class="spBtn" :disabled="sh.busy" @click="track">Voir l'état de ma commande</button><p v-if="sh.t.err" class="spErr">{{ sh.t.err }}</p></section>
      <section v-if="sh.t.res" class="spBox" style="margin-top:12px"><h2>{{ sh.t.res.id }}<small>{{ sh.t.res.mode === 'Livraison' ? '🛵 Livraison' : '🏪 Retrait' }}</small></h2>
        <div v-if="sh.t.res.status==='Annulée'" class="spErr" style="margin:0">Commande annulée{{ sh.t.res.why ? ' : ' + sh.t.res.why : '' }}.</div>
        <template v-else><ol class="spTl"><li v-for="(x, i) in steps(sh.t.res.mode)" :key="x" :class="{done: i <= stepIdx(sh.t.res.status), cur: i === stepIdx(sh.t.res.status)}"><i></i><span>{{ x }}</span></li></ol><p style="text-align:center;color:var(--ink2);font-size:13.5px;margin:12px 0 0">{{ STATE_TXT(sh.t.res) }}</p></template></section>
      <ShopPayBox v-if="sh.t.res" :o="sh.t.res" style="margin-top:12px" />
    </main>

    <footer class="spFoot"><b>{{ S.title }}</b><br><span v-if="S.address">{{ S.address }}<br></span>Boutique propulsée par IGS Pharma</footer>
    <div v-if="sh.step==='shop' && sh.cart.length" class="spBar"><button @click="sh.step='cart';sh.err=''"><span class="spBarN">{{ count }}</span><span>Voir mon panier</span><b>{{ m(sub) }}</b></button></div>
  </template>
</div>
</template>

<script setup>
/**
 * Boutique en ligne de la pharmacie : page client publique, sans compte (repris d'IGS en ligne).
 * Lien /boutique/<adresse> partagé par WhatsApp ou QR code ; ?apercu=1 : aperçu ouvert depuis le logiciel.
 */
import { reactive, computed, onMounted, watch, h, defineComponent } from 'vue';
import { useRoute } from 'vue-router';
import { API_ORIGIN } from '../utils/format.js';
import { shopFee, shopPayUrl, shopMoney, waNum, catIc, grad, payIc, payCls, steps, stepIdx } from '../utils/shop.js';
import '../assets/shop.css';

const route = useRoute();
const slug = computed(() => String(route.params.slug || '').toLowerCase());
const preview = computed(() => route.query.apercu === '1');
const sh = reactive({ data: null, err: '', step: 'shop', q: '', cat: '', cart: [], busy: false, done: null, pref: '',
  f: { mode: 'Retrait', zone: '', addr: '', name: '', phone: '', note: '', pay: '' }, t: { id: '', phone: '', res: null, err: '' } });
const S = computed(() => (sh.data && sh.data.shop) || {});
const m = shopMoney;
const base = API_ORIGIN + '/api/v1/public/shop/';
const abs = (u) => (u && u.startsWith('/api/') ? API_ORIGIN + u : u || '');

async function call(method, path, body) {
  const res = await fetch(base + encodeURIComponent(slug.value) + path, { method, headers: body ? { 'Content-Type': 'application/json' } : {}, body: body ? JSON.stringify(body) : undefined });
  const j = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(j.detail || j.message || (res.status === 404 ? 'Boutique introuvable : vérifiez le lien.' : 'Service indisponible : réessayez.'));
  return j;
}

async function load() {
  sh.err = '';
  try {
    const d = await call('GET', '');
    d.shop.logo = abs(d.shop.logo);
    d.items.forEach((p) => { p.img = abs(p.img); });
    sh.data = d;
    document.title = d.shop.title + ' · boutique en ligne';
    if (!sh.f.pay) sh.f.pay = pays.value[0];
    if (!d.shop.pickup && d.shop.delivery) sh.f.mode = 'Livraison';
    try { const me = JSON.parse(localStorage.getItem('igs.shopMe') || '{}'); ['name', 'phone', 'addr'].forEach((k) => { if (me[k] && !sh.f[k]) sh.f[k] = me[k]; }); } catch (e) { /* stockage indisponible */ }
  } catch (e) { sh.err = e.message; }
}
onMounted(load);
watch(slug, load);

const rootCls = computed(() => { const s = S.value; return ['th-' + (s.theme || 'moderne'), 'r-' + (s.radius || 'arrondi'), 'ly-' + (s.layout || 'grille'), 'f-' + (s.font || 'moderne')]; });
const all = computed(() => (sh.data && sh.data.items) || []);
const cats = computed(() => [...new Set(all.value.map((p) => p.cat).filter(Boolean))]);
const items = computed(() => { const q = sh.q.trim().toLowerCase(); return all.value.filter((p) => (!sh.cat || p.cat === sh.cat) && (!q || (p.name + ' ' + (p.desc || '') + ' ' + (p.cat || '')).toLowerCase().includes(q))); });
const promos = computed(() => all.value.filter((p) => p.was && p.av !== 'out'));
const sub = computed(() => sh.cart.reduce((a, l) => a + l.q * l.price, 0));
const count = computed(() => sh.cart.reduce((a, l) => a + l.q, 0));
const zones = computed(() => S.value.zoneFees || []);
const fee = computed(() => shopFee(S.value, sub.value, 'Livraison', sh.f.zone) || 0);
const total = computed(() => sub.value + (sh.f.mode === 'Livraison' ? fee.value : 0));
const feeTxt = computed(() => { const s = S.value, Z = zones.value; if (!s.delivery) return ''; let t;
  if (Z.length) { const v = Z.map((z) => +z.fee || 0), a = Math.min(...v), b = Math.max(...v); t = a === b ? m(a) : 'de ' + m(a) + ' à ' + m(b) + ' selon le quartier'; } else t = s.fee ? m(s.fee) : 'offerte';
  return t + (s.freeFrom && (s.fee || Z.length) ? ', offerte dès ' + m(s.freeFrom) : ''); });
const pays = computed(() => { const s = S.value, L = []; if (s.cash) L.push(sh.f.mode === 'Livraison' ? 'Espèces à la livraison' : 'Espèces au retrait'); if (s.wave) L.push('Wave'); if (s.om) L.push('Orange Money'); return L.length ? L : ['À voir avec la pharmacie']; });
// le libellé « Espèces » suit le mode choisi (retrait ou livraison)
watch(() => sh.f.mode, () => { if (/Esp/.test(sh.f.pay) || !pays.value.includes(sh.f.pay)) sh.f.pay = pays.value.find((p) => /Esp/.test(p)) || pays.value[0]; });
const doneText = computed(() => { const d = sh.done; if (!d) return ''; return 'Bonjour, je viens de passer la commande ' + d.id + ' sur votre boutique (' + d.items.map((l) => l.q + ' × ' + l.name).join(', ') + ') · total ' + m(d.total) + ' · ' + d.mode + (d.addr ? ' : ' + d.addr : '') + '. ' + d.name + ', ' + d.phone; });
function payHint(p) { const s = S.value, w = s.payWhen === 'now' ? 'juste après la commande' : 'après confirmation de la pharmacie';
  return /Wave/.test(p) ? (s.waveLink ? 'Wave marchand · lien de paiement ' + w : 'au ' + s.waveNum + ', ' + w) : /Orange/.test(p) ? (s.omCode ? 'code marchand ' + s.omCode + ', ' + w : 'au ' + s.omNum + ', ' + w) : /Esp/.test(p) ? (sh.f.mode === 'Livraison' ? 'au livreur, livraison comprise' : 'à la pharmacie') : 'à convenir avec la pharmacie'; }
const STATE_TXT = (o) => ({ Nouvelle: 'Reçue par la pharmacie, en attente de confirmation.', Confirmée: 'Confirmée : la pharmacie prépare votre commande.', Prête: o.mode === 'Livraison' ? 'Prête : elle part en livraison.' : 'Prête : vous pouvez venir la retirer.', Livrée: 'Livrée. Merci de votre confiance !', Retirée: 'Retirée. Merci de votre confiance !' }[o.status]);
const qty = (id) => { const l = sh.cart.find((x) => x.id === id); return l ? l.q : 0; };
function add(p, d) { const C = sh.cart, l = C.find((x) => x.id === p.id); if (l) { l.q = Math.max(0, Math.min(20, l.q + d)); if (!l.q) C.splice(C.indexOf(l), 1); } else if (d > 0) C.push({ id: p.id, name: p.name, price: p.price, cat: p.cat || '', img: p.img || '', q: 1 }); }

async function send() {
  const f = sh.f, s = S.value; sh.err = '';
  if (!sh.cart.length) { sh.err = 'Votre panier est vide.'; return; }
  if (!s.open) { sh.err = 'La boutique ne prend pas de commandes pour le moment.'; return; }
  if (f.name.trim().length < 3) { sh.err = 'Indiquez votre prénom et votre nom.'; return; }
  if (String(f.phone).replace(/\D/g, '').length < 9) { sh.err = 'Indiquez un numéro de téléphone valide.'; return; }
  if (f.mode === 'Livraison' && shopFee(s, sub.value, 'Livraison', f.zone) === null) { sh.err = 'Choisissez votre quartier de livraison.'; return; }
  if (f.mode === 'Livraison' && f.addr.trim().length < 5) { sh.err = 'Indiquez l\'adresse de livraison.'; return; }
  if (s.minOrder && sub.value < s.minOrder) { sh.err = 'Commande minimum : ' + m(s.minOrder) + '.'; return; }
  const body = { name: f.name.trim(), phone: f.phone.trim(), addr: f.mode === 'Livraison' ? f.addr.trim() : '', zone: f.mode === 'Livraison' ? f.zone : '', mode: f.mode, pay: f.pay, note: f.note.trim(), items: sh.cart.map((l) => ({ id: l.id, q: l.q })) };
  sh.busy = true;
  try {
    const o = await call('POST', '/order', body);
    try { localStorage.setItem('igs.shopMe', JSON.stringify({ name: body.name, phone: body.phone, addr: f.addr })); } catch (e) { /* stockage indisponible */ }
    sh.done = Object.assign({ status: 'Nouvelle', pay: body.pay, paid: false, paySig: null, zone: body.zone }, o);
    sh.cart = []; sh.step = 'done'; sh.t = { id: o.id, phone: body.phone, res: null, err: '' };
    window.scrollTo && window.scrollTo(0, 0);
  } catch (e) { sh.err = e.message || 'Envoi impossible : réessayez.'; }
  sh.busy = false;
}
async function track() {
  const t = sh.t; t.err = ''; t.res = null;
  const id = String(t.id || '').trim().toUpperCase();
  if (!id || String(t.phone).replace(/\D/g, '').length < 6) { t.err = 'Indiquez le numéro de la commande et votre téléphone.'; return; }
  sh.busy = true;
  try { t.res = Object.assign(await call('GET', '/order/' + encodeURIComponent(id) + '?tel=' + encodeURIComponent(t.phone)), { phone: t.phone }); } catch (e) { t.err = e.message; }
  sh.busy = false;
}
async function paid(o) {
  sh.busy = true;
  const ref = String(sh.pref || '').trim().slice(0, 40);
  try { const r = await call('POST', '/order/' + encodeURIComponent(o.id) + '/paid', { tel: o.phone || sh.t.phone, ref }); o.paySig = r.paySig || { at: Date.now() }; sh.pref = ''; } catch (e) { sh.t.err = sh.err = e.message; }
  sh.busy = false;
}
function closePreview() { if (window.opener) window.close(); else history.back(); }

/** Encadré de paiement d'une commande (après la commande et dans « Ma commande »). */
const qrs = reactive({});
function qr(url) {
  if (!url || qrs[url] !== undefined) return qrs[url] || '';
  qrs[url] = '';
  import('qrcode').then((QR) => QR.toDataURL(url, { margin: 1, width: 360 })).then((d) => { qrs[url] = d; }).catch(() => {});
  return '';
}
const payNow = (o) => { if (!o || o.paid || !/Wave|Orange/.test(o.pay || '')) return false; return o.status === 'Annulée' ? false : S.value.payWhen === 'now' || ['Confirmée', 'Prête'].includes(o.status); };
const ShopPayBox = defineComponent({
  props: { o: { type: Object, required: true } },
  setup(props) {
    return () => {
      const o = props.o, s = S.value;
      if (!o.pay || o.status === 'Annulée') return null;
      const cls = payCls(o.pay), url = shopPayUrl(s, o.pay, o.total);
      const head = h('div', { class: 'spPayHead' }, [h('span', { class: 'pm ' + cls }, payIc(o.pay)),
        h('div', [h('small', o.paid ? 'Paiement reçu' : /Esp/.test(o.pay) ? 'À payer ' + (o.mode === 'Livraison' ? 'au livreur' : 'au retrait') : 'Montant à payer'), h('b', m(o.total)), o.fee ? h('small', 'dont livraison ' + m(o.fee)) : null]),
        o.paid ? h('em', { class: 'spPaid' }, '✓ Payé') : o.paySig ? h('em', { class: 'spPaid sig' }, 'Signalé') : null]);
      const body = [];
      if (!o.paid) {
        if (/Esp/.test(o.pay)) body.push(h('p', { class: 'spPayTxt' }, 'Payez en espèces ' + (o.mode === 'Livraison' ? 'à la livraison' : 'au retrait') + '. Préparez l\'appoint si possible.'));
        else if (payNow(o)) {
          if (/Wave/.test(o.pay)) {
            if (s.waveLink) {
              body.push(h('a', { class: 'spBtn wave', href: url, target: '_blank', rel: 'noopener' }, 'Payer ' + m(o.total) + ' avec Wave'));
              body.push(h('div', { class: 'spPayQr' }, [qr(url) ? h('img', { src: qr(url), alt: 'QR code Wave' }) : null, h('small', 'Sur ordinateur : scannez avec l\'application Wave.')]));
            } else body.push(h('p', { class: 'spPayTxt' }, ['Envoyez ', h('b', m(o.total)), ' avec Wave au ', h('b', s.waveNum), '.']));
          } else {
            body.push(h('div', { class: 'spOmSteps' }, [s.omCode ? h('div', [h('small', 'Code marchand'), h('b', s.omCode)]) : null, h('div', [h('small', 'Montant'), h('b', m(o.total))])]));
            body.push(h('a', { class: 'spBtn om', href: url, target: s.omLink ? '_blank' : null, rel: 'noopener' }, s.omLink ? 'Payer avec Orange Money' : 'Composer #144#391#'));
            body.push(h('p', { class: 'spPayTxt' }, s.omCode ? 'Paiement marchand : #144#391#, puis le code marchand ' + s.omCode + ' et le montant. Ou dans Max it : « Payer un marchand ».' : 'Envoyez le montant avec Orange Money au ' + s.omNum + '.'));
          }
          if (!o.paySig) {
            body.push(h('div', { class: 'spF', style: 'margin-top:12px' }, [h('label', 'Après le paiement : référence de la transaction (facultatif)'),
              h('input', { value: sh.pref, placeholder: 'ex. T_ABC123 ou n° du SMS', onInput: (e) => { sh.pref = e.target.value; } })]));
            body.push(h('button', { class: 'spBtn ghost', disabled: sh.busy, onClick: () => paid(o) }, 'J\'ai payé'));
          } else body.push(h('p', { class: 'spPayTxt', style: 'color:#17784A' }, 'Merci ! La pharmacie vérifie votre paiement.'));
        } else body.push(h('p', { class: 'spPayTxt' }, 'Vous paierez avec ' + o.pay + ' dès que la pharmacie aura confirmé la commande. Le bouton de paiement s\'affichera ici, dans « Ma commande », et vous le recevrez aussi par WhatsApp.'));
      }
      return h('section', { class: 'spPayBox ' + cls }, [head, ...body]);
    };
  }
});
</script>
