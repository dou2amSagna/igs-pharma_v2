-- ---------------------------------------------------------------------------------------------------------------------
-- V47 : avoirs clients, promotions, relances et vœux WhatsApp, classement par rayon, règlements directs du tiers payant.
-- ---------------------------------------------------------------------------------------------------------------------

-- 1. Avoirs clients : produit manquant payé d'avance (ou avec acompte). Même moteur que les commandes clients
--    (acompte versé sur le compte du client), avec la remise en plusieurs fois, le retrait ou la livraison et le
--    journal des contacts (WhatsApp, appel, envoi automatique). L'envoi automatique se règle dans les réglages
--    WhatsApp (type AVOIR_READY), comme les autres messages aux clients.
ALTER TABLE customer_orders
    ADD COLUMN kind             varchar(10)  NOT NULL DEFAULT 'ORDER' CHECK (kind IN ('ORDER', 'AVOIR')),
    ADD COLUMN delivery         varchar(10)  NOT NULL DEFAULT 'PICKUP' CHECK (delivery IN ('PICKUP', 'DELIVERY')),
    ADD COLUMN delivery_address varchar(300),
    ADD COLUMN ready_at         timestamptz,
    ADD COLUMN auto_tried_at    timestamptz,
    ADD COLUMN contact_log      jsonb        NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN sale_ids         jsonb        NOT NULL DEFAULT '[]'::jsonb;
CREATE INDEX ix_customer_orders_kind ON customer_orders (tenant_id, kind, status, created_at DESC);

-- 2. Promotions : remise en % ou prix promo par produit, sur une période ; produits sans ordonnance seulement.
CREATE TABLE promotions
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid         NOT NULL REFERENCES tenants (id),
    number     varchar(30)  NOT NULL,
    name       varchar(120) NOT NULL,
    kind       varchar(10)  NOT NULL CHECK (kind IN ('PCT', 'PRICE')),
    pct        numeric(5, 2) CHECK (pct IS NULL OR (pct > 0 AND pct <= 90)),
    starts_on  date,
    ends_on    date,
    active     boolean      NOT NULL DEFAULT true,
    shop       boolean      NOT NULL DEFAULT true,
    created_at timestamptz  NOT NULL DEFAULT now(),
    created_by varchar(160),
    updated_at timestamptz  NOT NULL DEFAULT now(),
    updated_by varchar(160),
    UNIQUE (tenant_id, number),
    CHECK (ends_on IS NULL OR starts_on IS NULL OR ends_on >= starts_on)
);
CREATE TABLE promotion_items
(
    promotion_id uuid   NOT NULL REFERENCES promotions (id) ON DELETE CASCADE,
    tenant_id    uuid   NOT NULL REFERENCES tenants (id),
    product_id   uuid   NOT NULL REFERENCES products (id),
    promo_price  bigint CHECK (promo_price IS NULL OR promo_price > 0),
    PRIMARY KEY (promotion_id, product_id)
);
CREATE INDEX ix_promotion_items_product ON promotion_items (product_id);
ALTER TABLE promotions ENABLE ROW LEVEL SECURITY;
ALTER TABLE promotion_items ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON promotions USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
CREATE POLICY tenant_isolation ON promotion_items USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- ligne vendue au prix d'une promotion : la promotion (sans clé étrangère : une promotion supprimée garde ses ventes)
-- et le prix normal de l'article au moment de la vente
ALTER TABLE sale_lines
    ADD COLUMN promotion_id     uuid,
    ADD COLUMN promo_base_price bigint CHECK (promo_base_price IS NULL OR promo_base_price >= 0);
CREATE INDEX ix_sale_lines_promotion ON sale_lines (promotion_id) WHERE promotion_id IS NOT NULL;

-- 3. Relances et vœux WhatsApp : refus des messages (STOP), relances notées par client, historique des envois.
ALTER TABLE customers
    ADD COLUMN marketing_opt_out boolean NOT NULL DEFAULT false,
    ADD COLUMN opt_out_at        timestamptz;

CREATE TABLE customer_reminders
(
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES tenants (id),
    customer_id uuid         NOT NULL REFERENCES customers (id),
    amount      bigint       NOT NULL DEFAULT 0,
    channel     varchar(12)  NOT NULL CHECK (channel IN ('WHATSAPP', 'WHATSAPP_AUTO', 'CALL', 'OTHER')),
    campaign_id uuid,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    created_by  varchar(160)
);
CREATE INDEX ix_customer_reminders_customer ON customer_reminders (customer_id, created_at DESC);

CREATE TABLE message_campaigns
(
    id         uuid PRIMARY KEY,
    tenant_id  uuid         NOT NULL REFERENCES tenants (id),
    kind       varchar(10)  NOT NULL CHECK (kind IN ('REMINDER', 'GREETING')),
    title      varchar(120) NOT NULL,
    body       text         NOT NULL,
    media      varchar(160),
    mode       varchar(10)  NOT NULL CHECK (mode IN ('GUIDED', 'AUTO')),
    recipients int          NOT NULL DEFAULT 0,
    sent       int          NOT NULL DEFAULT 0,
    skipped    int          NOT NULL DEFAULT 0,
    failed     int          NOT NULL DEFAULT 0,
    created_at timestamptz  NOT NULL DEFAULT now(),
    created_by varchar(160),
    updated_at timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX ix_message_campaigns_created ON message_campaigns (tenant_id, created_at DESC);
ALTER TABLE customer_reminders ENABLE ROW LEVEL SECURITY;
ALTER TABLE message_campaigns ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON customer_reminders USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
CREATE POLICY tenant_isolation ON message_campaigns USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

-- 4. Classement par rayon : type de meuble, couleur et ordre d'affichage des rayons.
ALTER TABLE shelves
    ADD COLUMN kind       varchar(12) NOT NULL DEFAULT 'RAYON'
        CHECK (kind IN ('RAYON', 'VITRINE', 'COMPTOIR', 'FRIGO', 'RESERVE', 'COFFRE')),
    ADD COLUMN color      varchar(9),
    ADD COLUMN sort_order int;

-- 5. Tiers payant : règlement direct des ventes choisies (sans bordereau préalable). Le règlement est un bordereau
--    créé pour ces ventes et réglé aussitôt ; l'écart éventuel est passé en rejet si la pharmacie l'abandonne.
ALTER TABLE payer_invoices
    ADD COLUMN settlement       boolean      NOT NULL DEFAULT false,
    ADD COLUMN settle_date      date,
    ADD COLUMN settle_method    varchar(20),
    ADD COLUMN settle_reference varchar(100),
    ADD COLUMN settle_expected  bigint,
    ADD COLUMN settle_amount    bigint,
    ADD COLUMN settled_by       varchar(160),
    ADD COLUMN settled_at       timestamptz;
