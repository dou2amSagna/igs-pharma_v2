package com.igspharma.security;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.UUID;

/** Accès pratique à l'utilisateur authentifié (application ou console). */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static Jwt jwt() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken token) {
            return token.getToken();
        }
        throw new ApiException(ErrorCode.UNAUTHORIZED);
    }

    public static UUID id() {
        return UUID.fromString(jwt().getSubject());
    }

    public static String name() {
        String n = jwt().getClaimAsString(Claims.NAME);
        return n != null ? n : jwt().getSubject();
    }

    public static UUID sessionId() {
        String sid = jwt().getClaimAsString(Claims.SESSION);
        return sid == null ? null : UUID.fromString(sid);
    }

    public static List<String> permissions() {
        List<String> perms = jwt().getClaimAsStringList(Claims.PERMISSIONS);
        return perms == null ? List.of() : perms;
    }

    public static boolean has(String permission) {
        return permissions().contains(permission);
    }
}
