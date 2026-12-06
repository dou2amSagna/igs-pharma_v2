package com.igspharma.attendance;

import com.igspharma.attendance.AttendanceRecord.Kind;
import com.igspharma.attendance.AttendanceRecord.LocationStatus;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.device.Device;
import com.igspharma.device.DeviceRepository;
import com.igspharma.device.DeviceService;
import com.igspharma.iam.RoleRepository;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.security.JwtService;
import com.igspharma.support.IntegrationTest;
import com.igspharma.support.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** Pointage géolocalisé : QR tournant de la caisse principale, distance, hors zone, alternance, vie privée. */
class AttendanceIT extends IntegrationTest {

    static final double REF_LAT = 14.6928;
    static final double REF_LON = -17.4467;

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired DeviceRepository devices;
    @Autowired DeviceService deviceService;
    @Autowired AttendanceService attendance;
    @Autowired AttendanceQr qr;
    @Autowired PlatformTransactionManager txManager;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;

    private Tenant demo;
    private UUID referenceId;

    @BeforeEach
    void setUp() {
        demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        referenceId = as(null, () -> new TransactionTemplate(txManager).execute(s -> devices.findAll().stream()
                .filter(d -> "Caisse principale (test pointage)".equals(d.getName())).findFirst().orElseGet(() -> {
                    Device d = new Device();
                    d.setName("Caisse principale (test pointage)");
                    d.setKind(Device.Kind.POS);
                    return devices.save(d);
                }).getId()));
        as(null, () -> deviceService.setReference(referenceId,
                new DeviceService.ReferenceLocationRequest(REF_LAT, REF_LON)));
    }

    private <T> T as(UUID userId, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false,
                userId == null ? TenantContext.ActorType.SYSTEM : TenantContext.ActorType.USER, userId,
                userId == null ? "test" : "Agent pointage"), action);
    }

    private UUID employee(String username) {
        return as(null, () -> new TransactionTemplate(txManager).execute(s -> users.findByUsernameIgnoreCase(username)
                .orElseGet(() -> {
                    User u = new User();
                    u.setUsername(username);
                    u.setFirstName("Agent");
                    u.setLastName(username);
                    u.setPasswordHash("{noop}inutilisé");
                    u.setMustChangePassword(false);
                    u.setRoles(new HashSet<>(Set.of(roles.findByCode("PERSONNEL").orElseThrow())));
                    return users.save(u);
                }).getId()));
    }

    private String code() {
        return qr.current(demo.getId(), demo.getCode()).payload();
    }

    private AttendanceService.RecordResponse check(UUID userId, Kind kind, String qrPayload, Double lat, Double lon,
                                                   Double accuracy) {
        return as(userId, () -> attendance.check(new AttendanceService.CheckRequest(UUID.randomUUID(), kind, qrPayload,
                lat, lon, accuracy, null), null, "MOBILE"));
    }

    private long ownerAlerts() {
        return as(null, () -> jdbc.queryForObject("select count(*) from notifications where message_type = 'ATTENDANCE_OUT_OF_ZONE'",
                Long.class));
    }

    @Test
    void qrIsOnlyShownOnTheApprovedReferenceDevice() throws Exception {
        String token = TestTokens.app(jwtService, demo.getId(), demo.getCode(), UUID.randomUUID(), List.of("cash:session"));
        int ok = mvc.perform(get("/api/v1/attendance/qr").header("Authorization", token)
                .header("X-Device-Id", referenceId.toString())).andReturn().getResponse().getStatus();
        int other = mvc.perform(get("/api/v1/attendance/qr").header("Authorization", token)
                .header("X-Device-Id", UUID.randomUUID().toString())).andReturn().getResponse().getStatus();
        int none = mvc.perform(get("/api/v1/attendance/qr").header("Authorization", token))
                .andReturn().getResponse().getStatus();
        assertThat(ok).isEqualTo(200);
        assertThat(other).isEqualTo(403);
        assertThat(none).isEqualTo(403);
    }

    @Test
    void inZoneOutOfZoneAndSequence() {
        UUID agent = employee("pointage.agent1");
        long alertsBefore = ownerAlerts();

        // Arrivée à ~55 m, précision 30 m : dans la zone (200 m)
        var in = check(agent, Kind.IN, code(), REF_LAT + 0.0005, REF_LON, 30d);
        assertThat(in.locationStatus()).isEqualTo(LocationStatus.IN_ZONE);
        assertThat(in.distanceM()).isBetween(50, 60);
        assertThat(in.qrVerified()).isTrue();
        assertThat(ownerAlerts()).isEqualTo(alertsBefore);

        // Deux arrivées de suite : refusé
        assertThatThrownBy(() -> check(agent, Kind.IN, code(), REF_LAT, REF_LON, 10d))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.ATTENDANCE_SEQUENCE);

        // Départ à ~1,1 km : enregistré, hors zone, titulaire alerté
        var out = check(agent, Kind.OUT, code(), REF_LAT + 0.01, REF_LON, 20d);
        assertThat(out.locationStatus()).isEqualTo(LocationStatus.OUT_OF_ZONE);
        assertThat(out.distanceM()).isGreaterThan(1000);
        assertThat(ownerAlerts()).isGreaterThan(alertsBefore);

        // Départ sans arrivée : refusé
        assertThatThrownBy(() -> check(agent, Kind.OUT, code(), REF_LAT, REF_LON, 10d))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.ATTENDANCE_SEQUENCE);

        var presence = as(null, () -> attendance.presence(null));
        var line = presence.stream().filter(p -> p.userId().equals(agent)).findFirst().orElseThrow();
        assertThat(line.present()).isFalse();
        assertThat(line.anomalies()).isEqualTo(1);
    }

    @Test
    void accuracyMarginIsCappedAndMissingPositionIsFlagged() {
        UUID agent = employee("pointage.agent2");
        // ~390 m avec une précision annoncée de 5 km : la marge est plafonnée à 100 m -> hors zone
        var far = check(agent, Kind.IN, code(), REF_LAT + 0.0035, REF_LON, 5000d);
        assertThat(far.locationStatus()).isEqualTo(LocationStatus.OUT_OF_ZONE);
        var noGps = check(agent, Kind.OUT, code(), null, null, null);
        assertThat(noGps.locationStatus()).isEqualTo(LocationStatus.NO_POSITION);
        assertThat(noGps.distanceM()).isNull();
    }

    @Test
    void invalidQrIsRefusedAndResendIsIdempotent() {
        UUID agent = employee("pointage.agent3");
        assertThatThrownBy(() -> check(agent, Kind.IN, "IGS-ATT|PH-DEMO|1|0000000000000000", REF_LAT, REF_LON, 10d))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.ATTENDANCE_QR_INVALID);

        UUID clientUuid = UUID.randomUUID();
        var req = new AttendanceService.CheckRequest(clientUuid, Kind.IN, code(), REF_LAT, REF_LON, 10d, null);
        var first = as(agent, () -> attendance.check(req, null, "MOBILE"));
        var again = as(agent, () -> attendance.check(req, null, "MOBILE"));
        assertThat(again.id()).isEqualTo(first.id());
    }

    @Test
    void oldCoordinatesArePurgedButDistanceIsKept() {
        UUID agent = employee("pointage.agent4");
        var rec = check(agent, Kind.IN, code(), REF_LAT, REF_LON, 10d);
        as(null, () -> jdbc.update("update attendance_records set recorded_at = ? where id = ?",
                java.sql.Timestamp.from(Instant.now().minus(120, ChronoUnit.DAYS)), rec.id()));
        attendance.purgeOldLocations();
        var row = as(null, () -> jdbc.queryForMap("select latitude, longitude, distance_m, location_status "
                + "from attendance_records where id = ?", rec.id()));
        assertThat(row.get("latitude")).isNull();
        assertThat(row.get("longitude")).isNull();
        assertThat(row.get("distance_m")).isNotNull();
        assertThat(row.get("location_status")).isEqualTo("IN_ZONE");
    }
}
