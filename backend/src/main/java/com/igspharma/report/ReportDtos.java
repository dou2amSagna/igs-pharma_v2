package com.igspharma.report;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Rapports calculés par le serveur : colonnes typées (pour le formatage et l'export), lignes, totaux. */
public final class ReportDtos {

    private ReportDtos() {
    }

    /** Type d'une colonne : text, money, number, pct, date, datetime. */
    public record Column(String key, String label, String type) {
        static Column text(String key, String label) {
            return new Column(key, label, "text");
        }

        static Column money(String key, String label) {
            return new Column(key, label, "money");
        }

        static Column number(String key, String label) {
            return new Column(key, label, "number");
        }

        static Column pct(String key, String label) {
            return new Column(key, label, "pct");
        }

        static Column date(String key, String label) {
            return new Column(key, label, "date");
        }

        static Column datetime(String key, String label) {
            return new Column(key, label, "datetime");
        }
    }

    public record Summary(String label, Object value, String type) {
    }

    public record ReportInfo(String key, String title, String section, String description, boolean period) {
    }

    public record ReportResult(String key, String title, String section, LocalDate from, LocalDate to,
                               List<Column> columns, List<Map<String, Object>> rows, List<Summary> summary) {
    }
}
