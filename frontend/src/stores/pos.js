// État de la caisse : catalogue, panier, commandes en attente, session de caisse ouverte.
import { unitInfo } from '../utils/packaging.js';
import { defineStore } from 'pinia';
import { api } from '../api.js';
import { useSession } from './session.js';
import { useUi } from './ui.js';
import { useOffline } from './offline.js';
import { computeTotals } from '../utils/calc.js';
import { num, yes, fmtNum, daysUntil, COUNTER_ORDER_TYPE } from '../utils/format.js';

const emptyCart = () => ({
  cart: [], discountType: 'Percent', discountValue: 0, serviceCharge: 0, tip: 0, notes: '',
  sourceOrderId: '', customerId: '', customerName: 'Client de passage', customerMobile: '', tableNumber: '',
  // tiers payant (IPM / assurance / mutuelle)
  insurerId: '', coverageRate: 0, memberNo: '', coverageRef: '',
  // montant remis par le patient (affiché dans le panier avant la validation)
  received: '',
  // remise (motif), ordonnancier, proforma / commande client d'origine
  discountReason: '', patientName: '', patientAddress: '', prescriberId: '', prescriberName: '', rxDate: '', quoteId: '', custOrderId: '',
  // commande de la boutique en ligne encaissée : id (rattachée à la vente), numéro BTQ-…, mode de paiement choisi par le client
  shopOrder: '', shopOrderNo: '', shopPay: '',
  // validations d'un responsable (PIN) pour cette vente, ex. vente à crédit au-delà du crédit accordé : { 'credit:manage': { token, by } }
  approvals: {}
});
const lineKey = (productId, unit) => productId + '|' + (unit || 'box');
/** Promotion de la ligne (prix normal barré, % de remise) : prix normal ramené au conditionnement vendu. */
const promoOf = (p, pk) => (p && p.Promo ? { ...p.Promo, base: pk && pk.perBox > 1 ? Math.round(p.Promo.base / pk.perBox) : p.Promo.base } : null);

export const usePos = defineStore('pos', {
  state: () => ({
    loaded: false, products: [], categories: [], tables: [], customers: [], insurers: [], prescribers: [], countingLots: {}, heldOrders: [], openShift: null, refreshedAt: '',
    category: 'Tous', search: '', orderType: '', mobileCartOpen: false,
    ...emptyCart()
  }),
  getters: {
    totals(st) { return computeTotals(st.cart, useSession().settings, st); },
    insurer: (st) => st.insurers.find((i) => i.InsurerID === st.insurerId) || null,
    /** Monnaie à rendre sur le montant remis (null si rien saisi). */
    change(st) { if (st.received === '' || st.received === null) return null; return Math.round((num(st.received) - this.totals.patientShare) * 100) / 100; },
    /** Droit « Modifier les prix » (price:write) : prix modifié sans validation, et mise à jour de la fiche article. */
    hasPricePerm() {
      const p = useSession().permissions || {};
      // droit effectif du serveur (le profil titulaire l'a par défaut) : le crayon n'apparaît que si l'encaissement l'acceptera
      return (p.javaPermissions || []).includes('price:write');
    },
    /** Modifier un prix à la caisse : réservé au droit « Modifier les prix » (le serveur prévient le propriétaire). */
    canEditPrice() { return this.hasPricePerm; },
    /** Lignes dont le prix a été modifié (bandeau du panier). */
    editedLines: (st) => st.cart.filter((c) => c.priceEdited),
    /** Index des articles par identifiant, refait quand la liste change (chargement, ajout). */
    productMap: (st) => new Map(st.products.map((p) => [String(p.ProductID), p])),
    heldCount: (st) => st.heldOrders.filter((o) => ['Held', 'Open'].includes(o.Status)).length,
    /** Caisse en cours ouverte par la personne connectée (sinon par un collègue : elle y vend aussi, à son nom). */
    shiftMine: (st) => !!st.openShift && st.openShift.CashierID === (useSession().user || {}).id,
    /** Clôture : la personne qui a ouvert la caisse, ou le titulaire (droit « Valider les caisses »). */
    canCloseShift() {
      const se = useSession();
      return !!this.openShift && se.canWrite('shifts') && (this.shiftMine || se.isAdmin || ((se.permissions || {}).javaPermissions || []).includes('cash:validate'));
    },
    needsCounter: (st) => st.orderType === COUNTER_ORDER_TYPE,
    /** Boîtes du panier par produit (une vente au détail compte une fraction de boîte). */
    qtyInCart: (st) => { const m = {}; st.cart.forEach((c) => { m[c.productId] = (m[c.productId] || 0) + c.stockQty; }); return m; },
    /** Médicaments sur liste I, II ou stupéfiant : l'ordonnance va à l'ordonnancier. */
    listedLines: (st) => st.cart.filter((c) => ['I', 'II', 'Stupéfiant'].includes(c.drugList))
  },
  actions: {
    async load(force = false) {
      if (this.loaded && !force) return;
      // rechargement demandé : catalogue relu sur le serveur (sinon la copie de moins de 30 s suffit)
      const r = await api.get('/pos/bootstrap', force ? { fresh: 1 } : undefined);
      const session = useSession();
      Object.assign(this, { products: r.products, categories: r.categories, tables: r.tables, customers: r.customers, insurers: r.insurers || [], prescribers: r.prescribers || [], countingLots: r.countingLots || {}, heldOrders: r.heldOrders, openShift: r.openShift, refreshedAt: r.refreshedAt });
      if (r.lists && Object.keys(r.lists).length) { session.lists = r.lists; session.listsLoaded = true; }
      if (r.settings) session.setSettings(r.settings);
      if (!this.orderType) this.orderType = session.settings.DefaultOrderType || 'Vente directe';
      this.loaded = true;
    },
    invalidate() { this.loaded = false; },
    /** Ce que les autres postes changent : comptoirs, paniers en attente, caisse en cours (sans relire le catalogue). */
    async refreshLive() {
      if (!this.loaded || !useOffline().online) return;
      const [t, h, s] = await Promise.all([api.get('/tables/board'), api.get('/modules/orders'), api.get('/shifts/current')]);
      // le n° de comptoir d'un panier en attente vient du tableau des comptoirs
      const at = Object.fromEntries(t.rows.filter((x) => x.OpenOrder).map((x) => [x.OpenOrder.OrderID, x.TableNumber]));
      Object.assign(this, { tables: t.rows, heldOrders: h.rows.map((o) => ({ ...o, TableNumber: at[o.OrderID] || '' })), openShift: s.shift });
    },
    /* ---------- comptoirs : un client par comptoir, plusieurs servis en parallèle ---------- */
    /** Panier affiché enregistré sur son comptoir (ou « En attente » sans comptoir), puis vidé de l'écran. */
    async parkCart() {
      if (this.cart.length) {
        // le lien avec la commande d'origine ne survit pas à une mise en attente
        if (this.custOrderId || this.shopOrder) throw new Error('Terminez d\'abord l\'encaissement de la commande ' + (this.custOrderId || this.shopOrderNo) + ', ou annulez-la, avant de changer de client.');
        if (this.insurerId && !String(this.memberNo || '').trim()) throw new Error('Tiers payant : saisissez le matricule du patient (ou retirez l\'organisme) avant de changer de client.');
        if (this.needsCounter && this.tableNumber) {
          await this.refreshLive();
          const c = this.tables.find((x) => x.TableNumber === this.tableNumber);
          if (c && c.OpenOrder && c.OpenOrder.OrderID !== this.sourceOrderId) {
            throw new Error('Le comptoir ' + this.tableNumber + ' vient d\'être pris' + (c.OpenOrder.CreatedBy ? ' par ' + c.OpenOrder.CreatedBy : '') + ' : placez ce panier sur un autre comptoir libre.');
          }
        }
        const r = await api.post('/orders/hold', this.payload({ sendKot: false, orderId: this.sourceOrderId }));
        this.heldOrders = r.heldOrders;
      }
      this.resetCart();
    },
    defaultType() {
      const t = useSession().settings.DefaultOrderType;
      return t && t !== COUNTER_ORDER_TYPE ? t : 'Vente directe';
    },
    /** Retour à la vente directe : le panier du comptoir y reste. */
    async goDirect() {
      await this.parkCart();
      this.orderType = this.defaultType();
      await this.refreshLive();
    },
    /**
     * Passe à un comptoir. Libre : un panier sans comptoir y est placé, sinon nouveau client. Occupé : son panier est
     * repris. Le panier du comptoir quitté y est enregistré.
     */
    async goCounter(number) {
      await this.refreshLive();
      const open = (this.tables.find((x) => x.TableNumber === number) || {}).OpenOrder;
      const moving = this.cart.length && !this.tableNumber && !open;
      if (!moving) await this.parkCart();
      if (open) await this.resume(open.OrderID);
      this.orderType = COUNTER_ORDER_TYPE;
      this.tableNumber = number;
      await this.refreshLive();
    },
    /** Catalogue pour les pages stock/achats, y compris pour les rôles sans accès caisse. */
    async ensureCatalog(force = false) {
      if (useSession().has('pos')) return this.load(force);
      // invalidate() (BL, inventaire validés…) : rechargé au prochain appel, sinon le stock affiché resterait l'ancien
      if (this.products.length && this.loaded && !force) return;
      const [p, c] = await Promise.all([api.get('/modules/products', force ? { fresh: 1 } : undefined), api.get('/modules/categories')]);
      this.products = p.rows.filter((x) => x.Status === 'Active');
      this.categories = c.rows.filter((x) => x.Status === 'Active');
      this.loaded = true;
    },
    /** Accès direct par identifiant (le catalogue compte des milliers d'articles : pas de parcours de la liste). */
    product(id) { return this.productMap.get(String(id)); },

    /* ---------- panier (côté navigateur jusqu'au paiement) ---------- */
    /** unit = 'box' (boîte) ou un niveau de conditionnement : 'L1' (plaquette), 'L2' (comprimé)... ; 'unit' = le plus petit. */
    async addToCart(productId, unit = 'box') {
      const ui = useUi();
      const s = useSession().settings;
      const p = this.product(productId);
      if (!p) return;
      const pk = unitInfo(p, unit) || unitInfo(p, 'box');
      const retail = pk.key !== 'box';
      const u = pk.key;
      const step = 1 / pk.perBox;
      const free = (p.ProductType === 'Service' || p.ProductType === 'Prestation') && num(p.SellingPrice) === 0;
      if (!free && num(p.SellingPrice) <= 0) { ui.toast(`${p.ProductName} : prix à fixer. Le propriétaire doit fixer son prix avant la vente.`, true); return; }
      if (yes(p.UnitSetupRequired)) { ui.toast(`${p.ProductName} : nombre d'unités par boîte à configurer sur la fiche article (Produits), puis enregistrer, avant de le vendre.`, true); return; }
      const d = daysUntil(p.ExpiryDate);
      if (d !== null && d < 0) { ui.toast(`${p.ProductName} est PÉRIMÉ (${p.ExpiryDate}) : vente impossible.`, true); return; }
      const key = lineKey(p.ProductID, u);
      const line = this.cart.find((c) => c.key === key);
      let outOfStock = line ? line.outOfStock : false;
      const inCart = this.qtyInCart[p.ProductID] || 0;
      if (yes(p.StockTracking) && !yes(s.AllowNegativeStock) && !outOfStock && inCart + step > num(p.CurrentStock) + 0.00001) {
        // plus que le stock du logiciel : souvent une livraison rangée avant sa réception
        const zero = num(p.CurrentStock) <= 0;
        const ch = await ui.ask({ title: zero ? 'Stock soldé à 0' : 'Plus que le stock', icon: 'alert', message: `${zero ? `Stock du logiciel <b>soldé à 0</b> pour <b>${p.ProductName}</b>.` : `Le logiciel indique <b>${fmtNum(p.CurrentStock)}</b> en stock pour <b>${p.ProductName}</b>.`} Une livraison n'a peut-être pas encore été réceptionnée.<br><br>« Vendre quand même » : la vente est enregistrée normalement, sans code PIN, le stock de l'article passe en <b>négatif</b> (régularisé à la saisie du BL) et le titulaire est prévenu. Il la retrouve dans Gestion des stocks › Ventes hors stock.`,
          buttons: [{ label: 'Annuler', value: null, cls: 'secondary' }, { label: 'Vendre quand même', value: 'sell', cls: 'primary' }] });
        if (ch !== 'sell') return;
        outOfStock = true;
      }
      const cl = this.countingLots[p.ProductID];
      if (cl) ui.toast(`⚠ Produit en cours d'inventaire · prévenez ${cl.counter}.`, true);
      if (line) { line.qty += 1; line.stockQty = Math.round(line.qty * step * 1000000) / 1000000; line.outOfStock = outOfStock; return; }
      let price = pk.price;
      if ((p.ProductType === 'Service' || p.ProductType === 'Prestation') && price === 0) {
        const v = await ui.prompt('Prix libre', 'Prix pour ' + p.ProductName, '', { type: 'number', required: true });
        if (v === null) return;
        price = num(v);
        if (!(price >= 0)) { ui.toast('Prix invalide.', true); return; }
      }
      this.cart.push({ key, unit: u, unitName: retail ? pk.name : '', step, stockQty: step, outOfStock, drugList: p.DrugList || '',
        productId: p.ProductID, name: p.ProductName, category: p.Category, productType: p.ProductType, prescriptionRequired: p.PrescriptionRequired, price, listPrice: price, priceEdited: false, reimbursable: p.Reimbursable !== 'NO', qty: 1, taxRate: p.TaxRate, itemDiscount: 0, notes: '',
        promo: promoOf(p, pk) });
    },
    setQty(key, delta) {
      const i = this.cart.findIndex((c) => c.key === key);
      if (i === -1) return;
      const c = this.cart[i];
      const p = this.product(c.productId);
      const nq = c.qty + delta;
      if (nq <= 0) { this.cart.splice(i, 1); return; }
      const others = (this.qtyInCart[c.productId] || 0) - c.stockQty;
      if (delta > 0 && !c.outOfStock && p && yes(p.StockTracking) && !yes(useSession().settings.AllowNegativeStock) && others + nq * c.step > num(p.CurrentStock) + 0.00001) { useUi().toast(`Seulement ${fmtNum(p.CurrentStock)} en stock.`, true); return; }
      c.qty = nq;
      c.stockQty = Math.round(nq * c.step * 1000000) / 1000000;
      if (num(c.itemDiscount) > c.qty * c.price) c.itemDiscount = c.qty * c.price;
    },
    /** « Vendre quand même » confirmé à l'encaissement : les lignes de l'article peuvent dépasser le stock du logiciel. */
    markOutOfStock(productId) {
      this.cart.filter((c) => String(c.productId) === String(productId)).forEach((c) => { c.outOfStock = true; });
    },
    /** Tiers payant : choisit l'assureur et reprend le taux du client (ou le taux par défaut de l'assureur). */
    setInsurer(id, customer) {
      const ins = this.insurers.find((i) => i.InsurerID === id);
      this.insurerId = ins ? ins.InsurerID : '';
      if (!ins) { this.coverageRate = 0; this.memberNo = ''; this.coverageRef = ''; return; }
      const c = customer || this.customers.find((x) => x.CustomerID === this.customerId);
      this.coverageRate = c && c.InsurerID === ins.InsurerID && c.Coverage !== null && c.Coverage !== undefined && c.Coverage !== '' ? num(c.Coverage) : num(ins.DefaultCoverage);
      this.memberNo = c && c.InsurerID === ins.InsurerID ? c.MemberNo || '' : this.memberNo;
    },
    /** Client choisi : s'il est affilié, son assureur, son taux et son matricule sont repris automatiquement. */
    pickCustomer(c) {
      this.customerId = c ? c.CustomerID : '';
      this.customerName = c ? c.CustomerName : 'Client de passage';
      this.customerMobile = c ? c.Mobile || '' : '';
      if (c && c.InsurerID) this.setInsurer(c.InsurerID, c);
      else if (!c) this.setInsurer('');
    },
    /** Prix modifié à la caisse (contrôlé aussi par le serveur). */
    setPrice(key, price, note) {
      const c = this.cart.find((x) => x.key === key);
      if (!c) return;
      c.price = Math.max(0, num(price));
      c.priceEdited = Math.abs(c.price - num(c.listPrice)) > 0.001;
      c.priceNote = c.priceEdited ? String(note ?? c.priceNote ?? '').trim().slice(0, 200) : '';
      if (num(c.itemDiscount) > c.qty * c.price) c.itemDiscount = c.qty * c.price;
    },
    /**
     * Prix recalculés par le serveur (mêmes lignes, même ordre que le panier envoyé) : le panier les reprend.
     * Renvoie les lignes dont le prix a changé : [{ name, from, to }].
     */
    applyServerPrices(lines) {
      const changed = [];
      if (!Array.isArray(lines) || lines.length !== this.cart.length) return changed;
      this.cart.forEach((c, i) => {
        const l = lines[i];
        if (String(l.productId) !== String(c.productId)) return;
        const price = num(l.unitPrice);
        if (Math.abs(price - num(c.price)) < 0.001) return;
        changed.push({ name: c.name, from: c.price, to: price });
        c.price = price;
        // listPrice du serveur : rempli seulement si le prix a été modifié à la caisse
        c.priceEdited = l.listPrice !== null && l.listPrice !== undefined;
        c.listPrice = c.priceEdited ? num(l.listPrice) : price;
        if (!c.priceEdited) c.priceNote = '';
        const base = num(l.promoBasePrice);
        c.promo = l.promotionId && base > price ? { name: 'Promotion', ...(c.promo || {}), id: l.promotionId, base, pct: Math.round((1 - price / base) * 100) } : null;
      });
      return changed;
    },
    /** Rétablit le prix catalogue d'une ligne. */
    resetPrice(key) {
      const c = this.cart.find((x) => x.key === key);
      if (c) this.setPrice(key, c.listPrice, '');
    },
    /** Nouveau prix enregistré sur la fiche article depuis la caisse : catalogue local et lignes du panier à jour. */
    applyCatalogPrice(productId, unit, price) {
      const p = this.product(productId);
      if (p) {
        if (!unit || unit === 'box') p.SellingPrice = price;
        else p.UnitPrice = price;
      }
      this.cart.filter((c) => c.productId === productId && (c.unit || 'box') === (unit || 'box')).forEach((c) => {
        c.listPrice = price;
        this.setPrice(c.key, price, '');
      });
    },
    /** Validation d'un responsable obtenue (remise au-delà du plafond...) : jeton court, redemandé à l'encaissement s'il a expiré. */
    setApproval(permission, token, by) { this.approvals = { ...this.approvals, [permission]: { token, by } }; },
    /** Change le conditionnement d'une ligne (boîte entière ↔ plaquette / sachet / comprimé) en gardant la quantité saisie. */
    setUnit(key, unit) {
      const c = this.cart.find((x) => x.key === key);
      if (!c || (c.unit || 'box') === unit) return;
      const p = this.product(c.productId);
      const pk = p && unitInfo(p, unit);
      if (!pk) return;
      const step = 1 / pk.perBox;
      const nk = lineKey(c.productId, pk.key);
      const twin = this.cart.find((x) => x.key === nk);
      const qty = c.qty + (twin ? twin.qty : 0);
      const others = (this.qtyInCart[c.productId] || 0) - c.stockQty - (twin ? twin.stockQty : 0);
      if (!c.outOfStock && yes(p.StockTracking) && !yes(useSession().settings.AllowNegativeStock) && others + qty * step > num(p.CurrentStock) + 0.00001) {
        useUi().toast(`Seulement ${fmtNum(p.CurrentStock)} boîte(s) en stock.`, true); return;
      }
      if (twin) this.cart.splice(this.cart.indexOf(twin), 1);
      Object.assign(c, { key: nk, unit: pk.key, unitName: pk.key !== 'box' ? pk.name : '', step, qty, stockQty: Math.round(qty * step * 1000000) / 1000000, price: pk.price, listPrice: pk.price, priceEdited: false, itemDiscount: 0 });
    },
    removeLine(key) { this.cart = this.cart.filter((c) => c.key !== key); },
    /** Lignes venues d'une proforma, d'une commande client ou d'une commande en attente. */
    linesFrom(items) {
      return items.map((it) => {
        const p = this.product(it.productId || it.ProductID) || {};
        const ui = unitInfo(p, it.unit || it.SaleUnit) || unitInfo(p, 'box');
        const unit = ui.key;
        const step = 1 / ui.perBox;
        const qty = num(it.qty ?? it.Qty);
        const price = num(it.price ?? it.Price);
        const listPrice = ui.price || price;
        return { key: lineKey(p.ProductID || it.productId || it.ProductID, unit), unit, unitName: unit !== 'box' ? ui.name : '', step, stockQty: Math.round(qty * step * 1000000) / 1000000, outOfStock: (it.OutOfStock || '') === 'YES', drugList: p.DrugList || '',
          productId: p.ProductID || it.productId || it.ProductID, name: p.ProductName || it.name || it.ProductName, category: p.Category, productType: p.ProductType, prescriptionRequired: p.PrescriptionRequired || 'NO',
          qty, price, listPrice, priceEdited: it.PriceEdited === 'YES' || Math.abs(price - listPrice) > 0.001, priceNote: it.PriceNote || it.priceNote || '', reimbursable: p.Reimbursable !== 'NO', itemDiscount: num(it.itemDiscount ?? it.ItemDiscount), taxRate: p.TaxRate, notes: it.Notes || '',
          promo: Math.abs(price - listPrice) > 0.001 ? null : promoOf(p, ui) };
      });
    },
    /** Proforma → panier (le devis est marqué « Transformée » à l'encaissement). */
    loadQuote(q) {
      this.resetCart();
      this.cart = this.linesFrom(q.items);
      Object.assign(this, { quoteId: q.QuoteID, customerId: q.CustomerID || '', customerName: q.CustomerName || 'Client de passage', customerMobile: q.Mobile || '' });
      if (q.InsurerID) this.setInsurer(q.InsurerID);
    },
    /** Commande client disponible → panier ; son paiement déduit l'acompte (« Avoir client ») et clôt la commande. */
    loadCustomerOrder(o) {
      this.resetCart();
      this.cart = this.linesFrom(o.items);
      const c = this.customers.find((x) => x.CustomerID === o.CustomerID);
      this.pickCustomer(c || { CustomerID: o.CustomerID, CustomerName: o.CustomerName, Mobile: o.Mobile });
      this.custOrderId = o.CustOrderID;
    },
    /**
     * Commande de la boutique en ligne → panier : prix catalogue et prix de la boutique en remise de ligne, frais de
     * livraison sur l'article de service « Frais de livraison » (prix libre), client et mode de paiement du client.
     */
    loadShopOrder(r) {
      const o = r.order;
      this.resetCart();
      this.cart = this.linesFrom(r.lines.map((l) => ({ productId: l.productId, name: l.name, qty: l.qty, price: l.price, itemDiscount: l.itemDiscount })));
      if (r.fee) {
        const f = r.fee;
        this.cart.push({ key: lineKey(f.productId, 'box'), unit: 'box', unitName: '', step: 1, stockQty: 1, outOfStock: false, drugList: '', productId: f.productId, name: f.name, category: '', productType: 'Service',
          prescriptionRequired: 'NO', qty: 1, price: num(f.price), listPrice: num(f.price), priceEdited: false, freePrice: true, priceNote: '', reimbursable: false, itemDiscount: 0, taxRate: 0, notes: '' });
      }
      const promo = this.cart.some((c) => num(c.itemDiscount) > 0);
      Object.assign(this, { customerName: o.name, customerMobile: o.phone, shopOrder: o.uuid, shopOrderNo: o.id,
        shopPay: /Wave/.test(o.pay) ? 'Wave' : /Orange/.test(o.pay) ? 'Orange Money' : 'Espèces',
        discountReason: promo ? 'Prix promo de la boutique en ligne' : '', notes: 'Boutique en ligne ' + o.id });
    },
    resetCart() { Object.assign(this, emptyCart()); },
    payload(extra = {}) {
      return {
        items: this.cart.map((c) => ({ productId: c.productId, unit: c.unit, qty: c.qty, price: c.price, itemDiscount: c.itemDiscount, notes: c.notes, priceEdited: !!c.priceEdited, freePrice: !!c.freePrice, priceNote: c.priceNote || '', outOfStock: !!c.outOfStock || yes(useSession().settings.AllowNegativeStock) })),
        approvals: Object.fromEntries(Object.entries(this.approvals || {}).map(([k, v]) => [k, v.token])),
        discountReason: this.discountReason, quoteId: this.quoteId, custOrderId: this.custOrderId, shopOrder: this.shopOrder,
        patientName: this.patientName, patientAddress: this.patientAddress, prescriberId: this.prescriberId, prescriberName: this.prescriberName, rxDate: this.rxDate,
        orderType: this.orderType, tableNumber: this.needsCounter ? this.tableNumber : '',
        customerId: this.customerId, customerName: this.customerName, customerMobile: this.customerMobile,
        discountType: this.discountType, discountValue: this.discountValue, serviceCharge: this.serviceCharge, tip: this.tip, notes: this.notes,
        insurerId: this.insurerId, coverageRate: this.insurerId ? this.coverageRate : 0, memberNo: this.insurerId ? this.memberNo : '', coverageRef: this.insurerId ? this.coverageRef : '',
        ...extra
      };
    },
    /** Charge une commande en attente dans le panier. */
    async resume(orderId) {
      const r = await api.get('/orders/' + encodeURIComponent(orderId));
      const o = r.order;
      this.resetCart();
      this.cart = this.linesFrom(r.items);
      Object.assign(this, {
        orderType: o.OrderType || this.orderType, tableNumber: o.TableNumber || (this.heldOrders.find((x) => x.OrderID === orderId) || {}).TableNumber || '', customerId: o.CustomerID || '', customerName: o.CustomerName || 'Client de passage',
        customerMobile: o.Mobile || '', discountType: o.DiscountType || 'Percent', discountValue: num(o.DiscountValue), serviceCharge: num(o.ServiceCharge), tip: num(o.Tip),
        notes: o.Notes || '', sourceOrderId: o.OrderID, discountReason: o.DiscountReason || '',
        insurerId: o.InsurerID || '', coverageRate: num(o.CoverageRate), memberNo: o.MemberNo || '', coverageRef: o.CoverageRef || ''
      });
    },
    /** Met à jour le stock local après une vente (évite un rechargement complet). */
    applySale(items) {
      items.forEach((it) => {
        const p = this.product(it.ProductID);
        if (!p || !yes(p.StockTracking)) return;
        p.CurrentStock = Math.max(it.OutOfStock === 'YES' ? 0 : -Infinity, num(p.CurrentStock) - (num(it.StockQty) || num(it.Qty)));
        // la réserve ne dépasse jamais les boîtes restantes (le serveur la recale de même)
        if (num(p.Reserve) > 0) p.Reserve = Math.max(0, Math.min(num(p.Reserve), Math.floor(num(p.CurrentStock) + 1e-6)));
        p.ShelfStock = Math.round((num(p.CurrentStock) - num(p.Reserve)) * 10000) / 10000;
        // lots réellement sortis (FEFO) : la quantité restante de chaque lot est mise à jour aussitôt
        if (!Array.isArray(p.Lots)) return;
        let used = [];
        try { used = JSON.parse(it.LotsJSON || '[]'); } catch (e) { used = []; }
        let rest = num(it.StockQty) || num(it.Qty);
        if (used.length) used.forEach((u) => { const l = p.Lots.find((x) => x.LotNo === u.lotNo && x.ExpiryDate === (u.expiryDate || '')); if (l) l.Qty = Math.round((num(l.Qty) - num(u.qty)) * 10000) / 10000; });
        else p.Lots.forEach((l) => { const take = Math.min(num(l.Qty), rest); l.Qty = Math.round((num(l.Qty) - take) * 10000) / 10000; rest -= take; });
        p.Lots = p.Lots.filter((l) => num(l.Qty) > 0.00001);
      });
    }
  }
});
