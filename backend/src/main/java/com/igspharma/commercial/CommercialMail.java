package com.igspharma.commercial;

import com.igspharma.commercial.CommercialModel.Client;
import com.igspharma.commercial.CommercialModel.Kind;
import com.igspharma.commercial.CommercialSettings.Issuer;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.igspharma.commercial.CommercialFormat.blank;
import static com.igspharma.commercial.CommercialFormat.esc;
import static com.igspharma.commercial.CommercialFormat.money;

/**
 * Modèle d'e-mail des envois commerciaux de DIXIT Groupe (devis, factures, relances, mises en demeure, contrat,
 * documents de présentation) : en-tête DIXIT Groupe et IGS Pharma aux couleurs des documents, texte modifiable par le
 * collaborateur, liste des pièces jointes, signature du collaborateur et mentions de DIXIT Groupe. Sans image (les
 * messageries bloquent souvent les images intégrées) : l'en-tête est composé en texte.
 */
final class CommercialMail {

    static final String FROM_NAME = "DIXIT Groupe · IGS Pharma";

    private CommercialMail() {
    }

    /** Objet et texte proposés pour un envoi ; le collaborateur les relit et les modifie avant l'envoi. */
    record Draft(String subject, String body) {
    }

    static Draft draft(Kind kind, String origin, String status, String number, Client client, long total, long rest,
                       YearMonth period, List<String> invoiceNumbers, String sender) {
        Client c = client == null ? Client.EMPTY : client;
        String hello = blank(c.titulaire()) ? "Bonjour," : "Bonjour Docteur " + CommercialPdf.stripDr(c.titulaire()) + ",";
        String ph = blank(c.pharmacie()) ? "votre pharmacie" : "la " + c.pharmacie();
        String signoff = "\n\nNous restons à votre disposition pour toute question.\n\nBien cordialement,";
        if (kind == null) {
            return new Draft("Présentation d'IGS Pharma, logiciel de gestion d'officine",
                    hello + "\n\nSuite à notre échange, vous trouverez ci-joint la présentation d'IGS Pharma, le logiciel de gestion d'officine édité par DIXIT Groupe, "
                            + "avec notre offre, le contrat d'abonnement et les conditions générales de vente et d'utilisation."
                            + "\n\nNous pouvons organiser une démonstration dans votre officine ou à distance, à la date qui vous convient." + signoff);
        }
        return switch (kind) {
            case QUOTE -> new Draft("Devis proforma " + number + ", IGS Pharma",
                    hello + "\n\nSuite à notre échange, vous trouverez ci-joint le devis proforma n° " + number + " pour la mise en service du logiciel IGS Pharma dans "
                            + ph + ", pour un montant de " + money(total) + " F CFA."
                            + "\n\nNous y joignons le contrat d'abonnement, les conditions générales de vente et d'utilisation ainsi que la présentation de notre offre. "
                            + "Le devis est valable 30 jours."
                            + "\n\nPour confirmer votre commande, il suffit de nous retourner le devis signé avec la mention « Bon pour accord ». "
                            + "La mise en service a lieu dans les jours ouvrés qui suivent le paiement." + signoff);
            case INVOICE -> {
                boolean paid = "PAID".equals(status) || rest == 0;
                if ("MONTHLY".equals(origin) && period != null) {
                    String m = CommercialFormat.month(period);
                    yield new Draft("Facture d'abonnement IGS Pharma, " + m + " (" + number + ")",
                            hello + "\n\nVous trouverez ci-joint la facture n° " + number + " de votre abonnement IGS Pharma pour " + m + ", d'un montant de "
                                    + money(total) + " F CFA."
                                    + (paid ? "\n\nCette facture est déjà réglée, merci de votre confiance."
                                    : "\n\nElle est payable à réception, par Wave, Orange Money ou virement, en indiquant le code de votre pharmacie et le numéro de la facture.")
                                    + signoff);
                }
                yield new Draft("Facture " + number + ", IGS Pharma",
                        hello + "\n\nVous trouverez ci-joint la facture n° " + number + " d'un montant de " + money(total) + " F CFA."
                                + (paid ? "\n\nCette facture est réglée, merci de votre confiance."
                                : "\n\nElle est payable à réception, par Wave, Orange Money ou virement, en indiquant le numéro de la facture.")
                                + signoff);
            }
            case REMINDER -> new Draft("Relance de paiement, " + joinNums(invoiceNumbers) + ", IGS Pharma",
                    hello + "\n\nSauf erreur de notre part, " + (invoiceNumbers.size() > 1 ? "les factures " : "la facture ") + joinNums(invoiceNumbers)
                            + (invoiceNumbers.size() > 1 ? " restent impayées" : " reste impayée") + " à ce jour, pour un montant de " + money(rest) + " F CFA. "
                            + "Vous trouverez ci-joint notre courrier de relance n° " + number + "."
                            + "\n\nNous vous remercions de bien vouloir procéder au règlement dans les 15 jours. Si le paiement a été fait entre-temps, merci de ne pas tenir compte de ce message et de nous en communiquer la référence."
                            + signoff);
            case FORMAL_NOTICE -> new Draft("Mise en demeure de payer, IGS Pharma (" + number + ")",
                    hello + "\n\nMalgré notre relance, " + (invoiceNumbers.size() > 1 ? "les factures " : "la facture ") + joinNums(invoiceNumbers)
                            + (invoiceNumbers.size() > 1 ? " restent impayées" : " reste impayée") + ". Vous trouverez ci-joint notre lettre de mise en demeure n° "
                            + number + " portant sur la somme de " + money(rest) + " F CFA, à régler dans un délai de 30 jours."
                            + "\n\nMerci d'accuser réception de ce message. Nous restons disponibles pour convenir d'un échéancier si vous nous contactez avant la fin de ce délai."
                            + "\n\nBien cordialement,");
            case CONTRACT -> new Draft("Contrat d'abonnement IGS Pharma" + (blank(c.pharmacie()) ? "" : ", " + c.pharmacie()),
                    hello + "\n\nVous trouverez ci-joint le contrat d'abonnement et de services IGS Pharma" + (blank(number) ? "" : " (réf. " + number + ")")
                            + ", préparé selon les informations échangées, avec ses annexes."
                            + "\n\nMerci de le relire, de compléter les éventuels champs restés en pointillés, puis de nous le retourner signé et paraphé en deux exemplaires."
                            + signoff);
        };
    }

    private static String joinNums(List<String> n) {
        return n == null || n.isEmpty() ? "" : n.size() == 1 ? "n° " + n.get(0) : "n° " + String.join(", ", n);
    }

    /** E-mail mis en forme. {@code body} : texte du collaborateur (lignes vides = paragraphes). */
    static String html(String title, String kicker, String body, List<String> attachments, String senderName, String senderEmail,
                       Issuer em) {
        StringBuilder p = new StringBuilder();
        for (String para : body.replace("\r", "").trim().split("\n\\s*\n")) {
            if (!para.isBlank()) {
                p.append("<p style=\"margin:0 0 14px\">").append(esc(para.trim()).replace("\n", "<br>")).append("</p>");
            }
        }
        String att = attachments == null || attachments.isEmpty() ? "" : "<div style=\"margin:18px 0 6px;border:1px solid #DDD8CC;border-left:4px solid #B7683B;"
                + "background:#FAF7F1;border-radius:0 8px 8px 0;padding:10px 14px\"><div style=\"font-size:11px;letter-spacing:1.5px;text-transform:uppercase;"
                + "color:#B7683B;font-weight:bold;margin-bottom:4px\">Documents joints</div>"
                + attachments.stream().map(a -> "<div style=\"font-size:13px;color:#1B2559\">&#8226; " + esc(a) + "</div>").collect(Collectors.joining())
                + "</div>";
        String tels = Stream.of(em.tel(), em.tel2()).filter(s -> !blank(s)).map(CommercialFormat::esc).collect(Collectors.joining(" · "));
        String sign = "<p style=\"margin:18px 0 0;font-size:13.5px;line-height:1.55\"><b style=\"color:#1B2559\">" + esc(blank(senderName) ? "L'équipe DIXIT Groupe" : senderName)
                + "</b><br>DIXIT Groupe · IGS Pharma" + (tels.isEmpty() ? "" : "<br>" + tels)
                + (blank(senderEmail) ? "" : "<br><a href=\"mailto:" + esc(senderEmail) + "\" style=\"color:#34437F\">" + esc(senderEmail) + "</a>")
                + (blank(em.site()) ? "" : "<br><span style=\"color:#5E6378\">" + esc(em.site()) + "</span>") + "</p>";
        String legal = Stream.of(esc(em.nom()), esc(em.forme()), blank(em.adresse()) ? "Dakar, Sénégal" : esc(em.adresse()),
                blank(em.rccm()) ? null : "RCCM " + esc(em.rccm()), blank(em.ninea()) ? null : "NINEA " + esc(em.ninea()))
                .filter(s -> s != null && !s.isEmpty()).collect(Collectors.joining(" · "));
        return "<div style=\"background:#F6F1E7;padding:24px 12px;font-family:Arial,Helvetica,sans-serif\">"
                + "<div style=\"max-width:620px;margin:auto;background:#ffffff;border:1px solid #DDD8CC;border-radius:10px;overflow:hidden\">"
                + "<div style=\"background:#1B2559;padding:18px 26px\"><table role=\"presentation\" width=\"100%\" style=\"border-collapse:collapse\"><tr>"
                + "<td style=\"vertical-align:middle\"><div style=\"color:#ffffff;font-size:23px;font-weight:bold;letter-spacing:4px;line-height:1\">DIXIT</div>"
                + "<div style=\"color:#E2A06C;font-size:10px;font-weight:bold;letter-spacing:7px;margin-top:5px\">GROUPE</div></td>"
                + "<td style=\"vertical-align:middle;text-align:right;color:#D5D8E8;font-size:12px;line-height:1.35\"><b style=\"color:#ffffff;font-size:15px\">IGS Pharma</b>"
                + "<br>Logiciel de gestion d'officine</td></tr></table></div>"
                + "<div style=\"height:3px;background:#B7683B;line-height:3px;font-size:1px\">&nbsp;</div>"
                + "<div style=\"padding:24px 26px 22px;color:#1E2235;font-size:14px;line-height:1.6\">"
                + (blank(kicker) ? "" : "<div style=\"font-size:11px;letter-spacing:2px;text-transform:uppercase;color:#B7683B;font-weight:bold;margin-bottom:6px\">" + esc(kicker) + "</div>")
                + "<div style=\"font-size:19px;font-weight:bold;color:#1B2559;margin-bottom:16px;line-height:1.3\">" + esc(title) + "</div>"
                + p + att + sign + "</div>"
                + "<div style=\"padding:12px 26px;background:#FAF7F1;border-top:1px solid #DDD8CC;color:#5E6378;font-size:11.5px;line-height:1.5\">" + legal
                + "<br><b style=\"color:#1B2559\">IGS Pharma</b>, une solution <b style=\"color:#1B2559\">DIXIT Groupe</b>" + (blank(em.site()) ? "" : " · " + esc(em.site()))
                + "</div></div></div>";
    }

    static String kicker(Kind kind) {
        return kind == null ? "Présentation" : kind.label;
    }

    static String today() {
        return CommercialFormat.date(LocalDate.now());
    }
}
