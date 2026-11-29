package com.igspharma.pos;

import com.igspharma.security.Claims;
import com.igspharma.security.CurrentUser;

import java.util.Set;
import java.util.UUID;

/**
 * Vendeur courant : identité et droits effectifs (issus du jeton). Passé explicitement aux services de
 * caisse pour que les règles (remises, ordonnance, hors visa, crédit) soient testables hors HTTP.
 */
public record SellerContext(UUID userId, String name, Set<String> permissions, String channel, UUID deviceId) {

    public boolean has(String permission) {
        return permissions.contains(permission);
    }

    public static SellerContext current(UUID deviceId) {
        return new SellerContext(CurrentUser.id(), CurrentUser.name(), Set.copyOf(CurrentUser.permissions()),
                CurrentUser.jwt().getClaimAsString(Claims.CHANNEL), deviceId);
    }
}
