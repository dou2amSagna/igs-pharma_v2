-- ---------------------------------------------------------------------------------------------------------------------
-- IGS Dico (menu « IGS Dico ») : accès réglé par la console IGS (onglet IGS Dico).
--   * formule d'une pharmacie : FREE (Gratuit), PREMIUM (Grand public Premium), PRO (Professionnel), suspension, échéance
--     (échéance passée = formule Gratuit) ; sans ligne, la pharmacie a la formule Pro (accès ouvert d'office) ;
--   * pour un utilisateur : formule propre (sinon celle de la pharmacie) ou suspension ;
--   * niveau d'un contenu (support PDF, leçon, document) quand IGS le change par rapport à IGS Dico ; référentiel commun.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE dico_tenant_access
(
    tenant_id  uuid PRIMARY KEY REFERENCES tenants (id) ON DELETE CASCADE,
    plan       varchar(10)  NOT NULL DEFAULT 'PRO' CHECK (plan IN ('FREE', 'PREMIUM', 'PRO')),
    suspended  boolean      NOT NULL DEFAULT false,
    reason     varchar(300),
    expires_on date,
    updated_at timestamptz  NOT NULL DEFAULT now(),
    updated_by varchar(160)
);
ALTER TABLE dico_tenant_access ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON dico_tenant_access
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE dico_user_access
(
    user_id    uuid PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    tenant_id  uuid         NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    plan       varchar(10) CHECK (plan IN ('FREE', 'PREMIUM', 'PRO')),
    suspended  boolean      NOT NULL DEFAULT false,
    updated_at timestamptz  NOT NULL DEFAULT now(),
    updated_by varchar(160)
);
CREATE INDEX idx_dico_user_access_tenant ON dico_user_access (tenant_id);
ALTER TABLE dico_user_access ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON dico_user_access
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE dico_content_access
(
    content_id varchar(120) PRIMARY KEY,
    access     varchar(10)  NOT NULL CHECK (access IN ('FREE', 'PREMIUM', 'PRO')),
    title      varchar(300),
    kind       varchar(30),
    updated_at timestamptz  NOT NULL DEFAULT now(),
    updated_by varchar(160)
);
