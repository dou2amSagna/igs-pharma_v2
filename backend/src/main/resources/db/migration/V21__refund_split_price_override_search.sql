-- V21 : remboursements répartis par mode de paiement, prix modifié à la caisse, index de recherche.

-- ---------------------------------------------------------------------------------------------------------------
-- 1) Avoir : détail du remboursement par mode ([{"method": "WAVE", "amount": 425}, {"method": "CASH", "amount": 1000}]).
--    refund_method garde le mode unique, ou MIXED quand le remboursement passe par plusieurs modes.
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE credit_notes ADD COLUMN refund_split jsonb NOT NULL DEFAULT '[]'::jsonb;

UPDATE credit_notes
SET refund_split = jsonb_build_array(jsonb_build_object('method', refund_method, 'amount', total));

-- Avoirs faits par IGS sur une vente encaissée en plusieurs modes : l'écran de remboursement prenait le premier mode
-- de la vente pour tout le montant (ex. vente 425 Wave + 1 000 espèces remboursée « 1 425 Wave »). Le client est
-- remboursé comme il a payé : répartition au prorata des modes encaissés, le reste d'arrondi sur le plus gros.
-- Les avoirs repris d'un autre logiciel, les avoirs gardés sur le compte du client et la part à crédit d'une vente
-- (aucun mouvement de compte n'a été fait) ne changent pas : seuls les vrais moyens d'encaissement sont répartis.
WITH pay AS (
    SELECT p.sale_id, p.method, sum(p.amount) AS amount
    FROM sale_payments p
    WHERE p.method NOT IN ('THIRD_PARTY', 'CREDIT') AND p.amount > 0
    GROUP BY 1, 2
),
multi AS (
    SELECT sale_id FROM pay GROUP BY sale_id HAVING count(*) > 1
),
notes AS (
    SELECT c.id, c.total, c.sale_id
    FROM credit_notes c
    JOIN multi m ON m.sale_id = c.sale_id
    WHERE c.legacy_ref IS NULL
      AND c.refund_method <> 'CUSTOMER_CREDIT'
      AND EXISTS (SELECT 1 FROM pay x WHERE x.sale_id = c.sale_id AND x.method = c.refund_method)
),
parts AS (
    SELECT n.id, n.total, pay.method,
           floor(n.total::numeric * pay.amount / sum(pay.amount) OVER (PARTITION BY n.id))::bigint AS base,
           row_number() OVER (PARTITION BY n.id ORDER BY pay.amount DESC, pay.method) AS rk
    FROM notes n
    JOIN pay ON pay.sale_id = n.sale_id
),
fixed AS (
    SELECT id, method,
           base + CASE WHEN rk = 1 THEN total - sum(base) OVER (PARTITION BY id) ELSE 0 END AS amount
    FROM parts
),
split AS (
    SELECT id, jsonb_agg(jsonb_build_object('method', method, 'amount', amount) ORDER BY amount DESC, method) AS refunds,
           count(*) AS n, min(method) AS only_method
    FROM fixed
    WHERE amount > 0
    GROUP BY id
)
UPDATE credit_notes c
SET refund_split  = s.refunds,
    refund_method = CASE WHEN s.n > 1 THEN 'MIXED' ELSE s.only_method END
FROM split s
WHERE c.id = s.id;

-- Part en espèces d'un avoir sans session : rattachée à la session (encore ouverte) de la vente, pour que les espèces
-- attendues à la clôture tiennent compte de l'argent sorti du tiroir.
UPDATE credit_notes c
SET session_id = s.session_id
FROM sales s
JOIN cash_sessions cs ON cs.id = s.session_id
WHERE c.sale_id = s.id
  AND c.session_id IS NULL
  AND c.legacy_ref IS NULL
  AND cs.status = 'OPEN'
  AND c.created_at >= cs.opened_at
  AND EXISTS (SELECT 1 FROM jsonb_array_elements(c.refund_split) x
              WHERE x ->> 'method' = 'CASH' AND (x ->> 'amount')::bigint > 0);

CREATE INDEX idx_credit_notes_created ON credit_notes (tenant_id, created_at);
CREATE INDEX idx_credit_notes_sale ON credit_notes (sale_id);
CREATE INDEX idx_credit_notes_session ON credit_notes (session_id) WHERE session_id IS NOT NULL;

-- ---------------------------------------------------------------------------------------------------------------
-- 2) Prix modifié à la caisse : prix catalogue au moment de la vente et motif (null = prix catalogue appliqué).
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE sale_lines ADD COLUMN list_price bigint CHECK (list_price IS NULL OR list_price >= 0);
ALTER TABLE sale_lines ADD COLUMN price_note varchar(200);
CREATE INDEX idx_sale_lines_price_override ON sale_lines (tenant_id) WHERE list_price IS NOT NULL;

-- ---------------------------------------------------------------------------------------------------------------
-- 3) Recherche d'articles : la requête compare lower(name) / lower(coalesce(dci, '')) ; les index trigrammes de V2
--    portent sur name et dci bruts et ne servaient pas. Codes-barres : l'index unique (tenant_id, code) sert déjà ;
--    l'index sur product_id sert à joindre les codes de chaque article.
-- ---------------------------------------------------------------------------------------------------------------
CREATE INDEX idx_products_name_lower_trgm ON products USING gin (lower(name) gin_trgm_ops);
CREATE INDEX idx_products_dci_lower_trgm ON products USING gin (lower(coalesce(dci, '')) gin_trgm_ops);
CREATE INDEX idx_products_internal_code_lower ON products (lower(coalesce(internal_code, '')));
CREATE INDEX idx_product_barcodes_product ON product_barcodes (product_id);
