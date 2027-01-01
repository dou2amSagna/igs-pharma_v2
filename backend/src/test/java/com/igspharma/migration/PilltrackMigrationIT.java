package com.igspharma.migration;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Reprise PillTrack depuis une archive d'export fictive (format réel : « ; », UTF-8 avec BOM, en-têtes français). */
class PilltrackMigrationIT extends IntegrationTest {

    @Autowired PilltrackMigrationService migration;
    @Autowired TenantRepository tenants;
    @Autowired TenantAdminService tenantAdmin;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.igspharma.pos.SaleService sales;
    @Autowired com.igspharma.catalog.CatalogService catalog;
    @Autowired com.igspharma.pos.CustomerOrderService customerOrders;

    private Tenant tenant;

    @BeforeEach
    void setUp() {
        tenant = tenants.findByCodeIgnoreCase("PH-PT-0001").orElseGet(() -> {
            TenantContext.call(TenantContext.system(null, null), () -> tenantAdmin.create(
                    new TenantDtos.CreateTenantRequest("PH-PT-0001", new TenantDtos.TenantInfoRequest("Pharmacie Reprise PillTrack",
                            null, null, null, null, null, null, null, "Dakar", null, null, null, null, null, null, null),
                            null, null, null, null, null, null, null,
                            new TenantDtos.OwnerRequest("titulaire", "Awa", "Test", null, null))));
            return tenants.findByCodeIgnoreCase("PH-PT-0001").orElseThrow();
        });
    }

    private <T> T in(Supplier<T> action) {
        return TenantContext.asTenant(tenant.getId(), tenant.getCode(), action);
    }

    private long count(String sql, Object... args) {
        return in(() -> jdbc.queryForObject(sql, Long.class, args));
    }

    static byte[] archive(Map<String, String> files) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (var e : files.entrySet()) {
                zip.putNextEntry(new ZipEntry("pilltrack-donnees/" + e.getKey()));
                zip.write(("﻿" + e.getValue()).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    static Map<String, String> files(int extraSaleTotal) {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("LISEZ-MOI.txt", "Données de la pharmacie exportées par PillTrack le 05/12/2026 23:20:47.");
        f.put("catalogue.csv", """
                "Médicament";"Dosage";"DCI";"Forme";"Catégorie";"Code";"Codes-barres";"Rayon";"Prix d’achat";"Prix public";"TVA %";"Seuil minimum";"Stock maximum";"Liste";"Unité au détail";"Unités par boîte";"Prix à l’unité";"Stock (boîtes)";"Vrac (unités)";"Statut";"Prochaine péremption";"Actif"
                "TESTOL 500MG CP B/20";"4";"";"Autre";"1";"TESTOL4";"3400000000017";"Rayon";"1000";"1500";"0";"2";"10";"";"";"";"";"3";"0";"Normal";"30/04/2030";"Oui"
                "PARATEST CP B/1000";"84";"";"Autre";"1";"PARAT84";"";"Rayon";"7090";"9000";"2";"1";"";"Liste I";"comprimé";"100";"90";"1";"50";"Stock bas";"30/06/2029";"Oui"
                "JAMAISVU SIROP";"9";"";"Autre";"1";"JAMAIS9";"";"";"500";"800";"1";"1";"";"";"";"";"";"0";"0";"Jamais reçu";"";"Oui"
                "SERINGTEST CH";"5";"";"Autre";"1";"SERINGT";"";"";"5000";"100";"0";"1";"";"";"";"";"";"2";"0";"Normal";"";"Oui"
                """);
        f.put("rayons.csv", """
                "Rayon";"Type";"Ordre";"Médicaments"
                "Rayon";"Dispensation";"";"2"
                "Réserve";"Réserve";"";"0"
                """);
        f.put("fournisseurs.csv", """
                "Nom";"Contact";"Téléphone";"E-mail";"Délai de paiement (jours)";"Actif"
                "Laborex";"";"338000000";"";"30";"Oui"
                """);
        f.put("stock.csv", """
                "Médicament";"Dosage";"Code";"Catégorie";"Rayon";"Lot";"Péremption";"Boîtes";"Vrac (unités)";"Coût unitaire";"Valeur (achat)";"Prix public";"Reçu le";"État"
                "TESTOL 500MG CP B/20";"4";"TESTOL4-4";"1";"Rayon";"";"30/04/2030";"3";"0";"1000";"3000";"1500";"18/11/2026";""
                "PARATEST CP B/1000";"84";"PARAT84-84";"1";"Rayon";"";"30/06/2029";"1";"50";"7090";"10635";"9000";"17/11/2026";""
                "SERINGTEST CH";"5";"SERINGT";"1";"";"";"31/12/2030";"2";"0";"5000";"10000";"100";"18/11/2026";""
                """);
        f.put("dispensations.csv", """
                "Numéro";"Date";"Client";"Préparée par";"Encaissée par";"Paiement";"Opérateur";"Articles";"Total TTC";"TVA";"Coût d’achat";"Remise";"Motif de la remise";"À crédit";"Payé avec l’avoir";"Organisme";"Part de l’organisme";"Avoirs";"Annulée";"Importée de l’ancien logiciel"
                "VT-2026-000001";"14/11/2026 14:55";"Client Un";"Caisse";"Caisse";"Espèces";"";"1";"1500";"0";"1000";"0";"";"0";"0";"";"0";"0";"";"Non"
                "VT-2026-000002";"15/11/2026 10:00";"";"Caisse";"Caisse";"Mobile Money";"";"1";"9000";"0";"709000";"100";"Fidélité";"0";"0";"";"0";"0";"";"Non"
                "VT-2026-000003";"16/11/2026 09:00";"";"Caisse";"Caisse";"Espèces";"";"1";"1500";"0";"1000";"0";"";"0";"0";"";"0";"1";"Annulée le 16/11/2026 10:26 : ERREUR";"Non"
                "VT-2026-000004";"17/11/2026 11:00";"";"Caisse";"Caisse";"Paiement mixte";"";"2";"%d";"0";"2000";"0";"";"0";"0";"";"0";"1";"";"Non"
                """.formatted(extraSaleTotal));
        f.put("dispensations-lignes.csv", """
                "Dispensation";"Date";"Médicament";"Dosage";"Quantité";"Dispensé à";"Prix unitaire";"Remise";"TVA %";"Total TTC";"Coût d’achat"
                "VT-2026-000001";"14/11/2026 14:55";"TESTOL 500MG CP B/20";"4";"1";"boîte";"1500";"0";"0";"1500";"1000"
                "VT-2026-000002";"15/11/2026 10:00";"PARATEST CP B/1000";"84";"100";"comprimé";"91";"100";"0";"9000";"709000"
                "VT-2026-000003";"16/11/2026 09:00";"TESTOL 500MG CP B/20";"4";"1";"boîte";"1500";"0";"0";"1500";"1000"
                "VT-2026-000004";"17/11/2026 11:00";"TESTOL 500MG CP B/20";"4";"2";"boîte";"1500";"0";"0";"3000";"2000"
                """);
        f.put("dispensations-paiements.csv", """
                "Dispensation";"Date";"Moyen";"Opérateur";"Référence";"Montant"
                "VT-2026-000001";"14/11/2026 14:55";"Espèces";"";"";"1500"
                "VT-2026-000002";"15/11/2026 10:00";"Mobile Money";"";"";"9000"
                "VT-2026-000004";"17/11/2026 11:00";"Espèces";"";"";"2000"
                "VT-2026-000004";"17/11/2026 11:00";"Mobile Money";"";"";"1000"
                """);
        f.put("avoirs.csv", """
                "Numéro";"Date";"Dispensation";"Motif";"Remboursé par";"Opérateur";"Total TTC";"TVA";"Coût remis en stock";"Crédit annulé";"Gardé en avoir";"Part organisme annulée";"Par"
                "AV-2026-000001";"16/11/2026 10:26";"VT-2026-000003";"Annulation : ERREUR";"Espèces";"";"1500";"0";"1000";"0";"0";"0";"Caisse"
                "AV-2026-000002";"18/11/2026 10:00";"VT-2026-000004";"Retour partiel";"Mobile Money";"";"1500";"0";"1000";"0";"0";"0";"Caisse"
                """);
        f.put("caisses.csv", """
                "Numéro";"Caissier";"Ouverte le";"Clôturée le";"Fond de caisse";"Espèces attendues";"Espèces comptées";"Wave attendu";"Wave compté";"Orange Money attendu";"Orange Money compté";"Carte attendue";"Carte comptée";"Écart total";"Espèces gardées dans le tiroir";"Reporté attendu à l’ouverture";"Écart à l’ouverture";"Note";"Revue par";"Commentaire"
                "CS-2026-000001";"Caisse";"14/11/2026 08:00";"14/11/2026 20:00";"50000";"53500";"53511";"1900";"1900";"0";"0";"0";"0";"11";"non";"";"";"";"Awa Test";""
                """);
        f.put("factures-fournisseurs.csv", """
                "Fournisseur";"Référence";"Émise le";"Échéance";"Montant";"dont TVA";"Payé";"Reste";"Note"
                "Laborex";"40-000001-00";"17/11/2026";"17/12/2026";"104195";"0";"0";"104195";""
                "Laborex";"40-000002-00";"18/11/2026";"18/12/2026";"20000";"0";"5000";"15000";""
                """);
        f.put("patients.csv", """
                "Nom";"Téléphone";"Adresse";"Note";"Organisme";"N° d’adhérent";"Plafond de crédit";"Doit";"Avoir (gardé pour lui)";"Membre du personnel";"Créé le"
                "Client Un";"770000000";"Dakar";"";"";"";"10000";"2500";"0";"Non";"21/11/2026"
                """);
        f.put("prescripteurs.csv", """
                "Nom";"Détail";"N° d’ordre";"Téléphone"
                "Dr Test";"Généraliste";"";""
                """);
        f.put("depenses-recettes.csv", """
                "Date";"Sens";"Catégorie";"Libellé";"Montant";"dont TVA";"Référence";"Mois (charge récurrente)";"Compte";"Annulée (motif)"
                "17/11/2026";"Dépense";"Achats";"Réception directe CMD-2026-000005";"17168";"0";"CMD-2026-000005";"";"";""
                "20/11/2026";"Dépense";"Loyer";"Loyer novembre";"150000";"0";"";"";"";""
                """);
        f.put("journal.csv", """
                "Date";"Par";"Action";"Détail"
                "14/11/2026 14:55";"Caisse";"Dispensation";"VT-2026-000001"
                "15/11/2026 10:00";"Caisse";"Dispensation";"VT-2026-000002"
                """);
        f.put("commandes.csv", """
                "Numéro";"Fournisseur";"Statut";"Créée le";"Attendue le";"Reçue le";"Total";"Notes";"Annulation"
                "CMD-2026-000001";"Laborex";"Reçue";"16/11/2026 09:00";"17/11/2026";"17/11/2026 10:00";"10090";"Urgent";""
                "CMD-2026-000002";"Laborex";"Annulée";"18/11/2026 09:00";"";"";"5000";"";"Doublon"
                """);
        f.put("commandes-lignes.csv", """
                "Commande";"Médicament";"Dosage";"Commandé";"Reçu";"Coût unitaire"
                "CMD-2026-000001";"TESTOL 500MG CP B/20";"4";"3";"3";"1000"
                "CMD-2026-000001";"PARATEST CP B/1000";"84";"1";"1";"7090"
                "CMD-2026-000001";"TESTOL 500MG CP B/20";"4";"1";"0";"1000"
                "CMD-2026-000002";"TESTOL 500MG CP B/20";"4";"5";"0";"1000"
                """);
        f.put("mouvements-stock.csv", """
                "Date";"Médicament";"Dosage";"Lot";"Péremption";"Mouvement";"Motif";"Boîtes";"Vrac (unités)";"Note";"Dispensation";"Commande";"Inventaire";"Par"
                "17/11/2026 10:00";"TESTOL 500MG CP B/20";"4";"L123";"30/04/2030";"Réception";"";"3";"0";"";"";"CMD-2026-000001";"";"Awa Test"
                """);
        f.put("inventaires.csv", """
                "Inventaire";"Type";"Périmètre";"Statut";"Créé par";"Créé le";"Démarré le";"Validé le";"Validé par"
                "Inventaire du 23/11/2026";"Inventaire";"Global";"Validé";"Awa Test";"23/11/2026 09:22";"23/11/2026 09:22";"23/11/2026 09:29";"Awa Test"
                "Inventaire du 23/11/2026";"Inventaire";"Partiel (par rayon)";"Validé";"Awa Test";"23/11/2026 09:30";"23/11/2026 09:30";"23/11/2026 09:35";"Awa Test"
                "Inventaire du 24/11/2026";"Inventaire";"Global";"En cours";"Awa Test";"24/11/2026 14:58";"24/11/2026 14:58";"";""
                """);
        f.put("inventaires-comptages.csv", """
                "Inventaire";"Médicament";"Dosage";"Lot";"Péremption";"Zone";"Boîtes";"Vrac (unités)";"Compté par";"Début";"Fin"
                "Inventaire du 23/11/2026";"TESTOL 500MG CP B/20";"4";"";"30/04/2030";"Rayon";"3";"0";"Awa Test";"23/11/2026 09:25";"23/11/2026 09:25"
                "Inventaire du 23/11/2026";"PARATEST CP B/1000";"84";"";"30/06/2029";"Rayon";"1";"50";"Awa Test";"23/11/2026 09:32";"23/11/2026 09:32"
                """);
        f.put("ordonnancier.csv", """
                "N° de registre";"Date";"Dispensation";"Prescripteur";"Date de l’ordonnance";"Référence";"Patient";"Adresse"
                "ORD-2026-000001";"15/11/2026 10:00";"VT-2026-000002";"Dr Test";"14/11/2026";"ORD-77";"Patient Liste";"Dakar"
                "ORD-2026-000002";"14/11/2026 14:55";"VT-2026-000001";"Dr Test";"";"";"Client Un";""
                """);
        f.put("commandes-clients.csv", """
                "Numéro";"Date";"Client";"Téléphone";"Produits";"Estimation";"Acompte";"Statut";"Client prévenu le";"Dispensation";"Annulation";"Type";"Article";"Dosage";"Quantité";"Déjà remis";"Prix unitaire"
                "CC-2026-000001";"21/11/2026 14:10";"Client Un";"770000000";"TESTOL 500MG CP B/20 4 × 2";"3000";"3000";"Annulée";"";"";"Rupture fournisseur";"";"";"";"";"";""
                "CC-2026-000002";"22/11/2026 09:00";"Client Un";"770000000";"ARTICLE INCONNU 5 × 1";"2000";"0";"En attente";"";"";"";"";"";"";"";"";""
                "AV-T1";"23/11/2026 10:00";"Client du ticket T1";"";"";"3000";"3000";"En attente";"";"";"";"Avoir";"TESTOL 500MG CP B/20";"4";"2";"1";"1500"
                """);
        f.put("comptes-clients.csv", """
                "Date";"Client";"Mouvement";"Montant";"Moyen";"Opérateur";"Dispensation, avoir ou commande";"Note";"Par"
                "21/11/2026 14:12";"Client Un";"Acompte versé";"1500";"Mobile Money";"";"CC-2026-000001";"";"Caisse"
                "21/11/2026 14:13";"Client Un";"Acompte versé";"1500";"Mobile Money";"";"CC-2026-000001";"";"Caisse"
                "21/11/2026 14:14";"Client Un";"Rendu au client";"-3000";"Mobile Money";"";"CC-2026-000001";"";"Caisse"
                """);
        f.put("paiements-fournisseurs.csv", """
                "Date";"Fournisseur";"Facture";"Montant";"Moyen";"Compte de trésorerie";"Référence du paiement";"Note";"Par";"Annulé";"Motif d’annulation"
                "18/11/2026";"Laborex";"";"5000";"Virement";"";"VIR-1";"";"Awa Test";"Non";""
                """);
        f.put("personnel.csv", """
                "Nom";"E-mail";"Rôle";"Pharmacien qui encaisse aussi";"Depuis le"
                "Awa Test";"awa@example.com";"Propriétaire";"Non";"14/11/2026"
                """);
        return f;
    }

    @Test
    void dryRunThenApplyThenReplayWithoutDuplicates() throws IOException {
        byte[] zip = archive(files(3000));

        // 1) contrôle à blanc : rapport complet, rien d'enregistré
        var dry = in(() -> migration.run(zip, new PilltrackMigrationService.Options(false, false, false, "WAVE")));
        assertThat(dry.applied()).isFalse();
        assertThat(dry.exportedAt()).isEqualTo("05/12/2026 23:20:47");
        assertThat(dry.result()).as(String.valueOf(dry.anomalies())).containsEntry("articlesCrees", 3L).containsEntry("articlesJamaisRecusNonRepris", 1L)
                .containsEntry("articlesAConfigurerAvantVente", 1L)
                .containsEntry("lotsOuverture", 3L).containsEntry("ventes", 3L).containsEntry("ventesAnnulees", 1L)
                .containsEntry("avoirs", 1L).containsEntry("avoirsDeVentesAnnulees", 1L).containsEntry("sessionsDeCaisse", 1L)
                .containsEntry("facturesFournisseurs", 2L).containsEntry("resteAPayerFournisseurs", 119195L)
                .containsEntry("depensesAchatsEcartees", 1L).containsEntry("depenses", 1L).containsEntry("dettesClients", 2500L);
        assertThat(dry.anomalies()).anyMatch(a -> a.contains("Coût corrigé (boîte → unité)") && a.contains("709000 → 7090"))
                .anyMatch(a -> a.contains("Taux de TVA PillTrack de 2 % conservé tel quel"))
                .anyMatch(a -> a.contains("Conditionnement à configurer avant la vente : « SERINGTEST CH »"))
                .anyMatch(a -> a.contains("Dosage PillTrack exporté sous forme de code numérique"));
        assertThat(dry.checks()).allSatisfy(c -> assertThat(c.imported()).as(c.label()).isEqualTo(c.expected()));
        assertThat(dry.usersToCreate()).singleElement().satisfies(u -> assertThat(u).containsEntry("profilIgs", "TITULAIRE"));
        assertThat(count("select count(*) from sales where legacy_ref like 'pilltrack:%'")).isZero();

        // 2) reprise
        var applied = in(() -> migration.run(zip, new PilltrackMigrationService.Options(true, false, false, "WAVE")));
        assertThat(applied.applied()).isTrue();
        assertThat(applied.checks()).allSatisfy(c -> assertThat(c.imported()).as(c.label()).isEqualTo(c.expected()));
        assertThat(count("select count(*) from sales where legacy_ref like 'pilltrack:%' and status = 'VOIDED'")).isEqualTo(1);
        assertThat(count("select count(*) from sale_payments p join sales s on s.id = p.sale_id where s.number = 'PT-VT-2026-000002' and p.method = 'WAVE'")).isEqualTo(1);
        assertThat(count("select cost_total from sales where number = 'PT-VT-2026-000002'"))
                .as("coût boîte ramené à l'unité").isEqualTo(7090);
        assertThat(count("select count(*) from batches b join products p on p.id = b.product_id where p.internal_code = 'PARAT84' and b.loose_units = 50")).isEqualTo(1);
        assertThat(count("select count(*) from products where internal_code = 'PARAT84' and retail_enabled and units_per_box = 100 and drug_schedule = 'A'")).isEqualTo(1);
        assertThat(count("select count(*) from products where internal_code = 'JAMAIS9'")).isZero();
        assertThat(count("select count(*) from cash_sessions where legacy_ref = 'pilltrack:CS-2026-000001' and status = 'VALIDATED'")).isEqualTo(1);
        assertThat(count("select count(*) from expenses where legacy_ref like 'pilltrack:%'")).isEqualTo(1);
        assertThat(count("select count(*) from legacy_records where source = 'pilltrack' and kind = 'journal'")).isEqualTo(2);
        assertThat(count("select count(*) from prescribers where legacy_ref like 'pilltrack:%'")).isEqualTo(1);
        assertThat(count("select count(*) from products where internal_code = 'PARAT84' and vat_rate = 2")).as("TVA PillTrack conservée").isEqualTo(1);
        assertThat(count("select reorder_max from products where internal_code = 'PARAT84'")).as("maximum = 5 × minimum").isEqualTo(5);

        // historique natif : BC, BL (sans mouvement de stock), inventaires, ordonnancier, commande client, comptes, paiements
        assertThat(applied.result()).containsEntry("commandesFournisseurs", 2L).containsEntry("livraisonsBL", 1L)
                .containsEntry("inventairesValides", 2L).containsEntry("inventairesAnnulesOuNonTermines", 1L)
                .containsEntry("comptagesInventaire", 2L).containsEntry("ordonnancier", 1L).containsEntry("ordonnancesRattacheesAuxVentes", 2L)
                .containsEntry("commandesClients", 2L).containsEntry("mouvementsComptesClients", 3L).containsEntry("paiementsFournisseurs", 1L);
        assertThat(count("select count(*) from purchase_orders where legacy_ref like 'pilltrack:%' and status = 'RECEIVED'")).isEqualTo(1);
        assertThat(count("select count(*) from purchase_orders where number = 'PT-CMD-2026-000002' and status = 'CANCELLED'")).isEqualTo(1);
        assertThat(count("""
                select count(*) from purchase_order_lines l join purchase_orders o on o.id = l.order_id join products p on p.id = l.product_id
                where o.number = 'PT-CMD-2026-000001' and p.internal_code = 'TESTOL4' and l.quantity = 4 and l.received_qty = 3
                """)).as("lignes du même article fusionnées").isEqualTo(1);
        assertThat(count("select count(*) from purchase_order_lines l join purchase_orders o on o.id = l.order_id where o.number = 'PT-CMD-2026-000001'"))
                .isEqualTo(2);
        assertThat(count("""
                select count(*) from delivery_lines l join deliveries d on d.id = l.delivery_id
                where d.status = 'VALIDATED' and l.lot_number = 'L123' and l.expiry_date = date '2030-04-30' and l.order_line_id is not null
                """)).as("lot et péremption tirés du mouvement de réception").isEqualTo(1);
        assertThat(count("select count(*) from stock_movements m join deliveries d on m.reference_id = d.id::text")).as("BL historique : aucun mouvement").isZero();
        assertThat(count("select count(distinct campaign_id) from inventory_counts c join inventory_campaigns i on i.id = c.campaign_id where i.name = 'Inventaire du 23/11/2026'"))
                .as("deux inventaires de même nom : chaque comptage dans le sien").isEqualTo(2);
        assertThat(count("select count(*) from inventory_campaigns where legacy_ref like 'pilltrack:%' and status = 'CANCELLED'")).isEqualTo(1);
        assertThat(count("select count(*) from rx_register_entries where register_number = 'ORD-2026-000001' and drug_schedule = 'A' and patient_name = 'Patient Liste'"))
                .isEqualTo(1);
        assertThat(count("select count(*) from sales where number = 'PT-VT-2026-000001' and rx_required and prescriber = 'Dr Test'")).isEqualTo(1);
        assertThat(count("select last_value from document_sequences where doc_type = 'ORD' and year = 2026")).as("numéros du registre continués").isEqualTo(2);
        assertThat(count("select count(*) from customer_orders where number = 'PT-CC-2026-000001' and status = 'CANCELLED' and deposit = 3000")).isEqualTo(1);
        assertThat(count("""
                select count(*) from customer_orders o join products p on p.id = (o.lines -> 0 ->> 'productId')::uuid
                where o.number = 'PT-CC-2026-000001' and p.internal_code = 'TESTOL4' and (o.lines -> 0 ->> 'quantity')::int = 2
                """)).as("article de la commande client reconnu dans le libellé PillTrack").isEqualTo(1);
        // libellé non reconnu : ligne sans article, la liste des commandes s'affiche quand même
        assertThat(in(() -> customerOrders.list(false))).anySatisfy(o -> {
            assertThat(o.number()).isEqualTo("PT-CC-2026-000002");
            assertThat(o.lines()).singleElement().satisfies(l -> {
                assertThat(l.productId()).isNull();
                assertThat(l.available()).isFalse();
            });
        });
        assertThat(count("select count(*) from customers where name = 'Client Un'")).isEqualTo(1);
        assertThat(count("""
                select sum(case when m.type in ('CHARGE', 'ADJUSTMENT') then m.amount else -m.amount end)
                from account_movements m join customers c on c.id = m.account_id where c.name = 'Client Un'
                """)).as("historique repris, solde de la fiche inchangé").isEqualTo(2500);
        // avoir client (produit payé, remis plus tard) : avoir IGS, reste payé crédité au client pour la remise en caisse
        assertThat(applied.result()).containsEntry("avoirsClientsRepris", 1L).containsEntry("avoirsClientsCredit", 1500L);
        assertThat(count("""
                select count(*) from customer_orders o join products p on p.id = (o.lines -> 0 ->> 'productId')::uuid
                where o.number = 'PT-AV-T1' and o.kind = 'AVOIR' and o.status = 'PENDING' and o.total = 3000 and o.deposit = 3000
                  and p.internal_code = 'TESTOL4' and (o.lines -> 0 ->> 'quantity')::int = 2 and (o.lines -> 0 ->> 'served')::int = 1
                """)).isEqualTo(1);
        assertThat(in(() -> customerOrders.list(com.igspharma.pos.domain.CustomerOrder.Kind.AVOIR, true))).singleElement()
                .satisfies(o -> assertThat(o.number()).isEqualTo("PT-AV-T1"));
        assertThat(count("""
                select sum(case when m.type in ('CHARGE', 'ADJUSTMENT') then m.amount else -m.amount end)
                from account_movements m join customers c on c.id = m.account_id where c.name = 'Client du ticket T1'
                """)).as("avoir du client : la boîte payée non remise").isEqualTo(-1500);
        assertThat(count("select count(*) from customer_orders where notes like '%PillTrack%' or notes like '%Meditect%'"))
                .as("jamais le nom de l'ancien logiciel dans un texte visible").isZero();
        assertThat(count("select count(*) from customers where notes like '%PillTrack%'")).isZero();
        assertThat(count("select count(*) from account_movements where comment like '%PillTrack%' or reference like '%PILLTRACK%'")).isZero();
        assertThat(count("select count(*) from sales where notes like '%PillTrack%'")).isZero();
        assertThat(count("select count(*) from supplier_payments where legacy_ref like 'pilltrack:%' and method = 'TRANSFER' and invoice_id is not null"))
                .as("paiement rattaché à sa facture sans référence").isEqualTo(1);
        assertThat(count("select paid_amount from supplier_invoices where supplier_invoice_number = '40-000002-00'")).as("payé non recompté").isEqualTo(5000);

        // article au conditionnement douteux : stock repris en boîtes, vente refusée jusqu'à l'enregistrement de la fiche
        assertThat(count("select count(*) from products where internal_code = 'SERINGT' and unit_setup_required")).isEqualTo(1);
        assertThat(count("select sum(b.sealed_boxes) from batches b join products p on p.id = b.product_id where p.internal_code = 'SERINGT'"))
                .isEqualTo(2);
        java.util.UUID seringue = in(() -> jdbc.queryForObject("select id from products where internal_code = 'SERINGT'", java.util.UUID.class));
        var line = new com.igspharma.pos.SaleDtos.LineRequest(seringue, null, com.igspharma.catalog.domain.CatalogEnums.SaleMode.BOX, 1,
                null, null, null);
        var sale = new com.igspharma.pos.SaleDtos.SaleRequest(null, null, null, java.util.List.of(line), null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> in(() -> sales.preview(sale)))
                .isInstanceOfSatisfying(com.igspharma.common.api.ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(com.igspharma.common.api.ErrorCode.PRODUCT_UNIT_SETUP_REQUIRED));
        // la pharmacie revoit la fiche (autre utilisateur que celui de la reprise)
        TenantContext.call(new TenantContext.State(tenant.getId(), tenant.getCode(), false, TenantContext.ActorType.USER,
                java.util.UUID.randomUUID(), "Pharmacien Test"), () -> {
            var p = catalog.get(seringue);
            return catalog.update(seringue, new com.igspharma.catalog.CatalogDtos.ProductRequest(p.name(), p.internalCode(), p.dci(),
                    p.dosage(), p.form(), p.packaging(), p.laboratory(), p.categoryId(), p.shelfId(), p.drugSchedule(), p.rubric(),
                    p.socialList(), p.rxRequired(), p.vatRate(), p.purchasePriceBox(), 10000L, true, 100, "seringue", 100L,
                    p.reorderMin(), p.reorderMax(), true, null, null, p.globalProductId(), null), true);
        });
        assertThat(count("select count(*) from products where internal_code = 'SERINGT' and unit_setup_required")).as("fiche revue").isZero();
        assertThat(in(() -> sales.preview(sale)).total()).isEqualTo(10000);

        // 3) rejouée avec l'export de la bascule : une vente en plus, rien en double, stock aligné
        Map<String, String> later = files(3000);
        later.put("dispensations.csv", later.get("dispensations.csv")
                + "\"VT-2026-000005\";\"05/12/2026 18:00\";\"\";\"Caisse\";\"Caisse\";\"Espèces\";\"\";\"1\";\"1500\";\"0\";\"1000\";\"0\";\"\";\"0\";\"0\";\"\";\"0\";\"0\";\"\";\"Non\"\n");
        later.put("stock.csv", later.get("stock.csv").replace("\"3\";\"0\";\"1000\";\"3000\"", "\"2\";\"0\";\"1000\";\"2000\""));
        byte[] laterZip = archive(later);
        var replay = in(() -> migration.run(laterZip, new PilltrackMigrationService.Options(true, false, true, "WAVE")));
        assertThat(replay.result()).containsEntry("ventes", 1L).containsEntry("ventesDejaReprises", 4L)
                .containsEntry("facturesFournisseursExistantes", 2L).containsEntry("sessionsDejaReprises", 1L)
                .containsEntry("lotsAlignes", 1L).doesNotContainKey("articlesCrees")
                .containsEntry("articlesModifiesDansIgsConserves", 1L).containsEntry("commandesDejaReprises", 2L)
                .containsEntry("inventairesDejaRepris", 3L).containsEntry("ordonnancierDejaRepris", 1L)
                .containsEntry("commandesClientsDejaReprises", 3L).containsEntry("mouvementsComptesClientsDejaRepris", 3L)
                .containsEntry("paiementsFournisseursDejaRepris", 1L).containsEntry("clientsExistants", 1L);
        assertThat(count("select count(*) from products where internal_code = 'SERINGT' and sale_price_box = 10000 and units_per_box = 100 and not unit_setup_required"))
                .as("fiche revue dans IGS conservée au rejeu").isEqualTo(1);
        assertThat(count("select count(*) from purchase_orders where legacy_ref like 'pilltrack:%'")).isEqualTo(2);
        assertThat(count("select count(*) from inventory_counts c join inventory_campaigns i on i.id = c.campaign_id where i.legacy_ref like 'pilltrack:%'"))
                .isEqualTo(2);
        assertThat(count("select count(*) from rx_register_entries where legacy_ref like 'pilltrack:%'")).isEqualTo(1);
        assertThat(count("select count(*) from customers where name = 'Client Un'")).isEqualTo(1);
        assertThat(count("select count(*) from sales where legacy_ref like 'pilltrack:%'")).isEqualTo(5);
        assertThat(count("select count(*) from legacy_records where source = 'pilltrack' and kind = 'journal'")).isEqualTo(2);
        assertThat(count("select sum(b.sealed_boxes) from batches b join products p on p.id = b.product_id where p.internal_code = 'TESTOL4'"))
                .isEqualTo(2);
        assertThat(replay.checks()).allSatisfy(c -> assertThat(c.imported()).as(c.label()).isEqualTo(c.expected()));
    }
}
