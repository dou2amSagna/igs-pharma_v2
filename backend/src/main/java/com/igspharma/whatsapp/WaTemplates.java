package com.igspharma.whatsapp;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Modèles WhatsApp d'IGS Pharma : un par message automatique, avec un texte fixe et des variables précises. Meta
 * reclasse en Marketing un modèle trop général (« voici une notification : {{1}} ») : chaque message a donc le sien, à
 * créer à l'identique (nom, langue fr, texte, exemples) dans le compte WhatsApp Business qui envoie. Tous sont de
 * catégorie Utilitaire, sauf le mot de passe provisoire : Meta refuse un mot de passe dans un modèle Utilitaire, il
 * part donc dans le modèle Authentification igs_code_acces (texte imposé par Meta, bouton « Copier le code »).
 * Sans modèle approuvé, le même texte part en message libre, accepté seulement dans les 24 h qui suivent un message
 * du destinataire.
 */
public final class WaTemplates {

    private WaTemplates() {
    }

    /** En-tête du modèle : aucun, ou un document PDF joint (rapport de clôture, reçu, facture). */
    public enum Header { NONE, DOCUMENT }

    /** Catégorie Meta : Utilitaire, ou Authentification (code à usage unique, bouton « Copier le code »). */
    public enum Category { UTILITY, AUTHENTICATION }

    /** Longueur maximale du texte d'un modèle une fois les variables remplacées (refus de Meta au-delà). */
    public static final int MAX_TEXT = 1024;

    /**
     * @param name     nom du modèle chez Meta (minuscules et _)
     * @param alert    type d'envoi automatique (interrupteur de Paramètres › WhatsApp)
     * @param title    libellé affiché dans la console
     * @param body     corps du modèle, variables {{1}}, {{2}}…
     * @param examples exemple de chaque variable (demandé par Meta à la soumission)
     * @param secret   variables masquées dans le journal des envois (mot de passe provisoire)
     * @param category catégorie à choisir chez Meta
     */
    public record Def(String name, String alert, String title, Header header, String body, List<String> examples,
                      Set<Integer> secret, Category category) {

        public int params() {
            return examples.size();
        }

        /** Texte du message, variables remplacées (journal, message libre, notification dans l'application). */
        public String render(List<String> values) {
            return render(values, false);
        }

        /** Comme {@link #render(List)}, variables secrètes masquées. */
        public String renderMasked(List<String> values) {
            return render(values, true);
        }

        private String render(List<String> values, boolean mask) {
            Matcher m = VAR.matcher(body);
            StringBuilder out = new StringBuilder();
            while (m.find()) {
                int i = Integer.parseInt(m.group(1));
                String v = values == null || i > values.size() ? "" : values.get(i - 1);
                m.appendReplacement(out, Matcher.quoteReplacement(mask && secret.contains(i) ? "••••••" : v));
            }
            m.appendTail(out);
            return out.toString();
        }
    }

    /** Message prêt à partir : modèle et valeurs de ses variables (déjà nettoyées pour Meta). */
    public record Msg(String template, List<String> params) {

        public Def def() {
            return get(template);
        }
    }

    private static final Pattern VAR = Pattern.compile("\\{\\{(\\d+)}}");
    private static final String MY_SPACE = "\n\nRetrouvez le détail dans Mon espace sur IGS Pharma.";

    public static final String CASH_OPENED = "igs_caisse_ouverte";
    public static final String CASH_CLOSED = "igs_caisse_cloturee";
    public static final String DAILY_REPORT = "igs_rapport_fin_journee";
    public static final String MONTHLY_STATEMENT = "igs_resume_financier";
    public static final String ACCOUNT_ACCESS = "igs_acces_compte";
    /** Mot de passe provisoire (modèle Authentification, texte imposé par Meta). */
    public static final String ACCOUNT_CODE = "igs_code_acces";
    public static final String PLANNING = "igs_planning_publie";
    public static final String PLANNING_ANSWER = "igs_planning_reponse";
    public static final String LEAVE = "igs_rh_conge";
    public static final String ADVANCE = "igs_rh_avance";
    public static final String SAVINGS = "igs_rh_epargne";
    public static final String PAYSLIP = "igs_rh_bulletin";
    public static final String SALARY = "igs_rh_salaire";
    public static final String CONTRACT = "igs_rh_contrat";
    public static final String SALE_DOCUMENT = "igs_document_vente";

    private static final Map<String, Def> ALL = new LinkedHashMap<>();

    static {
        add(CASH_OPENED, "CASH_SESSION_OPENED", "Ouverture d'une caisse (titulaire)", Header.NONE,
                "Ouverture de caisse à la pharmacie {{1}} : la caisse {{2}} a été ouverte par {{3}} le {{4}} (équipe {{5}}) "
                        + "avec un fond de caisse de {{6}}.\n\nMessage automatique envoyé par IGS Pharma.",
                List.of("Pharmacie Medina", "C-2026-0412", "Awa Diop", "27/12/2026 à 08:02", "matin", "25 000 F"));
        add(CASH_CLOSED, "CASH_SESSION_CLOSED", "Clôture d'une caisse, rapport en PDF (titulaire)", Header.DOCUMENT,
                "Clôture de caisse à la pharmacie {{1}} : la caisse {{2}} a été clôturée par {{3}} le {{4}}.\n"
                        + "Recette nette en espèces : {{5}}.\nÉcart de caisse : {{6}}.\n\n"
                        + "Le rapport de clôture complet est joint à ce message.",
                List.of("Pharmacie Medina", "C-2026-0412", "Awa Diop", "27/12/2026 à 14:05", "245 000 F", "aucun écart"));
        add(DAILY_REPORT, "DAILY_REPORT", "Rapport de fin de journée (titulaire)", Header.NONE,
                "Rapport de fin de journée de la pharmacie {{1}} pour le {{2}}.\n\n"
                        + "Chiffre d'affaires : {{3}} sur {{4}} ventes ({{5}}).\n"
                        + "Avoirs : {{6}}.\n"
                        + "Ventes à crédit : {{7}}.\n"
                        + "Clients IPM et assurances : {{8}}.\n"
                        + "Remises accordées en caisse : {{9}}.\n"
                        + "Prix modifiés en caisse : {{10}}.\n"
                        + "Écarts de caisse : {{11}}.\n"
                        + "Écarts de stock : {{12}}.\n"
                        + "Anomalies critiques : {{13}}.\n"
                        + "Ventes de produits suivis : {{14}}.\n"
                        + "BL enregistrés : {{15}}.\n"
                        + "Nouveaux produits dormants : {{16}}.\n"
                        + "Nouvelles péremptions proches : {{17}}.\n\n"
                        + "Le détail est disponible dans IGS Pharma, menu Tableau de bord.",
                List.of("Pharmacie Medina", "27/12/2026 (jusqu'à 22:00)", "640 000 F", "87", "matin 410 000 F, soir 230 000 F",
                        "1 avoir, -4 500 F", "3 ventes, 27 000 F (Moussa Fall, Awa Ndiaye, Ibou Sarr)",
                        "5 clients, 48 500 F pris en charge (IPM Sonatel 3, Ascoma 2)", "4 ventes, 6 300 F",
                        "2 ventes, 3 lignes, -2 400 F sur le prix catalogue", "1 caisse, -1 500 F", "2 articles, -8 400 F",
                        "aucune", "3 ventes (Tramadol 50 mg x2, Rivotril x1)", "2 BL, 1 250 000 F TTC", "4 produits",
                        "6 produits (moins de 90 jours)"));
        add(MONTHLY_STATEMENT, "MONTHLY_STATEMENT", "Résumé financier du mois, PDF joint (titulaire)", Header.DOCUMENT,
                "Résumé financier de la pharmacie {{1}} pour le mois de {{2}}.\n\n"
                        + "Chiffre d'affaires TTC : {{3}} ({{4}}).\n"
                        + "Marge brute : {{5}}. Marge nette : {{6}}.\n"
                        + "Dispensations : {{7}}.\n"
                        + "Trésorerie du mois : {{8}}.\n\n"
                        + "Le résumé financier complet est joint à ce message. Il reste disponible dans IGS Pharma, "
                        + "menu Finances, Résumé financier.",
                List.of("Pharmacie Medina", "novembre 2026", "18 450 000 F", "+6,2 % par rapport au mois précédent",
                        "4 980 000 F (31,4 %)", "3 720 000 F (23,5 %)",
                        "2 140, dont 410 IPM et assurances et 95 à crédit, panier moyen 8 620 F", "+2 870 000 F"));
        add(ACCOUNT_ACCESS, "ACCOUNT_ACCESS", "Compte créé : identifiant et adresse de connexion (utilisateur)", Header.NONE,
                "Bonjour {{1}}, bienvenue dans l'équipe de la pharmacie {{2}} ! Votre responsable vous a inscrit sur IGS "
                        + "Pharma, le logiciel de gestion de la pharmacie, sous le nom {{3}} (pharmacie {{4}}).\n\n"
                        + "Pour votre première utilisation, rendez-vous sur {{5}} dans les {{6}} heures et suivez les "
                        + "indications du message suivant. Votre responsable reste disponible pour toute question.",
                List.of("Awa", "Pharmacie Medina", "awa.diop", "PH-MEDINA", "app.igs-pharma.tech", "72"));
        // texte imposé par Meta (Authentification, recommandation de sécurité cochée, bouton « Copier le code »)
        ALL.put(ACCOUNT_CODE, new Def(ACCOUNT_CODE, "ACCOUNT_ACCESS",
                "Mot de passe provisoire, à la création ou à la réinitialisation (utilisateur)", Header.NONE,
                "Votre code de vérification est {{1}}. Pour votre sécurité, ne le partagez pas.",
                List.of("K7m2Qp9xAB3"), Set.of(1), Category.AUTHENTICATION));
        add(PLANNING, "PLANNING", "Planning publié ou modifié (salarié)", Header.NONE,
                "Bonjour {{1}}, votre planning de travail {{2}} à la pharmacie {{3}} a été {{4}}.\nVos horaires : {{5}}." + MY_SPACE,
                List.of("Awa", "du 29/12 au 04/01", "Pharmacie Medina", "publié",
                        "lun. 29/12 08:00-14:00, mer. 31/12 14:00-21:00 (garde)"));
        add(PLANNING_ANSWER, "PLANNING", "Réponse à une demande de changement de planning (salarié)", Header.NONE,
                "Bonjour {{1}}, votre demande de changement de planning {{2}} à la pharmacie {{3}} a été {{4}}.\n"
                        + "Réponse du responsable : {{5}}." + MY_SPACE,
                List.of("Awa", "pour le mercredi 31/12", "Pharmacie Medina", "acceptée", "échange avec Moussa validé"));
        add(LEAVE, "HR_MESSAGE", "Congé ou absence : accord, refus, annulation (salarié)", Header.NONE,
                "Bonjour {{1}}, votre {{2}} du {{3}} au {{4}} à la pharmacie {{5}} : {{6}}.\n"
                        + "Commentaire du responsable : {{7}}." + MY_SPACE,
                List.of("Awa", "congé annuel", "05/01/2027", "17/01/2027", "Pharmacie Medina",
                        "demande accordée (12 jours ouvrables)", "bonnes vacances"));
        add(ADVANCE, "HR_MESSAGE", "Avance sur salaire : versée ou refusée (salarié)", Header.NONE,
                "Bonjour {{1}}, voici le suivi de votre avance sur salaire de {{2}} à la pharmacie {{3}} : {{4}}.\n"
                        + "Précision : {{5}}." + MY_SPACE,
                List.of("Awa", "50 000 FCFA", "Pharmacie Medina", "avance versée le 27/12/2026",
                        "retenue sur votre prochain bulletin de salaire"));
        add(SAVINGS, "HR_MESSAGE", "Épargne remise (salarié)", Header.NONE,
                "Bonjour {{1}}, la pharmacie {{2}} vous a remis {{3}} de votre épargne le {{4}}.\n"
                        + "Solde restant de votre épargne : {{5}}." + MY_SPACE,
                List.of("Awa", "Pharmacie Medina", "30 000 F", "27/12/2026", "45 000 F"));
        add(PAYSLIP, "HR_MESSAGE", "Bulletin de salaire disponible (salarié)", Header.NONE,
                "Bonjour {{1}}, votre bulletin de salaire de {{2}} à la pharmacie {{3}} est disponible.\n"
                        + "Net à payer : {{4}}.\n\nConsultez-le et téléchargez-le dans Mon espace sur IGS Pharma.",
                List.of("Awa", "décembre 2026", "Pharmacie Medina", "185 000 F"));
        add(SALARY, "HR_MESSAGE", "Salaire versé (salarié)", Header.NONE,
                "Bonjour {{1}}, votre salaire de {{2}} à la pharmacie {{3}} a été versé le {{4}}.\n"
                        + "Montant versé : {{5}}." + MY_SPACE,
                List.of("Awa", "décembre 2026", "Pharmacie Medina", "31/12/2026", "185 000 F"));
        add(CONTRACT, "HR_MESSAGE", "Contrat de travail : signé, visé, terminé, annulé (salarié)", Header.NONE,
                "Bonjour {{1}}, votre contrat de travail {{2}} à la pharmacie {{3}} : {{4}}.\n"
                        + "Motif ou précision : {{5}}." + MY_SPACE,
                List.of("Awa", "CDD n° CT-2026-0012", "Pharmacie Medina", "le contrat est signé", "aucune"));
        add(SALE_DOCUMENT, "SALE_RECEIPT", "Reçu ou facture après une vente (client enregistré)", Header.DOCUMENT,
                "Bonjour {{1}}, merci pour votre achat à la pharmacie {{2}} le {{3}}.\n"
                        + "Votre {{4}} n° {{5}} d'un montant de {{6}} est joint à ce message.\n\nConservez-le pour votre suivi.",
                List.of("Fatou Ndiaye", "Pharmacie Medina", "27/12/2026 à 10:42", "reçu", "V-2026-004512", "12 500 F"));
    }

    private static void add(String name, String alert, String title, Header header, String body, List<String> examples) {
        add(name, alert, title, header, body, examples, Set.of());
    }

    private static void add(String name, String alert, String title, Header header, String body, List<String> examples,
                            Set<Integer> secret) {
        ALL.put(name, new Def(name, alert, title, header, body, List.copyOf(examples), Set.copyOf(secret), Category.UTILITY));
    }

    public static Def get(String name) {
        return name == null ? null : ALL.get(name);
    }

    public static Collection<Def> all() {
        return ALL.values();
    }

    /**
     * Message d'un modèle : chaque valeur est nettoyée (ni retour à la ligne, ni tabulation, ni 4 espaces de suite,
     * jamais vide : Meta refuse un paramètre vide) et coupée à 300 caractères ; si le texte complet dépasse
     * {@link #MAX_TEXT}, les valeurs les plus longues sont raccourcies.
     */
    public static Msg msg(String template, Object... values) {
        Def d = get(template);
        if (d == null) {
            throw new IllegalArgumentException("Modèle WhatsApp inconnu : " + template);
        }
        if (values.length != d.params()) {
            throw new IllegalArgumentException("Modèle " + template + " : " + d.params() + " variables attendues, " + values.length + " reçues");
        }
        List<String> out = new ArrayList<>(values.length);
        for (Object v : values) {
            out.add(param(v == null ? null : v.toString(), 300));
        }
        int over = d.render(out).length() - MAX_TEXT;
        while (over > 0) {
            int longest = 0;
            for (int i = 1; i < out.size(); i++) {
                if (out.get(i).length() > out.get(longest).length()) {
                    longest = i;
                }
            }
            String s = out.get(longest);
            if (s.length() <= 20) {
                break;
            }
            int keep = Math.max(20, s.length() - over);
            out.set(longest, s.substring(0, keep - 3) + "...");
            over = d.render(out).length() - MAX_TEXT;
        }
        return new Msg(template, List.copyOf(out));
    }

    /** Valeur de variable conforme aux règles Meta ; « — » si vide. */
    static String param(String v, int max) {
        if (v == null || v.isBlank()) {
            return "—";
        }
        String s = v.replace("\r", "").replaceAll("\\n+", ", ").replace("\t", " ").replaceAll(" {4,}", "   ").trim();
        return s.length() > max ? s.substring(0, max - 3) + "..." : s;
    }
}
