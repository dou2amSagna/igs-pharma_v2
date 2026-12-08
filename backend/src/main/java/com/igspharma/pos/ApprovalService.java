package com.igspharma.pos;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.security.Claims;
import com.igspharma.security.JwtService;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Service;

/**
 * Vérifie un jeton de validation émis par {@code POST /api/v1/auth/approvals} (identifiant + PIN d'un
 * responsable). Le jeton doit porter le droit demandé et appartenir à la pharmacie courante.
 */
@Service
public class ApprovalService {

    public record Approval(String approverId, String permission) {
    }

    private final JwtDecoder decoder;

    public ApprovalService(JwtService jwtService) {
        this.decoder = jwtService.decoderFor("igs-approval");
    }

    /** @return l'identifiant du responsable, ou lève APPROVAL_REQUIRED / APPROVAL_INVALID. */
    public Approval require(String token, String permission) {
        if (token == null || token.isBlank()) {
            throw new ApiException(ErrorCode.APPROVAL_REQUIRED, ErrorCode.APPROVAL_REQUIRED.defaultMessage(),
                    java.util.Map.of("permission", permission));
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(token);
        } catch (JwtException e) {
            throw new ApiException(ErrorCode.APPROVAL_INVALID, ErrorCode.APPROVAL_INVALID.defaultMessage(),
                    java.util.Map.of("permission", permission));
        }
        String tid = jwt.getClaimAsString(Claims.TENANT_ID);
        if (!permission.equals(jwt.getClaimAsString("perm")) || tid == null
                || !tid.equals(String.valueOf(TenantContext.tenantId()))) {
            throw new ApiException(ErrorCode.APPROVAL_INVALID, ErrorCode.APPROVAL_INVALID.defaultMessage(),
                    java.util.Map.of("permission", permission));
        }
        return new Approval(jwt.getSubject(), permission);
    }

    /** Le vendeur a le droit, sinon un jeton de validation est exigé. Renvoie le valideur éventuel. */
    public String check(SellerContext seller, String permission, String approvalToken) {
        if (seller.has(permission)) {
            return null;
        }
        return require(approvalToken, permission).approverId();
    }
}
