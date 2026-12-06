package com.igspharma.attendance;

import com.igspharma.config.AppProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class AttendanceQrTest {

    private static final UUID TENANT = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final Instant T0 = Instant.parse("2026-11-29T08:00:05Z");

    private static AttendanceQr at(Instant now) {
        AppProperties props = new AppProperties("https://app", "https://console",
                new AppProperties.Jwt("secret-de-test-secret-de-test-secret-de-test-0000", "igs", Duration.ofMinutes(15),
                        Duration.ofDays(7), Duration.ofHours(12)),
                new AppProperties.Security(5, Duration.ofMinutes(15), Duration.ofHours(72), Duration.ofHours(6), true,
                        true, List.of()),
                new AppProperties.Storage("fs", "./data", null, null, null, null, null),
                new AppProperties.Mail(false, "x"), new AppProperties.Platform(null, null),
                new AppProperties.Demo(false, null));
        return new AttendanceQr(props, Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void codeIsValidDuringItsWindowAndTheNextOne() {
        String payload = at(T0).current(TENANT, "PH-DEMO").payload();
        assertThat(payload).startsWith("IGS-ATT|PH-DEMO|");
        assertThat(at(T0).verify(TENANT, "PH-DEMO", payload)).isTrue();
        assertThat(at(T0.plusSeconds(30)).verify(TENANT, "ph-demo", payload)).as("délai de scan").isTrue();
        assertThat(at(T0.plusSeconds(60)).verify(TENANT, "PH-DEMO", payload)).as("expiré").isFalse();
        assertThat(at(T0.minusSeconds(30)).verify(TENANT, "PH-DEMO", payload)).as("futur").isFalse();
    }

    @Test
    void forgedOrForeignCodesAreRefused() {
        String payload = at(T0).current(TENANT, "PH-DEMO").payload();
        assertThat(at(T0).verify(UUID.randomUUID(), "PH-DEMO", payload)).isFalse();
        assertThat(at(T0).verify(TENANT, "PH-DEMO", payload.replace("PH-DEMO", "PH-AUTRE"))).isFalse();
        char last = payload.charAt(payload.length() - 1);
        String tampered = payload.substring(0, payload.length() - 1) + (last == '0' ? '1' : '0');
        assertThat(at(T0).verify(TENANT, "PH-DEMO", tampered)).isFalse();
        assertThat(at(T0).verify(TENANT, "PH-DEMO", "IGS-ATT|PH-DEMO|abc|0123")).isFalse();
        assertThat(at(T0).verify(TENANT, "PH-DEMO", null)).isFalse();
    }

    @Test
    void shortCodeFollowsTheQrWindow() {
        AttendanceQr.Code c = at(T0).current(TENANT, "PH-DEMO");
        assertThat(c.shortCode()).matches("\\d{6}");
        assertThat(AttendanceQr.isShortCode(c.shortCode())).isTrue();
        assertThat(AttendanceQr.isShortCode("123 456")).as("espaces tolérés").isTrue();
        assertThat(AttendanceQr.isShortCode(c.payload())).isFalse();
        assertThat(at(T0).verify(TENANT, "PH-DEMO", c.shortCode())).isTrue();
        assertThat(at(T0).verify(TENANT, "PH-DEMO", c.shortCode().substring(0, 3) + " " + c.shortCode().substring(3))).isTrue();
        assertThat(at(T0.plusSeconds(30)).verify(TENANT, "PH-DEMO", c.shortCode())).as("délai de saisie").isTrue();
        assertThat(at(T0.plusSeconds(60)).verify(TENANT, "PH-DEMO", c.shortCode())).as("expiré").isFalse();
        assertThat(at(T0).verify(UUID.randomUUID(), "PH-DEMO", c.shortCode())).as("autre pharmacie").isFalse();
        String other = String.format("%06d", (Integer.parseInt(c.shortCode()) + 1) % 1_000_000);
        assertThat(at(T0).verify(TENANT, "PH-DEMO", other)).isFalse();
        assertThat(at(T0.plusSeconds(30)).current(TENANT, "PH-DEMO").shortCode()).as("nouveau code à chaque fenêtre")
                .isNotEqualTo(c.shortCode());
    }

    @Test
    void haversineDistances() {
        // Dakar Plateau -> 0,001° de latitude ≈ 111 m
        assertThat(AttendanceQr.distanceMeters(14.6928, -17.4467, 14.6938, -17.4467)).isCloseTo(111.2, within(0.5));
        assertThat(AttendanceQr.distanceMeters(14.6928, -17.4467, 14.6928, -17.4467)).isZero();
        // Dakar -> Thiès ≈ 60 km
        assertThat(AttendanceQr.distanceMeters(14.6928, -17.4467, 14.7910, -16.9359)).isBetween(55_000d, 60_000d);
    }
}
