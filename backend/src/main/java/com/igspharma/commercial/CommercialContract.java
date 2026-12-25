package com.igspharma.commercial;

import com.igspharma.commercial.CommercialModel.ContractAnswers;
import com.igspharma.commercial.CommercialSettings.Issuer;
import com.igspharma.commercial.CommercialSettings.Prices;
import com.igspharma.documents.PdfService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static com.igspharma.commercial.CommercialFormat.blank;
import static com.igspharma.commercial.CommercialFormat.date;
import static com.igspharma.commercial.CommercialFormat.esc;
import static com.igspharma.commercial.CommercialFormat.money;

/**
 * Contrat d'abonnement et de services IGS Pharma avec ses annexes, repris du contrat type du 24/12/2026
 * (docs/contrat/generer.mjs). Sans réponses, c'est le modèle à remplir à la main (champs en pointillés) ; avec les
 * réponses du questionnaire, chaque champ renseigné est écrit et chaque champ laissé vide reste en pointillés.
 * Les CGV, CGU et l'accord de sous-traitance sont les textes de docs/cgu-cgv/contenu.mjs, exportés dans
 * templates/pdf/commercial/*.xhtml.
 */
@Component
@RequiredArgsConstructor
public class CommercialContract {

    private final PdfService pdf;

    private static final String CGV = CommercialPdf.resource("/templates/pdf/commercial/cgv.xhtml");
    private static final String CGU = CommercialPdf.resource("/templates/pdf/commercial/cgu.xhtml");
    private static final String DPA = CommercialPdf.resource("/templates/pdf/commercial/dpa.xhtml");
    private static final String TITLE = "Contrat d'abonnement IGS Pharma · DIXIT Groupe";

    private static final String CSS = """
            @page { size: A4; margin: 15mm 14mm 17mm 14mm;
              @bottom-left { content: "Contrat d'abonnement IGS Pharma · DIXIT Groupe"; font-family: Helvetica, Arial, sans-serif; font-size: 6.8pt; color: #8a90a6; }
              @bottom-center { content: "Page " counter(page) " / " counter(pages); font-family: Helvetica, Arial, sans-serif; font-size: 6.8pt; color: #8a90a6; } }
            @page cover { margin: 0; }
            body { font-family: Helvetica, Arial, sans-serif; color: #1E2235; font-size: 9.4pt; line-height: 1.45; margin: 0; }
            table { border-collapse: collapse; }
            p { margin: 0 0 2mm; text-align: justify; } ul, ol { margin: 0 0 2mm; padding-left: 5mm; } li { margin-bottom: 0.7mm; text-align: justify; }
            .cover { page: cover; width: 210mm; height: 296mm; background: #1B2559; color: #F6F1E7; position: relative; page-break-after: always; }
            .cover .wm { position: absolute; right: -40mm; top: 30mm; width: 170mm; height: 170mm; }
            .cover .top { padding: 20mm 18mm 0 18mm; }
            .cover table.brand { width: 100%; } .cover table.brand td { vertical-align: middle; padding: 0; }
            .cover img.dixit { height: 21mm; width: 48.5mm; }
            .cover .prod { background: #F6F1E7; color: #1B2559; padding: 1.6mm 3.6mm 1.6mm 1.8mm; font-weight: bold; font-size: 10.5pt; line-height: 1.1; }
            .cover .prod td { padding: 0 0 0 2mm; vertical-align: middle; } .cover .prod img { width: 10mm; height: 10mm; }
            .cover .prod small { display: block; font-weight: normal; font-size: 7pt; color: #5E6378; }
            .cover .kicker { margin: 40mm 0 4mm; font-size: 9pt; font-weight: bold; letter-spacing: 3pt; color: #E2A06C; text-transform: uppercase; }
            .cover h1 { font-weight: bold; font-size: 29pt; line-height: 1.14; margin: 0 0 5mm; color: #fff; }
            .cover .sub { font-size: 12.5pt; color: #D5D8E8; width: 150mm; }
            .cover .band { position: absolute; left: 0; bottom: 0; width: 174mm; height: 79mm; background: #F6F1E7; color: #1E2235; padding: 13mm 18mm 0 18mm; border-top: 1.6mm solid #B7683B; }
            .cover table.meta { font-size: 9.6pt; } .cover table.meta td { padding: 1.1mm 6mm 1.1mm 0; vertical-align: top; }
            .cover table.meta td.k { color: #1B2559; font-weight: bold; font-size: 9pt; width: 38mm; }
            .cover .note { margin-top: 6mm; font-size: 8.6pt; color: #5E6378; border-top: 0.6pt solid #DDD8CC; padding-top: 3.6mm; }
            .cover table.sign { position: absolute; left: 18mm; bottom: 15mm; width: 174mm; font-size: 8pt; color: #5E6378; }
            .cover table.sign td { padding: 0; vertical-align: middle; } .cover table.sign img { height: 5.2mm; width: 5.2mm; vertical-align: middle; }
            .cover table.sign b { color: #1B2559; }
            .toc { page-break-after: always; }
            .toc table { width: 100%; font-size: 10pt; } .toc td { padding: 1.6mm 0; border-bottom: 0.5pt dotted #DDD8CC; vertical-align: top; }
            .toc td.n { color: #1B2559; font-weight: bold; width: 10mm; } .toc .sub { font-size: 9pt; color: #5E6378; }
            h2 { font-size: 13.4pt; font-weight: bold; color: #1B2559; margin: 0 0 1.4mm; padding-bottom: 1.4mm; border-bottom: 1pt solid #DDD8CC; page-break-after: avoid; }
            .h2acc { width: 16mm; height: 1.4pt; background: #B7683B; margin: -2.4mm 0 3mm; font-size: 1pt; line-height: 1pt; }
            h3 { font-size: 10pt; color: #1B2559; margin: 4mm 0 1.6mm; page-break-after: avoid; }
            .chap { page-break-before: always; }
            .kick { color: #B7683B; font-weight: bold; letter-spacing: 2pt; font-size: 8pt; text-transform: uppercase; margin: 0 0 1mm; }
            .art { margin: 0 0 2.6mm; } .art h4 { margin: 2.4mm 0 1mm; font-size: 9pt; color: #1B2559; page-break-after: avoid; }
            .cg { font-size: 9pt; line-height: 1.38; } .cg .art { margin-bottom: 1.8mm; } .cg .art h4 { margin-top: 1.8mm; } .cg li { margin-bottom: 0.6mm; }
            table.std, .cg table { width: 100%; margin: 1.6mm 0 3mm; font-size: 8.6pt; }
            table.std th, .cg table th { background: #F3EEE3; color: #1B2559; text-align: left; padding: 1.5mm 2mm; font-size: 8pt; }
            table.std td, .cg table td { padding: 1.5mm 2mm; border-bottom: 0.6pt solid #DDD8CC; vertical-align: top; }
            .cg table.compact { font-size: 7.8pt; }
            table.std tr { page-break-inside: avoid; }
            .r { text-align: right; white-space: nowrap; } .c { text-align: center; }
            .small { font-size: 7.8pt; color: #5E6378; }
            table.fill { width: 100%; margin: 1mm 0 3mm; font-size: 9pt; }
            table.fill td { height: 8.2mm; padding: 0.8mm 2mm 0.8mm 0; border-bottom: 0.6pt solid #EEE9DD; vertical-align: bottom; }
            table.fill td.l { color: #5E6378; width: 34%; }
            table.grid { width: 100%; font-size: 8.4pt; } table.grid th { background: #F3EEE3; color: #1B2559; text-align: left; padding: 1.4mm 2mm; }
            table.grid td { height: 7.4mm; border-bottom: 0.6pt solid #DDD8CC; border-right: 0.6pt solid #EEE9DD; }
            .lead { font-weight: bold; color: #1B2559; letter-spacing: 1.2pt; font-size: 8.6pt; text-transform: uppercase; margin: 4mm 0 1.6mm; }
            .parties p { text-align: left; line-height: 1.75; }
            .box { background: #F3EEE3; border-left: 1.3mm solid #1B2559; padding: 2.6mm 3.4mm; margin: 0 0 3mm; page-break-inside: avoid; }
            .box.ok { background: #E6F4F1; border-left-color: #0E7C66; }
            .box .t { display: block; font-weight: bold; margin-bottom: 1mm; color: #1B2559; }
            table.sig { width: 100%; margin-top: 6mm; page-break-inside: avoid; } table.sig td { width: 50%; vertical-align: top; padding: 0 3mm 0 0; }
            table.sig td div { border-top: 0.7pt solid #1E2235; padding-top: 1.6mm; font-size: 8.4pt; color: #5E6378; height: 30mm; }
            table.sig b { color: #1B2559; }
            .blank { display: inline-block; width: 38mm; border-bottom: 0.7pt dotted #8a90a6; height: 1em; }
            .blank.s { width: 18mm; } .blank.l { width: 70mm; } .blank.xl { width: 100mm; }
            .val { color: #1B2559; font-weight: bold; }
            .cb { display: inline-block; width: 3.1mm; height: 3.1mm; border: 0.8pt solid #1B2559; margin-right: 1.2mm; background: #fff; vertical-align: -0.4mm; font-size: 6.6pt; line-height: 3.1mm; text-align: center; font-weight: bold; color: #fff; }
            .cb.x { background: #1B2559; }
            code { font-family: Courier, monospace; font-size: 8.4pt; }
            """;

    /** PDF du contrat ; {@code a} vide pour le modèle à remplir à la main. */
    public byte[] render(ContractAnswers a, String number, String tenantCode, Issuer em, Prices t) {
        return pdf.renderHtml(html(a, number, tenantCode, em, t), "commercial-contract");
    }

    // ----------------------------------------------------------------------------------------------- petits éléments

    private static String B(String c) {
        return "<span class=\"blank " + c + "\"></span>";
    }

    private static String CB(boolean x) {
        return "<span class=\"cb" + (x ? " x\">X" : "\">") + "</span>";
    }

    /** Case à cocher : cochée, vide, ou vide aussi quand la réponse manque (le choix se fait à la main). */
    private static String CB(Boolean x) {
        return CB(Boolean.TRUE.equals(x));
    }

    private static String v(String s, String c) {
        return blank(s) ? B(c) : "<span class=\"val\">" + esc(s) + "</span>";
    }

    private static String v(LocalDate d, String c) {
        return d == null ? B(c) : "<span class=\"val\">" + esc(date(d)) + "</span>";
    }

    private static String v(Long n, String c) {
        return n == null ? B(c) : "<span class=\"val\">" + money(n) + "</span>";
    }

    private static String v(Integer n, String c) {
        return n == null ? B(c) : "<span class=\"val\">" + n + "</span>";
    }

    private static String art(int n, String t, String html) {
        return "<div class=\"art\"><h4>Article " + n + ". " + t + "</h4>" + html + "</div>";
    }

    private static final ContractAnswers EMPTY = new ContractAnswers(null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null);

    // ----------------------------------------------------------------------------------------------- le document

    static String html(ContractAnswers in, String number, String tenantCode, Issuer em, Prices t) {
        boolean filled = in != null;
        ContractAnswers a = in == null ? EMPTY : in;
        String titulaire = a.titulaire() == null ? null : CommercialPdf.stripDr(a.titulaire());
        String formule = a.formule() == null ? null : a.formule().toUpperCase(Locale.ROOT);
        boolean pro = "PRO".equals(formule);
        boolean prem = "PREMIUM".equals(formule);
        String exploitation = a.exploitation() == null ? null : a.exploitation().toUpperCase(Locale.ROOT);
        String period = a.periodicite() == null ? null : a.periodicite().toUpperCase(Locale.ROOT);

        String contrat = """
                <div class="parties"><div class="lead">Entre les soussignés</div>
                <p><b>DIXIT GROUPE</b>, société par actions simplifiée au capital de 20 000 000 F CFA, ci-après « <b>DIXIT Groupe</b> » ou « le Prestataire », d'une part,</p>
                <table class="fill"><tbody>
                """
                + "<tr><td class=\"l\">Siège social</td><td>" + (blank(em.adresse()) ? B("l") + ", Dakar" : v(em.adresse(), "l")) + "</td></tr>"
                + "<tr><td class=\"l\">RCCM · NINEA</td><td>RCCM " + v(em.rccm(), "") + " · NINEA " + v(em.ninea(), "") + "</td></tr>"
                + "<tr><td class=\"l\">Représentée par, en qualité de</td><td>" + v(em.signataire(), "l") + " · " + v(em.fonction(), "") + "</td></tr>"
                + "</tbody></table><div class=\"lead\">Et</div>"
                + "<p>la pharmacie désignée ci-dessous, représentée par son pharmacien titulaire, dûment habilité, ci-après « <b>le Client</b> », d'autre part.</p>"
                + "<table class=\"fill\"><tbody>"
                + "<tr><td class=\"l\">Pharmacie (enseigne)</td><td>" + v(a.pharmacie(), "xl") + "</td></tr>"
                + "<tr><td class=\"l\">Pharmacien titulaire</td><td>Docteur " + v(titulaire, "l") + "</td></tr>"
                + "<tr><td class=\"l\">Exploitation</td><td>" + CB("PROPRE".equals(exploitation)) + " en nom propre &#160; " + CB("SOCIETE".equals(exploitation))
                + " société, forme et capital : " + ("PROPRE".equals(exploitation) ? "" : v(a.societe(), "")) + "</td></tr>"
                + "<tr><td class=\"l\">Autorisation d'ouverture</td><td>arrêté n° " + v(a.arreteNumero(), "") + " du " + v(a.arreteDate(), "") + "</td></tr>"
                + "<tr><td class=\"l\">Adresse</td><td>" + v(a.adresse(), "xl") + "</td></tr>"
                + "<tr><td class=\"l\">NINEA · RCCM</td><td>NINEA " + v(a.ninea(), "") + " · RCCM " + v(a.rccm(), "") + "</td></tr>"
                + "<tr><td class=\"l\">Téléphone · e-mail</td><td>" + v(a.tel(), "") + " · " + v(a.email(), "l") + "</td></tr>"
                + "</tbody></table></div>"
                + "<div class=\"lead\">Préambule</div><p>DIXIT Groupe édite IGS Pharma, logiciel de gestion d'officine conçu au Sénégal et utilisé depuis 2022 par plus de quarante pharmacies. "
                + "Le Client souhaite l'utiliser pour la gestion de son officine. Les parties sont donc convenues de ce qui suit.</p>"
                + art(1, "Objet", "<p>Le présent contrat fixe les conditions dans lesquelles DIXIT Groupe fournit au Client l'accès en ligne au logiciel IGS Pharma, les prestations de mise en service, le support, l'accès à IGS Dico et, s'il est commandé, le matériel.</p>")
                + art(2, "Documents contractuels", "<p>Le contrat est formé des documents suivants, qui prévalent dans cet ordre en cas de contradiction :</p><ol>"
                + "<li>le présent contrat ;</li><li>l'annexe 1, conditions financières et offre souscrite ;</li><li>l'annexe 4, niveaux de service et support ;</li>"
                + "<li>l'annexe 5, accord de sous-traitance des données personnelles ;</li><li>l'annexe 2, conditions générales de vente ;</li>"
                + "<li>l'annexe 3, conditions générales d'utilisation ;</li><li>le devis proforma accepté n° " + v(a.devisNumero(), "") + ".</li></ol>"
                + "<p>La fiche d'ouverture du compte (annexe 6) et le procès-verbal de mise en service (annexe 7) sont complétés et signés au moment de la mise en service.</p>")
                + art(3, "Offre souscrite", "<p>Le Client souscrit l'offre décrite à l'annexe 1 : frais d'adhésion, formule d'abonnement " + CB(pro) + " Pro " + CB(prem)
                + " Premium, et, le cas échéant, l'assistance à l'inventaire et le matériel. Le Client peut passer d'une formule à l'autre à chaque échéance, sur simple demande écrite.</p>")
                + art(4, "Mise en service", "<ul>"
                + "<li>DIXIT Groupe ouvre le compte de la pharmacie dans les cinq jours ouvrés qui suivent la signature du contrat et le paiement des frais d'adhésion : code de la pharmacie, utilisateurs et profils indiqués dans la fiche d'ouverture, catalogue de référence et rayons, coordonnées et documents à l'en-tête de la pharmacie.</li>"
                + "<li>DIXIT Groupe forme l'équipe du Client, sur place ou à distance, et l'accompagne pendant la prise en main.</li>"
                + "<li>Le Client remet la fiche d'ouverture complétée, son logo et son cachet s'il souhaite les voir sur ses documents, désigne un interlocuteur et rend son équipe disponible pour la formation.</li>"
                + "<li>Le compte d'installation utilisé par l'équipe DIXIT Groupe est suspendu à la fin de l'installation, ou plus tôt à la demande du Client.</li>"
                + "<li>La mise en service est constatée par le procès-verbal de l'annexe 7.</li></ul>")
                + art(5, "Durée", "<p>Le contrat prend effet à sa signature. L'abonnement court à compter de la mise en service, pour une durée initiale de douze mois. Il se renouvelle ensuite par tacite reconduction, par périodes de douze mois, sauf dénonciation par l'une des parties, par lettre ou e-mail avec accusé de réception, au moins un mois avant l'échéance.</p>")
                + art(6, "Prix et paiement", "<p>Les prix et les modalités de paiement figurent à l'annexe 1 et à l'article 5 des CGV. Les frais d'adhésion sont payables à la signature. L'abonnement est payable d'avance, selon la périodicité choisie. Chaque paiement donne lieu à une facture. En cas de retard, et après une relance restée sans effet pendant quinze jours, DIXIT Groupe peut suspendre l'accès au service ; aucune donnée n'est supprimée et l'accès est rétabli dès le paiement.</p>")
                + art(7, "Engagements de DIXIT Groupe", "<ul><li>Fournir un service conforme à sa description et maintenir le logiciel à jour.</li>"
                + "<li>Héberger les données du Client, les sauvegarder régulièrement et les protéger selon l'annexe 5.</li>"
                + "<li>Assurer le support selon la formule souscrite et les délais de l'annexe 4.</li>"
                + "<li>Prévenir le Client des maintenances programmées au moins quarante-huit heures à l'avance.</li>"
                + "<li>Restituer les données du Client à sa demande, dans des formats ouverts.</li></ul>")
                + art(8, "Engagements du Client", "<ul><li>Payer le prix aux échéances convenues.</li>"
                + "<li>Utiliser le service conformément aux CGU et à la réglementation pharmaceutique.</li>"
                + "<li>Gérer les comptes de son personnel : création, profil, suspension dès le départ d'un employé.</li>"
                + "<li>Veiller à la confidentialité des identifiants et des codes PIN de son équipe.</li>"
                + "<li>Disposer d'un matériel et d'une connexion Internet adaptés, et vérifier ses saisies.</li>"
                + "<li>Accomplir les formalités qui lui incombent auprès de la Commission de protection des données personnelles, avec l'appui de DIXIT Groupe.</li></ul>")
                + art(9, "Données personnelles", "<p>Le Client est responsable du traitement des données de sa pharmacie ; DIXIT Groupe agit en qualité de sous-traitant, dans les conditions de l'annexe 5. Les données saisies par le Client restent sa propriété.</p>")
                + art(10, "Propriété intellectuelle", "<p>IGS Pharma, IGS Dico, leur documentation et leurs marques restent la propriété de DIXIT Groupe. Le Client dispose d'un droit d'usage pour la durée du contrat et pour les besoins de sa pharmacie.</p>")
                + art(11, "Responsabilité", "<p>DIXIT Groupe est tenue d'une obligation de moyens, dans les limites de l'article 9 des CGV. Le pharmacien titulaire conserve l'entière responsabilité de la délivrance des médicaments et de la tenue de ses registres.</p>")
                + art(12, "Résiliation et réversibilité", "<p>Chaque partie peut résilier le contrat en cas de manquement grave de l'autre, après une mise en demeure restée sans effet pendant trente jours. À la fin du contrat, quelle qu'en soit la cause, le Client peut obtenir l'export complet de ses données pendant quatre-vingt-dix jours ; elles sont ensuite supprimées de la plateforme.</p>")
                + art(13, "Matériel", "<p>Le matériel éventuellement commandé est décrit à l'annexe 1 ou dans le devis proforma accepté. Il est livré et installé dans un délai de "
                + v(a.delaiMateriel(), "s") + " jours après le paiement, aux conditions de l'article 12 des CGV.</p>")
                + art(14, "Cession", "<p>Le Client ne peut céder le contrat sans l'accord écrit de DIXIT Groupe. En cas de cession de l'officine, le contrat peut être transféré au nouveau titulaire, qui reprend les données et les engagements en cours. DIXIT Groupe peut transférer le contrat à une société de son groupe en informant le Client par écrit.</p>")
                + art(15, "Droit applicable et litiges", "<p>Le contrat est soumis au droit sénégalais et aux Actes uniformes de l'OHADA. Les parties recherchent d'abord une solution amiable. À défaut d'accord dans un délai de trente jours, le litige est porté devant le Tribunal de commerce hors classe de Dakar.</p>")
                + art(16, "Notifications", "<p>Les notifications sont valablement faites aux adresses indiquées en tête du contrat, par lettre remise contre décharge ou par e-mail avec accusé de réception. Chaque partie informe l'autre de tout changement d'adresse.</p>")
                + "<p style=\"margin-top:5mm\">Fait à " + v(a.faitA(), "") + ", le " + v(a.faitLe(), "") + ", en deux exemplaires originaux, dont un pour chaque partie.</p>"
                + sig("<b>Pour le Client</b><br/>Nom et qualité, cachet de la pharmacie<br/>Signature précédée de la mention « Lu et approuvé »",
                "<b>Pour DIXIT Groupe</b><br/>" + (blank(em.signataire()) ? "Nom et qualité" : esc(em.signataire()) + (blank(em.fonction()) ? "" : ", " + esc(em.fonction()))) + "<br/>Signature");

        // ------------------------------------------------------------------------------------------- annexe 1
        int mois = a.mois() == null ? 0 : a.mois();
        Long invAmount = a.inventaire() == null ? null : a.inventaire() ? t.inventaire() : 0L;
        Long proAmount = formule == null || a.mois() == null ? null : pro ? (long) mois * t.pro() : 0L;
        Long premAmount = formule == null || a.mois() == null ? null : prem ? (long) mois * t.premium() : 0L;
        Long matAmount = a.materielMontant();
        boolean autre = !blank(a.autreLibelle());
        int autreQte = a.autreQte() == null ? 1 : a.autreQte();
        Long autreAmount = autre && a.autrePrix() != null ? a.autrePrix() * autreQte : null;
        long total = t.adhesion() + nz(invAmount) + nz(proAmount) + nz(premAmount) + nz(matAmount) + nz(autreAmount) - nz(a.remise());
        String a1 = "<table class=\"std\"><thead><tr><th>Prestation</th><th class=\"r\" style=\"width:24mm\">Prix unitaire</th><th class=\"c\" style=\"width:14mm\">Choix</th>"
                + "<th class=\"c\" style=\"width:14mm\">Qté</th><th class=\"r\" style=\"width:30mm\">Montant F CFA</th></tr></thead><tbody>"
                + "<tr><td><b>Frais d'adhésion</b><br/><span class=\"small\">Compte, utilisateurs et profils, paramétrage, catalogue de référence, formation et prise en main</span></td><td class=\"r\">"
                + money(t.adhesion()) + "</td><td class=\"c\">" + CB(true) + "</td><td class=\"c\">1</td><td class=\"r\">" + money(t.adhesion()) + "</td></tr>"
                + row("<b>Assistance à l'inventaire de démarrage</b> (option)", money(t.inventaire()), a.inventaire(),
                a.inventaire() == null ? null : a.inventaire() ? "1" : "", invAmount)
                + row("<b>Abonnement, formule Pro</b>, par mois<br/><span class=\"small\">Support par messages et appels, 5 jours sur 7, de 8 h à 20 h. IGS Dico Pro</span>",
                money(t.pro()), formule == null ? null : pro, formule == null || a.mois() == null ? null : pro ? String.valueOf(mois) : "", proAmount)
                + row("<b>Abonnement, formule Premium</b>, par mois<br/><span class=\"small\">Support et assistance prioritaires 24 h sur 24, 7 jours sur 7. Accès premium à IGS Dico</span>",
                money(t.premium()), formule == null ? null : prem, formule == null || a.mois() == null ? null : prem ? String.valueOf(mois) : "", premAmount)
                + "<tr><td><b>Matériel</b>, selon le devis proforma n° " + v(matAmount != null && matAmount == 0 ? "" : a.devisNumero(), "")
                + "</td><td></td><td class=\"c\">" + CB(matAmount != null && matAmount > 0) + "</td><td></td><td class=\"r\">" + amount(matAmount) + "</td></tr>"
                + "<tr><td><b>Autre prestation</b> : " + v(a.autreLibelle(), "l") + "</td><td class=\"r\">" + (autre ? v(a.autrePrix(), "s") : B("s"))
                + "</td><td class=\"c\">" + CB(autre) + "</td><td class=\"c\">" + (autre ? String.valueOf(autreQte) : B("s")) + "</td><td class=\"r\">"
                + (autre ? amount(autreAmount) : B("s")) + "</td></tr>"
                + "<tr><td>Remise accordée</td><td></td><td></td><td></td><td class=\"r\">" + (a.remise() == null ? B("s") : "<span class=\"val\">"
                + (a.remise() > 0 ? "- " : "") + money(a.remise()) + "</span>") + "</td></tr>"
                + "<tr><td><b>Total payable à la signature</b></td><td></td><td></td><td></td><td class=\"r\"><b>" + (filled ? "<span class=\"val\">" + money(total) + "</span>" : B("s"))
                + "</b></td></tr></tbody></table>"
                + "<table class=\"fill\"><tbody>"
                + "<tr><td class=\"l\">Périodicité de l'abonnement</td><td>" + CB("MENSUELLE".equals(period)) + " mensuelle &#160; " + CB("TRIMESTRIELLE".equals(period))
                + " trimestrielle &#160; " + CB("ANNUELLE".equals(period)) + " annuelle</td></tr>"
                + "<tr><td class=\"l\">Date de la première échéance</td><td>" + v(a.premiereEcheance(), "") + "</td></tr>"
                + "<tr><td class=\"l\">Nombre de postes et d'utilisateurs prévus</td><td>" + v(a.postes(), "s") + " postes, " + v(a.utilisateurs(), "s") + " utilisateurs</td></tr>"
                + "<tr><td class=\"l\">Adresse e-mail de facturation</td><td>" + v(a.emailFacturation(), "l") + "</td></tr></tbody></table>"
                + "<h3>Modalités de paiement</h3><table class=\"std\"><tbody>"
                + "<tr><td style=\"width:26%\"><b>Wave</b></td><td>Numéro " + v(em.wave(), "") + " au nom de DIXIT GROUPE</td></tr>"
                + "<tr><td><b>Orange Money</b></td><td>Numéro " + v(em.om(), "") + " au nom de DIXIT GROUPE</td></tr>"
                + "<tr><td><b>Virement bancaire</b></td><td>Banque " + v(em.banque(), "l") + "<br/>Titulaire du compte : " + esc(blank(em.titulaireCompte()) ? "DIXIT GROUPE SAS" : em.titulaireCompte())
                + "<br/>IBAN ou RIB " + v(em.iban(), "xl") + "<br/>Code BIC " + v(em.bic(), "") + "</td></tr>"
                + "<tr><td><b>Chèque</b></td><td>À l'ordre de DIXIT GROUPE, remis au siège ou à l'agent de DIXIT Groupe contre reçu.</td></tr>"
                + "<tr><td><b>Espèces</b></td><td>Au siège de DIXIT Groupe, contre un reçu signé.</td></tr></tbody></table>"
                + "<div class=\"box\"><span class=\"t\">Référence à indiquer</span>Pour chaque paiement par Wave, Orange Money ou virement, indiquer le code de la pharmacie et le numéro de la facture. La facture acquittée est envoyée par e-mail.</div>";

        // ------------------------------------------------------------------------------------------- annexe 4
        String supportTels = List.of(em.tel(), em.tel2()).stream().filter(s -> !blank(s)).map(CommercialFormat::esc).collect(Collectors.joining(" · "));
        String a4 = "<p>Les délais ci-dessous sont des délais de <b>prise en charge</b> : un membre de l'équipe a qualifié la demande et commencé à la traiter. Ils courent à partir de l'appel ou du message reçu sur les canaux du support.</p>"
                + "<table class=\"std\"><thead><tr><th style=\"width:28%\"></th><th>Formule Pro</th><th>Formule Premium</th></tr></thead><tbody>"
                + "<tr><td><b>Canaux</b></td><td>Messages WhatsApp et appels téléphoniques</td><td>Messages WhatsApp et appels téléphoniques, traités en priorité</td></tr>"
                + "<tr><td><b>Horaires</b></td><td>Du lundi au vendredi, de 8 h à 20 h</td><td>24 h sur 24, 7 jours sur 7, jours fériés compris</td></tr>"
                + "<tr><td><b>Incident bloquant</b><br/><span class=\"small\">La caisse ou l'accès au logiciel sont impossibles</span></td><td>2 heures, pendant les horaires du support</td><td>1 heure, à toute heure</td></tr>"
                + "<tr><td><b>Incident majeur</b><br/><span class=\"small\">Une fonction importante ne marche pas, la vente reste possible</span></td><td>4 heures ouvrées</td><td>2 heures</td></tr>"
                + "<tr><td><b>Demande courante</b><br/><span class=\"small\">Question, paramétrage, formation d'un nouvel employé</span></td><td>1 jour ouvré</td><td>4 heures</td></tr>"
                + "<tr><td><b>IGS Dico</b></td><td>IGS Dico Pro</td><td>Accès premium</td></tr>"
                + "<tr><td><b>Mises à jour et sauvegardes</b></td><td colspan=\"2\">Incluses dans les deux formules. Sauvegardes automatiques chiffrées, au moins tous les deux jours.</td></tr>"
                + "<tr><td><b>Maintenances programmées</b></td><td colspan=\"2\">Annoncées au moins quarante-huit heures à l'avance, réalisées de préférence en dehors des heures d'ouverture.</td></tr>"
                + "</tbody></table>"
                + "<div class=\"box ok\"><span class=\"t\">En cas de coupure d'Internet</span>La caisse continue de fonctionner en mode hors ligne : les ventes sont gardées sur le poste et envoyées au retour du réseau. Appeler le support si une vente reste en attente d'envoi.</div>"
                + "<table class=\"fill\"><tbody>"
                + "<tr><td class=\"l\">Numéros du support</td><td>" + (supportTels.isEmpty() ? B("l") : supportTels) + "</td></tr>"
                + "<tr><td class=\"l\">Ligne prioritaire (Premium)</td><td>" + v(em.lignePrioritaire(), "") + "</td></tr>"
                + "<tr><td class=\"l\">E-mail du support</td><td>" + v(em.supportEmail(), "l") + "</td></tr></tbody></table>";

        // ------------------------------------------------------------------------------------------- annexe 5
        String a5 = DPA + sig("<b>Pour le Client</b><br/>Paraphe et cachet", "<b>Pour DIXIT Groupe</b><br/>Paraphe");

        // ------------------------------------------------------------------------------------------- annexe 6
        List<String> gr = a.grossistes() == null ? List.of() : a.grossistes().stream().map(s -> s == null ? "" : s.trim()).toList();
        List<String> known = List.of("Laborex", "Sodipharm", "Ubipharm", "Duopharm");
        String others = gr.stream().filter(g -> !g.isEmpty() && known.stream().noneMatch(k -> k.equalsIgnoreCase(g))).collect(Collectors.joining(", "));
        String grossistes = known.stream().map(k -> CB(gr.stream().anyMatch(g -> g.equalsIgnoreCase(k))) + " " + k).collect(Collectors.joining(" &#160; "))
                + " &#160; " + CB(!others.isEmpty()) + " autre : " + v(others, "s");
        String userRows = IntStream.range(0, 7).mapToObj(i -> "<tr><td></td><td></td><td></td><td></td><td></td></tr>").collect(Collectors.joining());
        String a6 = "<p>À remplir par le Client et à remettre à DIXIT Groupe avec le contrat. Ces renseignements servent à ouvrir le compte et à préparer les documents de la pharmacie (reçus, factures, bons de commande).</p>"
                + "<h3>La pharmacie</h3><table class=\"fill\"><tbody>"
                + "<tr><td class=\"l\">Nom de la pharmacie, tel qu'il figure sur les documents</td><td>" + v(a.pharmacie(), "xl") + "</td></tr>"
                + "<tr><td class=\"l\">Adresse, quartier, ville</td><td>" + v(a.adresse(), "xl") + "</td></tr>"
                + "<tr><td class=\"l\">Téléphones de la pharmacie</td><td>" + v(a.tel(), "xl") + "</td></tr>"
                + "<tr><td class=\"l\">E-mail de la pharmacie</td><td>" + v(a.email(), "xl") + "</td></tr>"
                + "<tr><td class=\"l\">NINEA · RCCM · n° d'autorisation</td><td>" + v(a.ninea(), "") + " · " + v(a.rccm(), "") + " · " + v(a.arreteNumero(), "") + "</td></tr>"
                + "<tr><td class=\"l\">Horaires d'ouverture et jours de garde</td><td>" + v(a.horaires(), "xl") + "</td></tr>"
                + "<tr><td class=\"l\">Logo, cachet et signature fournis</td><td>" + CB(false) + " logo &#160; " + CB(false) + " cachet &#160; " + CB(false) + " signature du titulaire</td></tr>"
                + "<tr><td class=\"l\">Ancien logiciel et export disponible</td><td>" + v(a.ancienLogiciel(), "") + " &#160; " + CB(false) + " oui &#160; " + CB(false) + " non</td></tr>"
                + "<tr><td class=\"l\">Grossistes habituels</td><td>" + grossistes + "</td></tr>"
                + "<tr><td class=\"l\">Date souhaitée de mise en service · d'inventaire</td><td>" + v(a.dateMiseEnService(), "") + " · " + v(a.dateInventaire(), "") + "</td></tr>"
                + "</tbody></table><h3>Les utilisateurs à créer</h3>"
                + "<p class=\"small\">Profils : Titulaire (accès complet), Pharmacien assistant, Caissier, Comptable, Ressources humaines, Stagiaire. Le titulaire peut ensuite créer d'autres comptes lui-même. Chaque utilisateur reçoit ses identifiants par e-mail, ou de la main du titulaire s'il n'a pas d'adresse.</p>"
                + "<table class=\"grid\"><thead><tr><th style=\"width:30%\">Prénom et nom</th><th style=\"width:18%\">Fonction</th><th style=\"width:18%\">Profil</th><th style=\"width:15%\">Téléphone</th><th>E-mail</th></tr></thead><tbody>"
                + userRows + "</tbody></table>"
                + sig("<b>Pour le Client</b><br/>Date, nom et signature", "<b>Reçu par DIXIT Groupe</b><br/>Date, nom et signature");

        // ------------------------------------------------------------------------------------------- annexe 7
        String a7 = "<table class=\"fill\"><tbody>"
                + "<tr><td class=\"l\">Pharmacie</td><td>" + v(a.pharmacie(), "xl") + "</td></tr>"
                + "<tr><td class=\"l\">Code de la pharmacie dans IGS Pharma</td><td>" + v(tenantCode, "") + "</td></tr>"
                + "<tr><td class=\"l\">Date de la mise en service</td><td>" + B("") + "</td></tr></tbody></table>"
                + "<table class=\"std\"><thead><tr><th>Étape</th><th class=\"c\" style=\"width:16mm\">Fait</th><th style=\"width:42%\">Observations</th></tr></thead><tbody>"
                + chk("Compte de la pharmacie ouvert, coordonnées et documents à son en-tête", "Logo, cachet, signature, pied de page des reçus et factures")
                + chk("Utilisateurs créés avec leurs profils", "Première connexion faite et mot de passe personnel choisi par chacun")
                + chk("Catalogue de référence et rayons chargés", "")
                + chk("Formation à la caisse et aux ventes", "Ventes, tiers payants, clôture de caisse, mode hors ligne")
                + chk("Formation au stock et aux achats", "Commandes, bons de livraison, péremptions, inventaires")
                + chk("Formation aux ressources humaines et à l'administration", "Fiches employés, planning, pointage, congés, paie, utilisateurs et réglages")
                + chk("Inventaire de démarrage réalisé", "Si l'assistance à l'inventaire est commandée")
                + chk("Matériel installé et testé", "Si du matériel est commandé : impression des reçus, tiroir-caisse, lecteur de codes-barres")
                + chk("Compte d'installation de l'équipe DIXIT Groupe suspendu", "")
                + "</tbody></table><p><b>Réserves</b> :</p><p>" + B("xl") + "<br/><br/>" + B("xl") + "<br/><br/>" + B("xl") + "</p>"
                + "<p>La mise en service est prononcée " + CB(false) + " sans réserve &#160; " + CB(false) + " avec les réserves ci-dessus, à lever avant le " + B("s") + ".</p>"
                + "<p>L'abonnement est facturé à compter du " + B("") + ".</p>"
                + sig("<b>Pour le Client</b><br/>Nom, qualité, cachet et signature", "<b>Pour DIXIT Groupe</b><br/>Nom, qualité et signature");

        // ------------------------------------------------------------------------------------------- assemblage
        String[][] parts = {
                {"", "Contrat d'abonnement et de services", "Parties, objet, mise en service, durée, prix, engagements, données, litiges"},
                {"1", "Conditions financières et offre souscrite", "Tarifs, choix de la formule, périodicité, Wave, Orange Money, virement"},
                {"2", "Conditions générales de vente", "Service, formules et prix, paiement, données, matériel"},
                {"3", "Conditions générales d'utilisation", "Accès, usages, données personnelles, mode hors ligne"},
                {"4", "Niveaux de service et support", "Horaires, canaux et délais de prise en charge, Pro et Premium"},
                {"5", "Accord de sous-traitance des données personnelles", "Loi n° 2008-12, sécurité, sous-traitants, violation de données"},
                {"6", "Fiche d'ouverture du compte", "La pharmacie, ses documents, les utilisateurs à créer"},
                {"7", "Procès-verbal de mise en service", "Étapes vérifiées, réserves, début de la facturation"}};
        String[] html = {contrat, a1, CGV, CGU, a4, a5, a6, a7};
        StringBuilder toc = new StringBuilder("<div class=\"toc\"><h2>Composition du contrat</h2><div class=\"h2acc\"></div><table>");
        StringBuilder sections = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            String[] p = parts[i];
            toc.append("<tr><td class=\"n\">").append(p[0].isEmpty() ? "" : "A" + p[0]).append("</td><td>")
                    .append(p[0].isEmpty() ? "" : "Annexe " + p[0] + ". ").append(esc(p[1])).append("<br/><span class=\"sub\">").append(esc(p[2]))
                    .append("</span></td></tr>");
            sections.append("<div class=\"").append(i == 0 ? "" : "chap").append("\">")
                    .append(p[0].isEmpty() ? "" : "<div class=\"kick\">Annexe " + p[0] + "</div>")
                    .append("<h2>").append(esc(p[1])).append("</h2><div class=\"h2acc\"></div>").append(html[i]).append("</div>");
        }
        toc.append("</table><div class=\"box\" style=\"margin-top:6mm\"><span class=\"t\">Avant la signature</span>")
                .append(filled ? "Vérifier les conditions particulières (parties, annexe 1), compléter les champs restés en pointillés et parapher chaque page. "
                        : "Remplir les conditions particulières (parties, annexe 1) et parapher chaque page. ")
                .append("Le devis proforma accepté est joint au contrat. La fiche d'ouverture (annexe 6) peut être remise plus tard, avant la mise en service.</div></div>");

        String client = blank(a.pharmacie()) ? "Pharmacie " + B("l") : "<b>" + esc(a.pharmacie()) + "</b>";
        String meta = "<tr><td class=\"k\">Prestataire</td><td>DIXIT GROUPE, société par actions simplifiée au capital de 20 000 000 F CFA, Dakar</td></tr>"
                + "<tr><td class=\"k\">Client</td><td>" + client + "</td></tr>"
                + "<tr><td class=\"k\">Composition</td><td>contrat et annexes 1 à 7</td></tr>"
                + (blank(number) ? "<tr><td class=\"k\">Version</td><td>décembre 2026</td></tr>"
                : "<tr><td class=\"k\">Référence</td><td>" + esc(number) + ", version de décembre 2026</td></tr>");
        String cover = "<div class=\"cover\"><img class=\"wm\" src=\"" + CommercialPdf.FILIGRANE + "\" alt=\"\"/>"
                + "<div class=\"top\"><table class=\"brand\"><tr><td><img class=\"dixit\" src=\"" + CommercialPdf.LOGO_DIXIT_CLAIR + "\" alt=\"DIXIT Groupe\"/></td>"
                + "<td style=\"text-align:right\"><table class=\"prod\" style=\"margin-left:auto\"><tr><td><img src=\"" + CommercialPdf.RENARD + "\" alt=\"\"/></td>"
                + "<td>IGS Pharma<small>Logiciel de gestion d'officine</small></td></tr></table></td></tr></table>"
                + "<div class=\"kicker\">IGS Pharma · Contrat " + (filled ? "" : "type") + "</div><h1>Contrat d'abonnement<br/>et de services</h1>"
                + "<div class=\"sub\">Entre DIXIT Groupe, éditeur du logiciel IGS Pharma, et la pharmacie cliente&#160;: le contrat, les conditions générales et les annexes pratiques.</div></div>"
                + "<div class=\"band\"><table class=\"meta\">" + meta + "</table><div class=\"note\">Deux exemplaires originaux, un pour chaque partie. "
                + (filled ? "Les champs restés en pointillés se remplissent avant la signature." : "Les champs en pointillés se remplissent avant la signature.") + "</div></div>"
                + "<table class=\"sign\"><tr><td><img src=\"" + CommercialPdf.SYMBOLE + "\" alt=\"\"/> IGS Pharma, une solution <b>DIXIT Groupe</b></td>"
                + "<td style=\"text-align:right\">Dakar, Sénégal</td></tr></table></div>";

        return "<html><head><meta charset=\"UTF-8\"/><title>" + esc(TITLE) + "</title><style>" + CSS + "</style></head><body>"
                + cover + toc + sections + "</body></html>";
    }

    private static long nz(Long n) {
        return n == null ? 0 : n;
    }

    private static String amount(Long n) {
        return n == null ? B("s") : n == 0 ? "" : "<span class=\"val\">" + money(n) + "</span>";
    }

    private static String row(String label, String pu, Boolean chosen, String qty, Long amount) {
        return "<tr><td>" + label + "</td><td class=\"r\">" + pu + "</td><td class=\"c\">" + CB(chosen) + "</td><td class=\"c\">"
                + (qty == null ? B("s") : qty.isEmpty() ? "" : "<span class=\"val\">" + qty + "</span>") + "</td><td class=\"r\">" + amount(amount) + "</td></tr>";
    }

    private static String chk(String t, String s) {
        return "<tr><td>" + t + (s.isEmpty() ? "" : "<br/><span class=\"small\">" + s + "</span>") + "</td><td class=\"c\">" + CB(false) + "</td><td></td></tr>";
    }

    private static String sig(String left, String right) {
        return "<table class=\"sig\"><tr><td><div>" + left + "</div></td><td><div>" + right + "</div></td></tr></table>";
    }
}
