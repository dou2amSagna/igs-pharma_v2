package com.igspharma.notification;

import org.springframework.web.util.HtmlUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Gabarit des e-mails automatiques (caisse, comptes, documents transmis) : bandeau aux couleurs d'IGS Pharma avec le nom
 * de la pharmacie, salutation, paragraphes, tableau « libellé / valeur », encadré, bouton et pied signé IGS Pharma.
 * Même présentation que les e-mails RH ({@code HrNotifier}). Tout texte passé ici est échappé.
 */
public final class MailTemplates {

    /** Signature portée par tous les documents et e-mails produits par l'application. */
    public static final String SIGNATURE = "IGS Pharma - une solution de DIXIT Groupe";

    private MailTemplates() {
    }

    public static Card card(String pharmacy, String title) {
        return new Card(pharmacy, title);
    }

    public static final class Card {
        private final String pharmacy;
        private final String title;
        private String hello;
        private final List<String> paragraphs = new ArrayList<>();
        private final List<String[]> rows = new ArrayList<>();
        private String noteLabel;
        private String note;
        private String noteColor = "#8EBD9D";
        private String button;
        private String url;
        private String footer;

        private Card(String pharmacy, String title) {
            this.pharmacy = pharmacy;
            this.title = title;
        }

        public Card hello(String name) {
            this.hello = name;
            return this;
        }

        public Card para(String text) {
            if (text != null && !text.isBlank()) {
                paragraphs.add(text);
            }
            return this;
        }

        /** Ligne du tableau ; ignorée si la valeur est vide. */
        public Card row(String label, String value) {
            if (value != null && !value.isBlank()) {
                rows.add(new String[]{label, value});
            }
            return this;
        }

        public Card note(String label, String text) {
            this.noteLabel = label;
            this.note = text;
            return this;
        }

        /** Encadré d'alerte (orange) : écart de caisse, changement de mot de passe non demandé... */
        public Card warn(String label, String text) {
            this.noteColor = "#E8A33D";
            return note(label, text);
        }

        public Card button(String label, String url) {
            this.button = label;
            this.url = url;
            return this;
        }

        public Card footer(String text) {
            this.footer = text;
            return this;
        }

        public String html() {
            StringBuilder b = new StringBuilder();
            b.append("<div style=\"background:#f3f6f8;padding:24px 12px;font-family:Arial,Helvetica,sans-serif\">")
                    .append("<div style=\"max-width:600px;margin:auto;background:#ffffff;border-radius:12px;overflow:hidden;border:1px solid #e3e8ec\">")
                    .append("<div style=\"background:#1B475D;padding:18px 24px\">")
                    .append("<div style=\"color:#8EBD9D;font-size:11px;font-weight:bold;letter-spacing:1px;text-transform:uppercase\">")
                    .append(esc(pharmacy == null ? "IGS Pharma" : pharmacy)).append("</div>")
                    .append("<div style=\"color:#ffffff;font-size:20px;font-weight:bold;margin-top:4px\">").append(esc(title)).append("</div></div>")
                    .append("<div style=\"padding:22px 24px;color:#1f2937;font-size:14px;line-height:1.6\">");
            if (hello != null && !hello.isBlank()) {
                b.append("<p style=\"margin:0 0 12px\">Bonjour ").append(esc(hello.trim())).append(",</p>");
            }
            for (String p : paragraphs) {
                b.append("<p style=\"margin:0 0 14px\">").append(esc(p).replace("\n", "<br>")).append("</p>");
            }
            if (!rows.isEmpty()) {
                b.append("<table role=\"presentation\" style=\"width:100%;border-collapse:collapse;font-size:14px;margin:0 0 16px\">");
                for (String[] r : rows) {
                    b.append("<tr><td style=\"padding:8px 10px;border-bottom:1px solid #edf0f2;color:#55606c;width:44%\">")
                            .append(esc(r[0])).append("</td><td style=\"padding:8px 10px;border-bottom:1px solid #edf0f2;font-weight:bold\">")
                            .append(esc(r[1])).append("</td></tr>");
                }
                b.append("</table>");
            }
            if (note != null && !note.isBlank()) {
                b.append("<div style=\"border-left:4px solid ").append(noteColor).append(";background:#f7f9f8;padding:10px 14px;margin:0 0 16px;border-radius:0 8px 8px 0\">");
                if (noteLabel != null) {
                    b.append("<div style=\"font-size:11px;color:#3E8A86;font-weight:bold;text-transform:uppercase;margin-bottom:2px\">")
                            .append(esc(noteLabel)).append("</div>");
                }
                b.append(esc(note).replace("\n", "<br>")).append("</div>");
            }
            if (button != null && url != null && !url.isBlank()) {
                b.append("<p style=\"margin:8px 0 4px\"><a href=\"").append(esc(url))
                        .append("\" style=\"display:inline-block;background:#1B475D;color:#ffffff;text-decoration:none;font-weight:bold;padding:11px 20px;border-radius:8px\">")
                        .append(esc(button)).append("</a></p>");
            }
            b.append("</div><div style=\"padding:12px 24px;background:#fafbfc;color:#8a94a0;font-size:11.5px;border-top:1px solid #edf0f2\">")
                    .append(esc(footer != null ? footer : (pharmacy == null ? "" : pharmacy + " · ") + "message automatique, merci de ne pas y répondre."))
                    .append("<br><span style=\"color:#1B475D;font-weight:bold\">IGS Pharma</span> · logiciel de gestion de pharmacie · igs-pharma.tech")
                    .append("</div></div></div>");
            return b.toString();
        }
    }

    public static String esc(String s) {
        return s == null ? "" : HtmlUtils.htmlEscape(s);
    }
}
