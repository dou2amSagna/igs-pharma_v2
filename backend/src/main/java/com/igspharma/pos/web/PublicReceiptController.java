package com.igspharma.pos.web;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.ReceiptSigner;
import com.igspharma.pos.domain.PosEnums;
import com.igspharma.pos.domain.Sale;
import com.igspharma.pos.domain.SaleRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

/** Vérification publique d'un reçu via son QR code (aucune donnée de santé exposée). */
@Tag(name = "Public", description = "Vérification d'authenticité des reçus (QR)")
@RestController
@RequestMapping("/api/v1/public/receipts")
@RequiredArgsConstructor
public class PublicReceiptController {

    public record ReceiptCheck(boolean authentic, String pharmacy, String number, Instant date, long total,
                               PosEnums.SaleStatus status) {
    }

    private final ReceiptSigner signer;
    private final SaleRepository sales;
    private final TenantRepository tenants;

    @Operation(summary = "Vérifier un reçu (identifiant + signature du QR)")
    @GetMapping("/{saleId}")
    public ReceiptCheck verify(@PathVariable UUID saleId, @RequestParam("s") String signature) {
        if (!signer.verify(saleId, signature)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Reçu inconnu");
        }
        Sale s = TenantContext.asPlatform(() -> sales.findById(saleId))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Reçu inconnu"));
        String pharmacy = tenants.findById(s.getTenantId()).map(t -> t.getName()).orElse("");
        return new ReceiptCheck(true, pharmacy, s.getNumber(), s.getCompletedAt(), s.getTotal(), s.getStatus());
    }
}
