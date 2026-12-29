package com.igspharma.attendance;

import com.igspharma.attendance.AttendanceRecord.Kind;
import com.igspharma.attendance.AttendanceRecord.LocationStatus;
import com.igspharma.attendance.AttendanceRecord.Method;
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
 * Pointage géolocalisé (§9.3), de deux façons depuis le téléphone (Mon espace) :
 * <ul>
 *   <li>QR tournant de la caisse principale, ou son code à 6 chiffres ;</li>
 *   <li>position du téléphone seule (« Pointer avec ma position »).</li>
 * </ul>
 * Dans les deux cas, la position du téléphone est obligatoire. La distance au repère (poste de pointage, sinon
 * position de la pharmacie) est calculée côté serveur. Au-delà du rayon autorisé ({@value #MAX_RADIUS_M} m au plus),
 * ou avec une position trop imprécise, le pointage est refusé et le titulaire est prévenu d'une tentative lointaine.
 * Seul cas accepté sans contrôle de distance : un QR scanné alors que la pharmacie n'a encore aucun repère.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AttendanceService {

    /** Rayon le plus large autorisé autour du poste de pointage ou de la pharmacie (règle IGS). */
    public static final int MAX_RADIUS_M = 300;
    /** Rayon le plus étroit qu'on peut régler (en dessous, la précision du GPS ne suffit plus). */
    public static final int MIN_RADIUS_M = 50;
    /** Précision GPS exigée : une position plus floue ne prouve pas qu'on est à la pharmacie. */
    static final double MAX_ACCURACY_M = 150;
    /** Une tentative refusée de loin n'alerte le titulaire qu'une fois par salarié sur cette durée. */
    static final Duration REFUSAL_ALERT_EVERY = Duration.ofMinutes(30);

    public record CheckRequest(
            @NotNull UUID clientUuid,
            @NotNull Kind kind,
            @NotNull @Size(max = 200) String qrPayload,
            @DecimalMin("-90") @DecimalMax("90") Double latitude,
            @DecimalMin("-180") @DecimalMax("180") Double longitude,
            @PositiveOrZero Double accuracyM,
            @Size(max = 300) String note) {
    }

    /** Pointage par la position du téléphone seule (sans QR). */
    public record PositionCheckRequest(
            @NotNull UUID clientUuid,
            @NotNull Kind kind,
            @DecimalMin("-90") @DecimalMax("90") Double latitude,
            @DecimalMin("-180") @DecimalMax("180") Double longitude,
            @PositiveOrZero Double accuracyM,
            @Size(max = 300) String note) {
    }

    public record RecordResponse(UUID id, UUID userId, String userName, Kind kind, Instant recordedAt,
                                 LocationStatus locationStatus, Integer distanceM, int radiusM, boolean qrVerified,
                                 Method method, String note) {
        static RecordResponse of(AttendanceRecord a) {
            return new RecordResponse(a.getId(), a.getUserId(), a.getUserName(), a.getKind(), a.getRecordedAt(),
                    a.getLocationStatus(), a.getDistanceM(), a.getRadiusM(), a.isQrVerified(), a.getMethod(), a.getNote());
        }
    }

    public record LocationRequest(@NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
                                  @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude) {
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

    /** Repère du pointage : le poste de pointage (caisse principale), sinon la position de la pharmacie. */
    @Transactional(readOnly = true)
    public ReferencePoint referencePoint() {
        Tenant t = tenant();
        int radius = radius(t);
        Device reference = devices.findByReferenceTrue().orElse(null);
        if (reference != null && reference.getLatitude() != null && reference.getLongitude() != null) {
            return new ReferencePoint(reference.getLatitude(), reference.getLongitude(), radius, "DEVICE");
        }
        if (t.getLatitude() != null && t.getLongitude() != null) {
            return new ReferencePoint(t.getLatitude(), t.getLongitude(), radius, "PHARMACY");
        }
        return new ReferencePoint(null, null, radius, "NONE");
    }

    /** Rayon réglé par la pharmacie, jamais au-delà de {@value #MAX_RADIUS_M} m. */
    private static int radius(Tenant t) {
        return Math.max(MIN_RADIUS_M, Math.min(MAX_RADIUS_M, t.getAttendanceRadiusM()));
    }

    // ------------------------------------------------------------------ pointage

    /** Pointage par le QR de la caisse principale (ou son code à 6 chiffres) : la position reste obligatoire. */
    @Transactional(noRollbackFor = ApiException.class)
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
        return register(t, req.kind(), req.clientUuid(), req.latitude(), req.longitude(), req.accuracyM(), req.note(),
                shortCode ? Method.CODE : Method.QR, deviceId, channel);
    }

    /** Pointage par la position du téléphone seule : refusé sans repère, sans position ou hors du rayon. */
    @Transactional(noRollbackFor = ApiException.class)
    public RecordResponse checkByPosition(PositionCheckRequest req, UUID deviceId, String channel) {
        idempotency.lock("attendance", req.clientUuid());
        var existing = records.findByClientUuid(req.clientUuid());
        if (existing.isPresent()) {
            return RecordResponse.of(existing.get());
        }
        return register(tenant(), req.kind(), req.clientUuid(), req.latitude(), req.longitude(), req.accuracyM(),
                req.note(), Method.GPS, deviceId, channel);
    }

    private RecordResponse register(Tenant t, Kind kind, UUID clientUuid, Double lat, Double lon, Double accuracy,
                                    String note, Method method, UUID deviceId, String channel) {
        UUID userId = TenantContext.actorId();
        User user = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        checkSequence(userId, kind);
        ReferencePoint ref = referencePoint();

        AttendanceRecord a = new AttendanceRecord();
        a.setId(UUID.randomUUID());
        a.setUserId(userId);
        a.setUserName(user.fullName());
        a.setKind(kind);
        a.setRecordedAt(Instant.now());
        a.setClientUuid(clientUuid);
        a.setDeviceId(deviceId);
        a.setChannel(channel);
        a.setMethod(method);
        a.setQrVerified(method != Method.GPS);
        a.setNote(note);
        a.setRadiusM(ref.radiusM());
        a.setLatitude(lat);
        a.setLongitude(lon);
        a.setAccuracyM(accuracy);
        a.setLocationStatus(locate(ref, lat, lon, accuracy, method, user, kind, t, a));
        records.save(a);
        audit.record("ATTENDANCE_" + kind.name(), "User", userId, Map.of("status", a.getLocationStatus().name(),
                "method", method.name(), "distanceM", a.getDistanceM() == null ? -1 : a.getDistanceM()));
        return RecordResponse.of(a);
    }

    /**
     * Contrôle de la position. Refus : pas de position, position trop imprécise, au-delà du rayon, ou pointage par
     * position alors que la pharmacie n'a pas de repère. Un QR scanné sans repère est accepté (distance non contrôlée).
     */
    private LocationStatus locate(ReferencePoint ref, Double lat, Double lon, Double accuracy, Method method, User user,
                                  Kind kind, Tenant t, AttendanceRecord a) {
        if (ref.latitude() == null) {
            if (method == Method.GPS) {
                throw new ApiException(ErrorCode.ATTENDANCE_POSITION_REQUIRED,
                        "Pointage par position indisponible : la position de la pharmacie n'est pas encore enregistrée. "
                                + "Scannez le QR de la caisse principale, ou demandez au titulaire d'ouvrir Pointage sur la caisse principale.");
            }
            return LocationStatus.NO_REFERENCE;
        }
        if (lat == null || lon == null) {
            throw new ApiException(ErrorCode.ATTENDANCE_POSITION_REQUIRED,
                    "Pointage refusé : votre position est obligatoire. Autorisez la localisation pour ce site dans le navigateur "
                            + "(et activez la localisation du téléphone), puis réessayez depuis la pharmacie.");
        }
        double d = AttendanceQr.distanceMeters(ref.latitude(), ref.longitude(), lat, lon);
        double acc = accuracy == null ? 0 : accuracy;
        a.setDistanceM((int) Math.round(d));
        // loin à coup sûr (même en comptant toute l'imprécision annoncée) : refus pour distance
        if (d - acc > ref.radiusM() || (acc <= MAX_ACCURACY_M && d > ref.radiusM())) {
            refusedFar(user, kind, a.getDistanceM(), ref.radiusM(), method, t);
            // le salarié voit sa distance, pas le rayon autorisé
            throw new ApiException(ErrorCode.ATTENDANCE_OUT_OF_ZONE, "Vous êtes trop loin pour pointer : vous êtes à "
                    + dist(a.getDistanceM()) + " de la pharmacie. Il faut être dans la pharmacie pour pouvoir pointer.");
        }
        if (acc > MAX_ACCURACY_M) {
            throw new ApiException(ErrorCode.ATTENDANCE_POSITION_REQUIRED, "Pointage refusé : position trop imprécise (± "
                    + dist((int) Math.round(acc)) + "). Activez la localisation précise (GPS) du téléphone, attendez quelques "
                    + "secondes puis réessayez.");
        }
        return LocationStatus.IN_ZONE;
    }

    private final Map<UUID, Instant> lastRefusalAlert = new java.util.concurrent.ConcurrentHashMap<>();

    /** Tentative refusée de loin : trace dans le journal et alerte du titulaire (une fois par salarié et par demi-heure). */
    private void refusedFar(User user, Kind kind, int distanceM, int radiusM, Method method, Tenant t) {
        audit.record("ATTENDANCE_REFUSED", "User", user.getId(), Map.of("kind", kind.name(), "method", method.name(),
                "distanceM", distanceM, "radiusM", radiusM));
        Instant now = Instant.now();
        Instant last = lastRefusalAlert.get(user.getId());
        if (last != null && last.isAfter(now.minus(REFUSAL_ALERT_EVERY))) {
            return;
        }
        lastRefusalAlert.put(user.getId(), now);
        String body = (kind == Kind.IN ? "Arrivée" : "Départ") + " de " + user.fullName() + " refusé(e) : pointage tenté à "
                + dist(distanceM) + " de la pharmacie (" + radiusM + " m au plus).";
        for (User u : users.findAll()) {
            boolean owner = u.getStatus() == User.Status.ACTIVE && !u.getId().equals(user.getId())
                    && u.getRoles().stream().anyMatch(r -> "TITULAIRE".equals(r.getCode()));
            if (owner) {
                notifications.notifyUser(u.getId(), "ATTENDANCE_OUT_OF_ZONE", "Pointage refusé (trop loin)", body,
                        "/hr?tab=att");
            }
        }
    }

    private static String dist(int m) {
        return m >= 1000 ? String.format(java.util.Locale.FRENCH, "%.1f km", m / 1000.0) : m + " m";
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
        if (radiusM < MIN_RADIUS_M || radiusM > MAX_RADIUS_M) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Rayon entre " + MIN_RADIUS_M + " et " + MAX_RADIUS_M + " m");
        }
        Tenant t = tenant();
        int old = t.getAttendanceRadiusM();
        t.setAttendanceRadiusM(radiusM);
        tenants.save(t);
        audit.record("ATTENDANCE_RADIUS_CHANGED", "Tenant", t.getId(), Map.of("from", old, "to", radiusM));
        return referencePoint();
    }

    /**
     * Recale le repère sur la position donnée (relevée sur place) : celle du poste de pointage s'il y en a un, sinon
     * celle de la pharmacie.
     */
    @Transactional
    public ReferencePoint setLocation(LocationRequest req) {
        Device reference = devices.findByReferenceTrue().orElse(null);
        if (reference != null) {
            reference.setLatitude(req.latitude());
            reference.setLongitude(req.longitude());
            devices.save(reference);
            audit.record("ATTENDANCE_REFERENCE_MOVED", "Device", reference.getId(), Map.of("latitude", req.latitude(),
                    "longitude", req.longitude()));
        } else {
            Tenant t = tenant();
            t.setLatitude(req.latitude());
            t.setLongitude(req.longitude());
            tenants.save(t);
            audit.record("ATTENDANCE_REFERENCE_MOVED", "Tenant", t.getId(), Map.of("latitude", req.latitude(),
                    "longitude", req.longitude()));
        }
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
