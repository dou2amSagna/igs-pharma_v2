package com.igspharma.datareset;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Ce que la réinitialisation des données retire, groupe par groupe (une case à cocher par groupe), et ce qu'elle ne
 * touche jamais. L'ordre des groupes et des tables est l'ordre d'effacement : les lignes qui en référencent d'autres
 * partent avant elles ; la restauration suit l'ordre inverse.
 * <p>
 * Toute table rattachée à une pharmacie doit figurer dans un groupe ou dans {@link #KEPT_TABLES} (vérifié par
 * DataResetIT) : une nouvelle table oubliée ici ferait échouer le test.
 */
public final class DataResetPlan {

    private DataResetPlan() {
    }

    /** Groupes dans l'ordre d'effacement. */
    public enum Category { ALERTS, SALES, APPRO, ORDERS, FINANCE, INVENTORIES, DEPOTS, SESSIONS, CUSTOMERS, STOCK }

    /** DELETE : lignes retirées ; ZERO : lignes gardées, quantité remise à zéro ; STOCK_LOTS : lots retirés, sauf ceux
     *  encore cités par une pièce gardée (BL, inventaire, retour), gardés à zéro. */
    enum Mode { DELETE, ZERO, STOCK_LOTS }

    /**
     * Table d'un groupe. Pour ZERO et STOCK_LOTS : {@code key} = clé de la ligne, {@code zeroSet} = remise à zéro,
     * {@code zeroWhere} = lignes concernées (alias t), {@code restoreColumns} = colonnes remises à la restauration.
     */
    record Step(String table, Mode mode, String key, String zeroSet, String zeroWhere, List<String> restoreColumns,
                Map<String, String> revivedAtZero) {
        static Step delete(String table) {
            return new Step(table, Mode.DELETE, null, null, null, List.of(), Map.of());
        }
    }

    /**
     * STOCK_LOTS : un lot archivé qu'une pièce restaurée cite (BL, retour, inventaire revenus sans le stock) revient à
     * zéro, avec ces valeurs ; le stock reste à zéro et la restauration du stock lui rendra ses quantités.
     */
    static final Map<String, String> LOT_AT_ZERO = Map.of("sealed_boxes", "0", "loose_units", "0", "deficit", "false");

    /** Chiffre clé montré avant la réinitialisation : une requête avec un seul paramètre (la pharmacie). */
    record Headline(String label, String kind, String sql) {
        static Headline count(String label, String table) {
            return new Headline(label, "count", "select count(*) from " + table + " where tenant_id = ?");
        }
    }

    record Group(Category code, String label, String description, boolean defaultOn, Set<Category> requires,
                 List<Step> steps, List<String> docTypes, List<Headline> headlines) {
    }

    private static final String SALE_KINDS = "kind in ('SALE', 'VISA')";

    public static final List<Group> GROUPS = List.of(
            new Group(Category.ALERTS, "Notifications et alertes produits",
                    "Notifications de l'équipe (ventes hors stock, remises, BL...) et alertes produits (à retourner, ruptures).",
                    true, Set.of(),
                    steps("notifications", "product_alert_log", "product_flags"), List.of(),
                    List.of(Headline.count("Notifications", "notifications"),
                            Headline.count("Alertes produits", "product_flags"))),
            new Group(Category.SALES, "Ventes et chiffre d'affaires",
                    "Ventes (y compris hors stock et VISA), proformas, avoirs et retours clients, crédits et règlements clients, "
                            + "factures de tiers payant, commandes clients, file de dispensation, ordonnancier des ventes, "
                            + "historique des ventes repris d'un ancien logiciel. Le chiffre d'affaires repart de zéro.",
                    true, Set.of(),
                    steps("rx_register_entries", "payer_invoice_lines", "payer_invoices", "customer_reminders",
                            "dispensing_tickets", "shop_orders", "customer_orders", "credit_notes", "account_movements",
                            "payment_reconciliations", "financial_audit_reviews", "sync_operations", "sales_history_months",
                            "sale_payments", "sale_lines", "sales"),
                    List.of("V", "HV", "PF", "AV", "ORD", "CC", "BAV", "DSP", "FT"),
                    List.of(new Headline("Ventes", "count", "select count(*) from sales where tenant_id = ? and " + SALE_KINDS),
                            new Headline("Chiffre d'affaires", "money", "select coalesce(sum(total), 0) from sales where tenant_id = ? "
                                    + "and status = 'COMPLETED' and " + SALE_KINDS),
                            new Headline("Première vente", "date", "select min(coalesce(completed_at, created_at)) from sales "
                                    + "where tenant_id = ? and " + SALE_KINDS),
                            new Headline("Dernière vente", "date", "select max(coalesce(completed_at, created_at)) from sales "
                                    + "where tenant_id = ? and " + SALE_KINDS),
                            new Headline("Proformas et devis", "count", "select count(*) from sales where tenant_id = ? and not " + SALE_KINDS),
                            Headline.count("Avoirs et retours", "credit_notes"),
                            Headline.count("Crédits et règlements clients", "account_movements"),
                            Headline.count("Inscriptions à l'ordonnancier", "rx_register_entries"))),
            new Group(Category.APPRO, "Approvisionnements : BL, factures et retours fournisseurs",
                    "Bons de livraison (et leurs brouillons), factures et règlements fournisseurs, retours fournisseurs.",
                    true, Set.of(),
                    steps("supplier_return_lines", "supplier_returns", "supplier_payments", "supplier_settlements", "supplier_invoices",
                            "delivery_lines", "deliveries", "purchase_drafts"),
                    List.of("BL", "FF", "RF", "RG"),
                    List.of(Headline.count("Bons de livraison", "deliveries"),
                            Headline.count("Factures fournisseurs", "supplier_invoices"),
                            Headline.count("Règlements fournisseurs", "supplier_payments"),
                            Headline.count("Retours fournisseurs", "supplier_returns"),
                            Headline.count("Brouillons de BL", "purchase_drafts"))),
            new Group(Category.ORDERS, "Commandes fournisseurs",
                    "Bons de commande (envoyés, brouillons, propositions de fin de caisse) et produits demandés par les clients.",
                    true, Set.of(),
                    steps("purchase_order_lines", "purchase_orders", "demand_items"),
                    List.of("BC"),
                    List.of(Headline.count("Bons de commande", "purchase_orders"),
                            Headline.count("Produits demandés", "demand_items"))),
            new Group(Category.FINANCE, "Dépenses, banque et écritures",
                    "Dépenses, opérations bancaires, chèques émis et écritures comptables saisies. Comptes bancaires, "
                            + "catégories et charges récurrentes restent.",
                    false, Set.of(),
                    steps("recurring_charge_runs", "expenses", "bank_transactions", "journal_lines", "journal_entries", "cheques"),
                    List.of("DP", "EC"),
                    List.of(Headline.count("Dépenses", "expenses"),
                            new Headline("Montant des dépenses", "money", "select coalesce(sum(amount), 0) from expenses "
                                    + "where tenant_id = ? and coalesce(status, '') <> 'CANCELLED'"),
                            Headline.count("Opérations bancaires", "bank_transactions"),
                            Headline.count("Écritures comptables", "journal_entries"),
                            Headline.count("Chèques émis", "cheques"))),
            new Group(Category.INVENTORIES, "Inventaires et contrôles de stock",
                    "Inventaires (comptages, résultats, téléphones), contrôles de stock après caisse, ajustements par téléphone.",
                    true, Set.of(),
                    steps("inventory_counts", "inventory_results", "inventory_unknowns", "inventory_counters",
                            "inventory_phone_sessions", "inventory_campaigns", "stock_control_counts", "stock_control_counters",
                            "stock_control_items", "stock_control_lines", "stock_controls", "stock_adjust_entries", "stock_adjust_links"),
                    List.of("CTL"),
                    List.of(Headline.count("Inventaires", "inventory_campaigns"),
                            Headline.count("Comptages", "inventory_counts"),
                            Headline.count("Contrôles de stock", "stock_controls"),
                            Headline.count("Ajustements par téléphone", "stock_adjust_entries"))),
            new Group(Category.DEPOTS, "Dépôts : stock et activité",
                    "Stock des dépôts, transferts, ventes, caisses, dépenses et versements des dépôts. Les dépôts et leurs gérants restent.",
                    false, Set.of(),
                    steps("depot_sale_lines", "depot_sales", "depot_expenses", "depot_remittances", "depot_sessions",
                            "depot_transfer_lines", "depot_transfers", "depot_stock", "depot_journal"),
                    List.of(),
                    List.of(Headline.count("Ventes des dépôts", "depot_sales"),
                            Headline.count("Transferts", "depot_transfers"),
                            new Headline("Lignes de stock des dépôts", "count", "select count(*) from depot_stock where tenant_id = ? "
                                    + "and coalesce(quantity, 0) <> 0"),
                            Headline.count("Caisses des dépôts", "depot_sessions"))),
            new Group(Category.SESSIONS, "Sessions de caisse",
                    "Ouvertures et clôtures de caisse, comptages des billets, relevés (températures, Woyofal), entrées et sorties de caisse.",
                    true, Set.of(Category.SALES),
                    steps("readings", "cash_counts", "cash_movements", "cash_sessions"),
                    List.of("SH"),
                    List.of(Headline.count("Caisses (sessions)", "cash_sessions"),
                            Headline.count("Relevés", "readings"),
                            Headline.count("Entrées et sorties de caisse", "cash_movements"))),
            new Group(Category.CUSTOMERS, "Clients, prescripteurs et tiers payants",
                    "Fiches clients, prescripteurs, tiers payants (IPM, assurances) et adhérents créés pendant l'essai.",
                    false, Set.of(Category.SALES),
                    steps("payer_members", "customers", "prescribers", "third_party_payers"),
                    List.of(),
                    List.of(Headline.count("Clients", "customers"),
                            Headline.count("Prescripteurs", "prescribers"),
                            Headline.count("Tiers payants", "third_party_payers"),
                            Headline.count("Adhérents", "payer_members"))),
            new Group(Category.STOCK, "Stock à zéro",
                    "Lots, quantités en rayon et en réserve, mouvements de stock. Les fiches produits, prix et rayons restent : "
                            + "faites ensuite l'inventaire de démarrage.",
                    true, Set.of(),
                    List.of(Step.delete("stock_movements"), Step.delete("reserve_transfers"),
                            new Step("product_reserves", Mode.ZERO, "product_id", "reserve_boxes = 0",
                                    "t.reserve_boxes <> 0", List.of("reserve_boxes"), Map.of()),
                            new Step("batches", Mode.STOCK_LOTS, "id",
                                    "sealed_boxes = 0, loose_units = 0, deficit = false, updated_at = now(), version = coalesce(version, 0) + 1",
                                    "(t.sealed_boxes <> 0 or t.loose_units <> 0 or t.deficit)",
                                    List.of("sealed_boxes", "loose_units", "deficit", "updated_at", "version"), LOT_AT_ZERO)),
                    List.of(),
                    List.of(new Headline("Lots en stock", "count", "select count(*) from batches where tenant_id = ? "
                                    + "and (sealed_boxes <> 0 or loose_units <> 0)"),
                            new Headline("Boîtes en stock", "count", "select coalesce(sum(sealed_boxes), 0) from batches where tenant_id = ?"),
                            new Headline("Valeur du stock (prix d'achat)", "money", """
                                    select coalesce(round(sum((b.sealed_boxes + b.loose_units::numeric / greatest(coalesce(p.units_per_box, 1), 1))
                                           * coalesce(b.purchase_price_box, p.purchase_price_box, 0))), 0)
                                    from batches b join products p on p.id = b.product_id where b.tenant_id = ?"""),
                            new Headline("Boîtes en réserve", "count", "select coalesce(sum(reserve_boxes), 0) from product_reserves where tenant_id = ?"),
                            Headline.count("Mouvements de stock", "stock_movements"))));

    /**
     * Tables jamais touchées : comptes, profils et droits, paramètres et présentation des documents, catalogue (fiches,
     * codes, prix, rayons, promotions), fournisseurs, comptes bancaires, personnel et paie, messagerie, courrier,
     * documents, journal d'audit, historique des reprises, postes et appareils. document_sequences n'est remise à 1 que
     * si on le demande (pour les seuls documents des groupes effacés).
     */
    public static final Set<String> KEPT_TABLES = Set.of(
            "accounting_settings", "ai_usage", "attendance_records", "audit_log", "bank_accounts", "business_cards",
            "catalog_contributions", "categories", "chart_accounts", "chat_members", "chat_messages", "chat_threads",
            "cheque_books", "commercial_documents", "commercial_payments", "commercial_sends", "counters", "custom_field_definitions", "data_reset_rows", "data_resets", "depot_users", "depots",
            "device_enrollments", "devices", "dico_tenant_access", "dico_user_access", "document_sequences",
            "email_attachments", "email_outbox", "employee_contracts", "employees", "expense_categories", "holidays",
            "hr_advances", "hr_leaves", "hr_punch_marks", "hr_savings", "hr_settings", "import_jobs", "legacy_records",
            "mail_register", "media", "message_campaigns", "office_documents", "official_documents", "pay_payments",
            "pay_runs", "payment_method_settings", "payslips", "pharmacy_duties", "planning_publications",
            "planning_requests", "price_history", "product_barcodes", "product_supplier_codes", "products",
            "promotion_items", "promotions", "reading_types", "recurring_charges", "refresh_tokens", "role_permissions",
            "roles", "schedules", "service_notes", "shelves", "shop_items", "shop_settings", "staff_requests",
            "supervision_cameras", "suppliers", "tenant_branding", "tenant_denominations", "user_permission_overrides",
            "user_roles", "users", "whatsapp_outbox", "whatsapp_settings", "workstations");

    /** Registres protégés par un déclencheur : une ligne n'en sort qu'après avoir été copiée dans l'archive. */
    static final Set<String> GUARDED_TABLES = Set.of("rx_register_entries", "journal_lines");

    private static final Map<Category, Group> BY_CODE = GROUPS.stream()
            .collect(Collectors.toMap(Group::code, g -> g, (a, b) -> a, () -> new java.util.EnumMap<>(Category.class)));

    static Group group(Category c) {
        return BY_CODE.get(c);
    }

    /** Toutes les tables retirées ou remises à zéro par au moins un groupe. */
    public static Set<String> resetTables() {
        return GROUPS.stream().flatMap(g -> g.steps().stream().map(Step::table))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** Groupes qui doivent revenir avec {@code c} quand ils ont été archivés ensemble (ventes ← caisses, clients). */
    static Set<Category> neededToRestore(Category c) {
        EnumSet<Category> out = EnumSet.noneOf(Category.class);
        for (Group g : GROUPS) {
            if (g.requires().contains(c)) {
                out.add(g.code());
            }
        }
        return out;
    }

    static Category parse(String code) {
        return Arrays.stream(Category.values()).filter(c -> c.name().equalsIgnoreCase(code == null ? "" : code.trim()))
                .findFirst().orElse(null);
    }

    private static List<Step> steps(String... tables) {
        return Stream.of(tables).map(Step::delete).toList();
    }
}
