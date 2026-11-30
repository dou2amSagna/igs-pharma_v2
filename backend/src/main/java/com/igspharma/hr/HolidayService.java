package com.igspharma.hr;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.hr.domain.Holiday;
import com.igspharma.hr.domain.HolidayRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Jours fériés du Sénégal : fêtes légales calculées (Pâques comprise), fêtes lunaires prévues (à confirmer à
 * l'annonce officielle), jours annoncés ou retirés par la pharmacie ; lundi férié quand la Korité ou la Tabaski
 * tombe un dimanche.
 */
@Service
@RequiredArgsConstructor
public class HolidayService {

    /** kind : legal, lunar, announced ; status : confirmed, pending (fête lunaire à confirmer), discarded. */
    public record HolidayView(LocalDate date, String name, String kind, String status) {
    }

    private static final Map<Integer, List<String[]>> LUNAR = Map.of(
            2026, List.of(new String[]{"2026-03-20", "Korité (Aïd el-Fitr)"}, new String[]{"2026-05-27", "Tabaski (Aïd el-Kébir)"},
                    new String[]{"2026-06-26", "Tamkharit (Achoura)"}, new String[]{"2026-08-25", "Maouloud"},
                    new String[]{"2026-08-03", "Grand Magal de Touba"}),
            2027, List.of(new String[]{"2027-03-10", "Korité (Aïd el-Fitr)"}, new String[]{"2027-05-17", "Tabaski (Aïd el-Kébir)"},
                    new String[]{"2027-06-15", "Tamkharit (Achoura)"}, new String[]{"2027-08-15", "Maouloud"},
                    new String[]{"2027-07-24", "Grand Magal de Touba"}),
            2028, List.of(new String[]{"2028-02-27", "Korité (Aïd el-Fitr)"}, new String[]{"2028-05-05", "Tabaski (Aïd el-Kébir)"},
                    new String[]{"2028-06-04", "Tamkharit (Achoura)"}, new String[]{"2028-08-03", "Maouloud"},
                    new String[]{"2028-07-12", "Grand Magal de Touba"}));

    private final HolidayRepository holidays;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public List<HolidayView> year(int y) {
        List<Holiday> saved = holidays.findByDateBetweenOrderByDate(LocalDate.of(y, 1, 1), LocalDate.of(y, 12, 31));
        Set<LocalDate> removed = saved.stream().filter(h -> "REMOVED".equals(h.getKind())).map(Holiday::getDate).collect(Collectors.toSet());
        List<HolidayView> out = new ArrayList<>();
        for (Map.Entry<LocalDate, String> e : legal(y).entrySet()) {
            out.add(new HolidayView(e.getKey(), e.getValue(), "legal", removed.contains(e.getKey()) ? "discarded" : "confirmed"));
        }
        List<Holiday> announced = saved.stream().filter(h -> "ANNOUNCED".equals(h.getKind())).toList();
        for (String[] l : LUNAR.getOrDefault(y, List.of())) {
            if (announced.stream().noneMatch(h -> h.getName().equals(l[1]))) {
                out.add(new HolidayView(LocalDate.parse(l[0]), l[1], "lunar", removed.contains(LocalDate.parse(l[0])) ? "discarded" : "pending"));
            }
        }
        for (Holiday h : announced) {
            out.add(new HolidayView(h.getDate(), h.getName(), "announced", "confirmed"));
        }
        // lundi férié après une Korité ou une Tabaski tombée un dimanche
        for (HolidayView h : List.copyOf(out)) {
            if ("confirmed".equals(h.status()) && (h.name().startsWith("Korité") || h.name().startsWith("Tabaski"))
                    && h.date().getDayOfWeek() == DayOfWeek.SUNDAY && out.stream().noneMatch(o -> o.date().equals(h.date().plusDays(1)))) {
                out.add(new HolidayView(h.date().plusDays(1), "Lendemain de " + h.name().split(" ")[0], "legal", "confirmed"));
            }
        }
        out.sort(Comparator.comparing(HolidayView::date));
        return out;
    }

    /** Jours fériés confirmés de la période (planning, congés, paie). */
    @Transactional(readOnly = true)
    public Map<LocalDate, String> confirmedBetween(LocalDate from, LocalDate to) {
        java.util.Map<LocalDate, String> out = new java.util.TreeMap<>();
        for (int y = from.getYear(); y <= to.getYear(); y++) {
            year(y).stream().filter(h -> "confirmed".equals(h.status()) && !h.date().isBefore(from) && !h.date().isAfter(to))
                    .forEach(h -> out.putIfAbsent(h.date(), h.name()));
        }
        return out;
    }

    /** Confirmer une fête (date annoncée), ajouter un jour, retirer ou rétablir un jour. */
    @Transactional
    public List<HolidayView> save(LocalDate date, String name, String action) {
        if (date == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Date invalide.");
        }
        List<Holiday> sameDay = holidays.findByDateBetweenOrderByDate(date, date);
        if ("discard".equals(action)) {
            sameDay.stream().filter(h -> "ANNOUNCED".equals(h.getKind())).forEach(holidays::delete);
            holidays.flush();
            if (sameDay.stream().noneMatch(h -> "REMOVED".equals(h.getKind()))) {
                holidays.save(holiday(date, name == null ? "Retiré" : name, "REMOVED"));
            }
        } else if ("restore".equals(action)) {
            sameDay.stream().filter(h -> "REMOVED".equals(h.getKind())).forEach(holidays::delete);
        } else {
            if (name == null || name.isBlank()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Nom du jour férié obligatoire.");
            }
            // une fête annoncée remplace sa date prévue (même nom) de l'année
            holidays.findByDateBetweenOrderByDate(LocalDate.of(date.getYear(), 1, 1), LocalDate.of(date.getYear(), 12, 31)).stream()
                    .filter(h -> "ANNOUNCED".equals(h.getKind()) && h.getName().equals(name.trim())).forEach(holidays::delete);
            sameDay.stream().filter(h -> "REMOVED".equals(h.getKind())).forEach(holidays::delete);
            holidays.flush();
            holidays.save(holiday(date, name.trim(), "ANNOUNCED"));
        }
        holidays.flush();
        audit.record("HOLIDAY_" + (action == null ? "ADDED" : action.toUpperCase()), "Holiday", date.toString(),
                Map.of("name", String.valueOf(name)));
        return year(date.getYear());
    }

    static Map<LocalDate, String> legal(int y) {
        LocalDate e = easter(y);
        Map<LocalDate, String> m = new java.util.LinkedHashMap<>();
        m.put(LocalDate.of(y, 1, 1), "Jour de l'an");
        m.put(LocalDate.of(y, 4, 4), "Fête de l'indépendance");
        m.put(e.plusDays(1), "Lundi de Pâques");
        m.put(LocalDate.of(y, 5, 1), "Fête du travail");
        m.put(e.plusDays(39), "Ascension");
        m.put(e.plusDays(50), "Lundi de Pentecôte");
        m.put(LocalDate.of(y, 8, 15), "Assomption");
        m.put(LocalDate.of(y, 11, 1), "Toussaint");
        m.put(LocalDate.of(y, 12, 25), "Noël");
        return m;
    }

    /** Dimanche de Pâques (algorithme de Meeus / Jones / Butcher). */
    static LocalDate easter(int y) {
        int a = y % 19, b = y / 100, c = y % 100, d = b / 4, e = b % 4, f = (b + 8) / 25, g = (b - f + 1) / 3;
        int h = (19 * a + b - d - g + 15) % 30, i = c / 4, k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7, m = (a + 11 * h + 22 * l) / 451;
        int month = (h + l - 7 * m + 114) / 31, day = ((h + l - 7 * m + 114) % 31) + 1;
        return LocalDate.of(y, month, day);
    }

    private static Holiday holiday(LocalDate date, String name, String kind) {
        Holiday h = new Holiday();
        h.setId(UUID.randomUUID());
        h.setDate(date);
        h.setName(name);
        h.setKind(kind);
        h.setCreatedBy(TenantContext.actorName());
        return h;
    }
}
