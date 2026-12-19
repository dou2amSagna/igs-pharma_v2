package com.igspharma.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.GlobalExceptionHandler;
import com.igspharma.config.AppProperties;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Deux chaînes de sécurité sans état (JWT) :
 * <ul>
 *   <li>{@code /api/console/**} : console plateforme (audience {@value JwtService#AUD_CONSOLE})</li>
 *   <li>{@code /api/**} : application pharmacie (audience {@value JwtService#AUD_APP})</li>
 * </ul>
 * Les droits sont exposés sous forme d'autorités {@code PERM_module:action} et
 * {@code PLATFORM_ROLE}.
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private static final String[] PUBLIC_DOCS = {"/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html"};

    @Bean
    public PasswordEncoder passwordEncoder() {
        return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    @Bean
    @Order(1)
    public SecurityFilterChain consoleChain(HttpSecurity http, JwtService jwtService, ObjectMapper mapper,
                                            CorsConfigurationSource corsConfigurationSource, AppProperties props) throws Exception {
        http.securityMatcher("/api/console/**");
        common(http, mapper, corsConfigurationSource);
        http.authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.POST, "/api/console/v1/auth/login", "/api/console/v1/auth/refresh",
                                "/api/console/v1/auth/logout").permitAll()
                        // Les endpoints d authentification restent accessibles pour activer la 2FA
                        .requestMatchers("/api/console/v1/auth/**").hasAuthority("PLATFORM")
                        .anyRequest().hasAuthority("PLATFORM_MFA"))
                .oauth2ResourceServer(o -> o
                        .jwt(j -> j.decoder(jwtService.decoderFor(JwtService.AUD_CONSOLE))
                                .jwtAuthenticationConverter(platformConverter(props.security().consoleMfaRequired())))
                        .authenticationEntryPoint(entryPoint(mapper)))
                .addFilterAfter(new JwtContextFilter(true), BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain appChain(HttpSecurity http, JwtService jwtService, ObjectMapper mapper,
                                        CorsConfigurationSource corsConfigurationSource) throws Exception {
        common(http, mapper, corsConfigurationSource);
        http.authorizeHttpRequests(a -> a
                        .requestMatchers(PUBLIC_DOCS).permitAll()
                        .requestMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/refresh",
                                "/api/v1/auth/logout", "/api/v1/devices/enroll").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/public/**").permitAll()
                        // téléphone scanner relié à une caisse : protégé par le jeton secret d'appairage
                        .requestMatchers(HttpMethod.POST, "/api/v1/public/scanner/**").permitAll()
                        // téléphone compteur d'inventaire : jeton du QR code puis jeton du compteur (en-tête X-Counter-Token)
                        .requestMatchers(HttpMethod.POST, "/api/v1/public/inventory-phone/**").permitAll()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/public/inventory-phone/**").permitAll()
                        // téléphone compteur du contrôle de stock après caisse : jeton du QR code puis jeton du compteur
                        .requestMatchers(HttpMethod.POST, "/api/v1/public/stock-control-phone/**").permitAll()
                        // téléphone d'ajustement du stock (Gestion des stocks › Ajuster le stock) : jeton du QR code
                        .requestMatchers(HttpMethod.POST, "/api/v1/public/stock-adjust-phone/**").permitAll()
                        // boutique en ligne : commande et « J'ai payé » des clients (sans compte, limités par appareil)
                        .requestMatchers(HttpMethod.POST, "/api/v1/public/shop/**").permitAll()
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(o -> o
                        .jwt(j -> j.decoder(jwtService.decoderFor(JwtService.AUD_APP))
                                .jwtAuthenticationConverter(tenantConverter()))
                        .authenticationEntryPoint(entryPoint(mapper)))
                .addFilterAfter(new JwtContextFilter(false), BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    private void common(HttpSecurity http, ObjectMapper mapper, CorsConfigurationSource corsConfigurationSource) throws Exception {
        http.csrf(c -> c.disable()) // API sans état ; le cookie de renouvellement est SameSite=Strict
                .cors(c -> c.configurationSource(corsConfigurationSource))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable())
                .headers(h -> h
                        .contentTypeOptions(c -> { })
                        .frameOptions(f -> f.deny())
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(31536000)))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(entryPoint(mapper))
                        .accessDeniedHandler(deniedHandler(mapper)));
    }

    private Converter<Jwt, AbstractAuthenticationToken> tenantConverter() {
        return jwt -> {
            Collection<GrantedAuthority> authorities = new ArrayList<>();
            List<String> perms = jwt.getClaimAsStringList(Claims.PERMISSIONS);
            if (perms != null) {
                perms.forEach(p -> authorities.add(new SimpleGrantedAuthority("PERM_" + p)));
            }
            authorities.add(new SimpleGrantedAuthority("TENANT_USER"));
            return new JwtAuthenticationToken(jwt, authorities, jwt.getSubject());
        };
    }

    private Converter<Jwt, AbstractAuthenticationToken> platformConverter(boolean mfaRequired) {
        return jwt -> {
            Collection<GrantedAuthority> authorities = new ArrayList<>();
            authorities.add(new SimpleGrantedAuthority("PLATFORM"));
            if (!mfaRequired || Boolean.TRUE.equals(jwt.getClaimAsBoolean("mfa"))) {
                authorities.add(new SimpleGrantedAuthority("PLATFORM_MFA"));
            }
            String role = jwt.getClaimAsString(Claims.PLATFORM_ROLE);
            if (role != null) {
                authorities.add(new SimpleGrantedAuthority("PLATFORM_" + role));
            }
            return new JwtAuthenticationToken(jwt, authorities, jwt.getSubject());
        };
    }

    private AuthenticationEntryPoint entryPoint(ObjectMapper mapper) {
        return (request, response, ex) -> write(response, mapper,
                GlobalExceptionHandler.problem(ErrorCode.UNAUTHORIZED, ErrorCode.UNAUTHORIZED.defaultMessage()));
    }

    private AccessDeniedHandler deniedHandler(ObjectMapper mapper) {
        return (request, response, ex) -> write(response, mapper,
                GlobalExceptionHandler.problem(ErrorCode.FORBIDDEN, ErrorCode.FORBIDDEN.defaultMessage()));
    }

    private static void write(HttpServletResponse response, ObjectMapper mapper, ProblemDetail pd) throws IOException {
        response.setStatus(pd.getStatus());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), pd);
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(AppProperties props) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(props.security().corsAllowedOrigins());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Request-Id", "X-Device-Id", "X-Counter-Token"));
        config.setExposedHeaders(List.of("X-Request-Id", "Content-Disposition"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
