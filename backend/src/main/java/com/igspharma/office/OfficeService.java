package com.igspharma.office;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.pos.DocumentNumberService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Outils du quotidien : produits demandés (rupture à la caisse), cartes de visite de l'équipe, registre du courrier,
 * numéros réservés pour les documents utiles (facturier numéroté).
 */
@Service
@RequiredArgsConstructor
public class OfficeService {

    // ------------------------------------------------------------------ produits demandés

    public record RequestCreate(UUID productId, @Size(max = 250) String productName, @Min(1) @Max(10_000) Integer qty,
                                @Size(max = 160) String customer, @Size(max = 30) String phone, @Size(max = 300) String note) {
    }

    public record RequestUpdate(@Pattern(regexp = "OPEN|ORDERED|DONE|DROPPED") String status, @Size(max = 300) String note) {
    }

    public record RequestRow(UUID id, UUID productId, String productName, int qty, String customer, String phone, String note,
                             String status, String userName, Instant createdAt, Instant updatedAt, String updatedBy,
                             Long stock) {
    }

    // ------------------------------------------------------------------ cartes de visite

    public record CardView(UUID userId, String name, String jobTitle, String phone, String whatsapp, String email,
                           UUID avatarMediaId, Map<String, Object> data) {
    }

    // ------------------------------------------------------------------ courrier

    public record MailRequest(@NotNull @Pattern(regexp = "IN|OUT") String direction, LocalDate mailDate,
                              @NotBlank @Size(max = 200) String correspondent, @NotBlank @Size(max = 300) String subject,
                              @Size(max = 120) String reference, @Size(max = 60) String category, @Size(max = 30) String channel,
                              UUID assignedTo, LocalDate dueDate, @Pattern(regexp = "OPEN|IN_PROGRESS|DONE|ARCHIVED") String status,
                              UUID mediaId, @Size(max = 2000) String notes) {
    }

    public record MailRow(UUID id, String number, String direction, LocalDate mailDate, String correspondent, String subject,
                          String reference, String category, String channel, UUID assignedTo, String assignedName,
                          LocalDate dueDate, String status, UUID mediaId, String notes, String createdBy, Instant createdAt,
                          boolean late) {
    }

    public record NumbersRequest(@NotNull @Pattern(regexp = "FAC") String type, @Min(1) @Max(500) int count) {
    }

    private final JdbcTemplate jdbc;
    private final DocumentNumberService numbers;
    private final AuditService audit;
    private final ObjectMapper mapper;

    @Transactional
    public RequestRow createRequest(RequestCreate req) {
        String name = req.productName();
        if (req.productId() != null) {
            List<String> n = jdbc.queryForList("select name from products where id = ?", String.class, req.productId());
            if (n.isEmpty()) {
                throw ApiException.notFound("Article");
            }
            name = n.get(0);
        }
        if (name == null || name.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Indiquez le produit demandé");
        }
        // même article encore à commander : la quantité s'ajoute (une ligne par besoin)
        if (req.productId() != null && (req.customer() == null || req.customer().isBlank())) {
            List<UUID> open = jdbc.queryForList("""
                    select id from demand_items where product_id = ? and status = 'OPEN' and fulfilled_at is null
                      and customer is null order by created_at desc limit 1
                    """, UUID.class, req.productId());
            if (!open.isEmpty()) {
                jdbc.update("update demand_items set quantity = quantity + ?, updated_at = now(), updated_by = ? where id = ?",
                        req.qty() == null ? 1 : req.qty(), TenantContext.actorName(), open.get(0));
                return request(open.get(0));
            }
        }
        // table des articles demandés (V4) : origine « conseil » pour une demande notée au comptoir
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into demand_items (id, tenant_id, product_id, label, origin, quantity, customer, customer_phone, note,
                                          created_by, updated_by)
                values (?, ?, ?, ?, 'CONSEIL', ?, ?, ?, ?, ?, ?)
                """, id, TenantContext.requireTenantId(), req.productId(), name.trim(), req.qty() == null ? 1 : req.qty(),
                blank(req.customer()), blank(req.phone()), blank(req.note()), TenantContext.actorName(), TenantContext.actorName());
        return request(id);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    // une demande servie par l'ancien point d'accès (/demands/{id}/fulfill) n'a que fulfilled_at : elle compte comme servie
    private static final String STATUS_SQL =
            "case when r.fulfilled_at is not null and r.status in ('OPEN', 'ORDERED') then 'DONE' else r.status end";

    private static final String REQ_SQL = """
            select r.id, r.product_id, r.label as product_name, r.quantity as qty, r.customer, r.customer_phone as phone, r.note,
                   """ + STATUS_SQL + """
                    as status, r.created_by as user_name, r.created_at, r.updated_at, r.updated_by,
                   (select coalesce(sum(b.sealed_boxes), 0) from batches b where b.product_id = r.product_id) as stock
            from demand_items r
            """;

    private RequestRow mapRequest(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new RequestRow(rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class), rs.getString("product_name"),
                rs.getInt("qty"), rs.getString("customer"), rs.getString("phone"), rs.getString("note"), rs.getString("status"),
                rs.getString("user_name"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(),
                rs.getString("updated_by"), rs.getObject("product_id") == null ? null : rs.getLong("stock"));
    }

    @Transactional(readOnly = true)
    public RequestRow request(UUID id) {
        List<RequestRow> l = jdbc.query(REQ_SQL + " where r.id = ?", (rs, i) -> mapRequest(rs), id);
        if (l.isEmpty()) {
            throw ApiException.notFound("Demande");
        }
        return l.get(0);
    }

    @Transactional(readOnly = true)
    public List<RequestRow> requests(String status) {
        if (status == null || status.isBlank() || "ALL".equalsIgnoreCase(status)) {
            return jdbc.query(REQ_SQL + " order by r.created_at desc limit 1000", (rs, i) -> mapRequest(rs));
        }
        return jdbc.query(REQ_SQL + " where " + STATUS_SQL + " = ? order by r.created_at desc limit 1000",
                (rs, i) -> mapRequest(rs), status.toUpperCase());
    }

    @Transactional
    public RequestRow updateRequest(UUID id, RequestUpdate req) {
        int n = jdbc.update("""
                update demand_items set status = coalesce(?, status), note = coalesce(?, note), updated_at = now(), updated_by = ?,
                       fulfilled_at = case when ? = 'DONE' then coalesce(fulfilled_at, now())
                                           when ? in ('OPEN', 'ORDERED') then null else fulfilled_at end
                where id = ?
                """, req.status(), blank(req.note()), TenantContext.actorName(), req.status(), req.status(), id);
        if (n == 0) {
            throw ApiException.notFound("Demande");
        }
        return request(id);
    }

    // ------------------------------------------------------------------ cartes de visite

    @Transactional(readOnly = true)
    public List<CardView> cards(UUID onlyUser) {
        return jdbc.query("""
                select u.id, trim(coalesce(u.first_name, '') || ' ' || coalesce(u.last_name, '')) as name, u.job_title, u.phone,
                       u.whatsapp, u.email, u.avatar_media_id, c.data
                from users u left join business_cards c on c.user_id = u.id
                where u.status = 'ACTIVE'""" + (onlyUser == null ? "" : " and u.id = ?") + " order by u.first_name, u.last_name",
                (rs, i) -> new CardView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getObject(7, UUID.class), json(rs.getString(8))),
                onlyUser == null ? new Object[0] : new Object[]{onlyUser});
    }

    @Transactional(readOnly = true)
    public CardView myCard() {
        List<CardView> l = cards(me());
        if (l.isEmpty()) {
            throw ApiException.notFound("Utilisateur");
        }
        return l.get(0);
    }

    @Transactional
    public CardView saveMyCard(Map<String, Object> data) {
        return saveCard(me(), data);
    }

    /** Carte d'un membre de l'équipe (titulaire, RH) ; la sienne passe par saveMyCard. */
    @Transactional
    public CardView saveCard(UUID userId, Map<String, Object> data) {
        String s;
        try {
            s = mapper.writeValueAsString(data == null ? Map.of() : data);
        } catch (Exception e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Carte illisible");
        }
        if (s.length() > 250_000) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Carte trop volumineuse (photo trop lourde)");
        }
        if (jdbc.queryForObject("select count(*) from users where id = ?", Long.class, userId) == 0) {
            throw ApiException.notFound("Utilisateur");
        }
        jdbc.update("""
                insert into business_cards (user_id, tenant_id, data) values (?, ?, ?::jsonb)
                on conflict (user_id) do update set data = excluded.data, updated_at = now()
                """, userId, TenantContext.requireTenantId(), s);
        audit.record("BUSINESS_CARD_SAVED", "User", userId, Map.of());
        List<CardView> l = cards(userId);
        return l.isEmpty() ? null : l.get(0);
    }

    private static UUID me() {
        UUID id = TenantContext.actorId();
        if (id == null) {
            throw new ApiException(ErrorCode.UNAUTHORIZED);
        }
        return id;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> json(String s) {
        if (s == null || s.isBlank()) {
            return Map.of();
        }
        try {
            return mapper.readValue(s, Map.class);
        } catch (Exception e) {
            return Map.of();
        }
    }

    // ------------------------------------------------------------------ courrier

    private static final String MAIL_SQL = """
            select id, number, direction, mail_date, correspondent, subject, reference, category, channel, assigned_to,
                   assigned_name, due_date, status, media_id, notes, created_by, created_at
            from mail_register
            """;

    private MailRow mapMail(java.sql.ResultSet rs) throws java.sql.SQLException {
        LocalDate due = rs.getDate("due_date") == null ? null : rs.getDate("due_date").toLocalDate();
        String status = rs.getString("status");
        boolean late = due != null && due.isBefore(LocalDate.now()) && ("OPEN".equals(status) || "IN_PROGRESS".equals(status));
        return new MailRow(rs.getObject("id", UUID.class), rs.getString("number"), rs.getString("direction"),
                rs.getDate("mail_date").toLocalDate(), rs.getString("correspondent"), rs.getString("subject"),
                rs.getString("reference"), rs.getString("category"), rs.getString("channel"),
                rs.getObject("assigned_to", UUID.class), rs.getString("assigned_name"), due, status,
                rs.getObject("media_id", UUID.class), rs.getString("notes"), rs.getString("created_by"),
                rs.getTimestamp("created_at").toInstant(), late);
    }

    @Transactional(readOnly = true)
    public List<MailRow> mails(String direction, LocalDate from, LocalDate to) {
        StringBuilder w = new StringBuilder(" where 1 = 1");
        List<Object> args = new ArrayList<>();
        if (direction != null && direction.matches("IN|OUT")) {
            w.append(" and direction = ?");
            args.add(direction);
        }
        if (from != null) {
            w.append(" and mail_date >= ?");
            args.add(Date.valueOf(from));
        }
        if (to != null) {
            w.append(" and mail_date <= ?");
            args.add(Date.valueOf(to));
        }
        return jdbc.query(MAIL_SQL + w + " order by mail_date desc, number desc limit 2000", (rs, i) -> mapMail(rs), args.toArray());
    }

    @Transactional(readOnly = true)
    public MailRow mail(UUID id) {
        List<MailRow> l = jdbc.query(MAIL_SQL + " where id = ?", (rs, i) -> mapMail(rs), id);
        if (l.isEmpty()) {
            throw ApiException.notFound("Courrier");
        }
        return l.get(0);
    }

    private String userName(UUID id) {
        if (id == null) {
            return null;
        }
        List<String> l = jdbc.queryForList("select trim(coalesce(first_name, '') || ' ' || coalesce(last_name, '')) from users where id = ?",
                String.class, id);
        if (l.isEmpty()) {
            throw ApiException.notFound("Utilisateur");
        }
        return l.get(0);
    }

    @Transactional
    public MailRow createMail(MailRequest req) {
        UUID id = UUID.randomUUID();
        String number = numbers.next(DocumentNumberService.DocType.CR).replace("CR-", "IN".equals(req.direction()) ? "CA-" : "CD-");
        jdbc.update("""
                insert into mail_register (id, tenant_id, number, direction, mail_date, correspondent, subject, reference, category,
                                           channel, assigned_to, assigned_name, due_date, status, media_id, notes, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, TenantContext.requireTenantId(), number, req.direction(),
                Date.valueOf(req.mailDate() == null ? LocalDate.now() : req.mailDate()), req.correspondent().trim(),
                req.subject().trim(), blank(req.reference()), blank(req.category()), blank(req.channel()), req.assignedTo(),
                userName(req.assignedTo()), req.dueDate() == null ? null : Date.valueOf(req.dueDate()),
                req.status() == null ? "OPEN" : req.status(), req.mediaId(), blank(req.notes()), TenantContext.actorName());
        audit.record("MAIL_REGISTERED", "MailRegister", id, Map.of("number", number, "direction", req.direction()));
        return mail(id);
    }

    @Transactional
    public MailRow updateMail(UUID id, MailRequest req) {
        mail(id);
        jdbc.update("""
                update mail_register set direction = ?, mail_date = ?, correspondent = ?, subject = ?, reference = ?, category = ?,
                       channel = ?, assigned_to = ?, assigned_name = ?, due_date = ?, status = ?, media_id = coalesce(?, media_id),
                       notes = ?, updated_at = now()
                where id = ?
                """, req.direction(), Date.valueOf(req.mailDate() == null ? LocalDate.now() : req.mailDate()),
                req.correspondent().trim(), req.subject().trim(), blank(req.reference()), blank(req.category()),
                blank(req.channel()), req.assignedTo(), userName(req.assignedTo()),
                req.dueDate() == null ? null : Date.valueOf(req.dueDate()), req.status() == null ? "OPEN" : req.status(),
                req.mediaId(), blank(req.notes()), id);
        audit.record("MAIL_UPDATED", "MailRegister", id, Map.of("status", String.valueOf(req.status())));
        return mail(id);
    }

    @Transactional
    public void deleteMail(UUID id) {
        MailRow m = mail(id);
        jdbc.update("delete from mail_register where id = ?", id);
        audit.record("MAIL_DELETED", "MailRegister", id, Map.of("number", m.number()));
    }

    // ------------------------------------------------------------------ numéros réservés

    @Transactional
    public Map<String, Object> reserveNumbers(NumbersRequest req) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < req.count(); i++) {
            out.add(numbers.next(DocumentNumberService.DocType.valueOf(req.type())));
        }
        audit.record("DOCUMENT_NUMBERS_RESERVED", "Document", null, Map.of("type", req.type(), "first", out.get(0),
                "last", out.get(out.size() - 1)));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("numbers", out);
        m.put("at", Timestamp.from(Instant.now()).toInstant());
        return m;
    }
}
