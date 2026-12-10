-- Messagerie interne de la pharmacie : conversations directes et de groupe, fichiers, notes vocales, journal des
-- appels audio / vidéo (WebRTC, signalisation par le serveur).

CREATE TABLE chat_threads
(
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES tenants (id),
    kind            varchar(10)  NOT NULL CHECK (kind IN ('DIRECT', 'GROUP')),
    title           varchar(120),
    -- conversation directe : les deux identifiants triés, pour la retrouver sans doublon
    direct_key      varchar(80),
    created_by      uuid,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    last_message_at timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, direct_key)
);
CREATE INDEX idx_chat_threads_last ON chat_threads (tenant_id, last_message_at DESC);
ALTER TABLE chat_threads ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON chat_threads
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE chat_members
(
    thread_id    uuid        NOT NULL REFERENCES chat_threads (id) ON DELETE CASCADE,
    user_id      uuid        NOT NULL REFERENCES users (id),
    tenant_id    uuid        NOT NULL REFERENCES tenants (id),
    role         varchar(10) NOT NULL DEFAULT 'MEMBER' CHECK (role IN ('ADMIN', 'MEMBER')),
    joined_at    timestamptz NOT NULL DEFAULT now(),
    last_read_at timestamptz,
    muted        boolean     NOT NULL DEFAULT false,
    left_at      timestamptz,
    PRIMARY KEY (thread_id, user_id)
);
CREATE INDEX idx_chat_members_user ON chat_members (user_id);
ALTER TABLE chat_members ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON chat_members
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));

CREATE TABLE chat_messages
(
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants (id),
    thread_id    uuid         NOT NULL REFERENCES chat_threads (id) ON DELETE CASCADE,
    sender_id    uuid,
    sender_name  varchar(160),
    kind         varchar(10)  NOT NULL CHECK (kind IN ('TEXT', 'FILE', 'IMAGE', 'VOICE', 'CALL', 'SYSTEM')),
    body         varchar(4000),
    media_id     uuid,
    file_name    varchar(250),
    file_size    bigint,
    mime         varchar(120),
    duration_sec integer,
    reply_to     uuid,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    edited_at    timestamptz,
    deleted_at   timestamptz
);
CREATE INDEX idx_chat_messages_thread ON chat_messages (thread_id, created_at DESC);
ALTER TABLE chat_messages ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON chat_messages
    USING (app_tenant_matches(tenant_id)) WITH CHECK (app_tenant_matches(tenant_id));
