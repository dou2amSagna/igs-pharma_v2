package com.igspharma.platform.tenant;

import com.igspharma.iam.user.UserDtos;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class TenantDtos {

    private TenantDtos() {
    }

    public record TenantInfoRequest(
            @NotBlank @Size(max = 160) String name,
            @Size(max = 200) String legalName,
            @Size(max = 60) String arreteNumber,
            LocalDate authorizationDate,
            @Size(max = 60) String dpmNumber,
            @Size(max = 40) String ninea,
            @Size(max = 60) String rcNumber,
            @Size(max = 300) String address,
            @Size(max = 100) String city,
            @Size(max = 100) String region,
            @Size(max = 40) String phone,
            @Size(max = 40) String phone2,
            @Email @Size(max = 160) String email,
            @Size(max = 160) String website,
            Double latitude,
            Double longitude) {
    }

    @Schema(description = "Compte titulaire créé avec la pharmacie (mot de passe provisoire envoyé par email)")
    public record OwnerRequest(
            @NotBlank @Size(min = 3, max = 60) @Pattern(regexp = "^[A-Za-z0-9._-]+$") String username,
            @NotBlank String firstName,
            @NotBlank String lastName,
            @Email String email,
            String phone) {
    }

    public record CreateTenantRequest(
            @Schema(description = "Code pharmacie ; généré automatiquement si absent", example = "PH-DKR-0042")
            @Pattern(regexp = "^[A-Z0-9-]{3,30}$") String code,
            @NotNull @Valid TenantInfoRequest info,
            @Schema(example = "fr") @Pattern(regexp = "^(fr|en|es|ar)$") String defaultLanguage,
            @Schema(example = "XOF") String currencyCode,
            @Schema(example = "Africa/Dakar") String timezone,
            List<String> modules,
            @Min(1) Integer maxUsers,
            @Min(1) Integer maxDevices,
            @Valid SubscriptionRequest subscription,
            @NotNull @Valid OwnerRequest owner) {
    }

    public record SettingsRequest(
            @Pattern(regexp = "^(fr|en|es|ar)$") String defaultLanguage,
            Boolean allowUserLanguage,
            String currencyCode,
            String timezone,
            List<String> modules,
            @Min(1) Integer maxUsers,
            @Min(1) Integer maxDevices,
            @Min(50) @jakarta.validation.constraints.Max(300) Integer attendanceRadiusM,
            @Min(1) @jakarta.validation.constraints.Max(720) Integer offlineMaxHours) {
    }

    @Schema(description = "Abonnement géré manuellement par l'équipe backoffice")
    public record SubscriptionRequest(String plan, LocalDate start, LocalDate end, Long amount,
                                      @Size(max = 1000) String notes) {
    }

    public record StatusRequest(@Size(max = 300) String reason) {
    }

    public record TenantResponse(UUID id, String code, String name, String legalName, String arreteNumber,
                                 LocalDate authorizationDate, String dpmNumber, String ninea, String rcNumber,
                                 String address, String city, String region, String country, String phone,
                                 String phone2, String email, String website, Double latitude, Double longitude,
                                 Tenant.Status status, String statusReason, String defaultLanguage,
                                 boolean allowUserLanguage, String currencyCode, String timezone,
                                 String subscriptionPlan, LocalDate subscriptionStart, LocalDate subscriptionEnd,
                                 Long subscriptionAmount, String subscriptionNotes, boolean subscriptionExpired,
                                 List<String> modules, Integer maxUsers, Integer maxDevices, int attendanceRadiusM,
                                 Instant createdAt, Instant updatedAt, int offlineMaxHours) {
        public static TenantResponse of(Tenant t) {
            return new TenantResponse(t.getId(), t.getCode(), t.getName(), t.getLegalName(), t.getArreteNumber(),
                    t.getAuthorizationDate(), t.getDpmNumber(), t.getNinea(), t.getRcNumber(), t.getAddress(),
                    t.getCity(), t.getRegion(), t.getCountry(), t.getPhone(), t.getPhone2(), t.getEmail(),
                    t.getWebsite(), t.getLatitude(), t.getLongitude(), t.getStatus(), t.getStatusReason(),
                    t.getDefaultLanguage(), t.isAllowUserLanguage(), t.getCurrencyCode(), t.getTimezone(),
                    t.getSubscriptionPlan(), t.getSubscriptionStart(), t.getSubscriptionEnd(),
                    t.getSubscriptionAmount(), t.getSubscriptionNotes(), t.isSubscriptionExpired(LocalDate.now()),
                    List.copyOf(t.getModules()), t.getMaxUsers(), t.getMaxDevices(), t.getAttendanceRadiusM(),
                    t.getCreatedAt(), t.getUpdatedAt(), t.getOfflineMaxHours());
        }
    }

    public record CreatedTenantResponse(TenantResponse tenant, UserDtos.CreatedUserResponse owner) {
    }

    public record SubscriptionAlert(UUID tenantId, String code, String name, LocalDate subscriptionEnd,
                                    long daysOverdue, Tenant.Status status) {
    }
}
