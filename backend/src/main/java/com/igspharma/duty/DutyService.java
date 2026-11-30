package com.igspharma.duty;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.duty.domain.PharmacyDuty;
import com.igspharma.duty.domain.PharmacyDutyRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Gardes de la pharmacie : planning, rappel quelques jours avant (alerte dans l'application) et affiche partagée
 * (statut WhatsApp). Deux gardes du même type ne se chevauchent pas.
 */
@Service
@RequiredArgsConstructor
public class DutyService {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    private static final Map<PharmacyDuty.Kind, LocalTime[]> DEFAULT_HOURS = Map.of(
            PharmacyDuty.Kind.DAY, new LocalTime[]{LocalTime.of(8, 0), LocalTime.of(20, 0)},
            PharmacyDuty.Kind.NIGHT, new LocalTime[]{LocalTime.of(20, 0), LocalTime.of(8, 0)},
            PharmacyDuty.Kind.SUNDAY, new LocalTime[]{LocalTime.of(8, 0), LocalTime.of(20, 0)},
            PharmacyDuty.Kind.FULL_DAY, new LocalTime[]{LocalTime.MIDNIGHT, LocalTime.MIDNIGHT},
            PharmacyDuty.Kind.WEEK, new LocalTime[]{LocalTime.of(20, 0), LocalTime.of(8, 0)});

    public record DutyRequest(@NotNull PharmacyDuty.Kind kind, @NotNull LocalDate dateFrom, LocalDate dateTo,
                              LocalTime startTime, LocalTime endTime, @Size(max = 12) List<@Size(max = 100) String> team,
                              @Size(max = 40) String phone, @Size(max = 500) String notes) {
    }

    public record DutyResponse(UUID id, PharmacyDuty.Kind kind, LocalDate dateFrom, LocalDate dateTo, LocalTime startTime,
                               LocalTime endTime, List<String> team, String phone, String notes, Instant sharedAt,
                               String sharedBy, Instant createdAt, String createdBy, Long daysLeft) {
        static DutyResponse of(PharmacyDuty d, Long daysLeft) {
            return new DutyResponse(d.getId(), d.getKind(), d.getDateFrom(), d.getDateTo(), d.getStartTime(),
                    d.getEndTime(), d.getTeam(), d.getPhone(), d.getNotes(), d.getSharedAt(), d.getSharedBy(),
                    d.getCreatedAt(), d.getCreatedBy(), daysLeft);
        }
    }

    public record Upcoming(int alertDays, List<DutyResponse> soon, List<DutyResponse> current) {
    }

    public record AlertRequest(@NotNull @Min(0) @Max(30) Integer alertDays) {
    }

    private final PharmacyDutyRepository duties;
    private final TenantRepository tenants;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public List<DutyResponse> list(LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(DAKAR);
        LocalDate f = from == null ? today.minusDays(60) : from;
        LocalDate t = to == null ? today.plusDays(400) : to;
        return duties.overlapping(f, t).stream().map(d -> DutyResponse.of(d, null)).toList();
    }

    @Transactional(readOnly = true)
    public Upcoming upcoming() {
        LocalDate today = LocalDate.now(DAKAR);
        int n = tenant().getDutyAlertDays();
        List<DutyResponse> soon = duties.overlapping(today.plusDays(1), today.plusDays(n)).stream()
                .filter(d -> d.getDateFrom().isAfter(today))
                .map(d -> DutyResponse.of(d, ChronoUnit.DAYS.between(today, d.getDateFrom()))).toList();
        List<DutyResponse> current = duties.overlapping(today, today).stream().map(d -> DutyResponse.of(d, 0L)).toList();
        return new Upcoming(n, soon, current);
    }

    @Transactional
    public DutyResponse save(UUID id, DutyRequest req) {
        LocalDate to = req.dateTo() == null ? req.dateFrom() : req.dateTo();
        if (to.isBefore(req.dateFrom())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La date de fin précède la date de début.");
        }
        duties.overlapping(req.dateFrom(), to).stream()
                .filter(o -> o.getKind() == req.kind() && !o.getId().equals(id))
                .findFirst().ifPresent(o -> {
                    throw new ApiException(ErrorCode.CONFLICT, "Une garde de ce type est déjà enregistrée du "
                            + o.getDateFrom() + " au " + o.getDateTo() + ".");
                });
        PharmacyDuty d = id == null ? new PharmacyDuty()
                : duties.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (id == null) {
            d.setId(UUID.randomUUID());
            d.setCreatedBy(TenantContext.actorName());
        }
        LocalTime[] hours = DEFAULT_HOURS.get(req.kind());
        d.setKind(req.kind());
        d.setDateFrom(req.dateFrom());
        d.setDateTo(to);
        d.setStartTime(req.startTime() == null ? hours[0] : req.startTime());
        d.setEndTime(req.endTime() == null ? hours[1] : req.endTime());
        d.setTeam(req.team() == null ? List.of() : req.team().stream().map(String::trim).filter(s -> !s.isEmpty()).toList());
        d.setPhone(blank(req.phone()));
        d.setNotes(blank(req.notes()));
        d.setUpdatedAt(Instant.now());
        duties.save(d);
        audit.record(id == null ? "DUTY_CREATED" : "DUTY_UPDATED", "PharmacyDuty", d.getId(),
                Map.of("kind", d.getKind().name(), "from", d.getDateFrom().toString(), "to", d.getDateTo().toString()));
        return DutyResponse.of(d, null);
    }

    @Transactional
    public void delete(UUID id) {
        PharmacyDuty d = duties.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        duties.delete(d);
        audit.record("DUTY_DELETED", "PharmacyDuty", id, Map.of("kind", d.getKind().name(), "from", d.getDateFrom().toString()));
    }

    /** Affiche de garde partagée (WhatsApp, téléchargement…) : trace de la publication. */
    @Transactional
    public DutyResponse markShared(UUID id, String channel) {
        PharmacyDuty d = duties.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        d.setSharedAt(Instant.now());
        d.setSharedBy(TenantContext.actorName());
        duties.save(d);
        audit.record("DUTY_SHARED", "PharmacyDuty", id, Map.of("channel", channel == null ? "" : channel));
        return DutyResponse.of(d, null);
    }

    @Transactional
    public int setAlertDays(int days) {
        Tenant t = tenant();
        t.setDutyAlertDays(days);
        tenants.save(t);
        audit.record("DUTY_ALERT_DAYS_UPDATED", "Tenant", t.getId(), Map.of("alertDays", days));
        return days;
    }

    private Tenant tenant() {
        return tenants.findById(TenantContext.requireTenantId()).orElseThrow(() -> new ApiException(ErrorCode.TENANT_NOT_FOUND));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
