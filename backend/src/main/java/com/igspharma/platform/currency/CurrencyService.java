package com.igspharma.platform.currency;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Devises et coupures (console) ; coupures activées par pharmacie (comptage de caisse). */
@Service
@RequiredArgsConstructor
public class CurrencyService {

    public record CurrencyRequest(@NotBlank @Pattern(regexp = "^[A-Z]{3}$") String code, @NotBlank String name,
                                  @NotBlank String symbol, @Min(0) short decimals,
                                  @Pattern(regexp = "^(BEFORE|AFTER)$") String symbolPosition) {
    }

    public record DenominationRequest(@NotNull CurrencyDenomination.Kind kind, @Positive long value,
                                      @NotBlank String label, int sortOrder, boolean inCirculation) {
    }

    public record DenominationResponse(UUID id, String currencyCode, CurrencyDenomination.Kind kind, long value,
                                       String label, int sortOrder, boolean inCirculation) {
        static DenominationResponse of(CurrencyDenomination d) {
            return new DenominationResponse(d.getId(), d.getCurrencyCode(), d.getKind(), d.getValue(), d.getLabel(),
                    d.getSortOrder(), d.isInCirculation());
        }
    }

    public record CurrencyResponse(String code, String name, String symbol, short decimals, String symbolPosition,
                                   boolean active, List<DenominationResponse> denominations) {
    }

    public record TenantDenominationSetting(@NotNull UUID denominationId, boolean enabled, int sortOrder) {
    }

    public record TenantDenominationResponse(UUID denominationId, CurrencyDenomination.Kind kind, long value,
                                             String label, boolean enabled, int sortOrder) {
    }

    private final CurrencyRepository currencies;
    private final DenominationRepository denominations;
    private final TenantDenominationRepository tenantDenominations;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public List<CurrencyResponse> list() {
        return currencies.findAll().stream().map(this::toResponse).toList();
    }

    @Transactional
    public CurrencyResponse create(CurrencyRequest req) {
        if (currencies.existsById(req.code())) {
            throw new ApiException(ErrorCode.CONFLICT, "Devise déjà existante");
        }
        Currency c = new Currency();
        c.setCode(req.code());
        c.setName(req.name());
        c.setSymbol(req.symbol());
        c.setDecimals(req.decimals());
        c.setSymbolPosition(req.symbolPosition() == null ? "AFTER" : req.symbolPosition());
        currencies.save(c);
        audit.record(null, "CURRENCY_CREATED", "Currency", c.getCode(), Map.of("name", c.getName()));
        return toResponse(c);
    }

    @Transactional
    public DenominationResponse addDenomination(String currencyCode, DenominationRequest req) {
        if (!currencies.existsById(currencyCode)) {
            throw ApiException.notFound("Devise");
        }
        if (denominations.existsByCurrencyCodeAndKindAndValue(currencyCode, req.kind(), req.value())) {
            throw new ApiException(ErrorCode.CONFLICT, "Coupure déjà existante");
        }
        CurrencyDenomination d = new CurrencyDenomination();
        d.setCurrencyCode(currencyCode);
        apply(d, req);
        denominations.save(d);
        audit.record(null, "DENOMINATION_ADDED", "Currency", currencyCode, Map.of("value", req.value(), "kind", req.kind()));
        return DenominationResponse.of(d);
    }

    @Transactional
    public DenominationResponse updateDenomination(UUID id, DenominationRequest req) {
        CurrencyDenomination d = denominations.findById(id).orElseThrow(() -> ApiException.notFound("Coupure"));
        apply(d, req);
        denominations.save(d);
        audit.record(null, "DENOMINATION_UPDATED", "Currency", d.getCurrencyCode(), Map.of("id", id.toString()));
        return DenominationResponse.of(d);
    }

    /** Coupures de la pharmacie courante (toutes, avec leur état d'activation). */
    @Transactional(readOnly = true)
    public List<TenantDenominationResponse> tenantDenominations() {
        UUID tenantId = TenantContext.requireTenantId();
        Map<UUID, CurrencyDenomination> all = denominations.findAll().stream()
                .collect(java.util.stream.Collectors.toMap(CurrencyDenomination::getId, d -> d));
        return tenantDenominations.findByTenantId(tenantId).stream()
                .sorted(java.util.Comparator.comparingInt(TenantDenomination::getSortOrder))
                .map(td -> {
                    CurrencyDenomination d = all.get(td.getDenominationId());
                    return new TenantDenominationResponse(d.getId(), d.getKind(), d.getValue(), d.getLabel(),
                            td.isEnabled(), td.getSortOrder());
                })
                .toList();
    }

    /** Coupures activées : celles proposées au comptage à l'ouverture et à la fermeture de caisse. */
    @Transactional(readOnly = true)
    public List<DenominationResponse> enabledForCurrentTenant() {
        return tenantDenominations.findEnabledForTenant(TenantContext.requireTenantId()).stream()
                .map(DenominationResponse::of).toList();
    }

    @Transactional
    public List<TenantDenominationResponse> updateTenantDenominations(List<TenantDenominationSetting> settings) {
        UUID tenantId = TenantContext.requireTenantId();
        for (TenantDenominationSetting s : settings) {
            TenantDenomination td = tenantDenominations.findById(new TenantDenomination.Key(tenantId, s.denominationId()))
                    .orElseThrow(() -> ApiException.notFound("Coupure"));
            td.setEnabled(s.enabled());
            td.setSortOrder(s.sortOrder());
            tenantDenominations.save(td);
        }
        audit.record("TENANT_DENOMINATIONS_UPDATED", "Tenant", tenantId, Map.of("count", settings.size()));
        return tenantDenominations();
    }

    private static void apply(CurrencyDenomination d, DenominationRequest req) {
        d.setKind(req.kind());
        d.setValue(req.value());
        d.setLabel(req.label());
        d.setSortOrder(req.sortOrder());
        d.setInCirculation(req.inCirculation());
    }

    private CurrencyResponse toResponse(Currency c) {
        return new CurrencyResponse(c.getCode(), c.getName(), c.getSymbol(), c.getDecimals(), c.getSymbolPosition(),
                c.isActive(), denominations.findByCurrencyCodeOrderBySortOrder(c.getCode()).stream()
                .map(DenominationResponse::of).toList());
    }
}
