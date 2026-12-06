package com.igspharma.config;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ProductionSafetyCheckTest {

    private static AppProperties props(String jwt, boolean demo, boolean secure, boolean mfa, List<String> cors,
                                       String publicUrl, String s3Key, String s3Secret, String admin) {
        return new AppProperties(publicUrl, "https://console.igs-pharma.com",
                new AppProperties.Jwt(jwt, "igs-pharma", Duration.ofMinutes(15), Duration.ofDays(7), Duration.ofHours(12)),
                new AppProperties.Security(5, Duration.ofMinutes(15), Duration.ofHours(72), Duration.ofHours(6), secure,
                        mfa, cors),
                new AppProperties.Storage("s3", null, "https://s3", "us-east-1", "igs", s3Key, s3Secret),
                new AppProperties.Mail(true, "IGS <no-reply@igs-pharma.com>"),
                new AppProperties.Platform("admin@igs-pharma.com", admin),
                new AppProperties.Demo(demo, "demo1234"));
    }

    private static final String STRONG = "q8Zr2Lx0vN7pT4wK1mB9cH6yF3sD5gJ0aE2uR8iO7lP4kM1n";

    @Test
    void aHardenedConfigurationIsAccepted() {
        var ok = props(STRONG, false, true, true, List.of("https://app.igs-pharma.com"), "https://app.igs-pharma.com",
                "AKIA7QX2LM4P9", "x7Pq2Lm9Zr4Tw8Kc1Vb6Nh3Js", null);
        assertThat(ProductionSafetyCheck.problems(ok, "Ap9!x2Lq7Zr4", "Ow8#k3Vb6Nh1")).isEmpty();
    }

    @Test
    void theRepositoryDefaultsAreAllRefused() {
        var dev = props("dev-only-secret-change-me-dev-only-secret-change-me-0123456789", true, false, false,
                List.of("http://localhost:5173", "*"), "http://localhost:5173", "minioadmin", "minioadmin", "Admin@12345");
        List<String> problems = ProductionSafetyCheck.problems(dev, "igs_app", "igs_owner");
        assertThat(problems).hasSize(10)
                .anyMatch(p -> p.startsWith("JWT_SECRET"))
                .anyMatch(p -> p.startsWith("DEMO_DATA_ENABLED"))
                .anyMatch(p -> p.startsWith("COOKIE_SECURE"))
                .anyMatch(p -> p.startsWith("CONSOLE_MFA_REQUIRED"))
                .anyMatch(p -> p.startsWith("APP_PUBLIC_URL"))
                .anyMatch(p -> p.startsWith("S3_"))
                .anyMatch(p -> p.startsWith("PLATFORM_ADMIN_PASSWORD"))
                .anyMatch(p -> p.startsWith("DB_"));
    }

    @Test
    void shortOrMarkedSecretsAreWeak() {
        assertThat(ProductionSafetyCheck.weak("change-me-with-a-long-random-secret")).isTrue();
        assertThat(ProductionSafetyCheck.weak("")).isTrue();
        assertThat(ProductionSafetyCheck.weak(null)).isTrue();
        assertThat(ProductionSafetyCheck.weak(STRONG)).isFalse();
    }
}
