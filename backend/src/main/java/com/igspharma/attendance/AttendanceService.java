package com.igspharma.attendance;

import com.igspharma.attendance.AttendanceRecord.Kind;
import com.igspharma.attendance.AttendanceRecord.LocationStatus;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.persistence.IdempotencyLocks;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.device.Device;
import com.igspharma.device.DeviceRepository;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.notification.NotificationService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pointage géolocalisé (§9.3) : le QR tournant de la caisse principale prouve la présence, la
 * position GPS sert de second contrôle. La distance est calculée côté serveur ; hors zone (au-delà
 * du rayon, marge de précision comprise) ou sans position, le pointage est enregistré mais signalé
 * au titulaire.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AttendanceService {

    /** Marge maximale accordée à la précision GPS déclarée par le mobile. */
    static final double MAX_ACCURACY_MARGIN_M = 100;

    public record CheckRequest(
            @NotNull UUID clientUuid,
            @NotNull Kind kind,
            @NotNull @Size(max = 200) String qrPayload,
            @DecimalMin("-90") @DecimalMax("90") Double latitude,
            @DecimalMin("-180") @DecimalMax("180") Double longitude,
            @PositiveOrZero Double accuracyM,
            @Size(max = 300) String note) {
    }

    public record RecordResponse(UUID id, UUID userId, String userName, Kind kind, Instant recordedAt,
                                 LocationStatus locationStatus, Integer distanceM, int radiusM, boolean qrVerified,
                                 String note) {
        static RecordResponse of(AttendanceRecord a) {
            return new RecordResponse(a.getId(), a.getUserId(), a.getUserName(), a.getKind(), a.getRecordedAt(),
                    a.getLocationStatus(), a.getDistanceM(), a.getRadiusM(), a.isQrVerified(), a.getNote());
        }
    }

    public record PresenceLine(UUID userId, String userName, boolean present, Instant firstIn, Instant lastEvent,
                               long workedMinutes, int anomalies) {
    }

    public record ReferencePoint(Double latitude, Double longitude, int radiusM, String source) {
    }

    private final AttendanceRepository records;
    private final AttendanceQr qr;
    private final DeviceRepository devices;
    private final TenantRepository tenants;
    private final UserRepository users;
    private final NotificationService notifications;
    private final AuditService audit;
    private final IdempotencyLocks idempotency;
    private final PlatformTransactionManager txManager;

    @Value("${igs.attendance.location-retention-days:90}")
    private int locationRetentionDays;

    // --------------------------------------------------------------- QR et repère

    /** QR à afficher : uniquement sur l'appareil de référence (caisse principale), approuvé. */
    @Transactional(readOnly = true)
    public AttendanceQr.Code currentQr(UUID deviceId) {
        Device reference = devices.findByReferenceTrue()
                .orElseThrow(() -> new ApiException(ErrorCode.CONFLICT, "Aucun appareil de référence défini"));
        if (deviceId == null || !reference.getId().equals(deviceId) || !reference.isApproved()) {
            throw new ApiException(ErrorCode.ATTENDANCE_DEVICE_NOT_REFERENCE);
        }
        Tenant t = tenant();
        return qr.current(t.getId(), t.getCode());
    }

    @Transactional(readOnly = true)
    public ReferencePoint referencePoint() {
        Tenant t = tenant();
        Device reference = devices.findByReferenceTrue().orElse(null);
        if (reference != null && reference.getLatitude() != null && reference.getLongitude() != null) {
            return new ReferencePoint(reference.getLatitude(), reference.getLongitude(), t.getAttendanceRadiusM(),
                    "DEVICE");
        }
        if (t.getLatitude() != null && t.getLongitude() != null) {
            return new ReferencePoint(t.getLatitude(), t.getLongitude(), t.getAttendanceRadiusM(), "PHARMACY");
        }
        return new ReferencePoint(null, null, t.getAttendanceRadiusM(), "NONE");
    }

    // ------------------------------------------------------------------ pointage

    @Transactional
    public RecordResponse check(CheckRequest req, UUID deviceId, String channel) {
        idempotency.lock("attendance", req.clientUuid());
        var existing = records.findByClientUuid(req.clientUuid());
        if (existing.isPresent()) {
            return RecordResponse.of(existing.get()); // renvoi du même pointage
        }
        Tenant t = tenant();
        boolean shortCode = AttendanceQr.isShortCode(req.qrPayload());
        if (shortCode && tooManyFailures(TenantContext.actorId())) {
            throw new ApiException(ErrorCode.ATTENDANCE_QR_INVALID,
                    "Trop de codes erronés : attendez quelques minutes ou scannez le QR affiché sur la caisse principale");
        }
        if (!qr.verify(t.getId(), t.getCode(), req.qrPayload())) {
            if (shortCode) {
                recordFailure(TenantContext.actorId());
            }
            audit.record("ATTENDANCE_QR_REJECTED", "User", TenantContext.actorId(), Map.of("kind", req.kind().name(),
                    "mode", shortCode ? "CODE" : "QR"));
            throw new ApiException(ErrorCode.ATTENDANCE_QR_INVALID);
        }
        UUID userId = TenantContext.actorId();
        User user = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        checkSequence(userId, req.kind());

        AttendanceRecord a = new AttendanceRecord();
        a.setId(UUID.randomUUID());
        a.setUserId(userId);
        a.setUserName(user.fullName());
        a.setKind(req.kind());
        a.setRecordedAt(Instant.now());
        a.setClientUuid(req.clientUuid());
        a.setDeviceId(deviceId);
        a.setChannel(channel);
        a.setQrVerified(true);
        a.setNote(req.note());
        ReferencePoint ref = referencePoint();
        a.setRadiusM(ref.radiusM());
        if (req.latitude() == null || req.longitude() == null) {
            a.setLocationStatus(LocationStatus.NO_POSITION);
        } else {
            a.setLatitude(req.latitude());
            a.setLongitude(req.longitude());
            a.setAccuracyM(req.accuracyM());
            if (ref.latitude() == null) {
                a.setLocationStatus(LocationStatus.NO_REFERENCE);
            } else {
                double d = AttendanceQr.distanceMeters(ref.latitude(), ref.longitude(), req.latitude(), req.longitude());
                double margin = Math.min(req.accuracyM() == null ? 0 : req.accuracyM(), MAX_ACCURACY_MARGIN_M);
                a.setDistanceM((int) Math.round(d));
                a.setLocationStatus(d - margin > ref.radiusM() ? LocationStatus.OUT_OF_ZONE : LocationStatus.IN_ZONE);
            }
        }
        records.save(a);
        audit.record("ATTENDANCE_" + req.kind().name(), "User", userId, Map.of("status", a.getLocationStatus().name(),
                "distanceM", a.getDistanceM() == null ? -1 : a.getDistanceM()));
        if (a.getLocationStatus() == LocationStatus.OUT_OF_ZONE || a.getLocationStatus() == LocationStatus.NO_POSITION) {
            alertOwners(a, t);
        }
        return RecordResponse.of(a);
    }

    /** Codes à 6 chiffres erronés par utilisateur : au-delà de {@value #MAX_CODE_FAILURES} en 10 min, refus. */
    static final int MAX_CODE_FAILURES = 5;
    private final Map<UUID, java.util.Deque<Instant>> codeFailures = new java.util.concurrent.ConcurrentHashMap<>();

    private boolean tooManyFailures(UUID userId) {
        var q = codeFailures.get(userId);
        if (q == null) {
            return false;
        }
        synchronized (q) {
            Instant limit = Instant.now().minus(Duration.ofMinutes(10));
            q.removeIf(i -> i.isBefore(limit));
            return q.size() >= MAX_CODE_FAILURES;
        }
    }

    private void recordFailure(UUID userId) {
        var q = codeFailures.computeIfAbsent(userId, k -> new java.util.ArrayDeque<>());
        synchronized (q) {
            q.add(Instant.now());
        }
    }

    /** Durée maximale d'une présence ouverte (garde de nuit comprise). */
    static final Duration MAX_SHIFT = Duration.ofHours(16);

    /** Arrivée et départ alternent ; une arrivée non suivie d'un départ expire après {@link #MAX_SHIFT}. */
    private void checkSequence(UUID userId, Kind kind) {
        var last = records.findFirstByUserIdOrderByRecordedAtDesc(userId);
        boolean openToday = last.isPresent() && last.get().getKind() == Kind.IN
                && last.get().getRecordedAt().isAfter(Instant.now().minus(MAX_SHIFT));
        if (kind == Kind.IN && openToday) {
            throw new ApiException(ErrorCode.ATTENDANCE_SEQUENCE, "Arrivée déjà pointée : pointer le départ");
        }
        if (kind == Kind.OUT && !openToday) {
            throw new ApiException(ErrorCode.ATTENDANCE_SEQUENCE, "Aucune arrivée en cours : pointer l'arrivée");
        }
    }

    private void alertOwners(AttendanceRecord a, Tenant t) {
        String what = a.getKind() == Kind.IN ? "Arrivée" : "Départ";
        String body = a.getLocationStatus() == LocationStatus.NO_POSITION
                ? what + " de " + a.getUserName() + " pointé sans position GPS"
                : what + " de " + a.getUserName() + " pointé à " + a.getDistanceM() + " m (rayon " + a.getRadiusM() + " m)";
        for (User u : users.findAll()) {
            boolean owner = u.getStatus() == User.Status.ACTIVE
                    && u.getRoles().stream().anyMatch(r -> "TITULAIRE".equals(r.getCode()));
            if (owner) {
                notifications.notifyUser(u.getId(), "ATTENDANCE_OUT_OF_ZONE", "Pointage hors zone", body, "/rh/pointages");
                notifications.queueEmail(t.getId(), "ATTENDANCE_OUT_OF_ZONE", u.getEmail(), "Pointage hors zone – " + t.getName(),
                        NotificationService.layout("Pointage hors zone", "<p>" + escape(body) + "</p>"));
            }
        }
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ------------------------------------------------------------------ consultation

    @Transactional(readOnly = true)
    public PageResponse<RecordResponse> mine(LocalDate from, LocalDate to, Pageable pageable) {
        return search(from, to, TenantContext.actorId(), false, pageable);
    }

    @Transactional(readOnly = true)
    public PageResponse<RecordResponse> search(LocalDate from, LocalDate to, UUID userId, boolean anomaliesOnly,
                                               Pageable pageable) {
        ZoneId z = zone(tenant());
        LocalDate f = from == null ? LocalDate.now(z).minusDays(30) : from;
        LocalDate e = to == null ? LocalDate.now(z) : to;
        return PageResponse.of(records.search(f.atStartOfDay(z).toInstant(), e.plusDays(1).atStartOfDay(z).toInstant(),
                userId, anomaliesOnly, pageable), RecordResponse::of);
    }

    /** Présences du jour : qui est là, depuis quand, temps travaillé, anomalies. */
    @Transactional(readOnly = true)
    public List<PresenceLine> presence(LocalDate day) {
        ZoneId z = zone(tenant());
        LocalDate d = day == null ? LocalDate.now(z) : day;
        Instant start = d.atStartOfDay(z).toInstant();
        Instant end = d.plusDays(1).atStartOfDay(z).toInstant();
        Map<UUID, List<AttendanceRecord>> byUser = new LinkedHashMap<>();
        for (AttendanceRecord a : records.since(start)) {
            if (a.getRecordedAt().isBefore(end)) {
                byUser.computeIfAbsent(a.getUserId(), k -> new ArrayList<>()).add(a);
            }
        }
        Instant now = Instant.now().isBefore(end) ? Instant.now() : end;
        List<PresenceLine> out = new ArrayList<>();
        byUser.forEach((uid, list) -> {
            long minutes = 0;
            Instant openedAt = null;
            int anomalies = 0;
            for (AttendanceRecord a : list) {
                if (a.getLocationStatus() != LocationStatus.IN_ZONE) {
                    anomalies++;
                }
                if (a.getKind() == Kind.IN) {
                    openedAt = a.getRecordedAt();
                } else if (openedAt != null) {
                    minutes += Duration.between(openedAt, a.getRecordedAt()).toMinutes();
                    openedAt = null;
                }
            }
            boolean present = openedAt != null;
            if (present) {
                minutes += Duration.between(openedAt, now).toMinutes();
            }
            Instant firstIn = list.stream().filter(a -> a.getKind() == Kind.IN).map(AttendanceRecord::getRecordedAt)
                    .findFirst().orElse(null);
            out.add(new PresenceLine(uid, list.get(0).getUserName(), present, firstIn,
                    list.get(list.size() - 1).getRecordedAt(), minutes, anomalies));
        });
        return out;
    }

    @Transactional
    public ReferencePoint setRadius(int radiusM) {
        if (radiusM < 20 || radiusM > 5000) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Rayon entre 20 et 5 000 m");
        }
        Tenant t = tenant();
        int old = t.getAttendanceRadiusM();
        t.setAttendanceRadiusM(radiusM);
        tenants.save(t);
        audit.record("ATTENDANCE_RADIUS_CHANGED", "Tenant", t.getId(), Map.of("from", old, "to", radiusM));
        return referencePoint();
    }

    // ------------------------------------------------------------------ vie privée

    /** Chaque nuit : effacement des coordonnées au-delà de la durée de conservation (toutes pharmacies). */
    @Scheduled(cron = "${igs.attendance.purge-cron:0 30 3 * * *}")
    public void purgeOldLocations() {
        Instant before = Instant.now().minus(Duration.ofDays(locationRetentionDays));
        Integer n = TenantContext.call(TenantContext.system(null, null),
                () -> new TransactionTemplate(txManager).execute(s -> records.purgeLocations(before)));
        if (n != null && n > 0) {
            log.info("Pointages : coordonnées effacées sur {} enregistrements (> {} jours)", n, locationRetentionDays);
        }
    }

    private Tenant tenant() {
        return tenants.findById(TenantContext.requireTenantId())
                .orElseThrow(() -> new ApiException(ErrorCode.TENANT_NOT_FOUND));
    }

    private static ZoneId zone(Tenant t) {
        return ZoneId.of(t.getTimezone() == null ? "Africa/Dakar" : t.getTimezone());
    }
}
