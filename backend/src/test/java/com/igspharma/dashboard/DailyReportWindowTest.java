package com.igspharma.dashboard;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/** Période du rapport de fin de journée selon l'heure réglée. */
class DailyReportWindowTest {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");

    @Test
    void eveningReportCoversTheDayUntilItsTime() {
        LocalDate d = LocalDate.of(2026, 12, 27);
        var w = DailyReportService.window(d, LocalTime.of(22, 0), DAKAR);
        assertThat(w.date()).isEqualTo(d);
        assertThat(w.from()).isEqualTo(d.atStartOfDay(DAKAR).toInstant());
        assertThat(w.to()).isEqualTo(d.atTime(22, 0).atZone(DAKAR).toInstant());
        assertThat(w.label()).isEqualTo("27/12/2026 (jusqu'à 22:00)");
    }

    @Test
    void earlyMorningReportCoversTheWholePreviousDay() {
        LocalDate d = LocalDate.of(2026, 12, 28);
        var w = DailyReportService.window(d, LocalTime.of(5, 30), DAKAR);
        assertThat(w.date()).isEqualTo(d.minusDays(1));
        assertThat(w.from()).isEqualTo(d.minusDays(1).atStartOfDay(DAKAR).toInstant());
        assertThat(w.to()).isEqualTo(d.atStartOfDay(DAKAR).toInstant());
        assertThat(w.label()).isEqualTo("27/12/2026");
    }
}
