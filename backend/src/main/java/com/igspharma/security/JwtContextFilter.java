package com.igspharma.security;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.common.web.RequestTracingFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * Après validation du JWT : positionne le {@link TenantContext} (pharmacie + acteur) et le MDC
 * des journaux. Pour la console, aucun tenant n'est positionné par défaut (accès explicite).
 */
public class JwtContextFilter extends OncePerRequestFilter {

    private final boolean platform;

    public JwtContextFilter(boolean platform) {
        this.platform = platform;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken token) {
            Jwt jwt = token.getToken();
            UUID actorId = UUID.fromString(jwt.getSubject());
            String name = jwt.getClaimAsString(Claims.NAME);
            if (platform) {
                TenantContext.set(new TenantContext.State(null, null, false,
                        TenantContext.ActorType.PLATFORM_USER, actorId, name));
                MDC.put(RequestTracingFilter.MDC_TENANT, "console");
            } else {
                String tid = jwt.getClaimAsString(Claims.TENANT_ID);
                String tcode = jwt.getClaimAsString(Claims.TENANT_CODE);
                TenantContext.set(new TenantContext.State(UUID.fromString(tid), tcode, false,
                        TenantContext.ActorType.USER, actorId, name));
                MDC.put(RequestTracingFilter.MDC_TENANT, tcode);
            }
            MDC.put(RequestTracingFilter.MDC_USER, name);
        }
        chain.doFilter(request, response);
    }
}
