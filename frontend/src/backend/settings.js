// Paramètres de la pharmacie au format du front (clés de l'ancien backend : BusinessName, CurrencySymbol…),
// construits à partir de /settings/pharmacy, /settings/branding, /settings/thresholds et /settings/payment-methods.
import { java } from './http.js';
import { API_ORIGIN } from '../utils/format.js';

/** Logo, signature et cachet du serveur : image publique par son identifiant (documents, impressions, PDF). */
const brandImg = (id) => (id ? API_ORIGIN + '/api/v1/public/branding/' + id : '');

const DEFAULTS = {
  BusinessName: 'IGS Pharma', LegalName: '', LogoImageURL: '', LoginImageURL: '',
  Address: '', City: 'Dakar', Phone: '', Email: '', Website: '', Ninea: '', Rc: '', TaxID: '', RCCM: '',
  CurrencySymbol: 'FCFA', CurrencyPosition: 'after', CurrencyDecimals: '0',
  TaxEnabled: 'NO', PricesIncludeTax: 'YES', TaxName: 'TVA', DefaultTaxRate: '0', ShowTaxBreakup: 'NO',
  ServiceChargeEnabled: 'NO', TipEnabled: 'NO', AllowDiscount: 'YES', MaxCashierDiscountPercent: '10',
  RxVerificationEnabled: 'YES', NearExpiryDays: '90', DefaultOrderType: 'Vente directe', ReceiptPaperSize: '3 inch',
  ReceiptFooterText: 'Merci de votre visite. Prompt rétablissement !', BillPrefix: 'V-', KOTPrefix: 'DSP-',
  ShiftPrefix: 'SC-', OrderPrefix: 'CMD-', AllowNegativeStock: 'NO', AutoDispensingTicket: 'NO',
  LoyaltyAmountPerPoint: '1000', PriceEditRoles: 'pharmacists', OfflineEnabled: 'YES', OfflineSellers: 'pharmacists',
  DiscountReasonRequired: 'YES', CardPaymentEnabled: 'YES', CardPayments: 'YES', CustomerCreditEnabled: 'YES',
  StaffCreditEnabled: 'NO', CustomerOrderDepositRequired: 'NO', CustomerOrderDepositMinPercent: '0',
  InventoryAlertThreshold: '5', InventoryPhoneEnabled: 'YES', InventoryMaxPhones: '0', FiscalYearStartMonth: '1',
  AccountingPlan: '', CashGapThreshold: '500', KeepCashInDrawer: 'NO', SignatureLabel: 'Le pharmacien titulaire',
  CloseNotifyPhone: '', DutyAlertDays: '2', DutyPhotoURL: '', StampImageURL: '', SignatureImageURL: '', OwnerName: '',
  SupportName: 'Assistance IGS Pharma', SupportWhatsApp: '', SupportPhone: '', SupportEmail: '', SupportHours: ''
};

const yn = (b) => (b ? 'YES' : 'NO');

let cached = null;

export const settingsCache = {
  defaults: () => ({ ...DEFAULTS }),
  get: () => cached || { ...DEFAULTS },
  /** Charge les réglages (chaque partie est facultative : un profil sans droit garde les valeurs par défaut). */
  async load(force = false) {
    if (cached && !force) return cached;
    const [ph, br, th, pm, du, dd] = await Promise.all([
      java.get('/settings/pharmacy').catch(() => null),
      java.get('/settings/branding').catch(() => null),
      java.get('/settings/thresholds').catch(() => null),
      java.get('/settings/payment-methods').catch(() => null),
      java.get('/duties/upcoming').catch(() => null),
      java.get('/office/documents/docdesign').catch(() => null)
    ]);
    // fiche de la pharmacie illisible (jeton expiré, réseau) : on garde les derniers réglages connus, sans mettre en cache
    // des valeurs par défaut (sinon « IGS Pharma » restait affiché à la place du nom jusqu'au prochain rechargement)
    if (!ph && cached) return cached;
    const s = { ...DEFAULTS };
    if (ph) {
      Object.assign(s, {
        BusinessName: ph.name || s.BusinessName, LegalName: ph.legalName || '', Address: ph.address || '', City: ph.city || '',
        Phone: ph.phone || '', Email: ph.email || '', Website: ph.website || '', Ninea: ph.ninea || '', Rc: ph.rcNumber || '',
        TaxID: ph.ninea || '', RCCM: ph.rcNumber || '', TenantCode: ph.code, CurrencyCode: ph.currencyCode || 'XOF',
        Timezone: ph.timezone || 'Africa/Dakar', Language: ph.defaultLanguage || 'fr', OfflineMaxHours: String(ph.offlineMaxHours || 72),
        AttendanceRadiusM: String(ph.attendanceRadiusM || 200), SubscriptionEnd: ph.subscriptionEnd || '',
        SubscriptionExpired: yn(ph.subscriptionExpired), Modules: ph.modules || [], Latitude: ph.latitude, Longitude: ph.longitude
      });
      if (ph.currencyCode && ph.currencyCode !== 'XOF') { s.CurrencySymbol = ph.currencyCode; s.CurrencyDecimals = '2'; }
    }
    if (br) {
      Object.assign(s, {
        PrimaryColor: br.primaryColor || '', DocumentColor: br.documentColor || '', ReceiptFooterText: br.footerText || s.ReceiptFooterText,
        LegalMentions: br.legalMentions || '', LogoMediaId: br.logoMediaId || ''
      });
    }
    if (th) {
      Object.assign(s, {
        NearExpiryDays: String(th.expiryWarningDays), ExpiryRiskDays: String(th.expiryRiskDays),
        OrderCoverDays: String(th.orderCoverDays), OrderHistoryDays: String(th.orderHistoryDays),
        DormantMonths: String(th.dormantMonths ?? 6), ReturnExpiryMonths: String(th.returnExpiryMonths ?? 6)
      });
    }
    // format des factures, proformas et rapports (utils/docDesign.js) ; illisible (réseau) : dernier réglage connu
    s.DocDesign = dd ? dd.data || {} : (cached && cached.DocDesign) || {};
    if (du) s.DutyAlertDays = String(du.alertDays);
    if (Array.isArray(pm)) {
      const card = pm.find((m) => m.method === 'CARD');
      s.CardPaymentEnabled = s.CardPayments = yn(!card || card.active);
      s.PaymentMethods = pm;
    }
    // réglages propres au poste (impression, affichage…) enregistrés par Paramètres : le serveur garde la main sur les siens
    const SERVER = ['BusinessName', 'LegalName', 'Address', 'City', 'Phone', 'Email', 'Website', 'Ninea', 'Rc', 'TaxID', 'RCCM', 'TenantCode', 'CurrencyCode',
      'DutyAlertDays', 'NearExpiryDays', 'ExpiryRiskDays', 'OrderCoverDays', 'OrderHistoryDays', 'DormantMonths', 'ReturnExpiryMonths', 'CardPaymentEnabled', 'CardPayments', 'PaymentMethods', 'Modules', 'ReceiptFooterText', 'DocDesign'];
    try {
      const local = JSON.parse(localStorage.getItem('igs-local-settings') || '{}');
      Object.entries(local).forEach(([k, v]) => { if (!SERVER.includes(k) && v !== undefined && v !== null) s[k] = v; });
    } catch (e) { /* stockage indisponible */ }
    // identité visuelle gardée sur le serveur (Administration › Organisation) : elle passe avant l'ancienne valeur du poste
    if (br) {
      const srv = { LogoImageURL: brandImg(br.logoMediaId), SignatureImageURL: brandImg(br.signatureMediaId), StampImageURL: brandImg(br.stampMediaId),
        OwnerName: br.ownerName || '', SignatureLabel: br.signatureLabel || '' };
      Object.entries(srv).forEach(([k, v]) => { if (v) s[k] = v; });
      // ancien cachet ou logo du poste servi par /api/v1/media (jeton exigé) : jamais affichable dans un document
      ['LogoImageURL', 'SignatureImageURL', 'StampImageURL'].forEach((k) => { if (!srv[k] && String(s[k] || '').includes('/api/v1/media/')) s[k] = ''; });
      s.BrandingOnServer = { logo: !!br.logoMediaId, signature: !!br.signatureMediaId, stamp: !!br.stampMediaId,
        ownerName: br.ownerName || '', signatureLabel: br.signatureLabel || '' };
    }
    if (ph) cached = s;
    return s;
  },
  clear() { cached = null; }
};
