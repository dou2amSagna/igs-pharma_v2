package com.igspharma.importexport;

import java.util.List;
import java.util.Map;

/** Colonnes des modèles d'import (les en-têtes sont tolérants : accents, majuscules, espaces). */
public final class ImportTemplates {

    private ImportTemplates() {
    }

    public static final Map<ImportJob.Type, List<String>> HEADERS = Map.of(
            ImportJob.Type.CATEGORIES, List.of("nom", "ordre"),
            ImportJob.Type.PRODUCTS, List.of("code", "nom", "dci", "dosage", "forme", "conditionnement", "laboratoire",
                    "categorie", "rayon", "tableau", "rubrique", "liste_sociale", "ordonnance", "tva",
                    "prix_achat", "prix_vente", "vente_detail", "unites_par_boite", "unite_detail", "prix_detail",
                    "stock_min", "stock_max", "codes_barres", "famille_produit"),
            ImportJob.Type.OPENING_STOCK, List.of("code", "code_barre", "nom", "lot", "peremption", "boites", "unites",
                    "prix_achat", "fournisseur"),
            ImportJob.Type.GLOBAL_PRODUCTS, List.of("designation", "dci", "dosage", "forme", "conditionnement",
                    "unites_par_boite", "unite_detail", "laboratoire", "tableau", "rubrique", "classe_therapeutique",
                    "categorie", "prix_public", "prix_public_detail", "prix_achat", "tva", "liste_sociale", "ordonnance",
                    "ean", "cip", "fournisseur", "code_fournisseur", "famille_produit"));

    public static final Map<ImportJob.Type, List<String>> EXAMPLES = Map.of(
            ImportJob.Type.CATEGORIES, List.of("Antipaludéens", "4"),
            ImportJob.Type.PRODUCTS, List.of("DOL1000", "Doliprane 1000 mg cp B/8", "Paracétamol", "1000 mg", "Comprimé",
                    "B/8", "Sanofi", "TABLEAU CONSEIL (SANS TABLEAU)", "R3", "", "R3", "non", "non", "0", "1150", "1600", "oui", "8",
                    "plaquette", "650", "5", "20", "3400930000001|3400930000002", "MEDICAMENT"),
            ImportJob.Type.OPENING_STOCK, List.of("DOL1000", "", "", "L2401", "31/01/2028", "16", "1", "1150", "Laborex"),
            ImportJob.Type.GLOBAL_PRODUCTS, List.of("Doliprane 1000 mg cp B/8", "Paracétamol", "1000 mg", "Comprimé", "B/8",
                    "8", "plaquette", "Sanofi", "", "R3", "Antalgique", "R3", "1600", "650", "1150", "non", "non", "non",
                    "3400930000001", "3400930000001", "LABOREX", "DOL1000L", "MEDICAMENT"));
}
