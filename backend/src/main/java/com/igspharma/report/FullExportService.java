package com.igspharma.report;

import com.igspharma.audit.AuditService;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import lombok.RequiredArgsConstructor;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.ResultSetMetaData;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Export complet en un clic (réversibilité des données) : une archive ZIP d'un fichier CSV par type de
 * données (séparateur « ; », UTF-8 avec BOM, en-têtes en français) et un LISEZ-MOI qui décrit chaque
 * fichier. Aucun mot de passe, code PIN, jeton ni clé n'est exporté. Les lignes sont lues en continu
 * (curseur) : la taille de la base ne change pas la mémoire utilisée.
 */
@Service
@RequiredArgsConstructor
public class FullExportService {

    private static final DateTimeFormatter D = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");

    /** Un fichier de l'archive : nom, description pour le LISEZ-MOI, requête (alias = en-têtes). */
    record Part(String file, String description, String sql) {
    }

    static final List<Part> PARTS = List.of(
            new Part("catalogue.csv", "Catalogue : fiches des articles, prix, seuils, stock et statut", """
                    select p.name as "Article", p.dosage as "Dosage", p.dci as "DCI", p.form as "Forme", p.packaging as "Conditionnement",
                           p.laboratory as "Laboratoire", c.name as "Catégorie", p.product_family as "Famille", p.internal_code as "Code",
                           (select string_agg(bc.code, '|' order by bc.code) from product_barcodes bc where bc.product_id = p.id) as "Codes-barres",
                           sh.code as "Rayon", p.purchase_price_box as "Prix d’achat (boîte)", p.sale_price_box as "Prix public (boîte)",
                           p.vat_rate as "TVA %", p.reorder_min as "Seuil minimum", p.reorder_max as "Stock maximum",
                           nullif(p.drug_schedule, 'NONE') as "Liste", p.rx_required as "Ordonnance obligatoire",
                           p.retail_enabled as "Vente au détail", p.retail_unit_label as "Unité au détail", p.units_per_box as "Unités par boîte",
                           p.retail_price as "Prix à l’unité",
                           coalesce((select sum(b.sealed_boxes) from batches b where b.product_id = p.id), 0) as "Stock (boîtes)",
                           coalesce((select sum(b.loose_units) from batches b where b.product_id = p.id), 0) as "Vrac (unités)",
                           (select min(b.expiry_date) from batches b where b.product_id = p.id and (b.sealed_boxes > 0 or b.loose_units > 0)) as "Prochaine péremption",
                           p.status as "Statut", p.legacy_ref as "Référence d’origine", p.created_at as "Créée le"
                    from products p left join categories c on c.id = p.category_id left join shelves sh on sh.id = p.shelf_id
                    where p.merged_into_id is null order by p.name"""),
            new Part("stock.csv", "Stock lot par lot : numéro, péremption, boîtes, vrac, coût, valeur, blocage", """
                    select p.name as "Article", p.dosage as "Dosage", p.internal_code as "Code", c.name as "Catégorie", sh.code as "Rayon",
                           b.lot_number as "Lot", b.expiry_date as "Péremption", b.sealed_boxes as "Boîtes", b.loose_units as "Vrac (unités)",
                           b.purchase_price_box as "Coût boîte",
                           b.sealed_boxes * b.purchase_price_box
                             + round(b.loose_units::numeric * b.purchase_price_box / case when p.retail_enabled then greatest(p.units_per_box, 1) else 1 end) as "Valeur (achat)",
                           p.sale_price_box as "Prix public", b.supplier_name as "Fournisseur", b.received_at as "Reçu le",
                           b.blocked as "Bloqué", b.blocked_reason as "Motif du blocage"
                    from batches b join products p on p.id = b.product_id left join categories c on c.id = p.category_id
                         left join shelves sh on sh.id = p.shelf_id
                    where b.sealed_boxes > 0 or b.loose_units > 0 order by p.name, b.expiry_date"""),
            new Part("mouvements-stock.csv", "Mouvements de stock : chaque entrée et sortie, avec son motif", """
                    select m.created_at as "Date", p.name as "Article", p.dosage as "Dosage", b.lot_number as "Lot", b.expiry_date as "Péremption",
                           m.movement_type as "Mouvement", m.reason as "Motif", m.boxes_delta as "Boîtes", m.units_delta as "Vrac (unités)",
                           m.comment as "Note", m.reference_type as "Type de pièce", m.reference_id as "Pièce", m.user_name as "Par"
                    from stock_movements m join products p on p.id = m.product_id left join batches b on b.id = m.batch_id
                    order by m.created_at, m.id"""),
            new Part("historique-prix.csv", "Historique des prix d’achat, de vente et de détail de chaque article", """
                    select h.changed_at as "Date", p.name as "Article", p.dosage as "Dosage", h.purchase_price_box as "Prix d’achat",
                           h.sale_price_box as "Prix public", h.retail_price as "Prix à l’unité", h.changed_by as "Par"
                    from price_history h join products p on p.id = h.product_id order by h.changed_at"""),
            new Part("ventes.csv", "Ventes (dispensations), ventes VISA et devis : montants, coût, remise, paiement, tiers payant, annulation", """
                    select s.number as "Numéro", coalesce(s.completed_at, s.created_at) as "Date", s.kind as "Type", s.status as "Statut",
                           s.customer_name as "Client", s.customer_phone as "Téléphone", s.cashier_name as "Encaissée par",
                           s.created_by as "Saisie par", s.team as "Équipe",
                           (select count(*) from sale_lines l where l.sale_id = s.id) as "Articles", s.subtotal as "Sous-total",
                           s.discount_total as "Remise", s.discount_approved_by as "Remise accordée par", s.total as "Total TTC",
                           s.cost_total as "Coût d’achat", tp.name as "Organisme", s.coverage_pct as "Prise en charge %",
                           s.payer_amount as "Part de l’organisme", s.patient_amount as "Part du patient", s.paid_amount as "Payé",
                           s.change_amount as "Rendu", s.prescription_number as "N° d’ordonnance", s.prescriber as "Prescripteur",
                           s.prescription_checked_by as "Ordonnance vérifiée par", s.notes as "Notes", s.voided_at as "Annulée le",
                           s.voided_by as "Annulée par", s.void_reason as "Motif d’annulation", s.offline_number as "N° hors ligne",
                           s.legacy_ref as "Référence d’origine"
                    from sales s left join third_party_payers tp on tp.id = s.payer_id
                    where s.status <> 'HELD' order by coalesce(s.completed_at, s.created_at)"""),
            new Part("ventes-lignes.csv", "Lignes des ventes : article, mode (boîte ou détail), quantité, prix, remise, TVA, coût, lots", """
                    select s.number as "Vente", coalesce(s.completed_at, s.created_at) as "Date", l.line_no as "Ligne", l.label as "Article",
                           case when l.mode = 'UNIT' then 'Détail' else 'Boîte' end as "Vendu en", l.quantity as "Quantité",
                           l.unit_price as "Prix unitaire", l.discount_amount as "Remise", l.vat_rate as "TVA %", l.line_total as "Total TTC",
                           l.unit_cost * l.quantity as "Coût d’achat", l.returned_qty as "Quantité retournée",
                           (select string_agg(coalesce(a ->> 'lotNumber', '?') || ' (' || coalesce(a ->> 'boxes', '0') || ' b. + '
                                              || coalesce(a ->> 'units', '0') || ' u.)', ', ')
                            from jsonb_array_elements(coalesce(l.allocations, '[]'::jsonb)) a) as "Lots"
                    from sale_lines l join sales s on s.id = l.sale_id
                    where s.status <> 'HELD' order by coalesce(s.completed_at, s.created_at), l.line_no"""),
            new Part("ventes-paiements.csv", "Moyens de paiement des ventes (y compris paiements combinés) et frais des opérateurs", """
                    select s.number as "Vente", p.created_at as "Date", p.method as "Moyen", p.amount as "Montant",
                           p.fee_amount as "Frais opérateur", p.reference as "Référence"
                    from sale_payments p join sales s on s.id = p.sale_id order by p.created_at"""),
            new Part("avoirs.csv", "Avoirs (retours clients) : vente d’origine, motif, remboursement, remise en stock", """
                    select n.number as "Numéro", n.created_at as "Date", s.number as "Vente", n.reason as "Motif", n.total as "Total TTC",
                           n.refund_method as "Remboursé par",
                           (select string_agg((x ->> 'method') || ' ' || (x ->> 'amount'), ' + ')
                              from jsonb_array_elements(n.refund_split) x) as "Détail du remboursement",
                           n.restocked as "Remis en stock", n.created_by as "Par"
                    from credit_notes n left join sales s on s.id = n.sale_id order by n.created_at"""),
            new Part("ordonnancier.csv", "Ordonnancier : médicaments sur liste délivrés sur ordonnance", """
                    select r.register_number as "N° de registre", r.dispensed_at as "Date", r.sale_number as "Vente", r.patient_name as "Patient",
                           r.patient_address as "Adresse", r.prescriber_name as "Prescripteur", r.prescriber_specialty as "Spécialité",
                           r.rx_date as "Date de l’ordonnance", r.rx_reference as "Référence", r.product_name as "Médicament",
                           r.drug_schedule as "Liste", r.quantity as "Quantité", r.lot_numbers as "Lots", r.dispensed_by as "Délivré par",
                           r.voided as "Annulée", r.void_reason as "Motif d’annulation"
                    from rx_register_entries r order by r.dispensed_at"""),
            new Part("clients.csv", "Clients et patients : coordonnées, plafond de crédit, solde (doit ou avoir)", """
                    select c.code as "Code", c.name as "Nom", c.phone as "Téléphone", c.whatsapp as "WhatsApp", c.email as "E-mail",
                           c.address as "Adresse", c.kind as "Type", c.credit_limit as "Plafond de crédit",
                           coalesce((select sum(case when m.type in ('CHARGE', 'ADJUSTMENT') then m.amount else -m.amount end)
                                     from account_movements m where m.account_type = 'CUSTOMER' and m.account_id = c.id), 0) as "Solde (doit si positif)",
                           c.active as "Actif", c.notes as "Note", c.created_at as "Créé le", c.legacy_ref as "Référence d’origine"
                    from customers c order by c.name"""),
            new Part("comptes-clients.csv", "Mouvements des comptes clients et organismes : crédits, règlements, avoirs, ajustements", """
                    select m.created_at as "Date", m.account_type as "Compte", coalesce(c.name, tp.name) as "Titulaire", m.type as "Mouvement",
                           m.amount as "Montant", m.method as "Moyen", m.reference as "Référence", s.number as "Vente",
                           m.comment as "Note", m.user_name as "Par"
                    from account_movements m left join customers c on m.account_type = 'CUSTOMER' and c.id = m.account_id
                         left join third_party_payers tp on m.account_type = 'PAYER' and tp.id = m.account_id
                         left join sales s on s.id = m.sale_id
                    order by m.created_at"""),
            new Part("commandes-clients.csv", "Commandes des clients : produits, acompte, statut, client prévenu", """
                    select o.number as "Numéro", o.created_at as "Date", o.customer_name as "Client", o.phone as "Téléphone",
                           o.lines::text as "Produits", o.total as "Estimation", o.deposit as "Acompte", o.status as "Statut",
                           o.notified_at as "Client prévenu le", s.number as "Vente", o.cancel_reason as "Annulation", o.notes as "Note"
                    from customer_orders o left join sales s on s.id = o.sale_id order by o.created_at"""),
            new Part("demandes-non-servies.csv", "Demandes non servies (manquants au comptoir)", """
                    select d.created_at as "Date", d.label as "Article", d.origin as "Origine", d.quantity as "Quantité",
                           d.customer_phone as "Téléphone du client", d.fulfilled_at as "Servie le", d.created_by as "Par"
                    from demand_items d order by d.created_at"""),
            new Part("prescripteurs.csv", "Prescripteurs", """
                    select p.name as "Nom", p.specialty as "Spécialité", p.order_number as "N° d’ordre", p.phone as "Téléphone",
                           p.facility as "Établissement", p.active as "Actif"
                    from prescribers p order by p.name"""),
            new Part("fournisseurs.csv", "Fournisseurs", """
                    select s.code as "Code", s.name as "Nom", s.customer_account as "N° de compte client", s.phone as "Téléphone",
                           s.email as "E-mail", s.address as "Adresse", s.lead_time_days as "Délai de livraison (jours)",
                           s.payment_terms_days as "Délai de paiement (jours)", s.min_order_amount as "Minimum de commande",
                           s.active as "Actif", s.notes as "Note"
                    from suppliers s order by s.name"""),
            new Part("commandes.csv", "Commandes aux fournisseurs", """
                    select o.number as "Numéro", s.name as "Fournisseur", o.status as "Statut", o.created_at as "Créée le",
                           o.sent_at as "Envoyée le", o.expected_at as "Attendue le", o.total_ht as "Total HT", o.total_vat as "TVA",
                           o.total_ttc as "Total TTC", o.notes as "Notes"
                    from purchase_orders o join suppliers s on s.id = o.supplier_id order by o.created_at"""),
            new Part("commandes-lignes.csv", "Lignes des commandes : quantités commandées et reçues, prix", """
                    select o.number as "Commande", l.label as "Article", l.quantity as "Commandé", l.received_qty as "Reçu",
                           l.unit_price as "Prix unitaire", l.vat_rate as "TVA %", l.line_total as "Total"
                    from purchase_order_lines l join purchase_orders o on o.id = l.order_id order by o.created_at, l.line_no"""),
            new Part("livraisons.csv", "Bons de livraison reçus des fournisseurs", """
                    select d.number as "Numéro", s.name as "Fournisseur", d.supplier_reference as "Référence fournisseur",
                           d.delivered_on as "Livré le", d.status as "Statut", d.total_ht as "Total HT", d.total_vat as "TVA",
                           d.total_ttc as "Total TTC", d.validated_at as "Validé le", d.validated_by as "Validé par", d.notes as "Notes"
                    from deliveries d join suppliers s on s.id = d.supplier_id order by d.delivered_on"""),
            new Part("livraisons-lignes.csv", "Lignes des bons de livraison : article, lot, péremption, quantités, prix", """
                    select d.number as "Livraison", coalesce(p.name, l.raw_label) as "Article", l.raw_code as "Code du fournisseur",
                           l.lot_number as "Lot", l.expiry_date as "Péremption", l.quantity as "Quantité", l.free_quantity as "Gratuits",
                           l.unit_price as "Prix unitaire", l.vat_rate as "TVA %", l.ignored as "Ignorée"
                    from delivery_lines l join deliveries d on d.id = l.delivery_id left join products p on p.id = l.product_id
                    order by d.delivered_on, l.line_no"""),
            new Part("retours-fournisseurs.csv", "Retours aux fournisseurs (périmés, défauts, rappels)", """
                    select r.number as "Numéro", s.name as "Fournisseur", r.status as "Statut", r.reason as "Motif", r.total as "Montant",
                           r.shipped_at as "Expédié le", r.credit_reference as "Avoir fournisseur", r.credited_amount as "Montant crédité",
                           r.credited_at as "Crédité le", r.created_at as "Créé le"
                    from supplier_returns r join suppliers s on s.id = r.supplier_id order by r.created_at"""),
            new Part("factures-fournisseurs.csv", "Factures des fournisseurs : montant, échéance, payé, reste", """
                    select s.name as "Fournisseur", i.supplier_invoice_number as "Référence", i.number as "N° interne",
                           i.invoice_date as "Émise le", i.due_date as "Échéance", i.total_ht as "Total HT", i.total_vat as "dont TVA",
                           i.total_ttc as "Montant", i.paid_amount as "Payé", i.total_ttc - i.paid_amount as "Reste", i.status as "Statut",
                           i.opening_balance as "Solde d’ouverture", i.notes as "Note"
                    from supplier_invoices i join suppliers s on s.id = i.supplier_id order by i.invoice_date"""),
            new Part("paiements-fournisseurs.csv", "Paiements des factures fournisseurs", """
                    select p.payment_date as "Date", s.name as "Fournisseur", i.supplier_invoice_number as "Facture", p.amount as "Montant",
                           p.method as "Moyen", ba.name as "Compte bancaire", p.reference as "Référence du paiement", p.created_by as "Par"
                    from supplier_payments p join suppliers s on s.id = p.supplier_id left join supplier_invoices i on i.id = p.invoice_id
                         left join bank_accounts ba on ba.id = p.bank_account_id
                    order by p.payment_date"""),
            new Part("caisses.csv", "Sessions de caisse : fond, attendu et compté, écart, validation", """
                    select cs.number as "Numéro", cs.cashier_name as "Caissier", cs.team as "Équipe", cs.opened_at as "Ouverte le",
                           cs.closed_at as "Clôturée le", cs.opening_float as "Fond de caisse", cs.expected_cash as "Espèces attendues",
                           cs.counted_cash as "Espèces comptées", cs.cash_difference as "Écart", cs.difference_reason as "Motif de l’écart",
                           cs.status as "Statut", cs.validated_at as "Revue le", cs.validated_by as "Revue par", cs.notes as "Note"
                    from cash_sessions cs order by cs.opened_at"""),
            new Part("caisses-mouvements.csv", "Mouvements de caisse : apports et retraits (vers le coffre, dépenses)", """
                    select m.created_at as "Date", cs.number as "Caisse", m.type as "Type", m.amount as "Montant", m.reason as "Motif",
                           m.user_name as "Par"
                    from cash_movements m join cash_sessions cs on cs.id = m.session_id order by m.created_at"""),
            new Part("releves.csv", "Relevés : températures (salle, réfrigérateur), compteurs d’électricité et autres", """
                    select r.recorded_at as "Date", t.label as "Relevé", r.value as "Valeur", t.unit as "Unité",
                           r.out_of_range as "Hors limites", r.comment as "Note", r.recorded_by as "Par"
                    from readings r join reading_types t on t.id = r.type_id order by r.recorded_at"""),
            new Part("depenses.csv", "Dépenses (charges, achats hors stock, salaires…)", """
                    select e.number as "Numéro", e.expense_date as "Date", ec.label as "Catégorie", e.label as "Libellé",
                           e.beneficiary as "Bénéficiaire", e.amount as "Montant", e.vat_amount as "dont TVA", e.payment_method as "Moyen",
                           e.paid_from as "Payé depuis", e.reference as "Référence", e.status as "Statut", e.cancel_reason as "Motif d’annulation"
                    from expenses e left join expense_categories ec on ec.id = e.category_id order by e.expense_date"""),
            new Part("banque-comptes.csv", "Comptes bancaires et solde de départ", """
                    select a.name as "Compte", a.bank_name as "Banque", a.account_number as "Numéro", a.opening_balance as "Solde de départ",
                           a.opening_date as "Au", a.active as "Actif"
                    from bank_accounts a order by a.name"""),
            new Part("banque-mouvements.csv", "Opérations bancaires : versements, retraits, virements, chèques, frais", """
                    select t.operation_date as "Date", a.name as "Compte", t.type as "Type", t.deposit_kind as "Nature du versement",
                           t.amount as "Montant", t.label as "Libellé", t.receipt_number as "N° de bordereau", t.created_by as "Par"
                    from bank_transactions t join bank_accounts a on a.id = t.bank_account_id order by t.operation_date"""),
            new Part("tiers-payant-organismes.csv", "Organismes de tiers payant (IPM, assurances, mutuelles)", """
                    select p.name as "Organisme", p.short_name as "Sigle", p.kind as "Type", p.default_coverage_pct as "Prise en charge %",
                           p.phone as "Téléphone", p.email as "E-mail", p.active as "Actif"
                    from third_party_payers p order by p.name"""),
            new Part("tiers-payant-adherents.csv", "Adhérents des organismes", """
                    select tp.name as "Organisme", m.name as "Adhérent", m.member_number as "N° d’adhérent", m.family_code as "Code famille",
                           m.coverage_pct as "Prise en charge %", m.valid_until as "Valable jusqu’au", m.active as "Actif"
                    from payer_members m join third_party_payers tp on tp.id = m.payer_id order by tp.name, m.name"""),
            new Part("tiers-payant-bordereaux.csv", "Bordereaux des organismes : total, rejeté, réglé", """
                    select i.number as "Numéro", tp.name as "Organisme", i.period_from as "Du", i.period_to as "Au", i.total as "Total",
                           i.rejected_amount as "Rejeté", i.paid_amount as "Réglé", i.status as "Statut", i.sent_at as "Envoyé le"
                    from payer_invoices i join third_party_payers tp on tp.id = i.payer_id order by i.period_from"""),
            new Part("inventaires.csv", "Inventaires : périmètre, statut, dates", """
                    select c.name as "Inventaire", c.scope as "Périmètre", c.location as "Emplacement", c.status as "Statut",
                           c.created_by as "Créé par", c.created_at as "Créé le", c.started_at as "Démarré le", c.closed_at as "Validé le",
                           c.closed_by as "Validé par", c.notes as "Notes"
                    from inventory_campaigns c order by c.created_at"""),
            new Part("inventaires-comptages.csv", "Comptages des inventaires : lot, rayon, quantités, personne, heure", """
                    select c.name as "Inventaire", p.name as "Article", p.dosage as "Dosage", b.lot_number as "Lot", b.expiry_date as "Péremption",
                           sh.code as "Rayon", k.counted_boxes as "Boîtes", k.counted_units as "Vrac (unités)", k.counted_by_name as "Compté par",
                           k.counted_at as "Heure"
                    from inventory_counts k join inventory_campaigns c on c.id = k.campaign_id join products p on p.id = k.product_id
                         left join batches b on b.id = k.batch_id left join shelves sh on sh.id = k.shelf_id
                    order by c.created_at, k.counted_at"""),
            new Part("inventaires-ecarts.csv", "Écarts des inventaires validés : attendu, compté, écart en unités et en valeur", """
                    select c.name as "Inventaire", p.name as "Article", b.lot_number as "Lot", r.expiry_date as "Péremption",
                           r.expected_units as "Attendu (unités)", r.counted_units as "Compté (unités)", r.diff_units as "Écart (unités)",
                           r.unit_cost as "Coût unitaire", r.value_diff as "Écart (valeur)"
                    from inventory_results r join inventory_campaigns c on c.id = r.campaign_id join products p on p.id = r.product_id
                         left join batches b on b.id = r.batch_id
                    order by c.created_at, p.name"""),
            new Part("rayons.csv", "Rayons : code, emplacement, nombre d’articles", """
                    select sh.code as "Rayon", sh.name as "Nom", sh.location as "Emplacement", sh.active as "Actif",
                           (select count(*) from products p where p.shelf_id = sh.id) as "Articles"
                    from shelves sh order by sh.code"""),
            new Part("categories.csv", "Catégories d’articles", """
                    select c.name as "Catégorie", pc.name as "Catégorie parente", c.active as "Active",
                           (select count(*) from products p where p.category_id = c.id) as "Articles"
                    from categories c left join categories pc on pc.id = c.parent_id order by c.name"""),
            new Part("personnel.csv", "Comptes du personnel : identifiant, nom, e-mail, profils, statut", """
                    select u.username as "Identifiant", trim(coalesce(u.first_name, '') || ' ' || coalesce(u.last_name, '')) as "Nom",
                           u.email as "E-mail", u.phone as "Téléphone", u.job_title as "Fonction", u.team as "Équipe",
                           (select string_agg(r.name, ', ') from user_roles ur join roles r on r.id = ur.role_id where ur.user_id = u.id) as "Profils",
                           u.status as "Statut", u.last_login_at as "Dernière connexion", u.created_at as "Depuis le"
                    from users u order by u.username"""),
            new Part("journal.csv", "Journal d’activité : qui a fait quoi, et le détail", """
                    select a.created_at as "Date", a.actor_name as "Par", a.action as "Action", a.entity_type as "Objet",
                           a.entity_id as "Identifiant", a.details::text as "Détail"
                    from audit_log a order by a.id"""),
            new Part("registre-du-personnel.csv", "Registre du personnel (Espace RH)", """
                    select e.matricule as "Matricule", trim(coalesce(e.first_name, '') || ' ' || coalesce(e.last_name, '')) as "Nom",
                           e.position as "Poste", e.contract_type as "Contrat", e.emp_category as "Catégorie", e.hire_date as "Date d’entrée",
                           e.trial_end as "Fin de période d’essai", e.contract_end as "Fin de contrat", e.exit_date as "Date de sortie",
                           e.exit_reason as "Motif de sortie", e.birth_date as "Date de naissance", e.id_number as "CNI",
                           e.ipres_no as "N° IPRES", e.css_no as "N° CSS", e.marital_status as "Situation", e.children as "Enfants",
                           e.phone as "Téléphone", e.address as "Adresse", e.base_salary as "Salaire de base", e.status as "Statut"
                    from employees e order by e.last_name, e.first_name"""),
            new Part("conges-absences.csv", "Congés et absences (Espace RH)", """
                    select trim(coalesce(e.first_name, '') || ' ' || coalesce(e.last_name, '')) as "Employé", l.type as "Type",
                           l.date_from as "Du", l.date_to as "Au", l.days as "Jours ouvrables", l.status as "État", l.reason as "Note",
                           l.created_by as "Demandé par", l.decided_by as "Traité par", l.decision_note as "Réponse"
                    from hr_leaves l join employees e on e.id = l.employee_id order by l.date_from"""),
            new Part("pointages.csv", "Pointages : arrivée et départ, distance à la pharmacie, contrôle du QR", """
                    select a.user_name as "Employé", a.recorded_at as "Date", a.kind as "Sens", a.location_status as "Position",
                           a.distance_m as "Distance (m)", a.radius_m as "Rayon autorisé (m)", a.qr_verified as "QR vérifié",
                           a.channel as "Canal", a.note as "Note"
                    from attendance_records a order by a.recorded_at"""),
            new Part("plannings.csv", "Planning du personnel : jours, horaires, gardes", """
                    select trim(coalesce(e.first_name, '') || ' ' || coalesce(e.last_name, '')) as "Employé", s.date as "Jour",
                           s.start_time as "Début", s.end_time as "Fin", s.guard as "Garde", s.post as "Poste"
                    from schedules s join employees e on e.id = s.employee_id order by s.date, s.start_time"""),
            new Part("livre-de-paie.csv", "Livre de paie (bulletins)", """
                    select ps.period as "Mois", ps.number as "Bulletin", ps.employee_name as "Employé", ps.gross as "Salaire brut",
                           ps.net as "Net", ps.net_to_pay as "Net à payer", ps.employer_cost as "Coût employeur", r.status as "Statut de la paie"
                    from payslips ps join pay_runs r on r.id = ps.run_id order by ps.period, ps.employee_name"""),
            new Part("gardes.csv", "Gardes et permanences de la pharmacie", """
                    select d.kind as "Type", d.date_from as "Du", d.date_to as "Au", d.start_time as "Début", d.end_time as "Fin",
                           d.phone as "Téléphone", d.notes as "Note"
                    from pharmacy_duties d order by d.date_from"""),
            new Part("archive-ancien-logiciel.csv", "Lignes reprises de l’ancien logiciel sans équivalent direct (journal, détails de caisse…)", """
                    select r.source as "Logiciel", r.kind as "Type", r.legacy_ref as "Référence", r.occurred_at as "Date", r.actor as "Par",
                           r.summary as "Résumé", r.data::text as "Données"
                    from legacy_records r order by r.kind, r.occurred_at""")
    );

    private final JdbcTemplate jdbc;
    private final TenantRepository tenants;
    private final AuditService audit;

    public String filename() {
        Tenant t = tenant();
        return "igs-pharma-" + t.getCode().toLowerCase() + "-" + LocalDateTime.now(zone(t)).format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm")) + ".zip";
    }

    /** Écrit l'archive dans le flux (non fermé : le conteneur web le ferme). */
    @Transactional
    public void write(OutputStream target) throws IOException {
        Tenant t = tenant();
        ZoneId zone = zone(t);
        JdbcTemplate cursor = new JdbcTemplate(jdbc.getDataSource());
        cursor.setFetchSize(2000);
        Map<String, Long> counts = new LinkedHashMap<>();
        ZipOutputStream zip = new ZipOutputStream(target, StandardCharsets.UTF_8);
        for (Part part : PARTS) {
            zip.putNextEntry(new ZipEntry(part.file()));
            counts.put(part.file(), writeCsv(cursor, part.sql(), new NonClosing(zip), zone));
            zip.closeEntry();
        }
        zip.putNextEntry(new ZipEntry("LISEZ-MOI.txt"));
        zip.write(readme(t, zone, counts).getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
        zip.finish();
        zip.flush();
        audit.record("FULL_EXPORT", "Tenant", t.getId(), Map.of("files", counts.size(),
                "rows", counts.values().stream().mapToLong(Long::longValue).sum()));
    }

    private static long writeCsv(JdbcTemplate cursor, String sql, OutputStream out, ZoneId zone) throws IOException {
        out.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}); // BOM : Excel ouvre le fichier en UTF-8
        Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        CSVPrinter printer = new CSVPrinter(writer, CSVFormat.DEFAULT.builder().setDelimiter(';').setQuoteMode(org.apache.commons.csv.QuoteMode.MINIMAL).build());
        long[] n = {0};
        try {
            cursor.query(sql, rs -> {
                try {
                    ResultSetMetaData md = rs.getMetaData();
                    if (n[0] == 0) {
                        List<String> headers = new ArrayList<>();
                        for (int i = 1; i <= md.getColumnCount(); i++) {
                            headers.add(md.getColumnLabel(i));
                        }
                        printer.printRecord(headers);
                    }
                    List<Object> row = new ArrayList<>(md.getColumnCount());
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        row.add(format(rs.getObject(i), zone));
                    }
                    printer.printRecord(row);
                    n[0]++;
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
            if (n[0] == 0) {
                printer.printRecord(headersOf(sql));
            }
            printer.flush();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        return n[0];
    }

    /** En-têtes d'un fichier vide, lus dans les alias de la requête. */
    static List<String> headersOf(String sql) {
        List<String> out = new ArrayList<>();
        var m = java.util.regex.Pattern.compile("as \"([^\"]+)\"").matcher(sql);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    static Object format(Object v, ZoneId zone) {
        if (v == null) {
            return "";
        }
        if (v instanceof Timestamp ts) {
            return DT.format(ts.toInstant().atZone(zone));
        }
        if (v instanceof java.time.OffsetDateTime o) {
            return DT.format(o.atZoneSameInstant(zone));
        }
        if (v instanceof Date d) {
            return D.format(d.toLocalDate());
        }
        if (v instanceof Boolean b) {
            return b ? "oui" : "non";
        }
        if (v instanceof BigDecimal b) {
            return b.stripTrailingZeros().toPlainString().replace('.', ',');
        }
        if (v instanceof Double || v instanceof Float) {
            return BigDecimal.valueOf(((Number) v).doubleValue()).stripTrailingZeros().toPlainString().replace('.', ',');
        }
        return v.toString();
    }

    private String readme(Tenant t, ZoneId zone, Map<String, Long> counts) {
        StringBuilder sb = new StringBuilder();
        sb.append("Données de ").append(t.getName()).append(" (").append(t.getCode()).append(") exportées par IGS Pharma le ")
                .append(LocalDateTime.now(zone).format(STAMP)).append(".\r\n");
        sb.append("Chaque fichier CSV s’ouvre dans Excel ou LibreOffice (séparateur « ; », encodage UTF-8). Montants en ")
                .append(t.getCurrencyCode() == null ? "FCFA" : t.getCurrencyCode()).append(", nombres décimaux avec une virgule.\r\n");
        sb.append("Aucun mot de passe, code PIN, jeton ni clé ne figure dans ces fichiers.\r\n\r\n");
        for (Part p : PARTS) {
            long n = counts.getOrDefault(p.file(), 0L);
            sb.append(p.file()).append(" : ").append(p.description()).append(" (").append(n).append(n > 1 ? " lignes" : " ligne").append(").\r\n");
        }
        sb.append("\r\nConservez cette archive au moins 10 ans (obligations comptables et ordonnancier).\r\n");
        return sb.toString();
    }

    private Tenant tenant() {
        return tenants.findById(TenantContext.requireTenantId()).orElseThrow();
    }

    private static ZoneId zone(Tenant t) {
        return ZoneId.of(t.getTimezone() == null ? "Africa/Dakar" : t.getTimezone());
    }

    /** Laisse l'archive ouverte quand l'écrivain CSV d'un fichier est fermé. */
    private static final class NonClosing extends FilterOutputStream {
        NonClosing(OutputStream out) {
            super(out);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
        }

        @Override
        public void close() throws IOException {
            flush();
        }
    }
}
