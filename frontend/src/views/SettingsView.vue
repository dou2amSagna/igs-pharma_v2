<template>
  <PageHead :compact="!!section" title="Paramètres" sub="Identité de la pharmacie, règles de vente, impression et stock." />
  <div v-if="!s" class="skel" style="height:380px"></div>
  <template v-else>
    <div class="settGrid">
      <div v-if="sec('org')" class="card"><div class="cardHead"><h3><AppIcon name="box" :size="16" /> Identité de la pharmacie</h3></div><div class="cardBody">
        <div class="fGrid"><div class="field"><label>Nom de la pharmacie</label><input v-model="s.BusinessName" type="text"></div><div class="field"><label>Raison sociale</label><input v-model="s.LegalName" type="text" placeholder="Pharmacie du Plateau SARL"></div></div>
        <p class="fHint" style="margin:-4px 0 8px">Le titulaire corrige ici le nom et les coordonnées de la pharmacie. Le code pharmacie (connexion) se change seulement par l'équipe IGS.</p>
        <div class="field"><label>URL de l'image de connexion</label><input v-model="s.LoginImageURL" type="text"></div>
        <div class="fGrid"><div class="field"><label>NINEA</label><input v-model="s.TaxID" type="text"></div><div class="field"><label>RCCM</label><input v-model="s.RCCM" type="text"></div></div>
        <div class="fGrid"><div class="field"><label>Représentant légal (signe les contrats de travail)</label><input v-model="s.OwnerName" type="text" placeholder="Dr Aminata Diop, pharmacien titulaire"></div><div class="field"><label>Ville (« Fait à … »)</label><input v-model="s.City" type="text"></div></div>
        <div class="field"><label>Adresse</label><input v-model="s.Address" type="text"></div>
        <div class="fGrid"><div class="field"><label>Téléphone</label><input v-model="s.Phone" type="text"></div><div class="field"><label>E-mail</label><input v-model="s.Email" type="text"></div></div>
        <div class="field"><label>Site web</label><input v-model="s.Website" type="text"></div>
        <div class="fGrid">
          <div class="field"><label>Symbole monétaire</label><input v-model="s.CurrencySymbol" type="text"></div>
          <div class="field"><label>Position</label><select v-model="s.CurrencyPosition"><option value="after">Après (1 000 FCFA)</option><option value="before">Avant ($ 1,000)</option></select></div>
          <div class="field"><label>Décimales</label><select v-model="s.CurrencyDecimals"><option value="0">0 (FCFA)</option><option value="2">2</option></select></div>
          <div class="field"><label>Aperçu</label><input :value="money(12500, s)" readonly></div>
        </div>
        <div class="field"><label>Mois de début de l'exercice comptable</label><input v-model="s.FiscalYearStartMonth" type="number" min="1" max="12"><div class="fHint">Sert au résultat de l'exercice et à la TVA (janvier par défaut).</div></div>
      </div></div>

      <div v-if="sec('org')" class="card"><div class="cardHead"><h3><AppIcon name="info" :size="16" /> Aide et support</h3></div><div class="cardBody">
        <p class="fHint" style="margin-top:0">Contacts affichés dans le menu « Aide » de l'équipe.</p>
        <div class="field"><label>Aide et support : nom affiché</label><input v-model="s.SupportName" type="text" placeholder="Assistance IGS Pharma"></div>
        <div class="field"><label>WhatsApp de l'assistance (format international)</label><input v-model="s.SupportWhatsApp" type="tel" placeholder="221 77 000 00 00"></div>
        <div class="field"><label>Téléphone de l'assistance</label><input v-model="s.SupportPhone" type="tel"></div>
        <div class="field"><label>E-mail de l'assistance</label><input v-model="s.SupportEmail" type="email"></div>
        <div class="field"><label>Horaires de l'assistance</label><input v-model="s.SupportHours" type="text" placeholder="Lundi au samedi, 8 h - 20 h"></div>
      </div></div>

      <div v-if="sec('org') || sec('docs')" class="card"><div class="cardHead"><h3><AppIcon name="edit" :size="16" /> Logo, signature et cachet</h3></div><div class="cardBody">
        <p class="fHint" style="margin-top:0">Gardés sur le serveur : ils s'impriment sur les factures, proformas, lettres administratives, rapports et audits, depuis tous les postes. PNG à fond transparent conseillé (4 Mo au plus) ; photographiez la signature et le cachet sur une feuille blanche bien à plat. Une image de signature n'est pas une signature électronique : pour un contrat, signez à la main.</p>
        <div class="brandImgs">
          <div v-for="b in BRAND_IMGS" :key="b.k" class="brandImg">
            <b>{{ b.label }}</b><small>{{ b.hint }}</small>
            <div class="brandPrev"><img v-if="s[b.key]" :src="assetUrl(s[b.key])" :alt="b.label" :style="b.k === 'stamp' ? 'transform:rotate(-6deg)' : ''"><small v-else>Aucun</small></div>
            <div class="rowFlex" style="gap:5px;justify-content:center"><button type="button" class="btn secondary sm" @click="pickImg(b.k)"><AppIcon name="upload" :size="14" />{{ s[b.key] ? 'Remplacer' : 'Téléverser' }}</button><button v-if="s[b.key]" type="button" class="btn ghost sm" @click="dropImg(b)">Retirer</button></div>
          </div>
        </div>
        <input ref="imgEl" type="file" accept="image/png,image/jpeg,image/webp" style="display:none" @change="uploadImg">
        <div class="field"><label>Mention sous la signature</label><input v-model="s.SignatureLabel" type="text" placeholder="Le pharmacien titulaire"></div>
      </div></div>

      <div v-if="sec('security')" class="card"><div class="cardHead"><h3><AppIcon name="shield" :size="16" /> Accès du support</h3></div><div class="cardBody">
        <p class="fHint" style="margin-top:0">L'équipe d'assistance n'accède aux données de la pharmacie (migration, restauration, mots de passe) que si vous l'autorisez, pour la durée choisie. Chaque action est tracée.</p>
        <p v-if="sup"><b>{{ sup.allowed ? (sup.until === 'always' ? 'Autorisé sans limite de durée' : 'Autorisé jusqu\'au ' + sup.until.slice(8, 10) + '/' + sup.until.slice(5, 7) + ' à ' + sup.until.slice(11, 16)) : 'Non autorisé' }}</b></p>
        <div class="rowFlex" style="gap:6px;flex-wrap:wrap"><button v-for="o in [['1', '24 heures'], ['7', '7 jours'], ['30', '30 jours'], ['always', 'Sans limite']]" :key="o[0]" class="btn secondary sm" @click="setSupport(o[0])">{{ o[1] }}</button>
          <button v-if="sup && sup.allowed" class="btn ghost sm" style="color:var(--bad)" @click="setSupport('')">Retirer l'accès</button></div>
      </div></div>
      <div v-if="sec('cash')" class="card"><div class="cardHead"><h3><AppIcon name="clock" :size="16" /> Caisse</h3></div><div class="cardBody">
        <div class="field"><label>Signaler un écart de caisse au-delà de (FCFA)</label><input v-model="s.CashGapThreshold" type="number" min="0" placeholder="500"></div>
        <Toggle v-model="s.KeepCashInDrawer" label="Espèces gardées dans le tiroir après la clôture (rien ne part au coffre ; le propriétaire « reprend » quand il veut)" />
      </div></div>

      <div v-if="sec('cash')" class="card"><div class="cardHead"><h3><AppIcon name="wallet" :size="16" /> Règles de vente</h3></div><div class="cardBody">
        <Toggle v-model="s.TaxEnabled" label="Taxe activée" />
        <Toggle v-if="String(s.TaxEnabled).toUpperCase() === 'YES'" v-model="s.PricesIncludeTax" label="Prix toutes taxes comprises (TVA calculée à l'intérieur du prix)" />
        <div class="fGrid"><div class="field"><label>Nom de la taxe</label><input v-model="s.TaxName" type="text"></div><div class="field"><label>Taux par défaut %</label><input v-model="s.DefaultTaxRate" type="number" step="any" min="0"></div></div>
        <Toggle v-model="s.ServiceChargeEnabled" label="Frais de livraison sur le panier" />
        <Toggle v-model="s.AllowDiscount" label="Autoriser les remises" />
        <Toggle v-model="s.DiscountReasonRequired" label="Une remise demande un motif" />
        <Toggle v-model="s.CardPaymentEnabled" label="Paiement par carte bancaire (terminal à la caisse)" />
        <div class="field"><label>Modifier un prix à la caisse</label>
          <div class="fHint">Réservé aux utilisateurs qui ont le droit « Modifier les prix » (Administration &gt; Utilisateurs, rôles et droits). Le motif est obligatoire, le prix catalogue reste sur la facture, le propriétaire reçoit une notification et chaque prix modifié figure au tableau de bord et dans le rapport « Prix modifiés en caisse ».</div></div>
        <div class="field"><label>Remises à la caisse</label>
          <div class="fHint">Libres pour tous les vendeurs, sans plafond ni validation. Le propriétaire reçoit une notification (et un WhatsApp selon ses réglages) à chaque remise : montant, pourcentage, vendeur, client et motif.</div></div>
        <Toggle v-model="s.RxVerificationEnabled" label="Contrôle d'ordonnance (Rx) à l'encaissement" />
        <div class="field"><label>Alerte de péremption (jours)</label><input v-model="s.NearExpiryDays" type="number" min="1"></div>
        <div class="field"><label>Produit dormant : non vendu depuis (mois)</label><input v-model="s.DormantMonths" type="number" min="1" max="36">
          <div class="fHint">Produit en stock qui ne s'est pas vendu depuis cette durée (6 mois par défaut) : listé dans Alertes produits, le titulaire est prévenu ; commandé ou reçu, il est signalé « à retourner ».</div></div>
        <div class="field"><label>À retourner : péremption à la réception à moins de (mois)</label><input v-model="s.ReturnExpiryMonths" type="number" min="1" max="24">
          <div class="fHint">Un BL reçu avec un lot qui périme avant cette durée (6 mois par défaut) signale le produit « à retourner » au fournisseur : titulaire et équipe prévenus, pastille sur le produit.</div></div>
        <div class="field"><label>Type de vente par défaut</label><select v-model="s.DefaultOrderType"><option v-for="o in session.listOpts('Order Type', ['Vente directe'])" :key="o">{{ o }}</option></select></div>
        <div class="field"><label>Montant pour 1 point de fidélité (0 = désactivé)</label><input v-model="s.LoyaltyAmountPerPoint" type="number" min="0"></div>
      </div></div>

      <div v-if="sec('docs')" class="card"><div class="cardHead"><h3><AppIcon name="print" :size="16" /> Reçus & impression</h3></div><div class="cardBody">
        <div class="field"><label>Format du reçu</label><select v-model="s.ReceiptPaperSize"><option value="3 inch">80 mm (thermique)</option><option value="4 inch">100 mm</option><option value="A4">A4 (facture)</option></select></div>
        <div class="field"><label>Message de bas de reçu</label><input v-model="s.ReceiptFooterText" type="text"></div>
        <Toggle v-model="s.ShowTaxBreakup" label="Afficher le détail des taxes" />
        <Toggle v-model="s.AutoDispensingTicket" label="Créer un ticket de dispensation à chaque vente" />
        <div class="fGrid"><div class="field"><label>Préfixe facture</label><input v-model="s.BillPrefix" type="text"></div><div class="field"><label>Préfixe ticket</label><input v-model="s.KOTPrefix" type="text"></div></div>
        <div class="fGrid"><div class="field"><label>Préfixe session</label><input v-model="s.ShiftPrefix" type="text"></div><div class="field"><label>Préfixe commande</label><input v-model="s.OrderPrefix" type="text"></div></div>
        <button class="btn secondary sm" style="margin-top:6px" @click="testPrint"><AppIcon name="print" :size="13" />Imprimer un reçu de test</button>
      </div></div>

      <div v-if="sec('cash')" class="card"><div class="cardHead"><h3><AppIcon name="layers" :size="16" /> Stock</h3></div><div class="cardBody">
        <Toggle v-model="s.AllowNegativeStock" label="Autoriser le stock négatif (vente sous zéro)" />
        <div class="fHint">Activé : ce poste vend au-delà du stock sans demander. Sinon, la caisse demande « Vendre quand même ». Dans les deux cas le stock passe en négatif, se régularise à la saisie du BL, et la vente apparaît dans Gestion des stocks › Ventes hors stock.</div>
        <Toggle v-model="s.InventoryPhoneEnabled" label="Inventaire par téléphone (QR code)" />
        <div class="fGrid"><div class="field"><label>Seuil d'alerte des écarts d'inventaire</label><input v-model="s.InventoryAlertThreshold" type="number" min="1"></div>
          <div class="field"><label>Téléphones de comptage en même temps (0 = sans limite)</label><input v-model="s.InventoryMaxPhones" type="number" min="0"></div></div>
      </div></div>

      <div v-if="sec('cash')" class="card"><div class="cardHead"><h3><AppIcon name="users" :size="16" /> Clients et finances</h3></div><div class="cardBody">
        <Toggle v-model="s.CustomerCreditEnabled" label="Crédit client (vente mise sur le compte d'un patient)" />
        <Toggle v-model="s.StaffCreditEnabled" label="Crédit du personnel seulement (retenue sur salaire)" />
        <div class="fHint">Le crédit s'accorde ensuite client par client (fiche client → Compte → « Accorder un crédit »).</div>
        <div class="fHint">Les photos et pièces jointes sont stockées sur le serveur (dossier backend/data/uploads).</div>
      </div></div>

      <ReadingTypesCard v-if="sec('readings')" />

      <div v-if="sec('readings')" class="card"><div class="cardHead"><h3><AppIcon name="cart" :size="16" /> Commandes clients et gardes</h3></div><div class="cardBody">
        <Toggle v-model="s.CustomerOrderDepositRequired" label="Acompte obligatoire sur les commandes clients" />
        <div v-if="s.CustomerOrderDepositRequired === 'YES'" class="field"><label>Acompte minimum (% de la commande)</label><input v-model="s.CustomerOrderDepositMinPercent" type="number" min="0" max="100"></div>
        <div class="field"><label>Rappel des gardes (jours avant)</label><input v-model="s.DutyAlertDays" type="number" min="0" max="14" placeholder="2"></div>
        <div class="field"><label>Assistant IA (clé Claude, modèle)</label><router-link class="btn secondary sm" to="/procurement?tab=ai">Réglages IA</router-link></div>
      </div></div>

      <div v-if="sec('whatsapp')" class="card" style="grid-column:1/-1"><div class="cardHead"><h3><AppIcon name="whatsapp" :size="16" /> Résumé de clôture</h3></div><div class="cardBody">
        <div class="field"><label>WhatsApp / SMS du propriétaire (résumé à chaque clôture de caisse)</label><input v-model="s.CloseNotifyPhone" type="tel" placeholder="221 77 000 00 00"></div>
        <div class="fHint">Ce numéro reçoit le résumé de chaque clôture de caisse ; il peut aussi être ajouté aux destinataires des alertes ci-dessous.</div>
      </div></div>
      <WhatsAppSettingsCard v-if="canWa && sec('whatsapp')" style="grid-column:1/-1" />
      <WatchedProductsCard v-if="canWa && sec('whatsapp')" style="grid-column:1/-1" />
    </div>

    <ArchivePanel v-if="sec('security')" style="margin-top:16px" />

    <div v-if="section !== 'security'" style="margin-top:16px;display:flex;justify-content:flex-end">
      <button class="btn primary big" style="max-width:300px" @click="save"><AppIcon name="check" :size="16" />Enregistrer les paramètres</button>
    </div>
  </template>
</template>

<script setup>
import { ref, onMounted, h } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import ArchivePanel from '../components/ArchivePanel.vue';
import ReadingTypesCard from '../components/ReadingTypesCard.vue';
import WhatsAppSettingsCard from '../components/WhatsAppSettingsCard.vue';
import WatchedProductsCard from '../components/WatchedProductsCard.vue';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { money, todayStr, assetUrl, fileToBase64 } from '../utils/format.js';
import { printReceipt } from '../utils/print.js';

// Interrupteur OUI/NON (les réglages sont stockés en 'YES' / 'NO')
const Toggle = (props, { emit }) => h('label', { class: 'switch', style: 'margin:9px 0' }, [
  h('input', { type: 'checkbox', checked: String(props.modelValue).toUpperCase() === 'YES', onChange: (e) => emit('update:modelValue', e.target.checked ? 'YES' : 'NO') }),
  h('span', { class: 'tr' }), props.label
]);
Toggle.props = ['modelValue', 'label'];
Toggle.emits = ['update:modelValue'];

// section : partie affichée dans un onglet d'Administration (vide = page Paramètres complète)
const props = defineProps({ section: { type: String, default: '' } });
const sec = (k) => !props.section || props.section === k;
const session = useSession();
const canWa = (() => { const p = (session.permissions && session.permissions.javaPermissions) || []; return session.isAdmin || p.includes('settings:write'); })();
const pos = usePos();
const ui = useUi();
const s = ref(null);
// logo, signature et cachet : envoyés tout de suite au serveur (pas besoin d'« Enregistrer les paramètres »)
const BRAND_IMGS = [
  { k: 'logo', key: 'LogoImageURL', label: 'Logo', hint: 'En-tête des documents, reçus et bandeau' },
  { k: 'signature', key: 'SignatureImageURL', label: 'Signature', hint: 'Case « Signature et cachet »' },
  { k: 'stamp', key: 'StampImageURL', label: 'Cachet', hint: 'Posé sous la signature' }
];
const imgEl = ref(null);
let imgKind = '';
function pickImg(k) { imgKind = k; imgEl.value.value = ''; imgEl.value.click(); }
// photo du téléphone (souvent 3 à 8 Mo) : ramenée à 900 px, assez pour l'impression, légère dans les PDF envoyés
async function shrinkImage(f, max = 900) {
  const b = await fileToBase64(f);
  try {
    const img = await new Promise((ok, ko) => { const i = new Image(); i.onload = () => ok(i); i.onerror = ko; i.src = 'data:' + b.type + ';base64,' + b.base64; });
    const k = Math.min(1, max / Math.max(img.width, img.height));
    if (k === 1 && f.size < 600 * 1024) return b;
    const c = document.createElement('canvas');
    c.width = Math.round(img.width * k); c.height = Math.round(img.height * k);
    c.getContext('2d').drawImage(img, 0, 0, c.width, c.height);
    const type = b.type === 'image/jpeg' ? 'image/jpeg' : 'image/png';
    return { name: b.name.replace(/\.\w+$/, '') + (type === 'image/jpeg' ? '.jpg' : '.png'), type, base64: c.toDataURL(type, 0.9).split(',')[1] };
  } catch (e) { return b; }
}
function applyImages(data) {
  session.setSettings({ ...session.settings, ...data });
  BRAND_IMGS.forEach((b) => { s.value[b.key] = data[b.key] || ''; });
}
async function uploadImg(e) {
  const f = e.target.files[0];
  if (!f || !imgKind) return;
  if (f.size > 15 * 1024 * 1024) { ui.toast('Image de 15 Mo au plus.', true); return; }
  const b = await shrinkImage(f);
  if (b.base64.length * 0.75 > 4 * 1024 * 1024) { ui.toast('Image trop lourde (4 Mo au plus après réduction).', true); return; }
  const label = BRAND_IMGS.find((x) => x.k === imgKind).label;
  const r = await ui.run('Envoi : ' + label.toLowerCase() + '...', () => api.post('/settings/branding-image', { kind: imgKind, name: b.name, type: b.type, base64: b.base64 }));
  if (r) { applyImages(r.data); ui.toast(label + ' enregistré(e) pour tous les postes.'); }
}
async function dropImg(b) {
  if (!(await ui.confirm('Retirer : ' + b.label.toLowerCase(), 'Les prochains documents seront imprimés sans cette image.', 'Retirer', true))) return;
  const r = await ui.run('...', () => api.del('/settings/branding-image/' + b.k));
  if (r) { applyImages(r.data); ui.toast(b.label + ' retiré(e).'); }
}

const sup = ref(null);
async function setSupport(d) { const r = await ui.run('...', () => api.post('/support/access', { duration: d })); if (r) { sup.value = r.access; ui.toast(r.access.allowed ? 'Accès du support autorisé.' : 'Accès du support retiré.'); } }
onMounted(async () => { const r = await ui.run('Chargement...', () => api.get('/settings')); if (r) s.value = { ...r.data }; try { sup.value = (await api.get('/support/access')).access; } catch (e) { sup.value = null; } });

async function save() {
  const r = await ui.run('Enregistrement...', () => api.put('/settings', s.value));
  const saved = r && (r.settings || r.data);
  if (saved) { session.setSettings(saved); s.value = { ...saved }; pos.invalidate(); document.title = (saved.BusinessName || 'IGS Pharma') + ' | IGS Pharma'; ui.toast('Paramètres enregistrés.'); }
}
function testPrint() {
  printReceipt(
    { BillNo: 'TEST-0001', DateTime: todayStr() + ' ' + new Date().toTimeString().slice(0, 8), OrderType: 'Vente directe', CustomerName: 'Client de passage', Cashier: session.user.username, Subtotal: 4900, DiscountAmount: 0, TaxAmount: 0, ServiceCharge: 0, GrandTotal: 4900, PaidAmount: 5000, ChangeDue: 100, PaymentMode: 'Espèces', RxVerified: 'YES', PrescriptionRef: 'ORD-123' },
    [{ ProductName: 'Doliprane 1000 mg (8 cp)', Qty: 2, Price: 1200, TaxRate: 0, LineTotal: 2400, BatchNo: 'L2401' }, { ProductName: 'Amoxicilline 500 mg (12 gél.)', Qty: 1, Price: 2500, TaxRate: 0, LineTotal: 2500, BatchNo: 'L2403' }],
    s.value, s.value.ReceiptPaperSize
  );
}
</script>

<style scoped>
.brandImgs { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 10px; margin-bottom: 10px; }
.brandImg { display: grid; gap: 5px; justify-items: center; text-align: center; padding: 10px; border: 1px solid var(--line); border-radius: 12px; background: var(--softer); }
.brandImg small { color: var(--muted); font-size: 11px; }
.brandPrev { display: grid; place-items: center; width: 100%; height: 86px; background: #fff; border: 1px dashed var(--line2); border-radius: 9px; }
.brandPrev img { max-width: 92%; max-height: 76px; object-fit: contain; }
</style>
