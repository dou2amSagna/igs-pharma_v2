package com.igspharma.documents;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Formatage pour les modèles de documents (montants XOF sans décimales, dates locales). */
public final class Fmt {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final ZoneId zone;

    public Fmt(ZoneId zone) {
        this.zone = zone;
    }

    /** 1 600 → « 1 600 ». */
    public String money(Number amount) {
        if (amount == null) {
            return "";
        }
        return String.format(java.util.Locale.FRANCE, "%,d", amount.longValue()).replace(' ', ' ').replace(' ', ' ');
    }

    public String date(java.time.LocalDate date) {
        return date == null ? "" : date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
    }

    public String dateTime(Instant instant) {
        return instant == null ? "" : DATE_TIME.format(instant.atZone(zone));
    }

    public String text(Object o) {
        return o == null ? "" : o.toString();
    }
}
