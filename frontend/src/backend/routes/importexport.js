// Import / export Excel des modules : réutilise les traductions des écrans (une ligne = un enregistrement).
import { route, dispatch } from '../registry.js';

const HEADERS = {
  products: ['ProductID', 'ProductName', 'ProductCode', 'Barcode', 'Category', 'DCI', 'Dosage', 'Form', 'Brand', 'SellingPrice', 'PurchasePrice', 'TaxRate', 'ReorderLevel', 'MaxStock', 'PrescriptionRequired', 'DrugList', 'Reimbursable', 'UnitsPerBox', 'UnitName', 'UnitPrice', 'RackLocation', 'Status'],
  categories: ['CategoryID', 'CategoryName', 'SortOrder', 'Status'],
  customers: ['CustomerID', 'CustomerName', 'Mobile', 'WhatsApp', 'Email', 'Address', 'CreditLimit', 'Status', 'Notes'],
  suppliers: ['SupplierID', 'SupplierName', 'Mobile', 'Email', 'Address', 'PaymentTerms', 'Status', 'Notes'],
  expenses: ['Date', 'Category', 'PaidTo', 'Amount', 'VatAmount', 'PaymentMode']
};
const LABEL = { products: 'Produits', categories: 'Categories', customers: 'Clients', suppliers: 'Fournisseurs', expenses: 'Depenses', purchases: 'Achats', stockledger: 'Mouvements_stock', bills: 'Factures', orders: 'Commandes', shifts: 'Sessions_caisse', users: 'Utilisateurs' };

route('GET', '/import/template/:mod', async ({ params }) => {
  if (!HEADERS[params.mod]) throw new Error('L\'import de ce module n\'est pas disponible sur IGS Pharma v2.');
  return { fileName: 'Modele_' + (LABEL[params.mod] || params.mod), headers: HEADERS[params.mod] };
});

route('POST', '/import/:mod', async ({ params, body }) => {
  if (!HEADERS[params.mod]) throw new Error('L\'import de ce module n\'est pas disponible sur IGS Pharma v2.');
  let inserted = 0;
  let updated = 0;
  const errors = [];
  const rows = body.rows || [];
  for (let i = 0; i < rows.length; i++) {
    const row = Object.fromEntries(Object.entries(rows[i]).map(([k, v]) => [k, typeof v === 'string' ? v.trim() : v]));
    try {
      const r = await dispatch('POST', '/modules/' + params.mod, row);
      if (r.mode === 'updated') updated++; else inserted++;
    } catch (e) {
      errors.push({ row: i + 2, error: e.message });
    }
  }
  return { inserted, updated, skipped: errors.length, errors: errors.slice(0, 200) };
});

route('GET', '/export/:mod', async ({ params }) => {
  const r = params.mod === 'users' ? await dispatch('GET', '/users') : await dispatch('GET', '/modules/' + params.mod);
  const rows = (r.rows || []).map((x) => Object.fromEntries(Object.entries(x).filter(([k, v]) => !k.startsWith('_') && (v === null || typeof v !== 'object'))));
  const headers = rows.length ? Object.keys(rows[0]) : (HEADERS[params.mod] || []);
  return { fileName: (LABEL[params.mod] || params.mod) + '_' + new Date().toISOString().slice(0, 10), headers, rows };
});
