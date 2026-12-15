-- =====================================================================
-- IGS Pharma v2 - V41 : boutique en ligne de la pharmacie (« Ma boutique »)
-- =====================================================================
-- Page publique sans compte (lien partagé par WhatsApp, QR code au comptoir) : produits mis en ligne par la pharmacie
-- (jamais les médicaments sur ordonnance ni les listes), disponibilité indicative, panier, retrait ou livraison, paiement
-- espèces, Wave ou Orange Money, suivi de la commande par numéro + téléphone. Côté pharmacie : commandes (confirmer,
-- préparer, livrer ou faire retirer, refuser avec motif, paiement reçu, encaissement à la caisse), produits en ligne
-- (prix promo, description courte), réglages, apparence et partage.

-- 1. Droits
INSERT INTO permissions (code, module, description, mobile_allowed, sort_order)
VALUES ('shop:orders', 'BOUTIQUE', 'Boutique en ligne : voir et traiter les commandes des clients', false, 130),
       ('shop:manage', 'BOUTIQUE', 'Boutique en ligne : réglages, apparence, produits mis en ligne', false, 131)
ON CONFLICT (code) DO NOTHING;

INSERT INTO role_template_permissions (template_code, permission_code)
SELECT t, p FROM (VALUES ('TITULAIRE', 'shop:orders'), ('TITULAIRE', 'shop:manage'), ('ASSISTANT', 'shop:orders'),
                         ('CAISSIER', 'shop:orders')) v(t, p)
WHERE EXISTS (SELECT 1 FROM role_templates r WHERE r.code = v.t)
ON CONFLICT DO NOTHING;
INSERT INTO role_permissions (role_id, permission_code, tenant_id)
SELECT r.id, v.p, r.tenant_id
FROM roles r JOIN (VALUES ('TITULAIRE', 'shop:orders'), ('TITULAIRE', 'shop:manage'), ('ASSISTANT', 'shop:orders'),
                          ('CAISSIER', 'shop:orders')) v(t, p) ON v.t = r.code
ON CONFLICT DO NOTHING;

INSERT INTO message_types (code, description, channels, mandatory)
VALUES ('SHOP_ORDER', 'Nouvelle commande de la boutique en ligne (au titulaire)', '["IN_APP","WHATSAPP"]', false),
       ('SALE_CORRECTED', 'Vente corrigée après la clôture de la caisse (au titulaire)', '["IN_APP","WHATSAPP"]', false)
ON CONFLICT (code) DO NOTHING;

-- 2. Réglages de la boutique : une par pharmacie, adresse du lien unique sur toute la plateforme
CREATE TABLE shop_settings
(
    tenant_id  uuid PRIMARY KEY REFERENCES tenants (id),
    slug       varchar(40)  NOT NULL CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    open       boolean      NOT NULL DEFAULT false,
    -- titre, phrase d'accueil, couleurs, thème, livraison, tarifs par quartier, paiements, commande minimum...
    config     jsonb        NOT NULL DEFAULT '{}'::jsonb,
    -- photo de couverture : image JPEG en data URL, recadrée et allégée par le navigateur (moins de 600 Ko)
    cover      text CHECK (cover IS NULL OR length(cover) < 800000),
    seq_order  integer      NOT NULL DEFAULT 0,
    updated_at timestamptz  NOT NULL DEFAULT now(),
    updated_by varchar(160)
);
CREATE UNIQUE INDEX ux_shop_settings_slug ON shop_settings (slug);

-- 3. Produits mis en ligne
ALTER TABLE products ADD COLUMN shop_published boolean NOT NULL DEFAULT false;
ALTER TABLE products ADD COLUMN shop_promo_price bigint CHECK (shop_promo_price IS NULL OR shop_promo_price > 0);
ALTER TABLE products ADD COLUMN shop_description varchar(120);
CREATE INDEX idx_products_shop ON products (tenant_id) WHERE shop_published;

-- 4. Commandes des clients
CREATE TABLE shop_orders
(
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL REFERENCES tenants (id),
    number        varchar(20)  NOT NULL,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    customer_name varchar(60)  NOT NULL,
    phone         varchar(25)  NOT NULL,
    -- 6 derniers chiffres du téléphone : suivi de la commande par le client (numéro + téléphone)
    phone_key     varchar(6)   NOT NULL,
    address       varchar(200),
    zone          varchar(40),
    mode          varchar(10)  NOT NULL CHECK (mode IN ('PICKUP', 'DELIVERY')),
    payment       varchar(15)  NOT NULL CHECK (payment IN ('CASH', 'WAVE', 'ORANGE_MONEY', 'OTHER')),
    note          varchar(200),
    -- [{productId, name, quantity, price}] : prix de la boutique au moment de la commande
    lines         jsonb        NOT NULL,
    subtotal      bigint       NOT NULL,
    fee           bigint       NOT NULL DEFAULT 0,
    total         bigint       NOT NULL,
    status        varchar(12)  NOT NULL DEFAULT 'NEW'
        CHECK (status IN ('NEW', 'CONFIRMED', 'READY', 'DELIVERED', 'COLLECTED', 'CANCELLED')),
    cancel_reason varchar(200),
    paid          boolean      NOT NULL DEFAULT false,
    paid_at       timestamptz,
    paid_ref      varchar(40),
    paid_by       varchar(160),
    -- « J'ai payé » signalé par le client (Wave, Orange Money), à vérifier par la pharmacie
    pay_signal_at  timestamptz,
    pay_signal_ref varchar(40),
    -- [{at, status, by}]
    history       jsonb        NOT NULL DEFAULT '[]'::jsonb,
    sale_id       uuid REFERENCES sales (id),
    sale_number   varchar(30),
    updated_at    timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, number)
);
CREATE INDEX idx_shop_orders_status ON shop_orders (tenant_id, status, created_at DESC);

ALTER TABLE shop_settings ENABLE ROW LEVEL SECURITY;
ALTER TABLE shop_orders ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON shop_settings USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
CREATE POLICY tenant_isolation ON shop_orders USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
