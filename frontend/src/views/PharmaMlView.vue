<template>
  <PageHead title="Pharma ML · commandes aux répartiteurs" sub="Interrogez la disponibilité chez vos répartiteurs, répartissez la commande, transmettez-la électroniquement et réceptionnez ce qui a été servi.">
    <button class="btn secondary" @click="fromSuggestions"><AppIcon name="truck" :size="15" />Reprendre la proposition d'achat</button>
    <button class="btn secondary" @click="fromLow"><AppIcon name="alert" :size="15" />Produits sous le seuil</button>
  </PageHead>
  <div class="pmlKpi"><div><small>Lignes à commander</small><b>{{ lines.length }}</b></div><div><small>Commandes transmises (30 j)</small><b>{{ stats.n }}</b></div><div><small>Taux de service</small><b>{{ stats.rate }}</b></div><div><small>Manquants à relancer</small><b>{{ stats.miss }}</b></div></div>
  <div class="ofTabs"><button v-for="(l, k) in TABS" :key="k" :class="{ on: tab === k }" @click="tab = k">{{ l }}<span v-if="k === 'suivi' && stats.open" class="pmlBadge">{{ stats.open }}</span></button></div>
  <div v-if="err" class="ofErr">{{ err }}</div>
  <div v-if="doc.state.error" class="ofErr">{{ doc.state.error }}</div>

  <template v-if="tab === 'cmd'">
    <div class="card mb14"><div class="cardHead"><h3>Commande en préparation</h3><span v-if="relOf" class="pill warn">Relance des manquants de {{ relOf }}</span></div><div class="cardBody">
      <div v-if="!active.length" class="ofErr" style="background:var(--warn-bg);color:var(--warn-ink)">Aucun répartiteur actif : activez-en un dans l'onglet Répartiteurs (fournisseurs de la pharmacie).</div>
      <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:flex-end;margin-bottom:12px">
        <div class="pmlSearch" style="flex:1;min-width:240px"><label style="display:block;font-size:12.5px;font-weight:600;color:var(--muted);margin-bottom:6px">Ajouter un produit</label><input v-model="q" type="text" placeholder="Nom, DCI ou code-barres" @keyup.enter="hits[0] && add(hits[0])">
          <ul v-if="q && hits.length"><li v-for="p in hits" :key="p.ProductID" @click="add(p)"><b>{{ p.ProductName }}</b> <small class="muted">· stock {{ stockLabel(p, p.CurrentStock) }}{{ p.Barcode ? ' · ' + p.Barcode : '' }}</small></li></ul></div>
        <div class="field" style="margin:0;min-width:180px"><label>Répartiteur par défaut</label><select v-model="defSup"><option v-for="s in active" :key="s.id" :value="s.id">{{ s.name }}</option></select></div>
      </div>
      <div v-if="lines.length" class="tScroll"><table class="dt">
        <thead><tr><th>Produit</th><th class="num">Qté</th><th v-for="s in active" :key="s.id">{{ s.name }}</th><th>Envoyer à</th><th></th></tr></thead>
        <tbody><tr v-for="(l, i) in lines" :key="l.id">
          <td><b>{{ l.name }}</b><small v-if="l.prio" class="pill" :class="/Rupture|Urgent/.test(l.prio) ? 'warn' : ''" style="margin-left:6px">{{ l.prio }}</small><br><small class="muted">{{ l.ean || 'sans code-barres' }}</small></td>
          <td class="num"><input v-model.number="l.qty" type="number" min="1" style="width:70px;text-align:right" @change="keep"></td>
          <td v-for="s in active" :key="s.id"><button v-if="l.av[s.id]" class="pmlAv" :class="[l.av[s.id].st, { sel: l.sup === s.id }]" :title="l.av[s.id].note" @click="l.sup = s.id; keep()"><b>{{ ST[l.av[s.id].st] }}</b><small>{{ l.av[s.id].st === 'ok' || l.av[s.id].st === 'part' ? l.av[s.id].q + ' dispo · ' + m(l.av[s.id].prix) : l.av[s.id].note }}</small></button><span v-else class="muted" style="font-size:12px">—</span></td>
          <td><select v-model="l.sup" style="min-width:130px" @change="keep"><option v-for="s in active" :key="s.id" :value="s.id">{{ s.name }}</option></select></td>
          <td><button class="btn secondary sm" title="Retirer" @click="lines.splice(i, 1); keep()"><AppIcon name="trash" :size="13" /></button></td></tr></tbody></table></div>
      <p v-else class="fHint" style="margin:0">Aucune ligne. Reprenez la proposition d'achat, les produits sous le seuil, ou ajoutez des produits un par un.</p>
      <div v-if="lines.length" style="display:flex;gap:8px;flex-wrap:wrap;margin-top:12px">
        <button class="btn secondary" :disabled="!!busy" @click="dispo(false)"><AppIcon name="search" :size="15" />{{ busy === 'dispo1' ? 'Interrogation…' : 'Disponibilité (répartiteur choisi)' }}</button>
        <button class="btn secondary" :disabled="!!busy || active.length < 2" @click="dispo(true)"><AppIcon name="updown" :size="15" />{{ busy === 'dispoAll' ? 'Comparaison…' : 'Comparer les répartiteurs' }}</button>
        <button class="btn secondary" :disabled="!hasAv" @click="split"><AppIcon name="sparkle" :size="15" />Répartir au mieux</button>
        <button class="btn primary" :disabled="!!busy || !groups.length" @click="transmit"><AppIcon name="upload" :size="15" />{{ busy === 'send' ? 'Transmission…' : 'Transmettre ' + groups.length + ' commande' + (groups.length > 1 ? 's' : '') }}</button>
      </div>
      <p v-if="lines.length" class="fHint" style="margin:10px 0 0">{{ groups.map((g) => supName(g.sup) + ' : ' + g.lines.length + ' ligne(s) · ' + tourOf(g.sup)).join(' — ') }}</p>
    </div></div>
  </template>

  <template v-if="tab === 'suivi'">
    <div class="card"><div v-if="d.orders.length" class="tScroll"><table class="dt">
      <thead><tr><th>Référence</th><th>Répartiteur</th><th>Transmise</th><th class="num">Lignes</th><th class="num">Servies</th><th class="num">Manquants</th><th>Statut</th><th></th></tr></thead>
      <tbody><template v-for="o in d.orders" :key="o.ref"><tr>
        <td><b>{{ o.ref }}</b><br><small class="muted">{{ o.mode === 'simulation' ? 'Simulation' : 'Transmission réelle' }}{{ o.relOf ? ' · relance de ' + o.relOf : '' }}</small></td><td>{{ o.supName || supName(o.sup) }}<br><small class="muted">{{ o.tour }}</small></td><td>{{ when(o.at) }}<br><small class="muted">{{ o.by }}</small></td>
        <td class="num">{{ o.lines.length }}</td><td class="num">{{ o.lines.reduce((a, l) => a + l.served, 0) }}/{{ o.lines.reduce((a, l) => a + l.qty, 0) }}</td><td class="num"><b :style="{ color: miss(o) ? 'var(--danger)' : '' }">{{ miss(o) }}</b></td>
        <td><span class="pill" :class="{ ok: o.status === 'Servie' || o.status === 'Réceptionnée', warn: o.status === 'Partielle' || o.status === 'Non servie' }" :title="o.status === 'Transmise' ? 'Commande acceptée par le répartiteur : les quantités servies arrivent avec le BL' : ''">{{ o.status }}</span></td>
        <td style="white-space:nowrap"><button class="btn secondary sm" @click="det = det === o.ref ? null : o.ref">{{ det === o.ref ? 'Fermer' : 'Détail' }}</button> <button v-if="o.status !== 'Réceptionnée' && o.lines.some((l) => l.served > 0 || l.wait)" class="btn primary sm" @click="receive(o)">Réceptionner</button></td></tr>
        <tr v-if="det === o.ref"><td colspan="8" style="background:var(--card2)">
          <table class="dt" style="margin-bottom:10px"><thead><tr><th>Produit</th><th class="num">Commandé</th><th class="num">Servi</th><th class="num">Prix</th><th>Réponse</th></tr></thead>
            <tbody><tr v-for="l in o.lines" :key="l.id"><td>{{ l.name }}<br><small class="muted">{{ l.ean }}</small></td><td class="num">{{ l.qty }}</td><td class="num"><b v-if="l.wait" class="muted" title="Quantité servie indiquée sur le BL">—</b><b v-else :style="{ color: l.served < l.qty ? 'var(--danger)' : '' }">{{ l.served }}</b></td><td class="num">{{ l.prix ? m(l.prix) : '—' }}</td><td style="font-size:12.5px">{{ l.note || 'Servi' }}</td></tr></tbody></table>
          <div style="display:flex;gap:8px;flex-wrap:wrap;align-items:center"><template v-if="miss(o)"><span style="font-size:13px">Relancer les {{ miss(o) }} manquant(s) chez</span><button v-for="s in active.filter((x) => x.id !== o.sup)" :key="s.id" class="btn secondary sm" @click="relance(o, s.id)">{{ s.name }}</button></template>
            <button class="btn secondary sm" @click="xml = { t: 'Message envoyé · ' + o.ref, x: o.req }">Message envoyé</button><button class="btn secondary sm" @click="xml = { t: 'Réponse du répartiteur · ' + o.ref, x: o.res }">Réponse reçue</button></div>
        </td></tr></template></tbody></table></div>
      <p v-else class="fHint" style="padding:14px;margin:0">Aucune commande transmise.</p></div>
  </template>

  <template v-if="tab === 'rep'">
    <p class="fHint" style="margin:0 0 12px">Les répartiteurs sont vos fournisseurs (menu Fournisseurs). Chacun vous fournit ses paramètres Pharma ML (sur son extranet, rubrique Pharma ML du compte) : identifiant officine, code et identifiant répartiteur, adresse (URL) du serveur et clé secrète. <b>Simulation</b> : réponses fictives pour s'entraîner. <b>Réel</b> : transmission par le serveur IGS au serveur du répartiteur, message signé avec la clé (la clé elle-même ne circule jamais). <b>Tester la connexion</b> vérifie le serveur et la signature sans rien commander.</p>
    <div v-for="s in sups" :key="s.id" class="pmlSup"><header><div><b style="font-size:15.5px">{{ s.name }}</b> <span class="pill" :class="cfg(s.id).on ? 'ok' : ''">{{ cfg(s.id).on ? 'Actif' : 'Inactif' }}</span> <span class="pill" :class="cfg(s.id).mode === 'reel' ? 'warn' : ''">{{ cfg(s.id).mode === 'reel' ? 'Réel' : 'Simulation' }}</span> <span v-if="cfg(s.id).mode === 'reel' && (srv[s.id] || {}).sig" class="pill ok" :title="'Signature reconnue au test de connexion : ' + srv[s.id].sig">Signature vérifiée</span></div>
      <div style="display:flex;gap:6px;flex-wrap:wrap"><button class="btn secondary sm" @click="cfg(s.id).on = !cfg(s.id).on; doc.save()">{{ cfg(s.id).on ? 'Désactiver' : 'Activer' }}</button><button class="btn secondary sm" :disabled="!!busy" @click="test(s.id)">{{ busy === 'test' + s.id ? 'Essai…' : 'Tester la connexion' }}</button><button class="btn ghost sm" @click="open[s.id] = !open[s.id]">{{ open[s.id] ? 'Replier' : 'Paramètres' }}</button></div></header>
      <div v-if="open[s.id]"><div class="grid2" style="gap:0 14px">
        <div class="field"><label>Mode</label><select v-model="cfg(s.id).mode" @change="doc.save"><option value="simulation">Simulation (entraînement)</option><option value="reel">Réel (serveur du répartiteur)</option></select></div>
        <div class="field"><label>Version du protocole</label><select v-model="cfg(s.id).version" @change="doc.save"><option value="1.0">1.0 (CSRP : Sodipharm…)</option><option value="3.0">3.0 (SRP)</option></select></div>
        <div class="field"><label>Identifiant officine</label><input v-model="cfg(s.id).idOff" type="text" @change="doc.save"></div>
        <div class="field"><label>Code répartiteur</label><input v-model="cfg(s.id).code" type="text" @change="doc.save"></div>
        <div class="field"><label>Identifiant répartiteur</label><input v-model="cfg(s.id).idRep" type="text" @change="doc.save"></div>
        <div class="field"><label>Identifiant de connexion</label><input v-model="cfg(s.id).login" type="text" autocomplete="off" @change="doc.save"></div>
        <div class="field" style="grid-column:1/-1"><label>URL principale</label><input v-model="cfg(s.id).url" type="url" placeholder="https://… fournie par le répartiteur" @change="doc.save"></div>
        <div class="field" style="grid-column:1/-1"><label>URL de secours</label><input v-model="cfg(s.id).url2" type="url" placeholder="facultatif" @change="doc.save"></div>
        <label class="field" style="grid-column:1/-1;display:flex;gap:8px;align-items:center;font-size:13px"><input v-model="cfg(s.id).http" type="checkbox" style="width:auto" @change="doc.save">Serveur en http (non chiffré) : à cocher seulement si le répartiteur ne propose pas https (cas de Sodipharm)</label>
        <div class="field"><label>Mot de passe {{ secHint(s.id, 'hasPwd') }}</label><input v-model="sec(s.id).pwd" type="password" autocomplete="new-password" placeholder="laisser vide pour ne pas changer"></div>
        <div class="field"><label>Clé secrète {{ secHint(s.id, 'hasKey') }}</label><input v-model="sec(s.id).key" type="password" autocomplete="new-password" placeholder="laisser vide pour ne pas changer"></div>
        <div class="field"><label>Heure limite, livraison du midi</label><input v-model="cfg(s.id).cut1" type="text" placeholder="10:30" @change="doc.save"></div>
        <div class="field"><label>Heure limite, livraison du soir</label><input v-model="cfg(s.id).cut2" type="text" placeholder="16:00" @change="doc.save"></div>
      </div>
      <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap"><button class="btn primary sm" :disabled="!sec(s.id).pwd && !sec(s.id).key" @click="saveSec(s.id)">Enregistrer les accès</button><small class="muted">Mot de passe et clé gardés chiffrés sur le serveur, jamais renvoyés aux postes. Identifiant de connexion et mot de passe : seulement si le répartiteur en demande.</small></div></div>
    </div>
    <p v-if="!sups.length" class="fHint">Aucun fournisseur actif : créez vos répartiteurs dans le menu Fournisseurs.</p>
    <div v-if="msg" class="fHint">{{ msg }}</div>
  </template>

  <template v-if="tab === 'log'">
    <div class="card"><div v-if="d.log.length" class="tScroll"><table class="dt">
      <thead><tr><th>Date</th><th>Répartiteur</th><th>Échange</th><th>Référence</th><th class="num">Lignes</th><th class="num">Durée</th><th>Résultat</th><th></th></tr></thead>
      <tbody><tr v-for="x in d.log" :key="x.id"><td>{{ when(x.at, true) }}</td><td>{{ x.supName || supName(x.sup) }}<br><small class="muted">{{ x.mode === 'simulation' ? 'Simulation' : 'Réel' }}</small></td><td>{{ KINDS[x.kind] }}</td><td>{{ x.ref || '—' }}</td><td class="num">{{ x.n }}</td><td class="num">{{ x.ms }} ms</td>
        <td><span class="pill" :class="x.ok ? 'ok' : 'warn'">{{ x.ok ? 'OK' : 'Erreur' }}</span><small v-if="x.err" style="display:block;color:var(--danger)">{{ x.err }}</small></td><td><button v-if="x.req" class="btn secondary sm" @click="xml = { t: 'Message · ' + (x.supName || supName(x.sup)) + ' · ' + KINDS[x.kind], x: x.req + (x.res ? '\n\n<!-- réponse -->\n' + x.res : '') }">Voir</button></td></tr></tbody></table></div>
      <p v-else class="fHint" style="padding:14px;margin:0">Aucun échange pour l'instant.</p></div>
  </template>

  <div v-if="xml" class="card" style="margin-top:14px"><div class="cardHead"><h3>{{ xml.t }}</h3><button class="btn secondary sm" @click="xml = null">Fermer</button></div><div class="cardBody"><div class="pmlXml">{{ xml.x || '(vide)' }}</div><p class="fHint" style="margin:8px 0 0">Message Pharma ML (enveloppe CSRP 1.0 ou SRP 3.0) tel qu'envoyé au répartiteur ; en simulation, aperçu du message qui partirait.</p></div></div>
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { api, java } from '../api.js';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { money, todayStr, fmtDate } from '../utils/format.js';
import { stockLabel } from '../utils/packaging.js';
import { useOfficeDoc, escHtml, uid } from '../utils/officeDoc.js';
import '../assets/office.css';

const session = useSession();
const pos = usePos();
const ui = useUi();
const router = useRouter();
const m = (v) => money(v, session.settings);
const TABS = { cmd: 'Commande', suivi: 'Suivi des commandes', rep: 'Répartiteurs', log: 'Journal des échanges' };
const ST = { ok: 'Disponible', part: 'Partiel', rupt: 'Rupture', inconnu: 'Inconnu' };
const KINDS = { dispo: 'Disponibilité', commande: 'Commande', test: 'Test de connexion' };
const LINES_KEY = 'igs.pml.lines';

// paramètres non secrets, commandes transmises et journal : enregistrés sur le serveur pour toute la pharmacie
const doc = useOfficeDoc('pharmaml', () => ({ seq: 0, orders: [], log: [], cfg: {} }));
const d = doc.data;
const tab = ref('cmd');
const err = ref('');
const msg = ref('');
const busy = ref('');
const q = ref('');
const det = ref(null);
const xml = ref(null);
const relOf = ref('');
const open = reactive({});
const secrets = reactive({});
const srv = ref({});
const suppliers = ref([]);
const codes = reactive({});
const lines = ref(loadLines());
const defSup = ref('');

function loadLines() { try { return JSON.parse(localStorage.getItem(LINES_KEY) || '[]'); } catch (e) { return []; } }
function keep() { try { localStorage.setItem(LINES_KEY, JSON.stringify(lines.value)); } catch (e) { /* stockage plein */ } }

const sups = computed(() => suppliers.value.filter((s) => s.Status === 'Active').map((s) => ({ id: s.SupplierID, name: s.SupplierName })));
const DEFAULT_ON = /laborex|ubipharm|duopharm|sodipharm|copharmed/i;
const blankCfg = (s) => ({ on: !!(s && DEFAULT_ON.test(s.name)), mode: 'simulation', code: s ? s.name.replace(/[^A-Za-z]/g, '').slice(0, 3).toUpperCase() : '', idRep: '', idOff: '', url: '', url2: '', login: '', version: '1.0', http: false, cut1: '10:30', cut2: '16:00' });
/** Paramètres d'un répartiteur (créés par ensureCfg, jamais pendant l'affichage). */
const cfg = (id) => d.cfg[id] || blankCfg(sups.value.find((x) => x.id === id));
function ensureCfg() { sups.value.forEach((s) => { if (!d.cfg[s.id]) d.cfg[s.id] = blankCfg(s); else if (d.cfg[s.id].version !== '1.0' && d.cfg[s.id].version !== '3.0') d.cfg[s.id].version = '1.0'; }); }
watch(() => [sups.value.length, doc.state.version, doc.state.ready], ensureCfg, { immediate: true });
const active = computed(() => sups.value.filter((s) => cfg(s.id).on));
const supName = (id) => (sups.value.find((s) => s.id === id) || {}).name || 'Répartiteur';
const sec = (id) => { if (!secrets[id]) secrets[id] = { pwd: '', key: '' }; return secrets[id]; };
const secHint = (id, k) => ((srv.value[id] || {})[k] ? '(enregistré)' : '(non renseigné)');
const hits = computed(() => {
  const t = String(q.value || '').toLowerCase().trim(); if (t.length < 2) return [];
  return pos.products.filter((p) => p.Status !== 'Inactive' && (String(p.ProductName || '').toLowerCase().includes(t) || String(p.Barcode || '').includes(t) || String(p.DCI || '').toLowerCase().includes(t))).slice(0, 8);
});
const hasAv = computed(() => lines.value.some((l) => Object.keys(l.av).length));
const groups = computed(() => { const g = {}; lines.value.filter((l) => l.qty > 0 && l.sup).forEach((l) => { (g[l.sup] = g[l.sup] || []).push(l); }); return Object.entries(g).map(([sup, ls]) => ({ sup, lines: ls })); });
const miss = (o) => o.lines.reduce((a, l) => a + (l.wait ? 0 : Math.max(0, l.qty - l.served)), 0);
const stats = computed(() => {
  const lim = Date.now() - 30 * 864e5, o = d.orders.filter((x) => x.at >= lim);
  const qt = o.reduce((a, x) => a + x.lines.reduce((b, l) => b + l.qty, 0), 0), sv = o.reduce((a, x) => a + x.lines.reduce((b, l) => b + l.served, 0), 0);
  return { n: o.length, rate: qt ? Math.round(sv / qt * 100) + ' %' : '—', miss: o.filter((x) => !x.relanced).reduce((a, x) => a + miss(x), 0), open: o.filter((x) => x.status !== 'Réceptionnée' && x.lines.some((l) => l.served > 0)).length };
});
const when = (t, sec2) => new Date(t).toLocaleString('fr-FR', { dateStyle: 'short', timeStyle: sec2 ? 'medium' : 'short' });
function tourOf(sup) { const c = cfg(sup), n = new Date(), hm = String(n.getHours()).padStart(2, '0') + ':' + String(n.getMinutes()).padStart(2, '0'); return hm < (c.cut1 || '10:30') ? 'livraison du midi' : hm < (c.cut2 || '16:00') ? 'livraison du soir' : 'livraison demain matin'; }

/* ---------- lignes à commander ---------- */
const pick = () => (active.value.some((s) => s.id === defSup.value) ? defSup.value : (active.value[0] || {}).id || '');
function put(p, qty, prio, sup) {
  const l = lines.value.find((x) => x.id === p.ProductID);
  if (l) { l.qty = Math.max(l.qty, Math.round(qty)); if (prio) l.prio = prio; if (sup) l.sup = sup; }
  else lines.value.push({ id: p.ProductID, name: p.ProductName, ean: p.Barcode || '', qty: Math.max(1, Math.round(qty || 1)), prio: prio || '', sup: sup || pick(), av: {} });
}
function add(p) { put(p, 1); q.value = ''; keep(); }
async function fromSuggestions() {
  const r = await ui.run('Proposition d\'achat...', async () => { await pos.ensureCatalog(); return java.get('/purchasing/suggestions'); });
  if (!r) return;
  let n = 0;
  (Array.isArray(r) ? r : []).filter((s) => s.suggestedBoxes > 0).forEach((s) => {
    const p = pos.products.find((x) => x.ProductID === s.productId) || { ProductID: s.productId, ProductName: s.productName, Barcode: '' };
    const sup = s.lastSupplierId && active.value.some((a) => a.id === s.lastSupplierId) ? s.lastSupplierId : '';
    put(p, s.suggestedBoxes, s.stockBoxes <= 0 ? 'Rupture' : 'Sous le seuil', sup); n++;
  });
  tab.value = 'cmd'; relOf.value = ''; keep();
  ui.toast(n ? n + ' ligne(s) reprises de la proposition d\'achat.' : 'La proposition d\'achat est vide : le stock couvre les ventes prévues.', !n);
}
async function fromLow() {
  if (!(await ui.run('Catalogue...', async () => { await pos.ensureCatalog(); return true; }))) return;
  let n = 0;
  pos.products.filter((p) => p.Status !== 'Inactive' && p.StockTracking !== 'NO' && Number(p.ReorderLevel) > 0 && Number(p.CurrentStock) <= Number(p.ReorderLevel))
    .forEach((p) => { put(p, Math.max(1, Number(p.ReorderLevel) * 2 - Number(p.CurrentStock)), Number(p.CurrentStock) <= 0 ? 'Rupture' : 'Sous le seuil'); n++; });
  tab.value = 'cmd'; keep();
  ui.toast(n ? n + ' produit(s) sous le seuil ajoutés.' : 'Aucun produit sous le seuil.', !n);
}

/* ---------- échanges avec les répartiteurs ---------- */
async function codesOf(sup) {
  if (!codes[sup]) codes[sup] = await java.get('/pharmaml/codes', { supplierId: sup }).catch(() => ({}));
  return codes[sup];
}
function xmlOf(sup, kind, ls, ref, cds) {
  const c = cfg(sup), e = escHtml, v3 = c.version === '3.0', d0 = new Date().toISOString().slice(0, 19);
  const code = (l) => (/^\d{7}$|^\d{13}$/.test(cds[l.id] || '') ? cds[l.id] : l.ean || '');
  const lines = kind === 'commande' ? '<COMMANDE Ref_Cde_Client="' + e(ref) + '">' + (v3 ? '' : '<NORMALE>') + ls.map((l, i) => '\n        <' + (v3 ? 'LIGNE_CDE' : 'LIGNE_N') + ' Num_Ligne="' + (i + 1) + '" Type_Codification="' + (code(l).length === 7 ? (v3 ? 'CIP/ACL7' : 'CIP39') : 'EAN13') + '" Code_Produit="' + e(code(l)) + '" Quantite="' + l.qty + '" />').join('') + '\n      ' + (v3 ? '' : '</NORMALE>') + '</COMMANDE>' : '';
  if (kind !== 'dispo') return '<?xml version="1.0" encoding="UTF-8"?>\n<' + (v3 ? 'SRP_ENVELOPPE xmlns="urn:x-srp:fr.srp.protocole:enveloppe-v30"' : 'CSRP_ENVELOPPE xmlns="urn:x-csrp:fr.csrp.protocole:enveloppe"') + ' Nature_Action="REQ_EMISSION" Version_Protocole="' + (v3 ? '3.0.0.0' : '1.0.0.0') + '" Id_Logiciel="IGSPHARMA" Version_Logiciel="2.0.0.0" Usage="' + (kind === 'test' ? 'T' : 'P') + '">\n  <ENTETE><EMETTEUR Nature="OF" Code="00" Id="' + e(c.idOff) + '" /><RECEPTEUR Nature="RE" Code="' + e(c.code) + '" Id="' + e(c.idRep) + '" /><DATE>' + d0 + '</DATE></ENTETE>\n  <CORPS><MESSAGE_OFFICINE>\n    <ENTETE><EMETTEUR Nature_Partenaire="OF" Id_Client="' + e(c.idOff) + '" /><DESTINATAIRE Nature_Partenaire="RE" Code_Societe="' + e(c.code) + '" Id_Societe="' + e(c.idRep) + '" /></ENTETE>\n    <CORPS>' + lines + '</CORPS>\n  </MESSAGE_OFFICINE></CORPS>\n</' + (v3 ? 'SRP_ENVELOPPE' : 'CSRP_ENVELOPPE') + '>\n<!-- en-tête HTTP Content-PharmaML : empreinte MD5 calculée avec la clé secrète -->';
  return '<?xml version="1.0" encoding="UTF-8"?>\n<PHARMAML version="' + e(c.version || '2.1') + '" type="' + ({ dispo: 'INTERROGATION_DISPONIBILITE', commande: 'COMMANDE', test: 'TEST' }[kind]) + '">\n  <ENTETE>\n    <ID_OFFICINE>' + e(c.idOff) + '</ID_OFFICINE>\n    <ID_REPARTITEUR>' + e(c.idRep) + '</ID_REPARTITEUR>\n    <CODE_REPARTITEUR>' + e(c.code) + '</CODE_REPARTITEUR>\n    <OFFICINE>' + e(session.settings && session.settings.BusinessName) + '</OFFICINE>\n'
    + (ref ? '    <REF_COMMANDE>' + e(ref) + '</REF_COMMANDE>\n' : '') + '    <DATE>' + new Date().toISOString() + '</DATE>\n    <LOGICIEL>IGS Pharma</LOGICIEL>\n  </ENTETE>\n  <LIGNES>\n'
    + ls.map((l, i) => '    <LIGNE NUM="' + (i + 1) + '">\n      <CODE_PRODUIT TYPE="EAN13">' + e(l.ean) + '</CODE_PRODUIT>\n      <CODE_REPARTITEUR>' + e(cds[l.id] || '') + '</CODE_REPARTITEUR>\n      <LIBELLE>' + e(l.name) + '</LIBELLE>\n      <QUANTITE>' + l.qty + '</QUANTITE>\n    </LIGNE>').join('\n') + (ls.length ? '\n' : '') + '  </LIGNES>\n</PHARMAML>';
}
/** Simulation : réponse fictive mais stable pour un produit, un répartiteur et un jour. */
function sim(sup, ls) {
  const day = todayStr(), h = (t) => [...String(t)].reduce((a, ch) => (a * 31 + ch.charCodeAt(0)) >>> 0, 7);
  return ls.map((l) => {
    const p = pos.products.find((x) => x.ProductID === l.id) || {}, r = h(sup + '|' + l.id + '|' + day) % 100;
    const base = Number(p.PurchasePrice) || Math.round((Number(p.SellingPrice) || 0) * 0.72), prix = Math.round(base * (0.96 + (h(sup + l.id) % 9) / 100));
    if (r < 66) return { st: 'ok', q: l.qty + (r % 5) * 10, prix, note: 'Disponible' };
    if (r < 82) { const qq = Math.max(1, Math.floor(l.qty / 2)); return { st: 'part', q: qq, prix, note: 'Quantité limitée : ' + qq }; }
    if (r < 96) { const back = new Date(Date.now() + (3 + r % 12) * 864e5).toISOString().slice(0, 10); return { st: 'rupt', q: 0, prix, note: 'Rupture · retour prévu le ' + fmtDate(back) }; }
    return { st: 'inconnu', q: 0, prix: 0, note: 'Produit inconnu de ce répartiteur' };
  });
}
function simXml(sup, kind, res, ref) {
  const e = escHtml, tag = kind === 'commande' ? 'SERVIE' : 'DISPONIBLE';
  return '<?xml version="1.0" encoding="UTF-8"?>\n<PHARMAML type="REPONSE_' + ({ dispo: 'DISPONIBILITE', commande: 'COMMANDE', test: 'TEST' }[kind]) + '">\n  <ENTETE><STATUT>OK</STATUT>' + (ref ? '<REF_COMMANDE>' + e(ref) + '</REF_COMMANDE>' : '') + '<REF_REPARTITEUR>SIM-' + Date.now().toString(36).toUpperCase() + '</REF_REPARTITEUR></ENTETE>\n  <LIGNES>\n'
    + res.map((r, i) => '    <LIGNE NUM="' + (i + 1) + '"><ETAT>' + r.st.toUpperCase() + '</ETAT><QUANTITE_' + tag + '>' + (r.served != null ? r.served : r.q) + '</QUANTITE_' + tag + '><PRIX>' + r.prix + '</PRIX><MOTIF>' + e(r.note) + '</MOTIF></LIGNE>').join('\n') + (res.length ? '\n' : '') + '  </LIGNES>\n</PHARMAML>';
}
const cut = (t) => (t && t.length > 20000 ? t.slice(0, 20000) + '\n<!-- … tronqué -->' : t || '');
/** Un échange : simulation dans le navigateur, ou envoi réel par le serveur IGS (secrets jamais sur le poste). */
async function call(sup, kind, ls, ref) {
  const c = cfg(sup), t0 = Date.now(), cds = await codesOf(sup);
  const entry = { id: uid('L'), at: t0, sup, supName: supName(sup), kind, ref: ref || '', n: ls.length, mode: c.mode, ok: false, ms: 0, req: xmlOf(sup, kind, ls, ref, cds), res: '', err: '' };
  const log = () => doc.commit((x) => { entry.ms = Date.now() - t0; if (!x.log.some((y) => y.id === entry.id)) x.log.unshift({ ...entry, req: cut(entry.req), res: cut(entry.res) }); if (x.log.length > 150) x.log.length = 150; });
  try {
    let out;
    if (c.mode === 'reel') {
      if (!c.url) throw new Error('URL du serveur ' + supName(sup) + ' non renseignée (onglet Répartiteurs).');
      const r = await java.post('/pharmaml/send', { sup, kind, ref: ref || null, lines: ls.map((l) => ({ productId: l.id, ean: l.ean, code: cds[l.id] || '', name: l.name, qty: l.qty })),
        cfg: { mode: c.mode, code: c.code, idRep: c.idRep, idOff: c.idOff, url: c.url, url2: c.url2, login: c.login, version: c.version, http: !!c.http } });
      entry.req = r.req || entry.req; entry.res = r.res || ''; entry.info = r.info || '';
      if (r.ok === false) throw new Error(r.info || 'Échange refusé par le répartiteur');
      if (kind === 'test') java.get('/pharmaml/config').then((x) => { srv.value = x || {}; }).catch(() => {});
      out = (r.lines || []).map((x) => ({ st: x.st || 'ok', q: +x.q || 0, served: x.served != null ? +x.served : undefined, prix: +x.prix || 0, note: x.note || '' }));
    } else {
      await new Promise((ok) => setTimeout(ok, 350 + Math.random() * 400));
      out = kind === 'test' ? [] : sim(sup, ls);
      if (kind === 'commande') out.forEach((r, i) => { r.served = r.st === 'ok' ? ls[i].qty : Math.min(ls[i].qty, r.q); });
      entry.res = simXml(sup, kind, out, ref);
    }
    entry.ok = true; await log(); return { out, entry, info: entry.info || '' };
  } catch (e) { entry.err = e.message; await log(); throw e; }
}
async function test(sup) {
  busy.value = 'test' + sup; msg.value = '';
  try { const { info } = await call(sup, 'test', [], ''); msg.value = supName(sup) + ' : connexion réussie' + (cfg(sup).mode === 'simulation' ? ' (simulation).' : ' · ' + info); } catch (e) { msg.value = supName(sup) + ' : ' + e.message; }
  busy.value = '';
}
async function dispo(all) {
  const asked = all ? active.value.map((s) => s.id) : [...new Set(lines.value.map((l) => l.sup).filter(Boolean))];
  const list = asked.filter((sup) => cfg(sup).mode !== 'reel');
  busy.value = all ? 'dispoAll' : 'dispo1'; err.value = '';
  const errs = asked.filter((sup) => cfg(sup).mode === 'reel').map((sup) => supName(sup) + ' : interrogation de disponibilité non proposée en Pharma ML réel (la réponse à la commande donne les quantités servies)');
  await Promise.all(list.map(async (sup) => {
    const ls = all ? lines.value : lines.value.filter((l) => l.sup === sup);
    try { const { out } = await call(sup, 'dispo', ls, ''); out.forEach((r, i) => { if (ls[i]) ls[i].av[sup] = { st: r.st, q: r.q, prix: r.prix, note: r.note }; }); } catch (e) { errs.push(supName(sup) + ' : ' + e.message); }
  }));
  busy.value = ''; keep();
  if (errs.length) err.value = errs.join(' — ');
  else { const bad = lines.value.filter((l) => l.av[l.sup] && l.av[l.sup].st !== 'ok').length; ui.toast(bad ? bad + ' ligne(s) incomplète(s) chez le répartiteur choisi : comparez ou répartissez au mieux.' : 'Tout est disponible chez le répartiteur choisi.', !!bad); }
}
/** Choix du répartiteur par ligne : servi en totalité au meilleur prix, sinon la plus grande quantité. */
function split() {
  let moved = 0;
  const ids = active.value.map((s) => s.id);
  lines.value.forEach((l) => {
    const opts = Object.entries(l.av).filter(([n]) => ids.includes(n)); if (!opts.length) return;
    const full = opts.filter(([, a]) => a.st === 'ok' || (a.st === 'part' && a.q >= l.qty)).sort((a, b) => a[1].prix - b[1].prix);
    const best = full.length ? full[0] : opts.sort((a, b) => b[1].q - a[1].q)[0];
    if (best && best[1].q > 0 && best[0] !== l.sup) { l.sup = best[0]; moved++; }
  });
  keep();
  ui.toast(moved ? moved + ' ligne(s) basculée(s) vers le répartiteur qui les sert le mieux.' : 'La répartition actuelle est déjà la meilleure.');
}
async function transmit() {
  const gs = groups.value; if (!gs.length) return;
  if (gs.some((g) => cfg(g.sup).mode === 'reel') && !(await ui.confirm('Transmission réelle', 'Les commandes en mode Réel partent chez le répartiteur et l\'engagent : ' + gs.filter((g) => cfg(g.sup).mode === 'reel').map((g) => supName(g.sup) + ' (' + g.lines.length + ' ligne(s))').join(', ') + '.', 'Transmettre'))) return;
  busy.value = 'send'; err.value = '';
  const done = [], errs = [];
  for (const g of gs) {
    let ref = '';
    // numéro de commande réservé sur le serveur (deux postes ne prennent jamais le même)
    await doc.commit((x) => { x.seq = (x.seq || 0) + 1; ref = 'PML-' + todayStr().replace(/-/g, '') + '-' + String(x.seq).padStart(4, '0'); });
    try {
      const { out, entry } = await call(g.sup, 'commande', g.lines, ref);
      const ls = g.lines.map((l, i) => { const r = out[i] || {}; const wait = r.st === 'attente'; const served = wait ? 0 : Math.max(0, Math.min(l.qty, r.served != null ? r.served : (r.st === 'ok' ? l.qty : r.q || 0))); return { id: l.id, name: l.name, ean: l.ean, qty: l.qty, served, wait, prix: r.prix || 0, note: wait ? (r.note || 'En attente du BL') : served < l.qty ? (r.note || 'Manquant') : '' }; });
      const sv = ls.reduce((a, l) => a + l.served, 0), qt = ls.reduce((a, l) => a + l.qty, 0), waiting = ls.every((l) => l.wait);
      const order = { ref, sup: g.sup, supName: supName(g.sup), at: Date.now(), by: (session.user && session.user.name) || '', mode: cfg(g.sup).mode, tour: tourOf(g.sup), lines: ls, status: waiting ? 'Transmise' : sv === qt ? 'Servie' : sv ? 'Partielle' : 'Non servie', relOf: relOf.value || '', req: cut(entry.req), res: cut(entry.res) };
      const rel = relOf.value;
      await doc.commit((x) => {
        if (!x.orders.some((o) => o.ref === ref)) x.orders.unshift(order);
        if (x.orders.length > 200) x.orders.length = 200;
        if (rel) { const o = x.orders.find((y) => y.ref === rel); if (o) o.relanced = true; }
      });
      done.push(supName(g.sup) + ' ' + ref + (waiting ? ' (acceptée, quantités sur le BL)' : ' (' + sv + '/' + qt + ' servis)'));
      const ids = new Set(g.lines.map((l) => l.id)); lines.value = lines.value.filter((l) => !(ids.has(l.id) && l.sup === g.sup));
    } catch (e) { errs.push(supName(g.sup) + ' : ' + e.message); }
  }
  busy.value = ''; keep();
  if (errs.length) err.value = 'Non transmis — ' + errs.join(' — ');
  if (done.length) { relOf.value = ''; tab.value = 'suivi'; det.value = d.orders[0] && d.orders[0].ref; ui.toast('Transmis : ' + done.join(' · ')); }
}
async function relance(o, sup) {
  await pos.ensureCatalog().catch(() => {});
  o.lines.filter((l) => l.served < l.qty).forEach((l) => {
    const p = pos.products.find((x) => x.ProductID === l.id) || { ProductID: l.id, ProductName: l.name, Barcode: l.ean };
    put(p, l.qty - l.served, 'Relance', sup);
    const x = lines.value.find((y) => y.id === l.id); if (x) { x.sup = sup; x.av = {}; }
  });
  relOf.value = o.ref; tab.value = 'cmd'; keep();
  ui.toast('Manquants de ' + o.ref + ' prêts à transmettre à ' + supName(sup) + '.');
}
/** Réception : saisie manuelle du BL préremplie (Achat - BL) avec les quantités servies et les prix du répartiteur. */
async function receive(o) {
  const prefill = { supplierId: o.sup, supplierName: o.supName || supName(o.sup), invoiceNo: o.ref, notes: 'Pharma ML ' + o.ref, lines: o.lines.filter((l) => l.served > 0 || l.wait).map((l) => ({ productId: l.id, name: l.name, qty: l.wait ? l.qty : l.served, rate: l.prix || 0 })) };
  try { sessionStorage.setItem('igs.blPrefill', JSON.stringify(prefill)); } catch (e) { ui.error(e); return; }
  await doc.commit((x) => { const y = x.orders.find((z) => z.ref === o.ref); if (y) y.status = 'Réceptionnée'; });
  ui.toast('Réception préparée : vérifiez les quantités, saisissez lots et péremptions, puis enregistrez l\'entrée en stock.');
  router.push({ path: '/purchasing', query: { tab: 'purchases' } });
}
async function saveSec(id) {
  const s = sec(id);
  try {
    srv.value = await java.put('/pharmaml/config/' + id, { pwd: s.pwd || null, key: s.key || null });
    msg.value = supName(id) + ' : accès enregistrés sur le serveur (chiffrés).';
    s.pwd = ''; s.key = '';
  } catch (e) { msg.value = supName(id) + ' : enregistrement impossible (' + e.message + ').'; }
}

onMounted(async () => {
  await Promise.all([doc.load(), api.get('/modules/suppliers').then((r) => { suppliers.value = r.rows || []; }).catch((e) => { err.value = e.message; }),
    java.get('/pharmaml/config').then((r) => { srv.value = r || {}; }).catch(() => {}), pos.ensureCatalog().catch(() => {})]);
  ensureCfg();
  defSup.value = (active.value[0] || {}).id || '';
  lines.value.forEach((l) => { if (!active.value.some((s) => s.id === l.sup)) l.sup = defSup.value; });
});
</script>

<style scoped>
.pmlKpi{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:10px;margin-bottom:14px}
@media(max-width:800px){.pmlKpi{grid-template-columns:repeat(2,minmax(0,1fr))}}
.pmlKpi div{background:var(--card);border:1px solid var(--line);border-radius:14px;padding:12px 14px}.pmlKpi b{display:block;font-size:22px;font-variant-numeric:tabular-nums}.pmlKpi small{color:var(--muted);font-size:12px}
.pmlAv{display:inline-flex;flex-direction:column;align-items:flex-start;gap:1px;font-size:12px;line-height:1.25;padding:4px 8px;border-radius:9px;border:1px solid var(--line);cursor:pointer;background:var(--card);min-width:92px;text-align:left}
.pmlAv.ok{background:#E8F5EC;border-color:#B9DFC6;color:#1D5E36}.pmlAv.part{background:#FFF5DB;border-color:#F0D98C;color:#7A5A00}.pmlAv.rupt,.pmlAv.inconnu{background:#FDECEA;border-color:#F3C2BC;color:#9E2B1F}
.pmlAv.sel{outline:2.5px solid #1B475D;outline-offset:1px}.pmlAv small{opacity:.85}
.pmlXml{white-space:pre;font:12px/1.5 ui-monospace,Consolas,monospace;background:#0F2530;color:#D7E8E0;border-radius:12px;padding:12px;max-height:340px;overflow:auto}
.pmlSup{border:1px solid var(--line);border-radius:14px;margin-bottom:12px;overflow:hidden;background:var(--card)}.pmlSup>header{display:flex;justify-content:space-between;align-items:center;gap:10px;padding:12px 14px;background:var(--card2);flex-wrap:wrap}
.pmlSup>div{padding:12px 14px}
.pmlSearch{position:relative}.pmlSearch ul{position:absolute;left:0;right:0;top:100%;z-index:20;list-style:none;margin:4px 0 0;padding:0;background:var(--card);border:1px solid var(--line2);border-radius:12px;box-shadow:0 10px 30px rgba(0,0,0,.12);max-height:280px;overflow:auto}
.pmlSearch li{padding:8px 12px;cursor:pointer;border-bottom:1px solid var(--line);font-size:13.5px}.pmlSearch li:hover{background:var(--hover)}
.pmlBadge{display:inline-grid;place-items:center;min-width:19px;height:19px;padding:0 5px;border-radius:99px;background:var(--lime);color:#0C1A20;font-size:11px;font-weight:800;margin-left:6px}
</style>
