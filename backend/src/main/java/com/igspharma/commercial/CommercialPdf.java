package com.igspharma.commercial;

import com.igspharma.commercial.CommercialModel.Client;
import com.igspharma.commercial.CommercialModel.Group;
import com.igspharma.commercial.CommercialModel.InvoiceRef;
import com.igspharma.commercial.CommercialModel.Kind;
import com.igspharma.commercial.CommercialModel.Letter;
import com.igspharma.commercial.CommercialModel.Line;
import com.igspharma.commercial.CommercialModel.Offer;
import com.igspharma.commercial.CommercialModel.Totals;
import com.igspharma.commercial.CommercialSettings.Issuer;
import com.igspharma.commercial.CommercialSettings.Prices;
import com.igspharma.documents.PdfService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.igspharma.commercial.CommercialFormat.blank;
import static com.igspharma.commercial.CommercialFormat.cap;
import static com.igspharma.commercial.CommercialFormat.date;
import static com.igspharma.commercial.CommercialFormat.esc;
import static com.igspharma.commercial.CommercialFormat.money;
import static com.igspharma.commercial.CommercialFormat.words;

/**
 * PDF des documents commerciaux, au modèle de l'outil « Devis proforma et factures » de DIXIT Groupe (24/12/2026) :
 * en-tête DIXIT Groupe et IGS Pharma, bandeau de titre souligné de cuivre, émetteur et destinataire, lignes groupées,
 * total en lettres, formules, conditions, moyens de paiement, signatures et pied de page légal sur chaque page.
 * Rendu par OpenHTMLtoPDF (XHTML, mise en page par tableaux, police Helvetica intégrée au lecteur PDF).
 */
@Component
@RequiredArgsConstructor
public class CommercialPdf {

    private final PdfService pdf;

    static final String BRAND = "#1B2559";
    static final String ACCENT = "#B7683B";
    static final String LOGO_DIXIT = asset("dixit-horizontal.png");
    static final String LOGO_DIXIT_CLAIR = asset("dixit-horizontal-clair.png");
    static final String SYMBOLE = asset("dixit-symbole.png");
    static final String FILIGRANE = asset("dixit-symbole-filigrane.png");
    static final String RENARD = asset("igs-pharma-renard.png");

    private static String asset(String name) {
        try (InputStream in = CommercialPdf.class.getResourceAsStream("/branding/commercial/" + name)) {
            return in == null ? "" : PdfService.dataUri("image/png", in.readAllBytes());
        } catch (IOException e) {
            return "";
        }
    }

    static String resource(String path) {
        try (InputStream in = CommercialPdf.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Ressource absente : " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Feuille de style commune (modèle du 24/12/2026, en tableaux pour le moteur PDF). */
    static final String CSS = """
            @page { size: A4; margin: 12mm 13mm 21mm 13mm;
              @bottom-center { content: element(pagefoot); vertical-align: top; } }
            body { font-family: Helvetica, Arial, sans-serif; color: #1E2235; font-size: 9pt; line-height: 1.42; margin: 0; }
            table { border-collapse: collapse; }
            .pagefoot { position: running(pagefoot); width: 184mm; border-top: 0.6pt solid #DDD8CC; padding-top: 2mm; font-size: 6.9pt; color: #5E6378; }
            .pagefoot table { width: 100%; } .pagefoot td { vertical-align: middle; padding: 0; }
            .pagefoot .legal b { color: #1B2559; } .pagefoot .mark { text-align: right; white-space: nowrap; width: 58mm; }
            .pagefoot .mark img { height: 4mm; width: 4mm; vertical-align: middle; } .pagefoot .mark b { color: #1B2559; }
            table.top { width: 100%; } table.top td { padding: 0; vertical-align: middle; }
            img.dixit { height: 17mm; width: 39.3mm; margin-left: -1.2mm; }
            td.prod { text-align: right; } td.prod table { margin-left: auto; } td.prod td { padding: 0 0 0 2.2mm; text-align: right; }
            .prodname { font-weight: bold; color: #1B2559; font-size: 11pt; line-height: 1.1; }
            .prodsub { color: #5E6378; font-size: 7.6pt; }
            img.renard { height: 13mm; width: 13mm; }
            table.titlebar { width: 100%; margin-top: 6mm; border-bottom: 0.8pt solid #DDD8CC; }
            table.titlebar td { padding: 0 0 3mm 0; vertical-align: bottom; }
            .accent { width: 22mm; height: 1.6pt; background: #B7683B; margin-top: -1.2pt; margin-bottom: 5mm; font-size: 1pt; line-height: 1pt; }
            h1 { margin: 0; font-weight: bold; font-size: 19pt; letter-spacing: 1.6pt; color: #1B2559; text-transform: uppercase; }
            .num { font-weight: bold; color: #B7683B; font-size: 10.5pt; margin-top: 1mm; }
            table.dates { margin-left: auto; font-size: 8.6pt; } table.dates td { padding: 0.3mm 0 0.3mm 4mm; text-align: right; }
            table.dates td.dk { color: #5E6378; font-weight: bold; }
            table.parties { width: 100%; margin-bottom: 4.5mm; } table.parties > tbody > tr > td { vertical-align: top; padding: 0; width: 50%; }
            td.gap { width: 6mm !important; }
            .party { padding: 3mm 3.6mm; font-size: 8.6pt; line-height: 1.5; border-radius: 2mm; }
            .from { background: #FAF7F1; border: 0.6pt solid #DDD8CC; }
            .to { background: #F3EEE3; border-left: 1.2mm solid #1B2559; }
            .k { font-size: 7.2pt; letter-spacing: 1.4pt; text-transform: uppercase; color: #B7683B; font-weight: bold; margin-bottom: 1.2mm; }
            .n { font-weight: bold; color: #1B2559; font-size: 10pt; margin-bottom: 0.6mm; }
            .objet { margin: 0 0 3.4mm; font-size: 9pt; } .objet b { color: #1B2559; font-size: 8.4pt; letter-spacing: 0.4pt; }
            table.lines { width: 100%; font-size: 8.7pt; }
            table.lines th { font-size: 7.6pt; font-weight: bold; letter-spacing: 0.5pt; text-transform: uppercase; color: #fff; background: #1B2559; padding: 1.9mm 2.2mm; text-align: left; }
            table.lines td { padding: 1.9mm 2.2mm; border-bottom: 0.6pt solid #DDD8CC; vertical-align: top; }
            table.lines .r { text-align: right; white-space: nowrap; } table.lines .c { text-align: center; white-space: nowrap; }
            table.lines tr { page-break-inside: avoid; }
            table.lines tr.grp td { background: #F3EEE3; font-weight: bold; color: #1B2559; font-size: 7.8pt; letter-spacing: 0.6pt; text-transform: uppercase; padding: 1.4mm 2.2mm; border-bottom: 0; }
            .d { display: block; color: #5E6378; font-size: 7.8pt; margin-top: 0.4mm; }
            table.bottom { width: 100%; margin-top: 3.6mm; page-break-inside: avoid; } table.bottom > tbody > tr > td { vertical-align: top; padding: 0; }
            td.totcell { width: 70mm; }
            .words { font-size: 8.6pt; font-style: italic; background: #FAF7F1; border: 0.6pt solid #DDD8CC; border-radius: 1.6mm; padding: 2.4mm 3mm; }
            .words b { font-style: normal; }
            table.totals { width: 100%; font-size: 9pt; } table.totals td { padding: 1.3mm 2.2mm; } table.totals td.r { text-align: right; white-space: nowrap; }
            table.totals tr.sep td { border-top: 0.6pt solid #DDD8CC; }
            table.totals tr.grand td { background: #1B2559; color: #fff; font-weight: bold; font-size: 10.2pt; padding: 2.4mm 2.2mm; }
            table.totals tr.rest td { background: #B7683B; color: #fff; font-weight: bold; }
            .next { margin-top: 3.8mm; border: 0.6pt solid #DDD8CC; border-left: 1.2mm solid #B7683B; border-radius: 1.6mm; padding: 2.4mm 3.2mm; font-size: 8.7pt; page-break-inside: avoid; }
            .next b.t { color: #1B2559; }
            .plans { margin-top: 3.8mm; page-break-inside: avoid; }
            h3 { font-size: 8pt; letter-spacing: 1.2pt; text-transform: uppercase; color: #1B2559; margin: 0 0 1.6mm; font-weight: bold; }
            .plans table { width: 100%; font-size: 8pt; }
            .plans th { text-align: left; font-size: 8pt; color: #1B2559; background: #F3EEE3; padding: 1.4mm 2mm; }
            .plans th.sel { background: #1B2559; color: #fff; }
            .plans td { padding: 1.2mm 2mm; border-bottom: 0.6pt solid #DDD8CC; vertical-align: top; } .plans td.k2 { color: #5E6378; width: 27%; }
            .conds { margin-top: 3.8mm; font-size: 8.1pt; page-break-inside: avoid; }
            .conds ul { margin: 0; padding-left: 4.4mm; } .conds li { margin-bottom: 0.7mm; }
            table.pay { width: 100%; background: #FAF7F1; border: 0.6pt solid #DDD8CC; margin-top: 1.6mm; font-size: 8.1pt; }
            table.pay td { padding: 0.8mm 3mm; width: 50%; } table.pay b { color: #1B2559; }
            table.sig { width: 100%; margin-top: 6mm; page-break-inside: avoid; } table.sig td { width: 50%; vertical-align: top; padding: 0; }
            .sigbox { border-top: 0.7pt solid #1E2235; padding-top: 1.6mm; font-size: 8.2pt; color: #5E6378; height: 24mm; }
            .sigbox b { color: #1B2559; font-size: 8.2pt; }
            table.lend { width: 100%; margin-top: 4mm; page-break-inside: avoid; } table.lend td { vertical-align: top; padding: 0; }
            table.lend td.l { width: 50%; padding-right: 7mm; } table.lend td.l p { margin: 0 0 2.5mm 0; } table.lend td.l .box { margin: 0; }
            table.lend .sigbox { height: 17mm; }
            .blank { display: inline-block; width: 38mm; border-bottom: 0.7pt dotted #9aa0b3; height: 1em; }
            .blank.s { width: 20mm; } .blank.l { width: 60mm; } .blank.xs { width: 13mm; }
            .stamp { display: inline-block; margin-left: 3mm; padding: 0.4mm 2mm; border: 1pt solid #0E7C66; color: #0E7C66; border-radius: 1mm; font-weight: bold; font-size: 8pt; letter-spacing: 1pt; transform: rotate(-3deg); }
            .stamp.bad { border-color: #b42318; color: #b42318; }
            .letter p { margin: 0 0 2.6mm; text-align: justify; font-size: 9.3pt; line-height: 1.5; }
            .letter .place { text-align: right; margin: 0 0 4mm; font-size: 9pt; }
            .box { margin: 3mm 0; border-left: 1.2mm solid #B7683B; background: #FAF7F1; border-radius: 1.6mm; padding: 2.4mm 3.2mm; font-size: 8.8pt; page-break-inside: avoid; }
            .box.bad { border-left-color: #b42318; background: #fdecea; }
            .muted { color: #5E6378; }
            """;

    private static String B(String cls) {
        return "<span class=\"blank " + cls + "\"></span>";
    }

    /** Valeur, ou pointillés si elle est vide. */
    private static String v(String s, String cls) {
        return blank(s) ? B(cls) : esc(s);
    }

    private static String page(String title, String extraCss, String foot, String body) {
        return "<html><head><meta charset=\"UTF-8\"/><title>" + esc(title) + "</title><style>" + CSS + (extraCss == null ? "" : extraCss)
                + "</style></head><body>" + foot + body + "</body></html>";
    }

    /** Pied de page légal de DIXIT Groupe (sur chaque page, porte aussi la signature IGS Pharma). */
    static String foot(Issuer em) {
        String legal = Stream.of("<b>" + esc(em.nom()) + "</b>", esc(em.forme()),
                        blank(em.adresse()) ? "Siège : Dakar, Sénégal" : "Siège : " + esc(em.adresse()),
                        "RCCM : " + (blank(em.rccm()) ? B("xs") : esc(em.rccm())),
                        "NINEA : " + (blank(em.ninea()) ? B("xs") : esc(em.ninea())))
                .collect(Collectors.joining(" · "));
        String contact = Stream.of(em.tel(), em.tel2(), em.email(), em.site()).filter(s -> !blank(s)).map(CommercialFormat::esc)
                .collect(Collectors.joining(" · "));
        return "<div class=\"pagefoot\" data-igs-signature=\"1\"><table><tr><td class=\"legal\">" + legal
                + (contact.isEmpty() ? "" : "<br/>" + contact) + "</td><td class=\"mark\"><img src=\"" + SYMBOLE
                + "\" alt=\"\"/> IGS Pharma, une solution <b>DIXIT Groupe</b></td></tr></table></div>";
    }

    private static String top() {
        return "<table class=\"top\"><tr><td><img class=\"dixit\" src=\"" + LOGO_DIXIT + "\" alt=\"DIXIT Groupe\"/></td>"
                + "<td class=\"prod\"><table><tr><td><div class=\"prodname\">IGS Pharma</div><div class=\"prodsub\">Logiciel de gestion d'officine</div></td>"
                + "<td><img class=\"renard\" src=\"" + RENARD + "\" alt=\"\"/></td></tr></table></td></tr></table>";
    }

    private static String titlebar(String title, String num, String stamp, List<String[]> dates) {
        StringBuilder d = new StringBuilder("<table class=\"dates\">");
        for (String[] r : dates) {
            d.append("<tr><td class=\"dk\">").append(r[0]).append("</td><td>").append(r[1]).append("</td></tr>");
        }
        d.append("</table>");
        return "<table class=\"titlebar\"><tr><td><h1>" + esc(title) + "</h1><div class=\"num\">N° " + num + (stamp == null ? "" : stamp)
                + "</div></td><td>" + d + "</td></tr></table><div class=\"accent\"></div>";
    }

    private static String fromParty(Issuer em) {
        String tels = Stream.of(em.tel(), em.tel2()).filter(s -> !blank(s)).map(CommercialFormat::esc).collect(Collectors.joining(" · "));
        return "<div class=\"party from\"><div class=\"k\">Émis par</div><div class=\"n\">" + esc(em.nom()) + "</div>" + esc(em.forme())
                + "<br/>" + (blank(em.adresse()) ? "Dakar, Sénégal" : esc(em.adresse())) + "<br/>" + (tels.isEmpty() ? B("") : tels)
                + (blank(em.email()) ? "" : "<br/>" + esc(em.email())) + "</div>";
    }

    private static String toParty(String label, Client c, boolean b) {
        Client x = c == null ? Client.EMPTY : c;
        StringBuilder s = new StringBuilder("<div class=\"party to\"><div class=\"k\">").append(label).append("</div><div class=\"n\">")
                .append(b ? B("l") : v(x.pharmacie(), "l")).append("</div>");
        if (b || !blank(x.titulaire())) {
            s.append("Titulaire : ").append(b ? B("") : v(x.titulaire(), "")).append("<br/>");
        }
        if (b) {
            s.append("Adresse : ").append(B("l")).append("<br/>Téléphone : ").append(B("")).append("<br/>NINEA : ").append(B("s"))
                    .append(" RCCM : ").append(B("s"));
        } else {
            List<String> rows = new ArrayList<>();
            String addr = Stream.of(x.adresse(), x.ville()).filter(t -> !blank(t)).collect(Collectors.joining(", "));
            if (!addr.isEmpty()) {
                rows.add(esc(addr));
            }
            if (!blank(x.tel())) {
                rows.add("Téléphone : " + esc(x.tel()));
            }
            if (!blank(x.email())) {
                rows.add(esc(x.email()));
            }
            String ids = Stream.of(blank(x.ninea()) ? null : "NINEA " + x.ninea(), blank(x.rccm()) ? null : "RCCM " + x.rccm())
                    .filter(t -> t != null).map(CommercialFormat::esc).collect(Collectors.joining(" · "));
            if (!ids.isEmpty()) {
                rows.add(ids);
            }
            if (!blank(x.code())) {
                rows.add("Code IGS Pharma : " + esc(x.code()));
            }
            s.append(String.join("<br/>", rows));
        }
        return s.append("</div>").toString();
    }

    private static String parties(Issuer em, String toLabel, Client c, boolean b) {
        return "<table class=\"parties\"><tr><td>" + fromParty(em) + "</td><td class=\"gap\"></td><td>" + toParty(toLabel, c, b)
                + "</td></tr></table>";
    }

    private static String payTable(Issuer em) {
        String[][] p = {{"Wave", em.wave()}, {"Orange Money", em.om()}, {"Banque", em.banque()}, {"IBAN ou RIB", em.iban()},
                {"Code BIC", em.bic()}, {"Titulaire du compte", em.titulaireCompte()}};
        StringBuilder s = new StringBuilder("<table class=\"pay\">");
        for (int i = 0; i < p.length; i += 2) {
            s.append("<tr><td><b>").append(p[i][0]).append(" :</b> ").append(v(p[i][1], "")).append("</td><td><b>")
                    .append(p[i + 1][0]).append(" :</b> ").append(v(p[i + 1][1], "")).append("</td></tr>");
        }
        return s.append("</table>").toString();
    }

    private static String signer(Issuer em, String fallback) {
        return blank(em.signataire()) ? fallback : esc(em.signataire()) + (blank(em.fonction()) ? "" : ", " + esc(em.fonction()));
    }

    // ===================================================================================================== devis et factures

    /** Lignes du document d'après l'offre et les tarifs (même calcul que l'outil de devis). */
    static List<Group> lines(Offer o, Prices t) {
        List<Group> out = new ArrayList<>();
        List<Line> g1 = new ArrayList<>();
        if (Boolean.TRUE.equals(o.adhesion())) {
            g1.add(new Line(CommercialSettings.ADHESION_LABEL, CommercialSettings.ADHESION_DETAIL, 1, "", t.adhesion()));
        }
        if (Boolean.TRUE.equals(o.inventaire())) {
            g1.add(new Line(CommercialSettings.INVENTAIRE_LABEL, CommercialSettings.INVENTAIRE_DETAIL, 1, "", t.inventaire()));
        }
        if (!g1.isEmpty()) {
            out.add(new Group("Mise en service, paiement unique", g1));
        }
        int mois = o.mois() == null ? 0 : o.mois();
        if (!blank(o.formule()) && mois > 0) {
            boolean prem = "PREMIUM".equals(o.formule());
            long pu = o.prixFormule() != null && o.prixFormule() > 0 ? o.prixFormule() : t.plan(o.formule());
            String detail = prem ? CommercialSettings.PREMIUM_DETAIL : CommercialSettings.PRO_DETAIL;
            if (!blank(o.periode())) {
                detail = "Période : " + o.periode() + ". " + detail;
            }
            out.add(new Group("Abonnement, payable d'avance", List.of(new Line(prem ? CommercialSettings.PREMIUM_LABEL
                    : CommercialSettings.PRO_LABEL, detail, mois, "mois", pu))));
        }
        List<Line> mat = new ArrayList<>();
        for (CommercialSettings.Equipment m : t.materiel()) {
            int q = o.materiel() == null || o.materiel().get(m.k()) == null ? 0 : o.materiel().get(m.k());
            if (q <= 0) {
                continue;
            }
            Long chosen = o.prixMateriel() == null ? null : o.prixMateriel().get(m.k());
            long pu = chosen != null && chosen > 0 ? chosen : m.pu();
            String detail = m.detail();
            if (m.min() != null && m.max() != null) {
                detail += ". Prix indicatif de " + money(m.min()) + " à " + money(m.max())
                        + " F CFA selon le modèle et ses caractéristiques, confirmé au choix de la croix";
            }
            mat.add(new Line(m.label(), detail, q, "", pu));
        }
        if (!mat.isEmpty()) {
            out.add(new Group("Matériel en option", mat));
        }
        List<Line> lib = new ArrayList<>();
        for (CommercialModel.FreeLine l : o.libres() == null ? List.<CommercialModel.FreeLine>of() : o.libres()) {
            if (l != null && !blank(l.label())) {
                lib.add(new Line(l.label().trim(), "", l.q() == null || l.q() < 1 ? 1 : l.q(), "", l.pu() == null ? 0 : l.pu()));
            }
        }
        if (!lib.isEmpty()) {
            out.add(new Group("Autres prestations", lib));
        }
        return out;
    }

    static Totals totals(List<Group> groups, Offer o) {
        long sub = groups.stream().flatMap(g -> g.items().stream()).mapToLong(Line::amount).sum();
        long remise = Math.min(sub, Math.max(0, o.remise() == null ? 0 : o.remise()));
        long ht = sub - remise;
        BigDecimal rate = o.tva() == null ? BigDecimal.ZERO : o.tva().max(BigDecimal.ZERO);
        long tva = rate.multiply(BigDecimal.valueOf(ht)).divide(BigDecimal.valueOf(100), 0, java.math.RoundingMode.HALF_UP).longValue();
        return new Totals(sub, remise, ht, tva, ht + tva);
    }

    /** Données d'un devis ou d'une facture à mettre en page. */
    public record Sheet(Kind kind, String number, LocalDate date, int validity, String refProforma, String object, Client client,
                        List<Group> groups, Totals totals, BigDecimal vatRate, String formule, int mois, long planPrice,
                        long paid, boolean cancelled, Issuer issuer, Prices prices) {
    }

    public byte[] sheet(Sheet s, boolean blankModel) {
        return pdf.renderHtml(sheetHtml(s, blankModel), "commercial-" + s.kind().name().toLowerCase());
    }

    static String sheetHtml(Sheet s, boolean b) {
        boolean pf = s.kind() == Kind.QUOTE;
        Issuer em = s.issuer();
        Totals tot = s.totals();
        boolean tvaOn = s.vatRate() != null && s.vatRate().signum() > 0;
        long reste = Math.max(0, tot.ttc() - s.paid());

        StringBuilder rows = new StringBuilder();
        if (b) {
            for (int i = 0; i < 9; i++) {
                rows.append("<tr><td style=\"height:9mm\"></td><td></td><td></td><td></td></tr>");
            }
        } else if (s.groups().isEmpty()) {
            rows.append("<tr><td colspan=\"4\" style=\"color:#5E6378;text-align:center;padding:6mm\">Aucune ligne.</td></tr>");
        } else {
            for (Group g : s.groups()) {
                rows.append("<tr class=\"grp\"><td colspan=\"4\">").append(esc(g.group())).append("</td></tr>");
                for (Line l : g.items()) {
                    rows.append("<tr><td><b>").append(esc(l.label())).append("</b>")
                            .append(blank(l.detail()) ? "" : "<span class=\"d\">" + esc(l.detail()) + "</span>").append("</td><td class=\"c\">")
                            .append(l.q()).append(blank(l.unit()) ? "" : " " + l.unit()).append("</td><td class=\"r\">").append(money(l.pu()))
                            .append("</td><td class=\"r\">").append(money(l.amount())).append("</td></tr>");
                }
            }
        }
        StringBuilder trows = new StringBuilder();
        if (b) {
            trows.append(trow("Total", B("s"), "sep")).append(pf ? "" : trow("Déjà payé", B("s"), ""))
                    .append(trow(pf ? "Total à régler" : "Reste à payer", "", "grand"));
        } else {
            if (tot.remise() > 0) {
                trows.append(trow("Sous-total", money(tot.sub()), "")).append(trow("Remise", "- " + money(tot.remise()), ""));
            }
            if (tvaOn) {
                trows.append(trow("Total hors taxes", money(tot.ht()), tot.remise() > 0 ? "sep" : ""))
                        .append(trow("TVA " + CommercialFormat.rate(s.vatRate()) + " %", money(tot.tva()), ""));
            }
            trows.append(trow(pf ? "Total à régler" : tvaOn ? "Total TTC" : "Total", money(tot.ttc()) + " F CFA", "grand"));
            if (!pf && s.paid() > 0) {
                trows.append(trow("Déjà payé", "- " + money(Math.min(s.paid(), tot.ttc())), ""))
                        .append(trow("Reste à payer", money(reste) + " F CFA", "rest"));
            }
        }
        String wordsTxt = b ? (pf ? "Arrêté le présent devis proforma" : "Arrêtée la présente facture") + " à la somme de : " + B("l") + " francs CFA."
                : (pf ? "Arrêté le présent devis proforma" : "Arrêtée la présente facture") + " à la somme de <b>" + esc(cap(words(tot.ttc())))
                + " francs CFA</b>" + (tvaOn ? " toutes taxes comprises" : "") + ".";
        String tvaNote = !b && !tvaOn && !blank(em.mentionTva())
                ? "<div style=\"font-size:7.8pt;color:#5E6378;margin-top:1.4mm\">" + esc(em.mentionTva()) + ".</div>" : "";

        String nextBox = "";
        if (pf && !b && !blank(s.formule())) {
            String f = "PREMIUM".equals(s.formule()) ? "formule Premium" : "formule Pro";
            nextBox = "<div class=\"next\"><b class=\"t\">Après la mise en service.</b> Abonnement " + f + " : <b>" + money(s.planPrice())
                    + " F CFA par mois</b>, payable d'avance chaque mois, chaque trimestre ou chaque année. "
                    + (s.mois() > 1 ? "Les " + s.mois() + " premiers mois sont compris dans le total ci-dessus."
                    : s.mois() == 1 ? "Le premier mois est compris dans le total ci-dessus."
                    : "L'abonnement n'est pas compris dans le total ci-dessus.") + "</div>";
        }
        String plans = "";
        if (pf && !b) {
            Prices t = s.prices();
            String sp = "PRO".equals(s.formule()) ? " class=\"sel\"" : "";
            String sm = "PREMIUM".equals(s.formule()) ? " class=\"sel\"" : "";
            plans = "<div class=\"plans\"><h3>Formules d'abonnement</h3><table><thead><tr><th></th><th" + sp + ">Pro · " + money(t.pro())
                    + " F CFA par mois</th><th" + sm + ">Premium · " + money(t.premium()) + " F CFA par mois</th></tr></thead><tbody>"
                    + "<tr><td class=\"k2\">Logiciel IGS Pharma</td><td>Tous les modules, mises à jour comprises</td><td>Tous les modules, mises à jour comprises</td></tr>"
                    + "<tr><td class=\"k2\">Hébergement et sauvegardes</td><td>Inclus</td><td>Inclus</td></tr>"
                    + "<tr><td class=\"k2\">Support</td><td>Messages et appels, 5 jours sur 7, de 8 h à 20 h</td><td>Support et assistance prioritaires, 24 h sur 24, 7 jours sur 7</td></tr>"
                    + "<tr><td class=\"k2\">IGS Dico</td><td>IGS Dico Pro</td><td>Accès premium</td></tr></tbody></table></div>";
        }
        String conds;
        if (pf) {
            conds = "<div class=\"conds\"><h3>Conditions</h3><ul>"
                    + "<li>Devis valable " + (s.validity() > 0 ? s.validity() : 30) + " jours à compter de sa date.</li>"
                    + "<li>Les frais d'adhésion, l'assistance à l'inventaire et le matériel se règlent à la commande. La mise en service a lieu dans les "
                    + (em.delai() == null ? 5 : em.delai()) + " jours ouvrés qui suivent le paiement.</li>"
                    + "<li>L'abonnement se règle d'avance. Le matériel est livré selon disponibilité ; les prix du matériel sont indicatifs jusqu'à la commande.</li>"
                    + "<li>Le contrat d'abonnement, les conditions générales de vente et d'utilisation sont remis avec ce devis.</li></ul>"
                    + payTable(em) + "</div>";
        } else {
            conds = "<div class=\"conds\"><h3>Règlement</h3><ul><li>" + (reste > 0 || b
                    ? "Paiement à réception de la facture, par l'un des moyens ci-dessous, en indiquant le numéro de la facture."
                    : "Facture réglée. Merci de votre confiance.") + "</li>"
                    + (blank(s.refProforma()) ? "" : "<li>Selon le devis proforma n° " + esc(s.refProforma()) + ".</li>") + "</ul>" + payTable(em) + "</div>";
        }
        String sig = pf
                ? "<table class=\"sig\"><tr><td style=\"padding-right:5mm\"><div class=\"sigbox\"><b>Bon pour accord</b><br/>Date, cachet et signature du titulaire</div></td>"
                + "<td style=\"padding-left:5mm\"><div class=\"sigbox\"><b>Pour DIXIT Groupe</b><br/>" + signer(em, "Nom et fonction") + "</div></td></tr></table>"
                : "<table class=\"sig\"><tr><td></td><td style=\"padding-left:5mm\"><div class=\"sigbox\"><b>Pour DIXIT Groupe</b><br/>"
                + signer(em, "Cachet et signature") + "</div></td></tr></table>";

        List<String[]> dates = new ArrayList<>();
        if (pf) {
            dates.add(new String[]{"Date", b ? B("s") : date(s.date())});
            dates.add(new String[]{"Valable jusqu'au", b ? B("s") : date(s.date().plusDays(s.validity() > 0 ? s.validity() : 30))});
        } else {
            dates.add(new String[]{"Date", b ? B("s") : date(s.date())});
            dates.add(new String[]{"Échéance", b ? B("s") : "à réception"});
            if (!b && !blank(s.refProforma())) {
                dates.add(new String[]{"Proforma", esc(s.refProforma())});
            }
        }
        String stamp = null;
        if (!b && s.cancelled()) {
            stamp = "<span class=\"stamp bad\">ANNULÉ</span>";
        } else if (!pf && !b && tot.ttc() > 0 && reste == 0) {
            stamp = "<span class=\"stamp\">RÉGLÉE</span>";
        }
        String objet = b ? "Adhésion et abonnement au logiciel de gestion d'officine IGS Pharma" : esc(s.object());
        String body = top() + titlebar(pf ? "Devis proforma" : "Facture", b ? B("s") : esc(s.number()), stamp, dates)
                + parties(em, pf ? "Destinataire" : "Facturé à", s.client(), b)
                + "<div class=\"objet\"><b>OBJET</b>&#160;&#160; " + objet + "</div>"
                + "<table class=\"lines\"><thead><tr><th>Désignation</th><th class=\"c\" style=\"width:16mm\">Qté</th>"
                + "<th class=\"r\" style=\"width:28mm\">Prix unitaire</th><th class=\"r\" style=\"width:30mm\">Montant F CFA</th></tr></thead><tbody>"
                + rows + "</tbody></table>"
                + "<table class=\"bottom\"><tr><td><div class=\"words\">" + wordsTxt + "</div>" + tvaNote + "</td><td class=\"gap\"></td>"
                + "<td class=\"totcell\"><table class=\"totals\"><tbody>" + trows + "</tbody></table></td></tr></table>"
                + nextBox + (b ? "" : plans) + conds + sig;
        String title = (pf ? "Devis proforma " : "Facture ") + (b ? "vierge" : s.number());
        return page(title, null, foot(em), body);
    }

    private static String trow(String label, String val, String cls) {
        return "<tr" + (cls.isEmpty() ? "" : " class=\"" + cls + "\"") + "><td>" + label + "</td><td class=\"r\">" + val + "</td></tr>";
    }

    // ===================================================================================================== relance et mise en demeure

    public record LetterSheet(Kind kind, String number, LocalDate date, Client client, Letter letter, Issuer issuer,
                              boolean cancelled) {
    }

    public byte[] letter(LetterSheet l) {
        return pdf.renderHtml(letterHtml(l), "commercial-" + l.kind().name().toLowerCase());
    }

    static String letterHtml(LetterSheet l) {
        boolean md = l.kind() == Kind.FORMAL_NOTICE;
        Issuer em = l.issuer();
        Letter x = l.letter();
        Client c = l.client() == null ? Client.EMPTY : l.client();
        List<InvoiceRef> inv = x.invoices() == null ? List.of() : x.invoices();
        long rest = x.rest();
        String nums = inv.stream().map(InvoiceRef::number).collect(Collectors.joining(", "));
        int delay = x.delayDays() > 0 ? x.delayDays() : md ? 30 : 15;
        String hello = blank(c.titulaire()) ? "Madame, Monsieur," : "Docteur " + esc(stripDr(c.titulaire())) + ",";

        StringBuilder rows = new StringBuilder();
        for (InvoiceRef i : inv) {
            rows.append("<tr><td><b>").append(esc(i.number())).append("</b>").append(blank(i.object()) ? "" : "<span class=\"d\">" + esc(i.object()) + "</span>")
                    .append("</td><td class=\"c\">").append(i.date() == null ? "" : esc(date(i.date()))).append("</td><td class=\"r\">")
                    .append(money(i.total())).append("</td><td class=\"r\">").append(money(i.paid())).append("</td><td class=\"r\"><b>")
                    .append(money(i.rest())).append("</b></td></tr>");
        }
        StringBuilder p = new StringBuilder("<div class=\"letter\"><div class=\"place\">Dakar, le ").append(esc(date(l.date()))).append("</div>")
                .append("<p>").append(hello).append("</p>");
        if (!md) {
            p.append("<p>Sauf erreur de notre part, ").append(inv.size() > 1 ? "les factures ci-dessous restent impayées" : "la facture ci-dessous reste impayée")
                    .append(" à ce jour, pour un montant total de <b>").append(money(rest)).append(" F CFA</b>.</p>")
                    .append("<p>Nous vous remercions de bien vouloir procéder au règlement dans un délai de <b>").append(delay)
                    .append(" jours</b> à compter de la réception de ce courrier, par l'un des moyens indiqués ci-dessous, en rappelant le numéro de la facture.</p>")
                    .append("<p>Conformément à l'article 6 du contrat d'abonnement, à défaut de règlement dans ce délai, l'accès au service pourra être suspendu. ")
                    .append("Aucune donnée n'est supprimée et l'accès est rétabli dès le paiement.</p>")
                    .append("<p>Si le règlement a été effectué entre-temps, merci de ne pas tenir compte de ce courrier et de nous en communiquer la référence.</p>");
        } else {
            p.append("<p>").append(blank(x.reminderNumber()) ? "Malgré nos rappels" : "Malgré notre relance n° " + esc(x.reminderNumber())
                            + (x.reminderDate() == null ? "" : " du " + esc(date(x.reminderDate()))))
                    .append(", ").append(inv.size() > 1 ? "les factures ci-dessous restent impayées" : "la facture ci-dessous reste impayée")
                    .append(" à ce jour.</p>")
                    .append("<p>Par la présente, nous vous mettons en demeure de régler la somme de <b>").append(money(rest)).append(" F CFA</b> (")
                    .append(esc(words(rest))).append(" francs CFA) dans un délai de <b>").append(delay).append(" jours</b> à compter de la réception de ce courrier.</p>")
                    .append("<p>À défaut de règlement dans ce délai, DIXIT Groupe pourra, conformément aux articles 6 et 12 du contrat d'abonnement, ")
                    .append("suspendre l'accès au service puis résilier le contrat pour manquement grave, sans préjudice des sommes restant dues.</p>")
                    .append("<p>Vos données restent votre propriété : en cas de résiliation, leur export complet reste possible pendant quatre-vingt-dix jours, ")
                    .append("conformément à l'article 12 du contrat. Nous restons disponibles pour convenir d'un échéancier si vous nous contactez avant la fin de ce délai.</p>");
        }
        if (!blank(x.note())) {
            p.append("<p>").append(esc(x.note()).replace("\n", "<br/>")).append("</p>");
        }
        p.append("<table class=\"lines\" style=\"margin-top:2mm\"><thead><tr><th>Facture</th><th class=\"c\" style=\"width:30mm\">Date</th>")
                .append("<th class=\"r\" style=\"width:24mm\">Montant</th><th class=\"r\" style=\"width:24mm\">Déjà payé</th><th class=\"r\" style=\"width:26mm\">Reste dû F CFA</th></tr></thead><tbody>")
                .append(rows).append("</tbody></table>")
                .append("<table class=\"bottom\"><tr><td></td><td class=\"gap\"></td><td class=\"totcell\"><table class=\"totals\"><tbody>")
                .append(trow("Total restant dû", money(rest) + " F CFA", md ? "rest" : "grand")).append("</tbody></table></td></tr></table>")
                .append("<div class=\"conds\"><h3>Moyens de paiement</h3>").append(payTable(em)).append("</div>")
                .append("<table class=\"lend\"><tr><td class=\"l\"><p>Nous vous prions d'agréer, ").append(blank(c.titulaire()) ? "Madame, Monsieur" : "Docteur")
                .append(", l'expression de nos salutations distinguées.</p>")
                .append(md ? "<div class=\"box bad\">Courrier remis contre décharge ou envoyé par e-mail avec accusé de réception (article 16 du contrat).</div>" : "")
                .append("</td><td class=\"s\"><div class=\"sigbox\"><b>Pour DIXIT Groupe</b><br/>")
                .append(signer(em, "Nom, fonction et signature")).append("</div></td></tr></table></div>");

        String objet = (md ? "Mise en demeure de payer, " : "Relance, ") + (inv.size() > 1 ? "factures n° " : "facture n° ") + esc(nums);
        String stamp = l.cancelled() ? "<span class=\"stamp bad\">ANNULÉ</span>" : null;
        String body = top() + titlebar(md ? "Mise en demeure" : "Relance de paiement", esc(l.number()), stamp,
                List.<String[]>of(new String[]{"Date", date(l.date())}, new String[]{"Délai", delay + " jours"}))
                + parties(em, "Destinataire", c, false) + "<div class=\"objet\"><b>OBJET</b>&#160;&#160; " + objet + "</div>" + p;
        return page((md ? "Mise en demeure " : "Relance ") + l.number(), null, foot(em), body);
    }

    static String stripDr(String name) {
        return name == null ? "" : name.trim().replaceFirst("(?i)^(docteur|dr\\.?)\\s+", "");
    }
}
