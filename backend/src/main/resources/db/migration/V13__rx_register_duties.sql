-- =====================================================================
-- V13 : ordonnancier (registre des médicaments sur liste), prescripteurs, gardes de la pharmacie.
-- =====================================================================

-- Prescripteurs (médecins, sages-femmes, dentistes…) : choisis à la caisse pour l'ordonnancier
CREATE TABLE prescribers
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants (id),
    name         varchar(160) NOT NULL,
    specialty    varchar(100),
    order_number varchar(40),
    phone        varchar(40),
    facility     varchar(160),
    active       boolean      NOT NULL DEFAULT true,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    created_by   varchar(160)
);
CREATE INDEX ix_prescribers_name ON prescribers (tenant_id, lower(name));
ALTER TABLE prescribers ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON prescribers
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Ordonnancier : une inscription par médicament sur liste (liste I = tableau A, liste II = tableau C,
-- stupéfiants = tableau B) délivré ; un numéro d'inscription par délivrance (ORD-AAAA-NNNNNN).
-- Registre réglementaire : jamais modifié ni supprimé ; une vente annulée est marquée, pas effacée.
CREATE TABLE rx_register_entries
(
    id                   uuid PRIMARY KEY,
    tenant_id            uuid         NOT NULL REFERENCES tenants (id),
    register_number      varchar(30)  NOT NULL,
    sale_id              uuid         NOT NULL REFERENCES sales (id),
    sale_number          varchar(30)  NOT NULL,
    sale_line_id         uuid         NOT NULL REFERENCES sale_lines (id),
    dispensed_at         timestamptz  NOT NULL,
    patient_name         varchar(160) NOT NULL,
    patient_address      varchar(300),
    prescriber_id        uuid REFERENCES prescribers (id),
    prescriber_name      varchar(160),
    prescriber_specialty varchar(100),
    rx_date              date,
    rx_reference         varchar(60),
    product_id           uuid         NOT NULL REFERENCES products (id),
    product_name         varchar(250) NOT NULL,
    drug_schedule        varchar(5)   NOT NULL CHECK (drug_schedule IN ('A', 'B', 'C')),
    mode                 varchar(10)  NOT NULL CHECK (mode IN ('BOX', 'UNIT')),
    quantity             integer      NOT NULL CHECK (quantity > 0),
    lot_numbers          varchar(300),
    dispensed_by         varchar(160) NOT NULL,
    voided               boolean      NOT NULL DEFAULT false,
    voided_at            timestamptz,
    void_reason          varchar(300),
    created_at           timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX ix_rx_register_date ON rx_register_entries (tenant_id, dispensed_at DESC);
CREATE INDEX ix_rx_register_number ON rx_register_entries (tenant_id, register_number);
CREATE INDEX ix_rx_register_sale ON rx_register_entries (sale_id);
ALTER TABLE rx_register_entries ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON rx_register_entries
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Le registre ne se supprime pas (même pour le rôle applicatif) ; seule la marque d'annulation évolue.
CREATE FUNCTION rx_register_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP = 'DELETE' THEN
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
CREATE TRIGGER trg_rx_register_guard
    BEFORE UPDATE OR DELETE
    ON rx_register_entries
    FOR EACH ROW
EXECUTE FUNCTION rx_register_guard();

-- Gardes de la pharmacie (tour de garde de jour, de nuit, du dimanche, 24 h / 24, de la semaine)
CREATE TABLE pharmacy_duties
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid        NOT NULL REFERENCES tenants (id),
    kind       varchar(20) NOT NULL CHECK (kind IN ('DAY', 'NIGHT', 'SUNDAY', 'FULL_DAY', 'WEEK')),
    date_from  date        NOT NULL,
    date_to    date        NOT NULL,
    start_time time        NOT NULL,
    end_time   time        NOT NULL,
    team       jsonb       NOT NULL DEFAULT '[]'::jsonb,
    phone      varchar(40),
    notes      varchar(500),
    shared_at  timestamptz,
    shared_by  varchar(160),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by varchar(160),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (date_to >= date_from)
);
CREATE INDEX ix_pharmacy_duties_dates ON pharmacy_duties (tenant_id, date_from, date_to);
ALTER TABLE pharmacy_duties ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON pharmacy_duties
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- Rappel avant une garde (jours) : réglage de la pharmacie
ALTER TABLE tenants ADD COLUMN duty_alert_days integer NOT NULL DEFAULT 2 CHECK (duty_alert_days BETWEEN 0 AND 30);
