// Colonnes d'export (Excel, CSV, PDF) des listes de produits et du stock : tous les champs utiles à la pharmacie,
// dont le prix de cession (achat HT d'une boîte), le prix public (vente) et la valeur du stock à ces deux prix.
import { num, fmtDate } from './format.js';

const yesNo = (v) => (v === 'YES' ? 'Oui' : v === 'NO' ? 'Non' : '');
const r2 = (v) => Math.round(v * 100) / 100;
const lotsTxt = (lots) => (lots || []).map((l) => `${l.LotNo || 'sans n°'} · ${l.ExpiryDate ? fmtDate(l.ExpiryDate) : 'sans date'} : ${l.Qty}`).join(' | ');
const margin = (p) => (num(p.SellingPrice) > 0 && num(p.PurchasePrice) > 0 ? r2(((num(p.SellingPrice) - num(p.PurchasePrice)) / num(p.SellingPrice)) * 100) : '');
const stockOf = (p) => (p.StockTracking === 'NO' ? 0 : num(p.CurrentStock));

/** Fiche produit complète (liste « Produits »). */
export const PRODUCT_EXPORT_COLUMNS = [
  { key: 'ProductCode', label: 'Code' },
  { key: 'Barcode', label: 'Code-barres / CIP' },
  { key: 'ProductName', label: 'Produit' },
  { key: 'DCI', label: 'DCI' },
  { key: 'Dosage', label: 'Dosage' },
  { key: 'Form', label: 'Forme' },
  { key: 'SizeVolume', label: 'Conditionnement' },
  { key: 'Brand', label: 'Laboratoire' },
  { key: 'Category', label: 'Catégorie' },
  { key: 'PurchasePrice', label: 'Prix de cession', num: true },
  { key: 'SellingPrice', label: 'Prix public', num: true },
  { key: 'Margin', label: 'Marge %', num: true, value: margin },
  { key: 'TaxRate', label: 'TVA %', num: true },
  { key: 'UnitPrice', label: 'Prix au détail', num: true, value: (p) => (p.RetailEnabled === 'YES' ? num(p.UnitPrice) : '') },
  { key: 'UnitsPerBox', label: 'Unités par boîte', num: true, value: (p) => num(p.UnitsPerBox) || '' },
  { key: 'CurrentStock', label: 'Stock', num: true, value: stockOf },
  { key: 'StockValueCost', label: 'Valeur stock (prix de cession)', num: true, value: (p) => Math.round(stockOf(p) * num(p.PurchasePrice)) },
  { key: 'StockValueSale', label: 'Valeur stock (prix public)', num: true, value: (p) => Math.round(stockOf(p) * num(p.SellingPrice)) },
  { key: 'ExpiryDate', label: 'Prochaine péremption', format: (v) => (v ? fmtDate(v) : '') },
  { key: 'BatchNo', label: 'Lot' },
  { key: 'RackLocation', label: 'Rayon' },
  { key: 'ReorderLevel', label: 'Stock min', num: true },
  { key: 'MaxStock', label: 'Stock max', num: true },
  { key: 'PrescriptionRequired', label: 'Ordonnance', value: (p) => yesNo(p.PrescriptionRequired) },
  { key: 'DrugList', label: 'Liste' },
  { key: 'Reimbursable', label: 'Remboursable', value: (p) => yesNo(p.Reimbursable) },
  { key: 'Status', label: 'Statut', value: (p) => (p.Status === 'Inactive' ? 'Archivé' : p.Status === 'Active' ? 'Actif' : p.Status) }
];

/** État du stock (écran « Stock ») : quantités rayon / réserve, lots FEFO, valeurs. */
export const STOCK_EXPORT_COLUMNS = [
  { key: 'ProductCode', label: 'Code' },
  { key: 'Barcode', label: 'Code-barres / CIP' },
  { key: 'ProductName', label: 'Médicament' },
  { key: 'DCI', label: 'DCI' },
  { key: 'Brand', label: 'Laboratoire' },
  { key: 'Category', label: 'Catégorie' },
  { key: 'PurchasePrice', label: 'Prix de cession', num: true },
  { key: 'SellingPrice', label: 'Prix public', num: true },
  { key: 'Margin', label: 'Marge %', num: true, value: margin },
  { key: 'TaxRate', label: 'TVA %', num: true },
  { key: 'CurrentStock', label: 'En stock', num: true, value: stockOf },
  { key: 'ShelfStock', label: 'Au rayon', num: true },
  { key: 'Reserve', label: 'En réserve', num: true },
  { key: 'StockValueCost', label: 'Valeur (prix de cession)', num: true, value: (p) => Math.round(stockOf(p) * num(p.PurchasePrice)) },
  { key: 'StockValueSale', label: 'Valeur (prix public)', num: true, value: (p) => Math.round(stockOf(p) * num(p.SellingPrice)) },
  { key: 'Lots', label: 'Lots FEFO (n° · péremption : reste)', value: (p) => lotsTxt(p.Lots) },
  { key: 'ExpiryDate', label: 'Prochaine péremption', format: (v) => (v ? fmtDate(v) : '') },
  { key: 'RackLocation', label: 'Rayon' },
  { key: 'ReorderLevel', label: 'Min', num: true },
  { key: 'MaxStock', label: 'Max', num: true },
  { key: 'Status', label: 'Statut' }
];
