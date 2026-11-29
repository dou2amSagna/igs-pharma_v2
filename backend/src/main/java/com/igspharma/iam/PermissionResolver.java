package com.igspharma.iam;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Calcule les droits effectifs d'un utilisateur : union des droits de ses profils, puis droits
 * individuels accordés / retirés (non expirés), puis restriction au canal mobile si besoin.
 */
@Component
@RequiredArgsConstructor
public class PermissionResolver {

    public enum Channel { WEB, MOBILE }

    private final UserPermissionOverrideRepository overrides;
    private final PermissionRepository permissions;

    @Transactional(readOnly = true)
    public Set<String> effective(User user, Channel channel) {
        Set<String> result = new TreeSet<>();
        user.getRoles().forEach(r -> result.addAll(r.getPermissions()));
        Instant now = Instant.now();
        for (UserPermissionOverride o : overrides.findByUserId(user.getId())) {
            if (!o.isActive(now)) {
                continue;
            }
            if (o.isGranted()) {
                result.add(o.getPermissionCode());
            } else {
                result.remove(o.getPermissionCode());
            }
        }
        if (channel == Channel.MOBILE) {
            Set<String> mobile = permissions.findByMobileAllowedTrue().stream()
                    .map(Permission::getCode).collect(Collectors.toSet());
            result.retainAll(mobile);
        }
        return result;
    }
}
