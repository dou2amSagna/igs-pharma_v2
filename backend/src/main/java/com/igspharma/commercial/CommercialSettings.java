package com.igspharma.commercial;

import java.util.ArrayList;
import java.util.List;

/**
 * Réglages des documents commerciaux de DIXIT Groupe : émetteur (coordonnées, moyens de paiement, signataire) et tarifs
 * de référence. Les libellés et descriptions des prestations sont ceux de l'outil « Devis proforma et factures » et de
 * l'offre commerciale ; seuls les prix se règlent dans la console. Un champ vide reste en pointillés sur les documents.
 */
public final class CommercialSettings {

    private CommercialSettings() {
    }

    /** Émetteur des documents (DIXIT Groupe). */
    public record Issuer(String nom, String forme, String adresse, String rccm, String ninea, String tel, String tel2,
                         String email, String site, String mentionTva, String banque, String iban, String bic,
                         String titulaireCompte, String wave, String om, String signataire, String fonction,
                         Integer delai, Integer relanceJours, String supportEmail, String lignePrioritaire) {

        public static Issuer defaults() {
            return new Issuer("DIXIT GROUPE", "Société par actions simplifiée au capital de 20 000 000 F CFA", "", "", "",
                    "+221 77 846 42 62", "+221 77 259 67 17", "", "igs-pharma.tech", "TVA non applicable", "", "", "",
                    "DIXIT GROUPE SAS", "", "", "", "", 5, 10, "", "");
        }

        /** Valeurs reçues complétées par les valeurs par défaut (champ absent = défaut, champ vide = vide). */
        public Issuer orDefaults() {
            Issuer d = defaults();
            return new Issuer(nz(nom, d.nom), nz(forme, d.forme), nz(adresse, ""), nz(rccm, ""), nz(ninea, ""), nz(tel, d.tel),
                    nz(tel2, d.tel2), nz(email, ""), nz(site, d.site), nz(mentionTva, d.mentionTva), nz(banque, ""),
                    nz(iban, ""), nz(bic, ""), nz(titulaireCompte, d.titulaireCompte), nz(wave, ""), nz(om, ""),
                    nz(signataire, ""), nz(fonction, ""), delai == null || delai < 1 ? d.delai : delai,
                    relanceJours == null || relanceJours < 1 ? d.relanceJours : relanceJours, nz(supportEmail, ""),
                    nz(lignePrioritaire, ""));
        }

        private static String nz(String v, String def) {
            return v == null ? def : v.trim();
        }
    }

    /** Article de matériel : prix de référence ; min / max pour un prix indicatif à confirmer (croix de pharmacie). */
    public record Equipment(String k, String label, String detail, long pu, Long min, Long max) {
    }

    /** Tarifs de référence (F CFA). */
    public record Prices(long adhesion, long inventaire, long pro, long premium, List<Equipment> materiel) {

        public static Prices defaults() {
            return new Prices(350_000, 50_000, 20_000, 25_000, EQUIPMENT);
        }

        /** Prix reçus appliqués aux libellés de référence (un article inconnu est ignoré, un article absent garde son prix). */
        public Prices orDefaults() {
            Prices d = defaults();
            List<Equipment> eq = new ArrayList<>();
            for (Equipment ref : EQUIPMENT) {
                Equipment got = materiel == null ? null
                        : materiel.stream().filter(e -> e != null && ref.k().equals(e.k())).findFirst().orElse(null);
                long pu = got == null || got.pu() <= 0 ? ref.pu() : got.pu();
                Long min = ref.min() == null ? null : got != null && got.min() != null && got.min() > 0 ? got.min() : ref.min();
                Long max = ref.max() == null ? null : got != null && got.max() != null && got.max() > 0 ? got.max() : ref.max();
                if (min != null && max != null && max < min) {
                    max = min;
                }
                if (min != null && pu < min) {
                    pu = min;
                }
                if (max != null && pu > max) {
                    pu = max;
                }
                eq.add(new Equipment(ref.k(), ref.label(), ref.detail(), pu, min, max));
            }
            return new Prices(adhesion > 0 ? adhesion : d.adhesion, inventaire > 0 ? inventaire : d.inventaire,
                    pro > 0 ? pro : d.pro, premium > 0 ? premium : d.premium, eq);
        }

        public Equipment equipment(String k) {
            return materiel.stream().filter(e -> e.k().equals(k)).findFirst().orElse(null);
        }

        public long plan(String formule) {
            return "PREMIUM".equals(formule) ? premium : pro;
        }
    }

    public static final String CROIX = "croix";

    /** Matériel en option : libellés de l'offre commerciale du 24/12/2026 ; croix au prix indicatif du 25/12/2026. */
    static final List<Equipment> EQUIPMENT = List.of(
            new Equipment("imac", "Ordinateur tout-en-un Apple iMac",
                    "Écran intégré, processeur Core i5, 8 Go de mémoire, 500 Go de stockage", 200_000, null, null),
            new Equipment("onduleur", "Onduleur 850 VA", "Protège le poste de caisse des coupures et des surtensions", 30_000, null, null),
            new Equipment("ticket", "Imprimante de reçus thermique", "Type Epson, papier 80 mm", 90_000, null, null),
            new Equipment("tiroir", "Tiroir-caisse automatique", "S'ouvre à l'impression du reçu", 60_000, null, null),
            new Equipment("douchette", "Lecteur de codes-barres", "Douchette USB", 40_000, null, null),
            new Equipment("cameras", "Kit de vidéosurveillance", "4 caméras HD, enregistreur, disque de 1 To, pose et réglage", 250_000, null, null),
            new Equipment(CROIX, "Croix de pharmacie LED",
                    "Double face, programmable (heure, température, animations), pose et raccordement par le partenaire du label IGS",
                    400_000, 400_000L, 600_000L));

    /** Libellés des prestations (repris des devis proforma). */
    public static final String ADHESION_LABEL = "Frais d'adhésion IGS Pharma";
    public static final String ADHESION_DETAIL = "Ouverture du compte de la pharmacie, création des utilisateurs et de leurs profils, "
            + "paramétrage, catalogue de référence et rayons, formation de l'équipe et accompagnement à la prise en main";
    public static final String INVENTAIRE_LABEL = "Assistance à l'inventaire de démarrage";
    public static final String INVENTAIRE_DETAIL = "Préparation du comptage, accompagnement de l'équipe sur ordinateur et téléphone, "
            + "contrôle des écarts et validation du stock de départ";
    public static final String PRO_LABEL = "Abonnement IGS Pharma, formule Pro";
    public static final String PRO_DETAIL = "Hébergement, sauvegardes et mises à jour. Support par messages et appels 5 jours sur 7, "
            + "de 8 h à 20 h. IGS Dico Pro inclus";
    public static final String PREMIUM_LABEL = "Abonnement IGS Pharma, formule Premium";
    public static final String PREMIUM_DETAIL = "Hébergement, sauvegardes et mises à jour. Support et assistance prioritaires 24 h sur 24, "
            + "7 jours sur 7. Accès premium à IGS Dico";

    /** Formule d'abonnement d'une pharmacie (console : « Standard » = Pro). */
    public static String planOf(String subscriptionPlan) {
        return subscriptionPlan != null && subscriptionPlan.trim().equalsIgnoreCase("Premium") ? "PREMIUM" : "PRO";
    }
}
