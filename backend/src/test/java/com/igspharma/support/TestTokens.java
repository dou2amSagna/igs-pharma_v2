package com.igspharma.support;

import com.igspharma.security.Claims;
import com.igspharma.security.JwtService;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Jetons d'accès forgés pour les tests (même signature et mêmes claims que l'authentification réelle). */
public final class TestTokens {

    private TestTokens() {
    }

    public static String app(JwtService jwt, UUID tenantId, String tenantCode, UUID userId, Collection<String> perms) {
        return "Bearer " + jwt.issue(JwtService.AUD_APP, userId, Map.of(
                Claims.TENANT_ID, tenantId.toString(),
                Claims.TENANT_CODE, tenantCode,
                Claims.PERMISSIONS, List.copyOf(perms),
                Claims.ROLES, List.of(),
                Claims.CHANNEL, "WEB",
                Claims.SESSION, UUID.randomUUID().toString(),
                Claims.NAME, "Test " + tenantCode)).value();
    }
}
