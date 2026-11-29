-- =====================================================================
-- IGS Pharma v2 - V3 : données de référence (devise XOF, droits, modèles
-- de profils, types de messages, listes, fournisseurs, catégories)
-- =====================================================================

-- Devise : uniquement le Franc CFA (BCEAO) au démarrage
INSERT INTO currencies (code, name, symbol, decimals, symbol_position)
VALUES ('XOF', 'Franc CFA (BCEAO)', 'FCFA', 0, 'AFTER');

INSERT INTO currency_denominations (id, currency_code, kind, value, label, sort_order)
VALUES (gen_random_uuid(), 'XOF', 'BANKNOTE', 10000, '10 000 F', 1),
       (gen_random_uuid(), 'XOF', 'BANKNOTE', 5000, '5 000 F', 2),
       (gen_random_uuid(), 'XOF', 'BANKNOTE', 2000, '2 000 F', 3),
       (gen_random_uuid(), 'XOF', 'BANKNOTE', 1000, '1 000 F', 4),
       (gen_random_uuid(), 'XOF', 'BANKNOTE', 500, '500 F (billet)', 5),
       (gen_random_uuid(), 'XOF', 'COIN', 500, '500 F (pièce)', 6),
       (gen_random_uuid(), 'XOF', 'COIN', 250, '250 F', 7),
       (gen_random_uuid(), 'XOF', 'COIN', 200, '200 F', 8),
       (gen_random_uuid(), 'XOF', 'COIN', 100, '100 F', 9),
       (gen_random_uuid(), 'XOF', 'COIN', 50, '50 F', 10),
       (gen_random_uuid(), 'XOF', 'COIN', 25, '25 F', 11),
       (gen_random_uuid(), 'XOF', 'COIN', 10, '10 F', 12),
       (gen_random_uuid(), 'XOF', 'COIN', 5, '5 F', 13),
       (gen_random_uuid(), 'XOF', 'COIN', 1, '1 F', 14);

-- ---------------------------------------------------------------------
-- Catalogue des droits (module:action)
-- ---------------------------------------------------------------------
INSERT INTO permissions (code, module, description, mobile_allowed, sort_order)
VALUES ('pos:sell', 'CAISSE', 'Vendre et encaisser', true, 10),
       ('pos:discount', 'CAISSE', 'Appliquer une remise (dans la limite du profil)', true, 11),
       ('pos:void', 'CAISSE', 'Annuler ou rembourser une vente', false, 12),
       ('sale:visa', 'CAISSE', 'Vente hors visa (sans impact sur le stock)', false, 13),
       ('rx:validate', 'CAISSE', 'Valider une ordonnance', true, 14),
       ('cash:session', 'CAISSE', 'Ouvrir et clôturer sa session de caisse', false, 15),
       ('cash:validate', 'CAISSE', 'Valider les clôtures de caisse', false, 16),
       ('catalog:read', 'CATALOGUE', 'Consulter le catalogue', true, 20),
       ('catalog:write', 'CATALOGUE', 'Créer et modifier les articles', false, 21),
       ('price:write', 'CATALOGUE', 'Modifier les prix', false, 22),
       ('stock:read', 'STOCK', 'Consulter le stock et les lots', true, 30),
       ('stock:adjust', 'STOCK', 'Ajuster le stock (avec motif)', false, 31),
       ('stock:decondition', 'STOCK', 'Déconditionner une boîte (détail CH)', true, 32),
       ('stock:reset', 'STOCK', 'Remise à zéro du stock (double validation)', false, 33),
       ('purchase:manage', 'ACHATS', 'Commandes fournisseurs et BL', false, 40),
       ('inventory:count', 'INVENTAIRE', 'Compter lors d''un inventaire', true, 50),
       ('inventory:validate', 'INVENTAIRE', 'Planifier, clôturer et analyser les inventaires', false, 51),
       ('conservation:record', 'CONFORMITE', 'Saisir les relevés (températures, compteur)', true, 60),
       ('report:regulatory', 'CONFORMITE', 'Rapports réglementaires', false, 61),
       ('credit:manage', 'CLIENTS', 'Bons, moratoires et tiers payant', false, 70),
       ('finance:read', 'FINANCE', 'Consulter la finance', false, 80),
       ('finance:write', 'FINANCE', 'Saisir dépenses, factures, banque', false, 81),
       ('hr:manage', 'RH', 'Dossiers du personnel, planning, congés', false, 90),
       ('payroll:read', 'RH', 'Consulter la paie', false, 91),
       ('payroll:manage', 'RH', 'Gérer la paie', false, 92),
       ('attendance:self', 'RH', 'Pointer et consulter son espace personnel', true, 93),
       ('users:manage', 'ADMIN', 'Créer des utilisateurs et les affecter aux profils', false, 100),
       ('settings:write', 'ADMIN', 'Paramètres de la pharmacie (documents, seuils)', false, 101),
       ('device:manage', 'ADMIN', 'Gérer les appareils', false, 102),
       ('audit:read', 'ADMIN', 'Consulter le journal d''audit', false, 103),
       ('import:run', 'ADMIN', 'Lancer des imports', false, 104),
       ('export:run', 'ADMIN', 'Exporter des données', false, 105);

-- ---------------------------------------------------------------------
-- Modèles de profils
-- ---------------------------------------------------------------------
INSERT INTO role_templates (code, name, description, sort_order)
VALUES ('TITULAIRE', 'Pharmacien titulaire', 'Titulaire = gérant = propriétaire : accès à tout', 1),
       ('ASSISTANT', 'Pharmacien assistant', 'Espace caissier + inventaire, validation d''ordonnance', 2),
       ('CAISSIER', 'Caissier', 'Vente, encaissement, sa session de caisse', 3),
       ('COMPTABLE', 'Comptable', 'Finance, comptabilité, trésorerie', 4),
       ('RH', 'Ressources humaines', 'Personnel, planning, congés, paie', 5),
       ('STAGIAIRE', 'Stagiaire', 'Préparation de vente soumise à validation, inventaires', 6),
       ('PERSONNEL', 'Personnel (entretien, vigile)', 'Espace personnel uniquement', 7);

-- Titulaire : tous les droits
INSERT INTO role_template_permissions (template_code, permission_code)
SELECT 'TITULAIRE', code FROM permissions;

INSERT INTO role_template_permissions (template_code, permission_code)
SELECT 'ASSISTANT', code FROM permissions
WHERE code IN ('pos:sell', 'pos:discount', 'pos:void', 'rx:validate', 'cash:session', 'catalog:read', 'stock:read',
               'stock:decondition', 'inventory:count', 'inventory:validate', 'conservation:record',
               'report:regulatory', 'credit:manage', 'attendance:self');

INSERT INTO role_template_permissions (template_code, permission_code)
SELECT 'CAISSIER', code FROM permissions
WHERE code IN ('pos:sell', 'pos:discount', 'cash:session', 'catalog:read', 'stock:read', 'stock:decondition',
               'inventory:count', 'conservation:record', 'credit:manage', 'attendance:self');

INSERT INTO role_template_permissions (template_code, permission_code)
SELECT 'COMPTABLE', code FROM permissions
WHERE code IN ('finance:read', 'finance:write', 'credit:manage', 'payroll:read', 'report:regulatory', 'audit:read',
               'export:run', 'attendance:self');

INSERT INTO role_template_permissions (template_code, permission_code)
SELECT 'RH', code FROM permissions
WHERE code IN ('hr:manage', 'payroll:read', 'payroll:manage', 'attendance:self', 'export:run');

INSERT INTO role_template_permissions (template_code, permission_code)
SELECT 'STAGIAIRE', code FROM permissions
WHERE code IN ('catalog:read', 'stock:read', 'inventory:count', 'conservation:record', 'attendance:self');

INSERT INTO role_template_permissions (template_code, permission_code)
SELECT 'PERSONNEL', code FROM permissions
WHERE code IN ('attendance:self');

-- ---------------------------------------------------------------------
-- Types de messages
-- ---------------------------------------------------------------------
INSERT INTO message_types (code, description, channels, mandatory)
VALUES ('TENANT_CREATED', 'Création d''une pharmacie (au titulaire)', '["EMAIL"]', true),
       ('USER_CREATED', 'Création d''un compte (identifiants provisoires)', '["EMAIL"]', true),
       ('PASSWORD_RESET', 'Réinitialisation du mot de passe', '["EMAIL"]', true),
       ('NEW_DEVICE_LOGIN', 'Connexion depuis un nouvel appareil', '["EMAIL","IN_APP"]', false),
       ('SCHEDULE_UPDATED', 'Mise à jour du planning', '["EMAIL","IN_APP","PUSH"]', false),
       ('PAYSLIP_PUBLISHED', 'Publication d''une fiche de paie', '["EMAIL","IN_APP","PUSH"]', false),
       ('LEAVE_DECISION', 'Décision sur une demande de congé', '["EMAIL","IN_APP","PUSH"]', false),
       ('LEAVE_REQUEST', 'Nouvelle demande de congé (au titulaire)', '["IN_APP","PUSH"]', false),
       ('STOCK_ALERT', 'Alerte de stock (rupture, péremption)', '["IN_APP"]', false),
       ('IMPORT_FINISHED', 'Fin d''un import', '["IN_APP"]', false),
       ('ATTENDANCE_OUT_OF_ZONE', 'Pointage hors zone (au titulaire)', '["IN_APP","PUSH","EMAIL"]', false),
       ('CASH_GAP', 'Écart de caisse (au titulaire)', '["IN_APP","PUSH"]', false),
       ('ANNOUNCEMENT', 'Annonce de la plateforme', '["IN_APP"]', false);

-- ---------------------------------------------------------------------
-- Listes de référence
-- ---------------------------------------------------------------------
INSERT INTO reference_values (id, list_type, code, label, sort_order)
VALUES (gen_random_uuid(), 'FORM', 'COMPRIME', 'Comprimé', 1),
       (gen_random_uuid(), 'FORM', 'COMPRIME_PELLICULE', 'Comprimé pelliculé', 2),
       (gen_random_uuid(), 'FORM', 'COMPRIME_EFFERVESCENT', 'Comprimé effervescent', 3),
       (gen_random_uuid(), 'FORM', 'COMPRIME_DISPERSIBLE', 'Comprimé dispersible', 4),
       (gen_random_uuid(), 'FORM', 'GELULE', 'Gélule', 5),
       (gen_random_uuid(), 'FORM', 'SIROP', 'Sirop', 6),
       (gen_random_uuid(), 'FORM', 'SUSPENSION_BUVABLE', 'Suspension buvable', 7),
       (gen_random_uuid(), 'FORM', 'SOLUTION_BUVABLE', 'Solution buvable', 8),
       (gen_random_uuid(), 'FORM', 'SACHET', 'Sachet', 9),
       (gen_random_uuid(), 'FORM', 'AMPOULE_INJECTABLE', 'Ampoule injectable', 10),
       (gen_random_uuid(), 'FORM', 'PERFUSION', 'Perfusion', 11),
       (gen_random_uuid(), 'FORM', 'COLLYRE', 'Collyre', 12),
       (gen_random_uuid(), 'FORM', 'GOUTTES', 'Gouttes', 13),
       (gen_random_uuid(), 'FORM', 'CREME', 'Crème', 14),
       (gen_random_uuid(), 'FORM', 'POMMADE', 'Pommade', 15),
       (gen_random_uuid(), 'FORM', 'GEL', 'Gel', 16),
       (gen_random_uuid(), 'FORM', 'SUPPOSITOIRE', 'Suppositoire', 17),
       (gen_random_uuid(), 'FORM', 'OVULE', 'Ovule', 18),
       (gen_random_uuid(), 'FORM', 'SPRAY', 'Spray / aérosol', 19),
       (gen_random_uuid(), 'FORM', 'DISPOSITIF', 'Dispositif médical', 20),
       (gen_random_uuid(), 'FORM', 'AUTRE', 'Autre', 99),
       (gen_random_uuid(), 'RETAIL_UNIT', 'COMPRIME', 'Comprimé', 1),
       (gen_random_uuid(), 'RETAIL_UNIT', 'PLAQUETTE', 'Plaquette', 2),
       (gen_random_uuid(), 'RETAIL_UNIT', 'GELULE', 'Gélule', 3),
       (gen_random_uuid(), 'RETAIL_UNIT', 'AMPOULE', 'Ampoule', 4),
       (gen_random_uuid(), 'RETAIL_UNIT', 'SACHET', 'Sachet', 5),
       (gen_random_uuid(), 'RETAIL_UNIT', 'UNITE', 'Unité', 6),
       (gen_random_uuid(), 'ADJUSTMENT_REASON', 'EXPIRED', 'Périmé / destruction', 1),
       (gen_random_uuid(), 'ADJUSTMENT_REASON', 'DAMAGED', 'Abîmé / cassé', 2),
       (gen_random_uuid(), 'ADJUSTMENT_REASON', 'SUPPLIER_RETURN', 'Retour fournisseur', 3),
       (gen_random_uuid(), 'ADJUSTMENT_REASON', 'THEFT_LOSS', 'Perte / vol', 4),
       (gen_random_uuid(), 'ADJUSTMENT_REASON', 'CORRECTION', 'Correction de saisie', 5),
       (gen_random_uuid(), 'ADJUSTMENT_REASON', 'FOUND', 'Produit retrouvé', 6),
       (gen_random_uuid(), 'ADJUSTMENT_REASON', 'OTHER', 'Autre', 99),
       (gen_random_uuid(), 'RUBRIC', 'R1', 'R1', 1),
       (gen_random_uuid(), 'RUBRIC', 'R2', 'R2', 2),
       (gen_random_uuid(), 'RUBRIC', 'R3', 'R3', 3),
       (gen_random_uuid(), 'RUBRIC', 'R4', 'R4', 4),
       (gen_random_uuid(), 'RUBRIC', 'R5', 'R5', 5),
       (gen_random_uuid(), 'TEAM', 'MATIN', 'Matin', 1),
       (gen_random_uuid(), 'TEAM', 'SOIR', 'Soir', 2),
       (gen_random_uuid(), 'TEAM', 'GARDE', 'Garde', 3);

-- ---------------------------------------------------------------------
-- Fournisseurs locaux (grossistes répartiteurs au Sénégal)
-- ---------------------------------------------------------------------
INSERT INTO global_suppliers (id, code, name, extranet_url)
VALUES (gen_random_uuid(), 'DUOPHARM', 'Duopharm', 'http://www.e-duopharm.sn/sitecde/jsp/index.jsp'),
       (gen_random_uuid(), 'SODIPHARM', 'Sodipharm', 'https://www.sodipharm.sn'),
       (gen_random_uuid(), 'LABOREX', 'Laborex Sénégal', 'http://www.laborex-senegal.com/fr/login'),
       (gen_random_uuid(), 'UBIPHARM', 'Ubipharm Sénégal', 'https://senegal.ubipharm.com/Identification'),
       (gen_random_uuid(), 'VIPPARA', 'VIP Parapharma', 'https://viparapharma.com');

-- ---------------------------------------------------------------------
-- Catégories prédéfinies
-- ---------------------------------------------------------------------
INSERT INTO global_categories (id, code, name, icon, sort_order)
VALUES (gen_random_uuid(), 'MEDICAMENTS', 'Médicaments', 'pill', 1),
       (gen_random_uuid(), 'ANTALGIQUES', 'Douleur et fièvre', 'thermometer', 2),
       (gen_random_uuid(), 'ANTIBIOTIQUES', 'Antibiotiques', 'capsule', 3),
       (gen_random_uuid(), 'ANTIPALUDEENS', 'Antipaludéens', 'shield', 4),
       (gen_random_uuid(), 'RHUME_TOUX', 'Rhume et toux', 'wind', 5),
       (gen_random_uuid(), 'DIGESTIF', 'Digestif', 'stomach', 6),
       (gen_random_uuid(), 'CARDIO_DIABETE', 'Cardiologie et diabète', 'heart', 7),
       (gen_random_uuid(), 'VITAMINES', 'Vitamines et compléments', 'leaf', 8),
       (gen_random_uuid(), 'DERMATOLOGIE', 'Dermatologie', 'droplet', 9),
       (gen_random_uuid(), 'OPHTALMO_ORL', 'Ophtalmologie et ORL', 'eye', 10),
       (gen_random_uuid(), 'PREMIERS_SOINS', 'Premiers soins', 'first-aid', 11),
       (gen_random_uuid(), 'MATERIEL_MEDICAL', 'Matériel médical', 'stethoscope', 12),
       (gen_random_uuid(), 'BEBE_MAMAN', 'Bébé et maman', 'baby', 13),
       (gen_random_uuid(), 'HYGIENE_BEAUTE', 'Hygiène et beauté', 'sparkles', 14),
       (gen_random_uuid(), 'PARAPHARMACIE', 'Parapharmacie', 'bag', 15);
