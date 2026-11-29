package com.igspharma.security;

import com.igspharma.config.AppProperties;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Émission et vérification des jetons d'accès (JWT HS256, durée courte).
 * Deux audiences distinctes : application pharmacie et console plateforme.
 */
@Service
public class JwtService {

    public static final String AUD_APP = "igs-app";
    public static final String AUD_CONSOLE = "igs-console";

    private final AppProperties props;
    private final JwtEncoder encoder;
    private final SecretKey key;

    public JwtService(AppProperties props) {
        this.props = props;
        byte[] secret = props.jwt().secret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalStateException("igs.jwt.secret doit contenir au moins 32 octets");
        }
        this.key = new SecretKeySpec(secret, "HmacSHA256");
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
    }

    public record IssuedToken(String value, Instant expiresAt) {
    }

    public IssuedToken issue(String audience, UUID subject, Map<String, Object> claims) {
        Instant now = Instant.now();
        Instant exp = now.plus(props.jwt().accessTokenTtl());
        JwtClaimsSet.Builder builder = JwtClaimsSet.builder()
                .issuer(props.jwt().issuer())
                .audience(java.util.List.of(audience))
                .subject(subject.toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(exp);
        claims.forEach(builder::claim);
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = encoder.encode(JwtEncoderParameters.from(header, builder.build())).getTokenValue();
        return new IssuedToken(token, exp);
    }

    public JwtDecoder decoderFor(String audience) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        OAuth2TokenValidator<Jwt> audienceValidator = jwt -> jwt.getAudience() != null && jwt.getAudience().contains(audience)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Audience invalide", null));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(props.jwt().issuer()), audienceValidator));
        return decoder;
    }
}
