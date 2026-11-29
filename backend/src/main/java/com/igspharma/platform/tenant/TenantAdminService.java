package com.igspharma.platform.tenant;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.iam.user.RoleAdminService;
import com.igspharma.iam.user.UserDtos;
import com.igspharma.iam.user.UserManagementService;
import com.igspharma.platform.branding.TenantBranding;
import com.igspharma.platform.branding.TenantBrandingRepository;
import com.igspharma.platform.currency.CurrencyDenomination;
import com.igspharma.platform.currency.CurrencyRepository;
import com.igspharma.platform.currency.DenominationRepository;
import com.igspharma.platform.currency.TenantDenomination;
import com.igspharma.platform.currency.TenantDenominationRepository;
import com.igspharma.platform.tenant.TenantDtos.TenantResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Gestion des pharmacies par l'équipe backoffice (console). */
@Service
@RequiredArgsConstructor
public class TenantAdminService {

    public static final List<String> DEFAULT_MODULES = List.of("POS", "STOCK", "INVENTORY", "PURCHASING",
            "THIRD_PARTY", "FINANCE", "HR", "CONSERVATION", "MOBILE", "OFFLINE");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final TenantRepository tenants;
    private final CurrencyRepository currencies;
    private final DenominationRepository denominations;
    private final TenantDenominationRepository tenantDenominations;
    private final TenantBrandingRepository brandings;
    private final RoleAdminService roleAdmin;
    private final UserManagementService userManagement;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final com.igspharma.pos.ReadingService readings;
    private final com.igspharma.purchasing.SupplierService supplierSetup;
    private final com.igspharma.finance.TreasuryService treasurySetup;

    @Transactional(readOnly = true)
    public PageResponse<TenantResponse> search(String q, Tenant.Status status, Pageable pageable) {
        return PageResponse.of(tenants.search(q == null || q.isBlank() ? null : q.trim(), status, pageable),
                TenantResponse::of);
    }

    @Transactional(readOnly = true)
    public TenantResponse get(UUID id) {
        return TenantResponse.of(load(id));
    }

    /**
     * Crée la pharmacie puis, dans son contexte RLS : profils (copie des modèles), coupures de la
     * devise, identité visuelle, compte titulaire. Tout est fait dans une seule transaction.
     */
    @Transactional
    public TenantDtos.CreatedTenantResponse create(TenantDtos.CreateTenantRequest req) {
        String code = req.code() == null || req.code().isBlank() ? generateCode(req.info().city()) : req.code().trim();
        if (tenants.existsByCodeIgnoreCase(code)) {
            throw new ApiException(ErrorCode.TENANT_CODE_TAKEN);
        }
        String currency = req.currencyCode() == null ? "XOF" : req.currencyCode();
        if (!currencies.existsById(currency)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Devise inconnue : " + currency);
        }
        Tenant t = new Tenant();
        t.setCode(code);
        applyInfo(t, req.info());
        t.setDefaultLanguage(req.defaultLanguage() == null ? "fr" : req.defaultLanguage());
        t.setCurrencyCode(currency);
        t.setTimezone(req.timezone() == null ? "Africa/Dakar" : req.timezone());
        t.setModules(new ArrayList<>(req.modules() == null || req.modules().isEmpty() ? DEFAULT_MODULES : req.modules()));
        t.setMaxUsers(req.maxUsers());
        t.setMaxDevices(req.maxDevices());
        t.setStatus(Tenant.Status.TRIAL);
        if (req.subscription() != null) {
            applySubscription(t, req.subscription());
        }
        tenants.saveAndFlush(t);

        UserDtos.CreatedUserResponse owner = TenantContext.asTenant(t.getId(), t.getCode(), () -> {
            roleAdmin.copyTemplates();
            initDenominations(t.getId(), currency);
            TenantBranding b = new TenantBranding();
            b.setTenantId(t.getId());
            b.setPrimaryColor("#1B475D");
            b.setSecondaryColor("#C9D46C");
            b.setDocumentColor("#1B475D");
            brandings.save(b);
            readings.ensureDefaults();
            supplierSetup.ensureFromReference();
            treasurySetup.ensureDefaults();
            OwnerAccount o = new OwnerAccount(req.owner());
            return userManagement.createInitialOwner(t, o.username(), o.firstName(), o.lastName(), o.email(), o.phone());
        });
        audit.record(t.getId(), "TENANT_CREATED", "Tenant", t.getId(), Map.of("code", t.getCode(), "name", t.getName()));
        return new TenantDtos.CreatedTenantResponse(TenantResponse.of(t), owner);
    }

    private record OwnerAccount(String username, String firstName, String lastName, String email, String phone) {
        OwnerAccount(TenantDtos.OwnerRequest r) {
            this(r.username(), r.firstName(), r.lastName(), r.email(), r.phone());
        }
    }

    @Transactional
    public TenantResponse updateInfo(UUID id, TenantDtos.TenantInfoRequest req) {
        Tenant t = load(id);
        applyInfo(t, req);
        tenants.save(t);
        audit.record(id, "TENANT_INFO_UPDATED", "Tenant", id, Map.of());
        return TenantResponse.of(t);
    }

    @Transactional
    public TenantResponse updateSettings(UUID id, TenantDtos.SettingsRequest req) {
        Tenant t = load(id);
        Map<String, Object> changes = new LinkedHashMap<>();
        if (req.defaultLanguage() != null) {
            t.setDefaultLanguage(req.defaultLanguage());
            changes.put("defaultLanguage", req.defaultLanguage());
        }
        if (req.allowUserLanguage() != null) {
            t.setAllowUserLanguage(req.allowUserLanguage());
        }
        if (req.currencyCode() != null && !req.currencyCode().equals(t.getCurrencyCode())) {
            if (!currencies.existsById(req.currencyCode())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Devise inconnue : " + req.currencyCode());
            }
            if (hasFinancialData(t.getId())) {
                throw new ApiException(ErrorCode.CURRENCY_LOCKED);
            }
            t.setCurrencyCode(req.currencyCode());
            TenantContext.asTenant(t.getId(), t.getCode(), () -> {
                tenantDenominations.deleteByTenantId(t.getId());
                initDenominations(t.getId(), req.currencyCode());
            });
            changes.put("currencyCode", req.currencyCode());
        }
        if (req.timezone() != null) {
            t.setTimezone(req.timezone());
        }
        if (req.modules() != null) {
            t.setModules(new ArrayList<>(req.modules()));
            changes.put("modules", req.modules());
        }
        if (req.maxUsers() != null) {
            t.setMaxUsers(req.maxUsers());
        }
        if (req.maxDevices() != null) {
            t.setMaxDevices(req.maxDevices());
        }
        if (req.attendanceRadiusM() != null) {
            t.setAttendanceRadiusM(req.attendanceRadiusM());
        }
        if (req.offlineMaxHours() != null) {
            changes.put("offlineMaxHours", req.offlineMaxHours());
            t.setOfflineMaxHours(req.offlineMaxHours());
        }
        tenants.save(t);
        audit.record(id, "TENANT_SETTINGS_UPDATED", "Tenant", id, changes);
        return TenantResponse.of(t);
    }

    /** Abonnement : ajustement manuel des dates (aucune suspension automatique). */
    @Transactional
    public TenantResponse updateSubscription(UUID id, TenantDtos.SubscriptionRequest req) {
        Tenant t = load(id);
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("start", String.valueOf(t.getSubscriptionStart()));
        before.put("end", String.valueOf(t.getSubscriptionEnd()));
        applySubscription(t, req);
        tenants.save(t);
        audit.record(id, "TENANT_SUBSCRIPTION_UPDATED", "Tenant", id, Map.of("before", before,
                "start", String.valueOf(req.start()), "end", String.valueOf(req.end()),
                "plan", String.valueOf(req.plan()), "amount", String.valueOf(req.amount())));
        return TenantResponse.of(t);
    }

    @Transactional
    public TenantResponse activate(UUID id) {
        Tenant t = load(id);
        t.setStatus(Tenant.Status.ACTIVE);
        t.setStatusReason(null);
        tenants.save(t);
        audit.record(id, "TENANT_ACTIVATED", "Tenant", id, Map.of());
        return TenantResponse.of(t);
    }

    /** Désactivation manuelle : les sessions en cours sont coupées. */
    @Transactional
    public TenantResponse deactivate(UUID id, String reason) {
        Tenant t = load(id);
        t.setStatus(Tenant.Status.INACTIVE);
        t.setStatusReason(reason);
        tenants.save(t);
        jdbc.update("update refresh_tokens set revoked_at = now(), revoked_reason = 'TENANT_INACTIVE' "
                + "where tenant_id = ? and revoked_at is null", id);
        audit.record(id, "TENANT_DEACTIVATED", "Tenant", id, Map.of("reason", String.valueOf(reason)));
        return TenantResponse.of(t);
    }

    @Transactional(readOnly = true)
    public List<TenantDtos.SubscriptionAlert> expiredSubscriptions() {
        LocalDate today = LocalDate.now();
        return tenants.findExpiredNotUpdated(today).stream()
                .map(t -> new TenantDtos.SubscriptionAlert(t.getId(), t.getCode(), t.getName(), t.getSubscriptionEnd(),
                        ChronoUnit.DAYS.between(t.getSubscriptionEnd(), today), t.getStatus()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<TenantDtos.SubscriptionAlert> expiringSubscriptions(int days) {
        LocalDate today = LocalDate.now();
        return tenants.findExpiringBetween(today, today.plusDays(days)).stream()
                .map(t -> new TenantDtos.SubscriptionAlert(t.getId(), t.getCode(), t.getName(), t.getSubscriptionEnd(),
                        -ChronoUnit.DAYS.between(today, t.getSubscriptionEnd()), t.getStatus()))
                .toList();
    }

    public Tenant load(UUID id) {
        return tenants.findById(id).orElseThrow(() -> new ApiException(ErrorCode.TENANT_NOT_FOUND));
    }

    // -------------------------------------------------------------- utilitaires

    void initDenominations(UUID tenantId, String currency) {
        for (CurrencyDenomination d : denominations.findByCurrencyCodeOrderBySortOrder(currency)) {
            TenantDenomination td = new TenantDenomination();
            td.setTenantId(tenantId);
            td.setDenominationId(d.getId());
            td.setEnabled(d.isInCirculation());
            td.setSortOrder(d.getSortOrder());
            tenantDenominations.save(td);
        }
    }

    private boolean hasFinancialData(UUID tenantId) {
        Long n = TenantContext.asTenant(tenantId, null, () ->
                jdbc.queryForObject("select count(*) from stock_movements", Long.class));
        return n != null && n > 0;
    }

    private String generateCode(String city) {
        String prefix = city == null || city.isBlank() ? "SN"
                : city.replaceAll("[^A-Za-z]", "").toUpperCase();
        prefix = prefix.length() > 3 ? prefix.substring(0, 3) : (prefix.isEmpty() ? "SN" : prefix);
        for (int i = 0; i < 20; i++) {
            String code = "PH-" + prefix + "-" + String.format("%04d", RANDOM.nextInt(10000));
            if (!tenants.existsByCodeIgnoreCase(code)) {
                return code;
            }
        }
        throw new ApiException(ErrorCode.CONFLICT, "Impossible de générer un code pharmacie unique");
    }

    private static void applyInfo(Tenant t, TenantDtos.TenantInfoRequest i) {
        t.setName(i.name().trim());
        t.setLegalName(i.legalName());
        t.setArreteNumber(i.arreteNumber());
        t.setAuthorizationDate(i.authorizationDate());
        t.setDpmNumber(i.dpmNumber());
        t.setNinea(i.ninea());
        t.setRcNumber(i.rcNumber());
        t.setAddress(i.address());
        t.setCity(i.city());
        t.setRegion(i.region());
        t.setPhone(i.phone());
        t.setPhone2(i.phone2());
        t.setEmail(i.email());
        t.setWebsite(i.website());
        t.setLatitude(i.latitude());
        t.setLongitude(i.longitude());
    }

    private static void applySubscription(Tenant t, TenantDtos.SubscriptionRequest s) {
        if (s.start() != null && s.end() != null && s.end().isBefore(s.start())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La date de fin précède la date de début");
        }
        t.setSubscriptionPlan(s.plan());
        t.setSubscriptionStart(s.start());
        t.setSubscriptionEnd(s.end());
        t.setSubscriptionAmount(s.amount());
        t.setSubscriptionNotes(s.notes());
    }
}
