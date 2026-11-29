package com.igspharma.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Documentation OpenAPI 3 / Swagger UI ({@code /swagger-ui.html}).
 * Deux groupes : application pharmacie et console plateforme.
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI igsOpenApi(@Value("${spring.application.name}") String appName,
                              @Value("${info.app.version:0.1.0}") String version) {
        return new OpenAPI()
                .info(new Info()
                        .title("IGS Pharma API")
                        .version(version)
                        .description("""
                                API IGS Pharma v2 - SaaS multi-pharmacies.

                                **Authentification**
                                1. `POST /api/v1/auth/login` (code pharmacie + identifiant + mot de passe) : renvoie un jeton
                                   d'accès (15 min) et pose un cookie HttpOnly de renouvellement.
                                2. Cliquer sur **Authorize** et coller le jeton `accessToken` (schéma *bearer*).
                                3. `POST /api/v1/auth/refresh` renouvelle le jeton (rotation du cookie).

                                Console : `POST /api/console/v1/auth/login` puis schéma *bearer-console*.

                                Les erreurs suivent le format ProblemDetail (RFC 9457) avec un champ `code` métier.
                                """)
                        .contact(new Contact().name("IGS Pharma").url("https://igs-pharma.com")))
                .components(new Components()
                        .addSecuritySchemes("bearer", new SecurityScheme().type(SecurityScheme.Type.HTTP)
                                .scheme("bearer").bearerFormat("JWT").description("Jeton d'accès de l'application pharmacie"))
                        .addSecuritySchemes("bearer-console", new SecurityScheme().type(SecurityScheme.Type.HTTP)
                                .scheme("bearer").bearerFormat("JWT").description("Jeton d'accès de la console")));
    }

    @Bean
    public GroupedOpenApi appApi() {
        return GroupedOpenApi.builder().group("1-application").displayName("Application pharmacie")
                .pathsToMatch("/api/v1/**").build();
    }

    @Bean
    public GroupedOpenApi consoleApi() {
        return GroupedOpenApi.builder().group("2-console").displayName("Console plateforme")
                .pathsToMatch("/api/console/**").build();
    }
}
