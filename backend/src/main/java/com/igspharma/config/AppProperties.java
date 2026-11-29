package com.igspharma.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.List;

/**
 * Paramètres applicatifs (préfixe {@code igs}).
 */
@Validated
@ConfigurationProperties(prefix = "igs")
public record AppProperties(
        String publicUrl,
        String consoleUrl,
        Jwt jwt,
        Security security,
        Storage storage,
        Mail mail,
        Platform platform,
        Demo demo) {

    public record Jwt(@NotBlank String secret, String issuer, Duration accessTokenTtl, Duration refreshTokenTtl,
                      Duration consoleRefreshTokenTtl) {
    }

    public record Security(int maxFailedAttempts, Duration lockDuration, Duration tempPasswordTtl,
                           Duration idleTimeout, boolean cookieSecure, boolean consoleMfaRequired,
                           List<String> corsAllowedOrigins) {
    }

    public record Storage(String type, String fsPath, String s3Endpoint, String s3Region, String s3Bucket,
                          String s3AccessKey, String s3SecretKey) {
    }

    public record Mail(boolean enabled, String from) {
    }

    public record Platform(String bootstrapAdminEmail, String bootstrapAdminPassword) {
    }

    public record Demo(boolean enabled, String password) {
    }
}
