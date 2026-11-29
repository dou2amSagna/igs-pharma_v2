package com.igspharma.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class TotpTest {

    /** Secret de la RFC 6238 (« 12345678901234567890 ») encodé en base32. */
    private static final String RFC_SECRET = Totp.base32Encode("12345678901234567890".getBytes(StandardCharsets.US_ASCII));

    @Test
    void matchesRfc6238TestVectors() {
        // Vecteurs RFC 6238 (SHA-1, 8 chiffres) tronqués à 6 chiffres
        assertThat(Totp.generate(RFC_SECRET, 59 / 30)).isEqualTo("287082");
        assertThat(Totp.generate(RFC_SECRET, 1111111109L / 30)).isEqualTo("081804");
        assertThat(Totp.generate(RFC_SECRET, 1234567890L / 30)).isEqualTo("005924");
    }

    @Test
    void verifyToleratesOnePeriodOfClockDrift() {
        Instant now = Instant.ofEpochSecond(1_234_567_890L);
        String previous = Totp.generate(RFC_SECRET, now.getEpochSecond() / 30 - 1);
        assertThat(Totp.verify(RFC_SECRET, previous, now)).isTrue();
        String tooOld = Totp.generate(RFC_SECRET, now.getEpochSecond() / 30 - 3);
        assertThat(Totp.verify(RFC_SECRET, tooOld, now)).isFalse();
        assertThat(Totp.verify(RFC_SECRET, "abc123", now)).isFalse();
    }

    @Test
    void base32RoundTrip() {
        String secret = Totp.newSecret();
        assertThat(Totp.base32Encode(Totp.base32Decode(secret))).isEqualTo(secret);
        assertThat(Totp.otpauthUri("IGS Pharma", "a@b.sn", secret)).startsWith("otpauth://totp/").contains("secret=" + secret);
    }
}
