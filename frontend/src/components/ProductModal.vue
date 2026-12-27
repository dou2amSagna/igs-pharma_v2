<template>
  <AppModal :title="(p.ProductID ? 'Modifier' : 'Nouveau') + ' produit'" icon="box" size="lg" :z-index="65" @close="$emit('close')">
    <div class="uplRow mb14">
      <AuthImage v-if="preview" class="imgPrev" :url="preview" />
      <div v-else class="imgPrev" style="display:flex;align-items:center;justify-content:center;opacity:.35"><AppIcon name="box" :size="34" /></div>
      <div style="flex:1">
        <div class="dropZone" style="padding:14px 18px" @click="fileEl.click()">
          <AppIcon :name="pending ? 'check' : 'upload'" :size="18" />
          {{ pending ? ' ' + pending.name + ' prête : envoi à l\'enregistrement' : ' Choisir une photo du produit' }}<br>
          <small>JPG / PNG / WEBP, 4 Mo maximum, stockée sur le serveur</small>
        </div>
        <input ref="fileEl" type="file" accept="image/*" style="display:none" @change="pickFile">
        <div class="field" style="margin-top:8px"><input v-model="f.ImageURL" type="text" placeholder="ou coller l'URL d'une image" @change="pending = null"></div>
      </div>
    </div>
    <p v-if="fromPurchase" class="fHint mb14">{{ pre.source === 'inventory' ? 'Fiche créée depuis l\'inventaire : le stock vient du comptage (boîtes, lot et péremption lus par le compteur).' : 'Fiche créée depuis le bon de livraison : le stock entrera avec le BL (lot, péremption et quantité de la ligne).' }}</p>
    <div v-if="!p.ProductID" class="refSearch"><label>Chercher dans le catalogue de référence (la fiche se remplit)</label>
      <input ref="refEl" v-model="refQ" type="search" placeholder="Nom, code ou code-barres… ex. amoxicilline" @input="searchRef" @focus="searchRef" @blur="hideRefSoon">
      <div v-if="refRows.length" class="refList"><button v-for="r in refRows" :key="r.Code" type="button" @mousedown.prevent @click="useRef(r)"><b>{{ r.Name }} {{ r.Dosage }}</b> <span>{{ r.Form }} · {{ r.Category }}{{ r.List ? ' · liste ' + r.List : '' }}{{ r.Price ? ' · ' + money(r.Price, session.settings) : '' }}</span></button></div></div>
    <div class="fGrid">
      <div class="field"><label>Nom du produit *</label><input v-model="f.ProductName" type="text"></div>
      <div class="field"><label>Catégorie</label><ComboBox v-model="f.Category" :options="catOptions" /></div>
      <div class="field"><label>DCI / composition</label><ComboBox v-model="f.DCI" :options="dciOptions" placeholder="ex. Paracétamol" /></div>
      <div class="field"><label>Type de produit</label>
        <select v-model="f.ProductType"><option v-for="o in session.listOpts('Product Type', ['Médicament', 'OTC', 'Complément', 'Matériel', 'Service', 'Autre'])" :key="o">{{ o }}</option></select></div>
      <div class="field"><label>Code produit</label><input v-model="f.ProductCode" type="text" placeholder="généré à partir du nom"></div>
      <div class="field"><label>Code-barres</label><input v-model="f.Barcode" type="text" placeholder="scanner ou saisir"></div>
      <!-- code de l'article chez chaque grossiste : bons de commande et rapprochement des bons de livraison -->
      <div class="field full"><label>Codes fournisseurs (CIP des grossistes)</label>
        <div v-if="supCodes.length" class="supGrid">
          <div v-for="s in supCodes" :key="s.SupplierID"><small>{{ s.Supplier }}</small>
            <input v-model="s.Code" type="text" maxlength="60" :placeholder="s.RefCode ? 'référentiel : ' + s.RefCode : 'code chez ce grossiste'"></div>
        </div>
        <div class="fHint">{{ supCodes.length ? 'Utilisés sur les bons de commande et pour reconnaître les bons de livraison du grossiste. Case vide : le code du référentiel (en gris) s\'il existe.' : 'Aucun fournisseur actif : ajoutez vos grossistes dans Achats, Fournisseurs.' }}</div></div>
      <div class="field"><label>Laboratoire / fabricant</label><input v-model="f.Brand" type="text"></div>
      <div class="field"><label>Conditionnement</label><input v-model="f.SizeVolume" type="text" placeholder="Boîte de 16 cp / 100 ml"></div>
      <div class="field"><label>Unité de vente</label><ComboBox v-model="f.Unit" :options="session.listOpts('Unit')" /></div>
      <div class="field"><label>Prix de vente *</label><input v-model.number="f.SellingPrice" type="number" step="any" min="0"><div v-if="Number(f.SellingPrice) === 0 && f.ProductType !== 'Service'" class="fHint" style="color:var(--danger)">0 = « Prix à fixer » : ni vendu ni commandé tant que le prix n'est pas fixé.</div></div>
      <div class="field"><label>Prix d'achat</label><input v-model.number="f.PurchasePrice" type="number" step="any" min="0"></div>
      <div class="field"><label>Taux de taxe %</label><ComboBox v-model="f.TaxRate" :options="session.listOpts('Tax Rate')" :placeholder="'Par défaut : ' + (session.settings.DefaultTaxRate || 0) + ' %'" /></div>
      <div class="field"><label>Suivi du stock ?</label><select v-model="f.StockTracking"><option value="YES">OUI</option><option value="NO">NON</option></select></div>
      <div class="field"><label>Produit suivi ?</label><select v-model="f.Watched" @change="watchTouched = true"><option value="YES">OUI</option><option value="NO">NON</option></select>
        <div class="fHint">Le titulaire est prévenu à chaque vente (oui par défaut au-delà de 5 000 F la boîte).</div></div>
      <div v-if="!fromPurchase" class="field"><label>{{ p.ProductID ? 'Stock actuel (via ajustement)' : 'Stock initial' }}</label>
        <input v-if="!p.ProductID" v-model.number="f.OpeningStock" type="number" step="any">
        <input v-else :value="stockLabel(p, p.CurrentStock)" type="text" readonly></div>
      <div class="field"><label>Seuil minimum (« Stock bas »)</label><input v-model.number="f.ReorderLevel" type="number" step="any"></div>
      <div class="field"><label>Stock maximum (« Surstock »)</label><input v-model.number="f.MaxStock" type="number" step="any" min="0" placeholder="facultatif"></div>
      <div class="field"><label>Unité d'achat</label><input v-model="f.PurchaseUnit" type="text" placeholder="Carton / Boîte"></div>
      <div class="field"><label>Facteur de conversion</label><input v-model.number="f.ConversionFactor" type="number" step="any" min="0"></div>
      <template v-if="!p.ProductID && !fromPurchase">
        <div class="field"><label>Péremption du stock initial</label><input v-model="f.ExpiryDate" type="date"></div>
      </template>
      <!-- péremption de chaque lot en stock, modifiable (date mal saisie au BL, lue sur les boîtes) : le premier lot est vendu d'abord -->
      <div v-else-if="p.ProductID" class="field full"><label>Péremption des lots en stock (jj / mm / aaaa)</label>
        <p v-if="lotRows === null" class="fHint">Chargement des lots...</p>
        <p v-else-if="!lotRows.length" class="fHint">Aucun lot en stock : la péremption se saisit à la réception du BL (ou par un mouvement d'entrée).</p>
        <div v-else class="lotExp">
          <div v-for="(l, i) in lotRows" :key="l.LotID" class="lotExpRow">
            <span>Lot <b>{{ l.LotNo || 'sans n°' }}</b> · {{ boxesLabel(p, l.SealedBoxes, l.LooseUnits) }}<small v-if="i === 0"> · vendu en premier</small></span>
            <DateField v-model="l.exp" v-model:incomplete="l.bad" />
            <small v-if="l.exp !== l.ExpiryDate" class="lotExpOld">avant : {{ l.ExpiryDate ? l.ExpiryDate.split('-').reverse().join('/') : 'sans date' }}</small>
          </div>
        </div>
      </div>
      <div class="field"><label>Liste (ordonnancier)</label><select v-model="f.DrugList"><option value="">Aucune</option><option value="I">Liste I</option><option value="II">Liste II</option><option value="Stupéfiant">Stupéfiant</option></select></div>
      <!-- vente au détail : la boîte se déconditionne automatiquement à la caisse -->
      <div class="field"><label>Vendu au détail ?</label><select v-model="retail"><option :value="false">NON (boîte entière seulement)</option><option :value="true">OUI (boîte ou détail)</option></select></div>
      <div v-if="retail" class="field full packEd">
        <label>Vente au détail : déconditionnement</label>
        <div class="packGrid">
          <div><small>Vendu par</small><ComboBox v-model="packs[0].name" :options="['plaquette', 'sachet', 'ampoule', 'flacon', 'tube', 'sachet-dose']" placeholder="plaquette, sachet..." /></div>
          <div><small>Quantité dans la boîte</small><input v-model.number="packs[0].per" type="number" min="2" step="1" placeholder="ex. 3"></div>
          <div><small>Prix de déconditionnement ({{ packs[0].name || 'unité' }})</small><input v-model.number="packs[0].price" type="number" min="1" step="any" :placeholder="autoPrice(0) ? 'suggéré ' + autoPrice(0) : 'prix'"></div>
        </div>
        <div class="fHint" style="margin-top:6px">{{ packText || 'Ex. boîte de 3 plaquettes à 1 200 F : vendu par « plaquette », 3 dans la boîte, 450 F la plaquette. Pas de vente au comprimé.' }}</div>
      </div>
      <div class="field"><label>Sur ordonnance (Rx) ?</label><select v-model="f.PrescriptionRequired"><option value="NO">NON</option><option value="YES">OUI</option></select></div>
      <div class="field"><label>Pris en charge (tiers payant) ?</label><select v-model="f.Reimbursable"><option value="YES">OUI</option><option value="NO">NON (parapharmacie, matériel...)</option></select></div>
      <div class="field"><label>Rayon / emplacement</label><ComboBox v-model="f.RackLocation" :options="zones" placeholder="A1, B2-03, FRIGO-1" /></div>
      <div class="field"><label>Statut</label><select v-model="f.Status"><option value="Active">Actif</option><option value="Inactive">Inactif</option></select></div>
      <div class="field full"><label>Notes</label><input v-model="f.Notes" type="text"></div>
    </div>
    <p class="fHint">Renseignez le <b>lot</b> et la <b>date de péremption</b> : les produits proches de la péremption sont signalés au tableau de bord, les produits périmés ne peuvent plus être vendus.
      Facteur de conversion = unités de vente par unité d'achat (ex. carton de 20 boîtes → 20).</p>
    <template #footer><button class="btn primary" :disabled="busy" @click="save"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>
</template>

<script setup>
import { ref, reactive, computed, onMounted, watch } from 'vue';
import AppModal from './AppModal.vue';
import AppIcon from './AppIcon.vue';
import AuthImage from './AuthImage.vue';
import { packLevels, NO_UNIT_SALE, stockLabel, boxesLabel } from '../utils/packaging.js';
import DateField from './DateField.vue';
import ComboBox from './ComboBox.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { fileToBase64, money } from '../utils/format.js';

// prefill : nouvelle fiche ouverte depuis un BL (Achats) { ProductName, Barcode, PurchasePrice, SellingPrice, supplierId,
// supplierCode, refQuery } ; le catalogue de référence est cherché tout de suite, pas de stock initial (il vient du BL).
// Depuis l'inventaire (produit inconnu) : { source: 'inventory', ProductName, Barcode, RackLocation, refQuery }, le stock vient du comptage.
const props = defineProps({ product: { type: Object, default: null }, prefill: { type: Object, default: null } });
const emit = defineEmits(['close', 'saved']);
const session = useSession();
const pos = usePos();
const ui = useUi();
const pre = (!props.product && props.prefill) || null;
const fromPurchase = !!pre;
const p = props.product || (pre ? { ProductName: pre.ProductName || '', Barcode: pre.Barcode || '', PurchasePrice: pre.PurchasePrice ?? '', SellingPrice: pre.SellingPrice ?? '', RackLocation: pre.RackLocation || '' } : {});
const busy = ref(false);
// produit suivi : oui par défaut au-delà de 5 000 F la boîte (nouvelle fiche), tant qu'il n'est pas choisi à la main
const WATCHED_MIN_PRICE = 5000;
const watchTouched = ref(false);
const fileEl = ref(null);
const pending = ref(null);

const f = reactive({
  ProductName: p.ProductName || '', Category: p.Category || '', SubCategory: p.SubCategory || '', DCI: p.DCI || '', ProductType: p.ProductType || 'Médicament',
  ProductCode: p.ProductCode || '', Barcode: p.Barcode || '', Brand: p.Brand || '', SizeVolume: p.SizeVolume || '', Unit: p.Unit || '',
  SellingPrice: p.SellingPrice ?? '', PurchasePrice: p.PurchasePrice ?? '', TaxRate: p.TaxRate === null || p.TaxRate === undefined ? '' : String(p.TaxRate),
  StockTracking: p.ProductID ? (p.StockTracking === 'YES' ? 'YES' : 'NO') : 'YES', // correction : suivi du stock activé par défaut
  Watched: p.ProductID ? (p.Watched === 'YES' ? 'YES' : 'NO') : (Number(p.SellingPrice) > WATCHED_MIN_PRICE ? 'YES' : 'NO'),
  OpeningStock: 0, ReorderLevel: p.ReorderLevel ?? 0, PurchaseUnit: p.PurchaseUnit || '', ConversionFactor: p.ConversionFactor || 1,
  BatchNo: p.BatchNo || '', ExpiryDate: p.ExpiryDate || '', PrescriptionRequired: p.PrescriptionRequired === 'YES' ? 'YES' : 'NO',
  DrugList: p.DrugList || '', MaxStock: p.MaxStock || '',
  RackLocation: p.RackLocation || '', Reimbursable: p.Reimbursable === 'NO' ? 'NO' : 'YES', ImageURL: p.ImageURL || '', Status: p.Status || 'Active', Notes: p.Notes || '',
  GlobalProductID: p.GlobalProductID || ''
});
/* codes article de chaque grossiste : ceux de la pharmacie, ceux du référentiel en indication */
const supCodes = ref([]);
let supLoaded = false;
async function loadSupCodes(globalProductId = '') {
  try {
    const rows = (await api.get('/products/supplier-codes', { productId: p.ProductID || '', globalProductId })).rows;
    const typed = Object.fromEntries(supCodes.value.map((s) => [s.SupplierID, s.Code]));
    supCodes.value = rows.map((s) => ({ ...s, Code: typed[s.SupplierID] !== undefined ? typed[s.SupplierID] : s.Code }));
    // code de l'article sur le BL : retenu pour ce fournisseur (prochains BL reconnus)
    const own = pre && pre.supplierId && pre.supplierCode ? supCodes.value.find((s) => s.SupplierID === pre.supplierId) : null;
    if (own && !String(own.Code || '').trim()) own.Code = pre.supplierCode;
    supLoaded = true;
  } catch (e) { supCodes.value = []; }
}
/* catalogue de référence commun (console) : remplit la fiche */
const refQ = ref(pre ? String(pre.refQuery ?? pre.ProductName ?? '') : ''), refRows = ref([]);
const refEl = ref(null);
let refT = null;
// liste fermée en quittant le champ (le délai laisse passer le clic sur une fiche)
function hideRefSoon() { setTimeout(() => { clearTimeout(refT); refRows.value = []; }, 200); }
function searchRef() { clearTimeout(refT); refT = setTimeout(async () => { if (refQ.value.trim().length < 2) { refRows.value = []; return; } try { refRows.value = (await api.get('/refcatalog', { q: refQ.value })).rows; } catch (e) { refRows.value = []; } }, 250); }
function useRef(r) {
  Object.assign(f, { ProductName: r.Dosage && !r.Name.includes(r.Dosage) ? `${r.Name} ${r.Dosage}` : r.Name, ProductCode: f.ProductCode || r.Code, Barcode: f.Barcode || r.Barcode, Category: r.Category || f.Category, Unit: r.Form || f.Unit, DCI: r.Dci || f.DCI, DrugList: r.List || f.DrugList, TaxRate: r.Tva !== null && r.Tva !== undefined ? String(r.Tva) : f.TaxRate });
  if (r.Price) f.SellingPrice = r.Price;
  if (r.List) f.PrescriptionRequired = 'YES';
  // fiche liée au référentiel : ses codes (grossistes, prix conseillés) restent disponibles pour la pharmacie
  if (r.GlobalProductID) { f.GlobalProductID = r.GlobalProductID; loadSupCodes(r.GlobalProductID); }
  refRows.value = []; refQ.value = '';
}
// DCI déjà connues du catalogue de la pharmacie (même écriture d'une fiche à l'autre : les équivalents s'appuient dessus)
const dciOptions = computed(() => [...new Set(pos.products.map((x) => String(x.DCI || '').trim()).filter(Boolean))].sort((a, b) => a.localeCompare(b, 'fr')).slice(0, 3000));
const catOptions = computed(() => [...new Set([...pos.categories.map((c) => c.CategoryName), ...session.listOpts('Product Category')])]);
const packs = ref(packLevels(p).map((l) => ({ name: l.name, per: l.per, price: l.price || '' })));
const retail = ref(packs.value.length > 0);
if (!packs.value.length) packs.value.push({ name: 'plaquette', per: '', price: '' });
const autoPrice = (i) => { let per = 1; for (let k = 0; k <= i; k++) per *= Number(packs.value[k].per) || 1; return Math.round((Number(f.SellingPrice) || 0) / per); };
const packText = computed(() => {
  const l = packs.value[0];
  const per = Number(l.per), price = Number(l.price), box = Number(f.SellingPrice) || 0;
  if (!String(l.name || '').trim() || !(per >= 2)) return '';
  const nm = (k) => l.name + (k > 1 && !/[sx]$/.test(l.name) ? 's' : '');
  let t = `Boîte = ${per} ${nm(per)} · vendue entière à ${money(box)} ou ${l.name} par ${l.name} à ${money(price || autoPrice(0))}.`;
  if (price > 0 && box > 0) { const diff = price * per - box; t += ` Boîte vendue au détail : ${money(price * per)} (${diff >= 0 ? '+' : ''}${money(diff)} par rapport à la boîte).`; }
  return t;
});
const zones = ref([]);
watch(() => f.SellingPrice, (v) => { if (!p.ProductID && !watchTouched.value) f.Watched = Number(v) > WATCHED_MIN_PRICE ? 'YES' : 'NO'; });
onMounted(async () => { loadSupCodes(); if (pre && refQ.value.trim() && refEl.value) refEl.value.focus(); try { zones.value = (await api.get('/zones')).rows.map((z) => z.Name); } catch (e) { zones.value = []; } });
const preview = computed(() => (pending.value ? pending.value.dataUrl : f.ImageURL));

async function pickFile(e) {
  const file = e.target.files[0];
  if (!file) return;
  if (file.size > 4 * 1024 * 1024) { ui.toast('L\'image doit faire moins de 4 Mo.', true); return; }
  pending.value = await fileToBase64(file);
}

// lots en stock d'un produit existant : péremption modifiable sur la fiche
const lotRows = ref(p.ProductID && !fromPurchase ? null : []);
async function loadLots() {
  if (!p.ProductID || fromPurchase) return;
  try {
    const r = await api.get('/products/' + encodeURIComponent(p.ProductID) + '/lots');
    lotRows.value = (r.lots || []).filter((l) => l.Deficit !== 'YES' && Number(l.Qty) > 0)
      .sort((a, b) => (a.ExpiryDate || '9999').localeCompare(b.ExpiryDate || '9999'))
      .map((l) => ({ ...l, exp: (l.ExpiryDate || '').slice(0, 10), bad: false }));
  } catch (e) { lotRows.value = []; }
}
loadLots();

async function save() {
  if (!f.ProductName.trim()) { ui.toast('Le nom du produit est obligatoire.', true); return; }
  if ((lotRows.value || []).some((l) => l.bad)) { ui.toast('Péremption d\'un lot incomplète : jour, mois et année.', true); return; }
  if (!(Number(f.SellingPrice) >= 0) || f.SellingPrice === '') { ui.toast('Le prix de vente doit être positif ou nul.', true); return; }
  busy.value = true;
  await ui.run('Enregistrement du produit...', async () => {
    const l0 = packs.value[0];
    if (retail.value && !String(l0.name || '').trim()) { ui.toast('Vente au détail : indiquez l\'unité de détail (plaquette, sachet...).', true); return; }
    if (retail.value && !(Number(l0.per) >= 2)) { ui.toast('Vente au détail : la quantité dans la boîte doit être d\'au moins 2.', true); return; }
    if (retail.value && !(Number(l0.price) > 0)) { ui.toast('Vente au détail : indiquez le prix de déconditionnement.', true); return; }
    const bad = retail.value && packs.value.slice(1).find((l) => (String(l.name || '').trim() || l.per) && !(String(l.name || '').trim() && Number(l.per) >= 2));
    if (bad) { ui.toast('Conditionnement : chaque niveau a un nom et une quantité d\'au moins 2.', true); return; }
    if (packs.value.some((l) => NO_UNIT_SALE.test(String(l.name || '')))) { ui.toast('Pas de vente au comprimé / à la gélule : utilisez plaquette ou sachet.', true); return; }
    const data = { ...f, ProductID: p.ProductID || '', Packaging: retail.value ? packs.value.filter((l) => String(l.name || '').trim()).map((l) => ({ name: String(l.name).trim(), per: Number(l.per), price: Number(l.price) || 0 })) : [] };
    // le lot et la péremption d'un produit existant viennent de ses lots (réceptions, inventaires)
    if (p.ProductID) { delete data.BatchNo; delete data.ExpiryDate; }
    delete data.SupplierCodes;
    if (supLoaded) data.SupplierCodes = supCodes.value.map((s) => ({ SupplierID: s.SupplierID, Code: String(s.Code || '').trim() }));
    const r = await api.post('/modules/products', data);
    // péremptions de lots corrigées sur la fiche (quantités inchangées, ancienne date gardée au journal)
    for (const l of (lotRows.value || []).filter((x) => x.exp && x.exp !== (x.ExpiryDate || '').slice(0, 10))) {
      try { await api.put('/stock/lots/' + encodeURIComponent(l.LotID) + '/expiry', { expiryDate: l.exp, reason: 'Correction depuis la fiche produit' }); }
      catch (e) { ui.toast('Péremption du lot ' + (l.LotNo || 'sans n°') + ' non enregistrée : ' + e.message, true); }
    }
    if (pending.value) {
      try { await api.post('/products/' + encodeURIComponent(r.id) + '/image', { name: pending.value.name, type: pending.value.type, base64: pending.value.base64 }); }
      catch (e) { ui.toast('Produit enregistré mais l\'envoi de l\'image a échoué : ' + e.message, true); }
    }
    pos.invalidate();
    if (r.warning) ui.toast(r.warning, true);
    else ui.toast(`Produit « ${(r.product && r.product.ProductName) || f.ProductName.trim()} » ${r.mode === 'created' ? 'créé' : 'modifié'}.`);
    emit('saved', r);
  });
  busy.value = false;
}
</script>

<style scoped>
.lotExp { display: flex; flex-direction: column; gap: 6px; }
.lotExpRow { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.lotExpRow > span { flex: 1; min-width: 180px; font-size: 13px; }
.lotExpRow small { color: var(--muted); }
.lotExpOld { color: var(--warnc) !important; }
.refSearch { margin-bottom: 12px; position: relative; } .refSearch label { font-size: 12px; font-weight: 700; color: var(--muted); display: block; margin-bottom: 4px; }
.refList { position: absolute; left: 0; right: 0; z-index: 5; background: var(--card); border: 1px solid var(--line); border-radius: 10px; box-shadow: var(--shadow); max-height: 260px; overflow: auto; }
.refList button { display: block; width: 100%; text-align: left; padding: 8px 12px; border: 0; border-bottom: 1px solid var(--line); background: none; cursor: pointer; color: inherit; } .refList button:hover { background: var(--soft); } .refList span { color: var(--muted); font-size: 12px; }
.packGrid { display: grid; grid-template-columns: 1.3fr 1fr 1.2fr; gap: 8px; }
.supGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(170px, 1fr)); gap: 8px; }
.supGrid small { display: block; font-size: 11px; color: var(--muted); margin-bottom: 3px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.packGrid small { display: block; font-size: 11px; color: var(--muted); margin-bottom: 3px; }
@media (max-width: 640px) { .packGrid { grid-template-columns: 1fr; } }
.packLine { display: grid; grid-template-columns: 24px 1.4fr 1fr 1.2fr auto; gap: 6px; align-items: center; margin-bottom: 6px; }
.lvl { width: 22px; height: 22px; border-radius: 50%; background: var(--brand); color: #fff; font-size: 11px; font-weight: 800; display: flex; align-items: center; justify-content: center; }
</style>
