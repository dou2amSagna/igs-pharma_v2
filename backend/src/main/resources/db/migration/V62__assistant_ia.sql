-- Assistant IA d'IGS Pharma : une seule API pour toutes les pharmacies, réglée dans la console (onglet IA).
-- Les données de chaque pharmacie ne sont lues que pour elle (outils en lecture seule, sous la RLS de la session) ;
-- l'aide du logiciel et les contenus IGS Dico forment une base de connaissances commune.

-- Réglage unique (id = 1) : fournisseur, modèles, clé chiffrée (SecretBox, jamais réaffichée), usages ouverts,
-- plafond d'appels par pharmacie et par mois, prix pour estimer le coût, pharmacies exclues.
CREATE TABLE platform_ai
(
    id               smallint PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    enabled          boolean       NOT NULL DEFAULT false,
    provider         varchar(20)   NOT NULL DEFAULT 'ANTHROPIC'
        CHECK (provider IN ('ANTHROPIC', 'OPENAI', 'DEEPSEEK', 'OPENAI_COMPATIBLE')),
    model            varchar(80)   NOT NULL DEFAULT 'claude-haiku-5-5',
    -- lecture des BL et factures (photo, PDF) : vide = même modèle
    vision_model     varchar(80),
    -- vide = adresse officielle du fournisseur
    base_url         varchar(200),
    api_key_enc      varchar(2000),
    -- usages ouverts : chat (questions sur la pharmacie), help (aide du logiciel), reorder (relecture des commandes),
    -- documents (lecture des BL et factures), dico (recherche dans IGS Dico)
    features         jsonb         NOT NULL DEFAULT '{"chat": true, "help": true, "reorder": true, "documents": true, "dico": true}',
    -- questions et documents traités par pharmacie et par mois (0 = sans limite)
    monthly_limit    integer       NOT NULL DEFAULT 1000 CHECK (monthly_limit >= 0),
    -- dollars par million de jetons (entrée, sortie), pour l'estimation du coût affichée dans la console
    price_input      numeric(10, 4) NOT NULL DEFAULT 0.10 CHECK (price_input >= 0),
    price_output     numeric(10, 4) NOT NULL DEFAULT 0.50 CHECK (price_output >= 0),
    -- pharmacies sans assistant IA (codes)
    disabled_tenants jsonb         NOT NULL DEFAULT '[]',
    last_test        jsonb,
    updated_at       timestamptz   NOT NULL DEFAULT now(),
    updated_by       varchar(160)
);

-- Base de connaissances commune : aide du logiciel (HELP : pages, gestes, questions fréquentes) et contenus d'IGS Dico
-- (DICO : cours, fiches). search_text = titre, mots-clés et texte en minuscules sans accents (rempli par le serveur).
CREATE TABLE ai_knowledge
(
    id          uuid PRIMARY KEY      DEFAULT gen_random_uuid(),
    source      varchar(10)  NOT NULL CHECK (source IN ('HELP', 'DICO')),
    slug        varchar(120) NOT NULL UNIQUE,
    title       varchar(200) NOT NULL,
    -- page du logiciel (/purchasing?tab=invoices) ou d'IGS Dico (/dico/cours)
    path        varchar(200),
    body        text         NOT NULL,
    keywords    varchar(500),
    -- modules de droits concernés (séparés par des espaces) : l'aide signale une page que le rôle ne voit pas
    modules     varchar(200),
    -- seed : fourni avec le logiciel (mis à jour à chaque version) ; console : écrit ou modifié par l'équipe IGS
    origin      varchar(10)  NOT NULL DEFAULT 'console' CHECK (origin IN ('seed', 'console')),
    active      boolean      NOT NULL DEFAULT true,
    search_text text         NOT NULL DEFAULT '',
    updated_at  timestamptz  NOT NULL DEFAULT now(),
    updated_by  varchar(160)
);
CREATE INDEX idx_ai_knowledge_search ON ai_knowledge USING gin (to_tsvector('french'::regconfig, search_text));
CREATE INDEX idx_ai_knowledge_source ON ai_knowledge (source, active);

-- Consommation par pharmacie : une ligne par question ou document lu (jetons, coût estimé, contextes retenus).
-- Ni la question ni la réponse ne sont gardées.
CREATE TABLE ai_usage
(
    id            uuid PRIMARY KEY        DEFAULT gen_random_uuid(),
    tenant_id     uuid           NOT NULL REFERENCES tenants (id),
    feature       varchar(20)    NOT NULL CHECK (feature IN ('CHAT', 'DOCUMENT', 'REORDER', 'TEST')),
    provider      varchar(20)    NOT NULL,
    model         varchar(80)    NOT NULL,
    user_id       uuid,
    user_name     varchar(160),
    -- requêtes envoyées (une question peut appeler plusieurs outils)
    calls         smallint       NOT NULL DEFAULT 1,
    input_tokens  integer        NOT NULL DEFAULT 0,
    output_tokens integer        NOT NULL DEFAULT 0,
    cached_tokens integer        NOT NULL DEFAULT 0,
    cost_usd      numeric(12, 6) NOT NULL DEFAULT 0,
    -- contextes et outils retenus (help, data, reorder, dico…)
    topics        varchar(200),
    ok            boolean        NOT NULL DEFAULT true,
    error         varchar(300),
    created_at    timestamptz    NOT NULL DEFAULT now()
);
CREATE INDEX idx_ai_usage_tenant_month ON ai_usage (tenant_id, created_at DESC);
ALTER TABLE ai_usage ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ai_usage
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
