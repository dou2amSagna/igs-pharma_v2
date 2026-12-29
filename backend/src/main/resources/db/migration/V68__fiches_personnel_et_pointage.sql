-- =====================================================================
-- V68 : chaque compte d'une pharmacie a sa fiche du personnel (Mon espace, pointage), et le pointage se fait à
-- 300 m au plus du poste de pointage (caisse principale) ou de la pharmacie.
--
-- Fiches créées d'office pour les comptes actifs qui n'en ont pas, sauf les comptes de l'équipe IGS (test.igs).
-- Une fiche existante sans compte, au même téléphone, e-mail ou nom (sans ambiguïté), est reliée au lieu d'être
-- doublée. Contrat par défaut selon le profil, même règle que StaffFileService :
--   titulaire          : CDI, docteur en pharmacie
--   pharmacien assistant : CDI
--   caissier           : CDD
--   autres profils     : contrat de prestation
-- Les fiches créées sont « à compléter » : badge et rappel du titulaire dans l'espace RH. Rien n'est effacé.
-- =====================================================================

-- 1. Fiche créée d'office, que la RH doit compléter (sort de la liste dès qu'elle est enregistrée dans RH › Employés)
ALTER TABLE employees ADD COLUMN to_complete boolean NOT NULL DEFAULT false;

-- 2. Moyen de pointage : QR scanné, code à 6 chiffres tapé, ou position du téléphone seule
ALTER TABLE attendance_records ADD COLUMN method varchar(10) CHECK (method IN ('QR', 'CODE', 'GPS'));

-- 3. Rayon : 300 m par défaut et au plus. Les pharmacies restées à l'ancien défaut (200 m) passent à 300 m ; un
--    rayon plus large est ramené à 300 m, un rayon plus étroit que 50 m remonté à 50 m.
UPDATE tenants SET attendance_radius_m = 300 WHERE attendance_radius_m = 200 OR attendance_radius_m > 300;
UPDATE tenants SET attendance_radius_m = 50 WHERE attendance_radius_m < 50;
ALTER TABLE tenants ALTER COLUMN attendance_radius_m SET DEFAULT 300;

-- 4. Comparaison des noms et des téléphones (fonctions de cette migration seulement)
CREATE FUNCTION pg_temp.v68_name(s text) RETURNS text LANGUAGE sql IMMUTABLE AS $$
SELECT CASE WHEN length(n) < 3 THEN NULL ELSE n END
FROM (SELECT trim(regexp_replace(translate(lower(coalesce(s, '')),
                                           'àáâãäåçèéêëìíîïñòóôõöùúûüýÿ', 'aaaaaaceeeeiiiinooooouuuuyy'),
                                 '[^a-z0-9]+', ' ', 'g')) AS n) x
$$;
CREATE FUNCTION pg_temp.v68_phone(s text) RETURNS text LANGUAGE sql IMMUTABLE AS $$
SELECT CASE WHEN length(d) < 7 THEN NULL ELSE right(d, 9) END
FROM (SELECT regexp_replace(coalesce(s, ''), '\D', '', 'g') AS d) x
$$;

-- comptes concernés : actifs, hors comptes de l'équipe IGS, sans fiche reliée (même sortie)
CREATE TEMP TABLE v68_users ON COMMIT DROP AS
SELECT u.id, u.tenant_id, u.username, u.first_name, u.last_name, u.email, coalesce(u.phone, u.whatsapp) AS phone,
       u.matricule, u.job_title
FROM users u
WHERE u.status = 'ACTIVE'
  AND lower(u.username) NOT LIKE 'test.igs%'
  AND NOT EXISTS (SELECT 1 FROM employees e WHERE e.user_id = u.id);

-- 5. Fiches en activité sans compte qui correspondent à un seul compte : téléphone, sinon e-mail, sinon nom
CREATE TEMP TABLE v68_match ON COMMIT DROP AS
WITH cand AS (SELECT u.id AS user_id, e.id AS emp_id, 1 AS step
              FROM v68_users u
                       JOIN employees e ON e.tenant_id = u.tenant_id AND e.status = 'ACTIVE' AND e.user_id IS NULL
              WHERE pg_temp.v68_phone(u.phone) IS NOT NULL AND pg_temp.v68_phone(e.phone) = pg_temp.v68_phone(u.phone)
              UNION ALL
              SELECT u.id, e.id, 2
              FROM v68_users u
                       JOIN employees e ON e.tenant_id = u.tenant_id AND e.status = 'ACTIVE' AND e.user_id IS NULL
              WHERE nullif(trim(u.email), '') IS NOT NULL AND lower(trim(e.email)) = lower(trim(u.email))
              UNION ALL
              SELECT u.id, e.id, 3
              FROM v68_users u
                       JOIN employees e ON e.tenant_id = u.tenant_id AND e.status = 'ACTIVE' AND e.user_id IS NULL
              WHERE pg_temp.v68_name(u.first_name || ' ' || u.last_name) IS NOT NULL
                AND pg_temp.v68_name(e.first_name || ' ' || e.last_name) = pg_temp.v68_name(u.first_name || ' ' || u.last_name)),
     first_step AS (SELECT user_id, min(step) AS step FROM cand GROUP BY user_id),
     hits AS (SELECT c.user_id, count(DISTINCT c.emp_id) AS n, (array_agg(c.emp_id))[1] AS emp_id
              FROM cand c
                       JOIN first_step f ON f.user_id = c.user_id AND f.step = c.step
              GROUP BY c.user_id)
SELECT h.user_id, h.emp_id
FROM hits h
WHERE h.n = 1
  AND (SELECT count(*) FROM hits h2 WHERE h2.n = 1 AND h2.emp_id = h.emp_id) = 1;

UPDATE employees e
SET user_id    = m.user_id,
    updated_at = now()
FROM v68_match m
WHERE e.id = m.emp_id;

-- 6. Fiches créées d'office pour les autres comptes
CREATE TEMP TABLE v68_created ON COMMIT DROP AS
SELECT gen_random_uuid() AS id, u.id AS user_id, u.tenant_id, u.username,
       coalesce(nullif(trim(u.first_name), ''), '') AS first_name,
       CASE
           WHEN nullif(trim(u.last_name), '') IS NOT NULL THEN trim(u.last_name)
           WHEN nullif(trim(u.first_name), '') IS NULL THEN u.username
           ELSE '' END AS last_name,
       nullif(trim(u.phone), '') AS phone, nullif(trim(u.email), '') AS email, left(nullif(trim(u.matricule), ''), 30) AS matricule,
       coalesce(nullif(trim(u.job_title), ''),
                CASE p.level
                    WHEN 1 THEN 'Pharmacien titulaire'
                    WHEN 2 THEN 'Pharmacien assistant'
                    WHEN 3 THEN 'Caissier'
                    ELSE coalesce(p.role_name, 'Personnel') END) AS position,
       CASE p.level WHEN 1 THEN 'CDI' WHEN 2 THEN 'CDI' WHEN 3 THEN 'CDD' ELSE 'Contrat de prestation' END AS contract_type,
       p.level = 1 AS is_pharmacist,
       CASE WHEN p.level = 1 THEN 'Docteur en pharmacie' END AS qualification
FROM v68_users u
         CROSS JOIN LATERAL (SELECT CASE
                                        WHEN bool_or('TITULAIRE' IN (ro.code, ro.template_code)) THEN 1
                                        WHEN bool_or('ASSISTANT' IN (ro.code, ro.template_code)) THEN 2
                                        WHEN bool_or('CAISSIER' IN (ro.code, ro.template_code)) THEN 3
                                        ELSE 4 END AS level,
                                    min(ro.name) AS role_name
                             FROM user_roles ur
                                      JOIN roles ro ON ro.id = ur.role_id
                             WHERE ur.user_id = u.id) p
WHERE NOT EXISTS (SELECT 1 FROM v68_match m WHERE m.user_id = u.id);

INSERT INTO employees (id, tenant_id, first_name, last_name, phone, email, matricule, position, contract_type,
                       is_pharmacist, qualification, emp_category, user_id, to_complete, created_at, updated_at)
SELECT id, tenant_id, first_name, last_name, phone, email, matricule, position, contract_type,
       is_pharmacist, qualification, 'Employé', user_id, true, now(), now()
FROM v68_created;

-- 7. Rappel aux titulaires de chaque pharmacie concernée (hors comptes IGS) : fiches à compléter
INSERT INTO notifications (id, tenant_id, user_id, message_type, title, body, link, created_at)
SELECT gen_random_uuid(), o.tenant_id, o.id, 'EMPLOYEE_TO_COMPLETE',
       c.n || CASE WHEN c.n > 1 THEN ' fiches du personnel à compléter' ELSE ' fiche du personnel à compléter' END,
       'Chaque compte de la pharmacie a désormais sa fiche du personnel (Mon espace, pointage). Complétez-les dans '
           || 'RH › Employés : identité, date d''entrée, contrat, salaire. Contrat proposé : CDI pour le titulaire et '
           || 'le pharmacien assistant, CDD pour les caissiers, contrat de prestation pour les autres profils.',
       '/hr?tab=emp&todo=1', now()
FROM (SELECT tenant_id, count(*) AS n FROM v68_created GROUP BY tenant_id) c
         JOIN users o ON o.tenant_id = c.tenant_id AND o.status = 'ACTIVE' AND lower(o.username) NOT LIKE 'test.igs%'
WHERE EXISTS (SELECT 1
              FROM user_roles ur
                       JOIN roles ro ON ro.id = ur.role_id
              WHERE ur.user_id = o.id
                AND ro.code = 'TITULAIRE');

-- 8. Trace dans le journal d'audit de chaque pharmacie (une ligne par fiche créée ou reliée)
SELECT audit_append(c.tenant_id, 'SYSTEM', NULL, 'Migration V68', 'EMPLOYEE_AUTO_CREATED', 'Employee', c.id::text,
                    jsonb_build_object('username', c.username, 'contract', c.contract_type, 'position', c.position),
                    NULL, NULL, NULL)
FROM v68_created c;
SELECT audit_append(e.tenant_id, 'SYSTEM', NULL, 'Migration V68', 'EMPLOYEE_LINKED', 'Employee', e.id::text,
                    jsonb_build_object('username', u.username), NULL, NULL, NULL)
FROM v68_match m
         JOIN employees e ON e.id = m.emp_id
         JOIN users u ON u.id = m.user_id;
