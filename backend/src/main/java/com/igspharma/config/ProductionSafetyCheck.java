package com.igspharma.config;

import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Refuse de démarrer en production avec une configuration dangereuse : secrets par défaut ou trop
 * courts, données de démonstration, cookies non sécurisés, console sans double authentification,
 * CORS ouvert. Mieux vaut un démarrage en échec qu'une plateforme exposée.
 */
@Component
@Profile("prod")
public class ProductionSafetyCheck {

    /** Valeurs livrées dans le dépôt (docker-compose, .env.example, application.yml). */
    static final Set<String> KNOWN_DEFAULTS = Set.of("minioadmin", "igs_app", "igs_owner", "postgres", "admin@12345",
            "demo1234", "igs-access-key", "igs-secret-key-change-me");
    private static final List<String> WEAK_MARKERS = List.of("change-me", "changeme", "dev-only", "password", "secret123");

    public ProductionSafetyCheck(AppProperties props, Environment env) {
        List<String> problems = problems(props, env.getProperty("spring.datasource.password"),
                env.getProperty("spring.flyway.password"));
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Configuration de production refusée :\n - " + String.join("\n - ", problems));
        }
    }

    static List<String> problems(AppProperties props, String dbAppPassword, String dbOwnerPassword) {
        List<String> out = new ArrayList<>();
        String jwt = props.jwt().secret();
        if (jwt == null || jwt.getBytes(StandardCharsets.UTF_8).length < 48 || weak(jwt)) {
            out.add("JWT_SECRET : secret aléatoire de 48 caractères minimum requis");
        }
        if (props.demo().enabled()) {
            out.add("DEMO_DATA_ENABLED doit être false");
        }
        if (!props.security().cookieSecure()) {
            out.add("COOKIE_SECURE doit être true");
        }
        if (!props.security().consoleMfaRequired()) {
            out.add("CONSOLE_MFA_REQUIRED doit être true");
        }
        List<String> origins = props.security().corsAllowedOrigins() == null ? List.of() : props.security().corsAllowedOrigins();
        for (String origin : origins) {
            String o = origin.trim().toLowerCase(Locale.ROOT);
            if (o.contains("*") || o.contains("localhost") || o.contains("127.0.0.1") || o.startsWith("http://")) {
                out.add("CORS_ALLOWED_ORIGINS : origine non autorisée en production (" + origin + ")");
            }
        }
        if (props.publicUrl() == null || !props.publicUrl().startsWith("https://")) {
            out.add("APP_PUBLIC_URL doit être en https");
        }
        if ("s3".equalsIgnoreCase(props.storage().type())) {
            if (weak(props.storage().s3AccessKey()) || weak(props.storage().s3SecretKey())
                    || props.storage().s3SecretKey() == null || props.storage().s3SecretKey().length() < 20) {
                out.add("S3_ACCESS_KEY / S3_SECRET_KEY : identifiants par défaut ou trop courts");
            }
        }
        String admin = props.platform().bootstrapAdminPassword();
        if (admin != null && !admin.isBlank() && (weak(admin) || admin.length() < 12)) {
            out.add("PLATFORM_ADMIN_PASSWORD : mot de passe par défaut ou trop court (12 caractères minimum)");
        }
        if (weak(dbAppPassword) || weak(dbOwnerPassword)) {
            out.add("DB_APP_PASSWORD / DB_OWNER_PASSWORD : mots de passe par défaut");
        }
        return out;
    }

    static boolean weak(String value) {
        if (value == null || value.isBlank()) {
            return true;
        }
        String v = value.toLowerCase(Locale.ROOT);
        return KNOWN_DEFAULTS.contains(v) || WEAK_MARKERS.stream().anyMatch(v::contains);
    }
}
