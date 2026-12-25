-- ---------------------------------------------------------------------------------------------------------------------
-- Réinitialisation des données (Administration › Réinitialiser les données, titulaire seulement) : une pharmacie qui a
-- essayé le logiciel (ventes, caisses, commandes, BL, stock...) repart de zéro avant son inventaire de démarrage. Rien
-- n'est effacé d'un coup : chaque ligne retirée est d'abord copiée ici (JSON de la ligne entière), et peut être remise
-- en place, en tout ou en partie, pendant la durée de conservation (igs.data-reset.retention-days, 30 jours par
-- défaut) ; ensuite la copie est effacée. Comptes, droits, paramètres, catalogue et fournisseurs ne sont jamais touchés.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE data_resets
(
    id                  uuid PRIMARY KEY,
    tenant_id           uuid         NOT NULL REFERENCES tenants (id),
    -- ARCHIVED : tout est encore archivé ; PARTIAL : une partie restaurée ; RESTORED : tout restauré ;
    -- EXPIRED : durée de conservation dépassée, copie effacée
    status              varchar(20)  NOT NULL DEFAULT 'ARCHIVED'
        CHECK (status IN ('ARCHIVED', 'PARTIAL', 'RESTORED', 'EXPIRED')),
    categories          text[]       NOT NULL,
    restored_categories text[]       NOT NULL DEFAULT '{}',
    restart_numbering   boolean      NOT NULL DEFAULT false,
    reason              varchar(300),
    -- par groupe : nombre de lignes archivées et chiffres clés (ventes, chiffre d'affaires, lots...)
    summary             jsonb        NOT NULL DEFAULT '{}'::jsonb,
    -- restaurations faites : [{ at, by, categories }]
    restores            jsonb        NOT NULL DEFAULT '[]'::jsonb,
    created_at          timestamptz  NOT NULL DEFAULT now(),
    created_by          uuid,
    created_by_name     varchar(160) NOT NULL,
    expires_at          timestamptz  NOT NULL,
    purged_at           timestamptz
);
CREATE INDEX idx_data_resets_tenant ON data_resets (tenant_id, created_at DESC);
CREATE INDEX idx_data_resets_expiry ON data_resets (expires_at) WHERE purged_at IS NULL;
ALTER TABLE data_resets ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON data_resets
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Lignes archivées : op D = ligne retirée (row_data = la ligne entière), U = ligne gardée mais modifiée (row_data =
-- la ligne avant : lot remis à zéro, réserve vidée), L = lien d'une ligne gardée vers une ligne archivée, mis à vide
-- (row_data = { column, value }) et rétabli quand la ligne archivée revient. Une ligne restaurée quitte cette table.
CREATE TABLE data_reset_rows
(
    id         bigserial PRIMARY KEY,
    reset_id   uuid        NOT NULL REFERENCES data_resets (id) ON DELETE CASCADE,
    tenant_id  uuid        NOT NULL REFERENCES tenants (id),
    category   varchar(20) NOT NULL,
    table_name varchar(63) NOT NULL,
    op         char(1)     NOT NULL CHECK (op IN ('D', 'U', 'L')),
    step       integer     NOT NULL,
    row_id     text,
    row_data   jsonb       NOT NULL
);
CREATE INDEX idx_data_reset_rows_restore ON data_reset_rows (reset_id, category, table_name, op);
CREATE INDEX idx_data_reset_rows_row ON data_reset_rows (table_name, row_id) WHERE op = 'D';
ALTER TABLE data_reset_rows ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON data_reset_rows
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Clés étrangères sans index vers des lignes que la réinitialisation retire : sans eux, chaque ligne retirée fait
-- relire toute la table qui la cite (3 400 lots × 63 000 comptages d'inventaire sur une pharmacie reprise)
CREATE INDEX IF NOT EXISTS idx_inventory_counts_batch ON inventory_counts (batch_id) WHERE batch_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_inventory_results_batch ON inventory_results (batch_id) WHERE batch_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_supplier_return_lines_batch ON supplier_return_lines (batch_id) WHERE batch_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_delivery_lines_order_line ON delivery_lines (order_line_id) WHERE order_line_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_sales_member ON sales (member_id) WHERE member_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_counters_current_sale ON counters (current_sale_id) WHERE current_sale_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_shop_orders_sale ON shop_orders (sale_id) WHERE sale_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_rx_register_sale_line ON rx_register_entries (sale_line_id) WHERE sale_line_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_rx_register_prescriber ON rx_register_entries (prescriber_id) WHERE prescriber_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_payer_members_payer ON payer_members (payer_id);
CREATE INDEX IF NOT EXISTS idx_payer_members_customer ON payer_members (customer_id) WHERE customer_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_payer_invoices_payer ON payer_invoices (payer_id);
CREATE INDEX IF NOT EXISTS idx_expenses_cheque ON expenses (cheque_id) WHERE cheque_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_bank_transactions_cheque ON bank_transactions (cheque_id) WHERE cheque_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_supplier_payments_cheque ON supplier_payments (cheque_id) WHERE cheque_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_recurring_charge_runs_expense ON recurring_charge_runs (expense_id) WHERE expense_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_inventory_counters_session ON inventory_counters (session_id) WHERE session_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_stock_control_counts_counter ON stock_control_counts (counter_id);
CREATE INDEX IF NOT EXISTS idx_depot_sales_session ON depot_sales (session_id) WHERE session_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_depot_remittances_session ON depot_remittances (session_id) WHERE session_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_depot_expenses_session ON depot_expenses (session_id) WHERE session_id IS NOT NULL;

-- Vrai si la ligne a été copiée dans l'archive de la réinitialisation en cours (igs.data_reset, posé pour la seule
-- transaction de la réinitialisation) : seule exception aux registres qui ne se suppriment jamais.
CREATE FUNCTION data_reset_archived(tbl text, rid text) RETURNS boolean
    LANGUAGE sql STABLE AS
$$
SELECT EXISTS (SELECT 1
               FROM data_reset_rows r
               WHERE r.reset_id = nullif(current_setting('igs.data_reset', true), '')::uuid
                 AND r.table_name = tbl
                 AND r.row_id = rid
                 AND r.op = 'D')
$$;

-- Ordonnancier : une inscription ne se supprime toujours pas, sauf copiée dans l'archive d'une réinitialisation
CREATE OR REPLACE FUNCTION rx_register_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF data_reset_archived('rx_register_entries', OLD.id::text) THEN
            RETURN OLD;
        END IF;
        RAISE EXCEPTION 'Ordonnancier : une inscription ne se supprime pas';
    END IF;
    IF (NEW.register_number, NEW.sale_id, NEW.sale_line_id, NEW.dispensed_at, NEW.patient_name, NEW.product_id,
        NEW.quantity, NEW.drug_schedule, NEW.dispensed_by, NEW.prescriber_name, NEW.rx_reference, NEW.rx_date)
        IS DISTINCT FROM
       (OLD.register_number, OLD.sale_id, OLD.sale_line_id, OLD.dispensed_at, OLD.patient_name, OLD.product_id,
        OLD.quantity, OLD.drug_schedule, OLD.dispensed_by, OLD.prescriber_name, OLD.rx_reference, OLD.rx_date) THEN
        RAISE EXCEPTION 'Ordonnancier : une inscription ne se modifie pas';
    END IF;
    RETURN NEW;
END;
$$;

-- Écritures comptables : leurs lignes ne se modifient toujours pas, sauf copiées dans l'archive d'une réinitialisation
CREATE OR REPLACE FUNCTION journal_lines_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP = 'DELETE' AND data_reset_archived('journal_lines', OLD.id::text) THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'Les lignes d''une écriture comptable ne se modifient pas : annulez l''écriture';
END;
$$;
