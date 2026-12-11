package com.igspharma.office;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.hr.HrNotifier;
import com.igspharma.notification.NotificationService;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * « Mon espace » côté bureau : fiche professionnelle et coordonnées du salarié connecté, demandes à la direction,
 * notes de service. Les demandes d'un salarié ne sont lisibles que par lui et par les responsables RH.
 */
@Service
@RequiredArgsConstructor
public class StaffDeskService {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    public static final List<String> REQUEST_TYPES = List.of("Question", "Attestation de travail", "Attestation de salaire",
            "Changement d'informations personnelles", "Réclamation sur la paie", "Absence imprévue", "Matériel ou locaux", "Autre");

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final HrNotifier hrNotifier;
    private final NotificationService notifications;

    public record ContactRequest(@Size(max = 40) String phone, @Email @Size(max = 160) String email, @Size(max = 300) String address,
                                 @Size(max = 200) String emergencyContact, @Size(max = 30) String paymentMethod,
                                 @Size(max = 100) String paymentAccount) {
    }

    public record StaffRequestCreate(@NotBlank @Size(max = 60) String type, @NotBlank @Size(max = 2000) String body) {
    }

    public record StaffRequestReply(@NotBlank @Pattern(regexp = "OPEN|DONE|REFUSED") String status, @Size(max = 2000) String reply) {
    }

    public record StaffRequestRow(UUID id, UUID userId, String authorName, String type, String body, String status, String reply,
                                  String repliedBy, Instant repliedAt, Instant seenAt, Instant createdAt) {
    }

    public record NoteRequest(@NotBlank @Size(max = 160) String title, @NotBlank @Size(max = 3000) String body,
                              @Pattern(regexp = "info|warning|danger") String level, LocalDate startsOn, LocalDate endsOn) {
    }

    public record NoteRow(UUID id, String title, String body, String level, LocalDate startsOn, LocalDate endsOn,
                          String createdBy, Instant createdAt, boolean active) {
    }

    private static UUID me() {
        UUID id = TenantContext.actorId();
        if (id == null) {
            throw new ApiException(ErrorCode.UNAUTHORIZED);
        }
        return id;
    }

    // ------------------------------------------------------------------ fiche et coordonnées

    /** Fiche professionnelle (lecture seule) et coordonnées modifiables ; linked=false sans fiche du personnel. */
    @Transactional(readOnly = true)
    public Map<String, Object> profile() {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> l = jdbc.queryForList("""
                select id, matricule, first_name, last_name, position, department, qualification, contract_type, contract_end,
                       hire_date, trial_end, base_salary, work_hours_week, phone, email, address, emergency_contact,
                       payment_method, payment_account, ipres_no, css_no
                from employees where user_id = ? and status = 'ACTIVE' limit 1
                """, me());
        out.put("linked", !l.isEmpty());
        out.put("requestTypes", REQUEST_TYPES);
        if (!l.isEmpty()) {
            Map<String, Object> e = new LinkedHashMap<>(l.get(0));
            e.replaceAll((k, v) -> v instanceof Date d ? d.toLocalDate().toString() : v);
            out.put("employee", e);
        }
        return out;
    }

    @Transactional
    public Map<String, Object> updateContact(ContactRequest req) {
        int n = jdbc.update("""
                update employees set phone = ?, email = ?, address = ?, emergency_contact = ?,
                       payment_method = coalesce(?, payment_method), payment_account = ?, updated_at = now()
                where user_id = ? and status = 'ACTIVE'
                """, trim(req.phone()), trim(req.email()), trim(req.address()), trim(req.emergencyContact()),
                trim(req.paymentMethod()), trim(req.paymentAccount()), me());
        if (n == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Votre compte n'est relié à aucune fiche du personnel");
        }
        audit.record("EMPLOYEE_CONTACT_SELF_UPDATED", "User", me(), Map.of());
        hrNotifier.notifyManagers("STAFF_REQUEST", "Coordonnées mises à jour", TenantContext.actorName()
                + " a mis à jour ses coordonnées dans Mon espace.", "/hr");
        return profile();
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    // ------------------------------------------------------------------ demandes à la direction

    private static final String REQ_SQL = """
            select id, user_id, author_name, type, body, status, reply, replied_by, replied_at, seen_at, created_at
            from staff_requests
            """;

    private static StaffRequestRow mapReq(ResultSet rs) throws SQLException {
        return new StaffRequestRow(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("author_name"),
                rs.getString("type"), rs.getString("body"), rs.getString("status"), rs.getString("reply"), rs.getString("replied_by"),
                at(rs.getTimestamp("replied_at")), at(rs.getTimestamp("seen_at")), at(rs.getTimestamp("created_at")));
    }

    private static Instant at(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    @Transactional(readOnly = true)
    public List<StaffRequestRow> myRequests() {
        return jdbc.query(REQ_SQL + " where user_id = ? order by created_at desc limit 200", (rs, i) -> mapReq(rs), me());
    }

    @Transactional
    public StaffRequestRow createRequest(StaffRequestCreate req) {
        UUID id = UUID.randomUUID();
        UUID employee = jdbc.query("select id from employees where user_id = ? and status = 'ACTIVE' limit 1",
                (rs, i) -> rs.getObject(1, UUID.class), me()).stream().findFirst().orElse(null);
        String who = TenantContext.actorName();
        jdbc.update("""
                insert into staff_requests (id, tenant_id, user_id, employee_id, author_name, type, body)
                values (?, ?, ?, ?, ?, ?, ?)
                """, id, TenantContext.requireTenantId(), me(), employee, who == null ? "?" : who, req.type().trim(), req.body().trim());
        audit.record("STAFF_REQUEST_CREATED", "StaffRequest", id, Map.of("type", req.type()));
        hrNotifier.notifyManagers("STAFF_REQUEST", "Demande du personnel : " + req.type(),
                (who == null ? "" : who + " : ") + shorten(req.body(), 300), "/hr?tab=desk");
        return request(id);
    }

    /** La réponse a été lue : la pastille « nouvelle réponse » disparaît. */
    @Transactional
    public void markSeen(UUID id) {
        if (jdbc.queryForList("select id from staff_requests where id = ? and user_id = ?", UUID.class, id, me()).isEmpty()) {
            throw ApiException.notFound("Demande");
        }
        jdbc.update("update staff_requests set seen_at = now() where id = ? and user_id = ? and reply is not null and seen_at is null", id, me());
    }

    @Transactional(readOnly = true)
    public List<StaffRequestRow> requests(String status) {
        if (status != null && status.matches("OPEN|DONE|REFUSED")) {
            return jdbc.query(REQ_SQL + " where status = ? order by created_at desc limit 1000", (rs, i) -> mapReq(rs), status);
        }
        return jdbc.query(REQ_SQL + " order by created_at desc limit 1000", (rs, i) -> mapReq(rs));
    }

    private StaffRequestRow request(UUID id) {
        return jdbc.query(REQ_SQL + " where id = ?", (rs, i) -> mapReq(rs), id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Demande"));
    }

    @Transactional
    public StaffRequestRow reply(UUID id, StaffRequestReply req) {
        StaffRequestRow r = request(id);
        String reply = trim(req.reply());
        if (reply == null) {
            jdbc.update("update staff_requests set status = ?, reply = null where id = ?", req.status(), id);
        } else {
            jdbc.update("""
                    update staff_requests set status = ?, reply = ?, replied_by = ?, replied_at = now(), seen_at = null
                    where id = ?
                    """, req.status(), reply, TenantContext.actorName(), id);
        }
        audit.record("STAFF_REQUEST_REPLIED", "StaffRequest", id, Map.of("status", req.status()));
        if (r.userId() != null && (reply != null || !req.status().equals(r.status()))) {
            String st = switch (req.status()) {
                case "DONE" -> "traitée";
                case "REFUSED" -> "refusée";
                default -> "en cours";
            };
            notifications.notifyUser(r.userId(), "STAFF_REQUEST_REPLY", "Votre demande « " + r.type() + " » est " + st,
                    reply == null ? null : shorten(reply, 500), "/me?tab=desk");
        }
        return request(id);
    }

    private static String shorten(String s, int max) {
        return s == null ? null : s.length() > max ? s.substring(0, max - 3) + "..." : s;
    }

    // ------------------------------------------------------------------ notes de service

    private static final String NOTE_SQL = """
            select id, title, body, level, starts_on, ends_on, created_by, created_at,
                   (starts_on <= ? and (ends_on is null or ends_on >= ?)) as active
            from service_notes
            """;

    private static NoteRow mapNote(ResultSet rs) throws SQLException {
        Date s = rs.getDate("starts_on");
        Date e = rs.getDate("ends_on");
        return new NoteRow(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("body"), rs.getString("level"),
                s == null ? null : s.toLocalDate(), e == null ? null : e.toLocalDate(), rs.getString("created_by"),
                at(rs.getTimestamp("created_at")), rs.getBoolean("active"));
    }

    @Transactional(readOnly = true)
    public List<NoteRow> activeNotes() {
        Date today = Date.valueOf(LocalDate.now(DAKAR));
        return jdbc.query(NOTE_SQL + " where starts_on <= ? and (ends_on is null or ends_on >= ?) order by starts_on desc, created_at desc limit 50",
                (rs, i) -> mapNote(rs), today, today, today, today);
    }

    @Transactional(readOnly = true)
    public List<NoteRow> notes() {
        Date today = Date.valueOf(LocalDate.now(DAKAR));
        return jdbc.query(NOTE_SQL + " order by starts_on desc, created_at desc limit 500", (rs, i) -> mapNote(rs), today, today);
    }

    private NoteRow note(UUID id) {
        Date today = Date.valueOf(LocalDate.now(DAKAR));
        return jdbc.query(NOTE_SQL + " where id = ?", (rs, i) -> mapNote(rs), today, today, id).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Note de service"));
    }

    private static void checkDates(NoteRequest req) {
        if (req.startsOn() != null && req.endsOn() != null && req.endsOn().isBefore(req.startsOn())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "La fin d'affichage précède le début");
        }
    }

    @Transactional
    public NoteRow createNote(NoteRequest req) {
        checkDates(req);
        UUID id = UUID.randomUUID();
        LocalDate start = req.startsOn() == null ? LocalDate.now(DAKAR) : req.startsOn();
        jdbc.update("""
                insert into service_notes (id, tenant_id, title, body, level, starts_on, ends_on, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, TenantContext.requireTenantId(), req.title().trim(), req.body().trim(), req.level() == null ? "info" : req.level(),
                Date.valueOf(start), req.endsOn() == null ? null : Date.valueOf(req.endsOn()), TenantContext.actorName());
        audit.record("SERVICE_NOTE_CREATED", "ServiceNote", id, Map.of("title", req.title()));
        if (!start.isAfter(LocalDate.now(DAKAR))) {
            List<UUID> users = jdbc.queryForList("select id from users where status = 'ACTIVE'", UUID.class);
            users.stream().filter(u -> !u.equals(TenantContext.actorId()))
                    .forEach(u -> notifications.notifyUser(u, "SERVICE_NOTE", "Note de service : " + req.title().trim(),
                            shorten(req.body().trim(), 500), "/me?tab=desk"));
        }
        return note(id);
    }

    @Transactional
    public NoteRow updateNote(UUID id, NoteRequest req) {
        checkDates(req);
        note(id);
        jdbc.update("""
                update service_notes set title = ?, body = ?, level = ?, starts_on = coalesce(?, starts_on), ends_on = ?, updated_at = now()
                where id = ?
                """, req.title().trim(), req.body().trim(), req.level() == null ? "info" : req.level(),
                req.startsOn() == null ? null : Date.valueOf(req.startsOn()), req.endsOn() == null ? null : Date.valueOf(req.endsOn()), id);
        audit.record("SERVICE_NOTE_UPDATED", "ServiceNote", id, Map.of());
        return note(id);
    }

    @Transactional
    public void deleteNote(UUID id) {
        NoteRow n = note(id);
        jdbc.update("delete from service_notes where id = ?", id);
        audit.record("SERVICE_NOTE_DELETED", "ServiceNote", id, Map.of("title", n.title()));
    }
}
