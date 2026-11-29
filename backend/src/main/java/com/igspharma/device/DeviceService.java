package com.igspharma.device;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.common.util.Tokens;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Appareils : enregistrement par QR, appareil de référence (position GPS pour le pointage). */
@Service
@RequiredArgsConstructor
public class DeviceService {

    private static final Duration ENROLLMENT_TTL = Duration.ofMinutes(15);

    public record DeviceResponse(UUID id, String name, Device.Kind kind, boolean reference, Double latitude,
                                 Double longitude, boolean approved, Instant lastSeenAt, Instant createdAt) {
        static DeviceResponse of(Device d) {
            return new DeviceResponse(d.getId(), d.getName(), d.getKind(), d.isReference(), d.getLatitude(),
                    d.getLongitude(), d.isApproved(), d.getLastSeenAt(), d.getCreatedAt());
        }
    }

    public record EnrollmentResponse(String token, Instant expiresAt, String qrPayload) {
    }

    public record EnrollRequest(@NotBlank String token, @NotBlank @Size(max = 100) String name) {
    }

    public record EnrolledResponse(UUID deviceId, String tenantCode, String tenantName, Device.Kind kind) {
    }

    public record ReferenceLocationRequest(@NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
                                           @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude) {
    }

    private final DeviceRepository devices;
    private final DeviceEnrollmentRepository enrollments;
    private final TenantRepository tenants;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public List<DeviceResponse> list() {
        return devices.findAllByOrderByName().stream().map(DeviceResponse::of).toList();
    }

    /** Génère un jeton à usage unique (15 min) à afficher sous forme de QR. */
    @Transactional
    public EnrollmentResponse createEnrollment(Device.Kind kind) {
        UUID tenantId = TenantContext.requireTenantId();
        Tenant tenant = tenants.findById(tenantId).orElseThrow(() -> new ApiException(ErrorCode.TENANT_NOT_FOUND));
        String raw = Tokens.randomToken();
        DeviceEnrollment e = new DeviceEnrollment();
        e.setId(UUID.randomUUID());
        e.setTenantId(tenantId);
        e.setTokenHash(Tokens.sha256(raw));
        e.setKind(kind == null ? Device.Kind.MOBILE : kind);
        e.setExpiresAt(Instant.now().plus(ENROLLMENT_TTL));
        e.setCreatedBy(TenantContext.actorName());
        e.setCreatedAt(Instant.now());
        enrollments.save(e);
        audit.record("DEVICE_ENROLLMENT_CREATED", "Device", e.getId(), Map.of("kind", e.getKind().name()));
        String payload = "igs://enroll?tenant=" + tenant.getCode() + "&token=" + raw;
        return new EnrollmentResponse(raw, e.getExpiresAt(), payload);
    }

    /** Étape 1 (sans contexte) : validation du jeton, renvoie la pharmacie concernée. */
    @Transactional(noRollbackFor = ApiException.class)
    public DeviceEnrollment consumeEnrollment(String rawToken) {
        DeviceEnrollment e = enrollments.findByTokenHash(Tokens.sha256(rawToken))
                .orElseThrow(() -> new ApiException(ErrorCode.ENROLLMENT_INVALID));
        if (e.getUsedAt() != null || e.getExpiresAt().isBefore(Instant.now())) {
            throw new ApiException(ErrorCode.ENROLLMENT_INVALID);
        }
        e.setUsedAt(Instant.now());
        enrollments.save(e);
        return e;
    }

    /** Étape 2 (dans le contexte de la pharmacie) : création de l'appareil. */
    @Transactional
    public EnrolledResponse registerDevice(DeviceEnrollment e, String name, String userAgent) {
        Tenant tenant = tenants.findById(e.getTenantId()).orElseThrow(() -> new ApiException(ErrorCode.TENANT_NOT_FOUND));
        if (tenant.getMaxDevices() != null && devices.count() >= tenant.getMaxDevices()) {
            throw new ApiException(ErrorCode.CONFLICT, "Nombre maximal d'appareils atteint");
        }
        Device d = new Device();
        d.setName(name.trim());
        d.setKind(e.getKind());
        d.setUserAgent(userAgent == null ? null : userAgent.substring(0, Math.min(300, userAgent.length())));
        d.setLastSeenAt(Instant.now());
        devices.save(d);
        e.setDeviceId(d.getId());
        enrollments.save(e);
        audit.record("DEVICE_ENROLLED", "Device", d.getId(), Map.of("name", d.getName(), "kind", d.getKind().name()));
        return new EnrolledResponse(d.getId(), tenant.getCode(), tenant.getName(), d.getKind());
    }

    /** Définit l'appareil de référence (caisse principale) et sa position. */
    @Transactional
    public DeviceResponse setReference(UUID deviceId, ReferenceLocationRequest req) {
        Device d = devices.findById(deviceId).orElseThrow(() -> ApiException.notFound("Appareil"));
        devices.findByReferenceTrue().filter(r -> !r.getId().equals(deviceId)).ifPresent(r -> {
            r.setReference(false);
            devices.saveAndFlush(r);
        });
        d.setReference(true);
        d.setLatitude(req.latitude());
        d.setLongitude(req.longitude());
        devices.save(d);
        audit.record("DEVICE_REFERENCE_SET", "Device", d.getId(), Map.of("latitude", req.latitude(),
                "longitude", req.longitude()));
        return DeviceResponse.of(d);
    }

    @Transactional
    public DeviceResponse setApproved(UUID deviceId, boolean approved) {
        Device d = devices.findById(deviceId).orElseThrow(() -> ApiException.notFound("Appareil"));
        d.setApproved(approved);
        devices.save(d);
        audit.record(approved ? "DEVICE_APPROVED" : "DEVICE_BLOCKED", "Device", d.getId(), Map.of());
        return DeviceResponse.of(d);
    }
}
