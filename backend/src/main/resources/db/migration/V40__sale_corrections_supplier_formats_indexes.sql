-- =====================================================================
-- IGS Pharma v2 - V40 : correction des ventes d'une caisse clôturée, format des BC par fournisseur,
-- codes grossistes préremplis depuis le référentiel, index pour les recherches et chargements
-- =====================================================================

-- 1. Corrections d'une vente après la clôture de sa caisse (ligne ajoutée, retirée, quantité changée) :
--    historique gardé sur la vente [{ "at", "by", "reason", "changes": [...], "totalBefore", "totalAfter", ... }].
ALTER TABLE sales ADD COLUMN corrections jsonb NOT NULL DEFAULT '[]'::jsonb;

-- 2. Format du bon de commande accepté par l'extranet du fournisseur (fichier à déposer) : CSV, PDF ou les deux.
ALTER TABLE suppliers ADD COLUMN order_format varchar(10) NOT NULL DEFAULT 'CSV'
    CHECK (order_format IN ('CSV', 'PDF', 'BOTH'));

-- Lien extranet repris du référentiel pour les grossistes rattachés qui n'en ont pas
UPDATE suppliers s
SET extranet_url = g.extranet_url
FROM global_suppliers g
WHERE s.global_supplier_id = g.id AND (s.extranet_url IS NULL OR s.extranet_url = '') AND g.extranet_url IS NOT NULL;

-- 3. Codes article des grossistes (« CIP fournisseur ») : chaque fiche liée au catalogue de référence reçoit les
--    codes que le référentiel connaît pour les grossistes de la pharmacie. Un code déjà saisi n'est jamais remplacé ;
--    un code déjà pris par une autre fiche de la pharmacie chez ce fournisseur est laissé de côté.
INSERT INTO product_supplier_codes (id, tenant_id, product_id, supplier_id, code, updated_by)
SELECT gen_random_uuid(), p.tenant_id, p.id, s.id, x.code, 'Référentiel IGS'
FROM products p
JOIN suppliers s ON s.tenant_id = p.tenant_id AND s.global_supplier_id IS NOT NULL
JOIN LATERAL (SELECT min(g.code) AS code
              FROM global_product_codes g
              WHERE g.global_product_id = p.global_product_id AND g.code_type = 'SUPPLIER'
                AND g.supplier_id = s.global_supplier_id) x ON x.code IS NOT NULL
WHERE p.global_product_id IS NOT NULL AND p.status <> 'MERGED'
ON CONFLICT DO NOTHING;

-- 4. Index : clés de jointure sans index (lignes de BL, mouvements de caisse…) et tris des listes.
CREATE INDEX IF NOT EXISTS idx_delivery_lines_delivery ON delivery_lines (delivery_id);
CREATE INDEX IF NOT EXISTS idx_delivery_lines_batch ON delivery_lines (batch_id) WHERE batch_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_deliveries_status ON deliveries (tenant_id, status, delivered_on DESC);
CREATE INDEX IF NOT EXISTS idx_deliveries_order ON deliveries (order_id) WHERE order_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_purchase_order_lines_product ON purchase_order_lines (product_id);
CREATE INDEX IF NOT EXISTS idx_account_movements_session ON account_movements (session_id) WHERE session_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_account_movements_sale ON account_movements (sale_id) WHERE sale_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_cash_movements_session ON cash_movements (session_id, created_at);
CREATE INDEX IF NOT EXISTS idx_readings_session ON readings (session_id) WHERE session_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_sales_created ON sales (tenant_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_sales_customer ON sales (customer_id) WHERE customer_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_sales_payer ON sales (payer_id) WHERE payer_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_sales_voided ON sales (tenant_id, voided_at) WHERE voided_at IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_cash_sessions_team ON cash_sessions (tenant_id, team, opened_at DESC);
CREATE INDEX IF NOT EXISTS idx_stock_movements_date ON stock_movements (tenant_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_stock_movements_batch ON stock_movements (batch_id) WHERE batch_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_price_history_product ON price_history (product_id);
CREATE INDEX IF NOT EXISTS idx_products_category ON products (category_id) WHERE category_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_products_shelf ON products (shelf_id) WHERE shelf_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_products_updated ON products (tenant_id, updated_at);
CREATE INDEX IF NOT EXISTS idx_product_supplier_codes_product ON product_supplier_codes (product_id);
CREATE INDEX IF NOT EXISTS idx_gpc_global_product ON global_product_codes (global_product_id);
CREATE INDEX IF NOT EXISTS idx_supplier_returns_supplier ON supplier_returns (supplier_id);
CREATE INDEX IF NOT EXISTS idx_supplier_returns_delivery ON supplier_returns (delivery_id) WHERE delivery_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_supplier_return_lines_return ON supplier_return_lines (return_id);
CREATE INDEX IF NOT EXISTS idx_supplier_payments_invoice ON supplier_payments (invoice_id) WHERE invoice_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_supplier_invoices_due ON supplier_invoices (tenant_id, status, due_date);
CREATE INDEX IF NOT EXISTS idx_expenses_session ON expenses (session_id) WHERE session_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_payer_invoice_lines_invoice ON payer_invoice_lines (invoice_id);
CREATE INDEX IF NOT EXISTS idx_rx_register_product ON rx_register_entries (product_id) WHERE product_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_customer_orders_sale ON customer_orders (sale_id) WHERE sale_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_dispensing_tickets_sale ON dispensing_tickets (sale_id) WHERE sale_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_demand_items_product ON demand_items (product_id) WHERE product_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_depot_transfer_lines_transfer ON depot_transfer_lines (transfer_id);
CREATE INDEX IF NOT EXISTS idx_depot_sale_lines_sale ON depot_sale_lines (sale_id);
