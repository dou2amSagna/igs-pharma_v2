package com.igspharma.inventory;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.scanner.ScannerService;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Inventaire à plusieurs téléphones.
 * <ul>
 *   <li>Le responsable affiche un QR code commun (valable 7 jours, désactivé à la fin de l'inventaire) : chaque membre
 *       de l'équipe le scanne, tape son nom et compte avec son téléphone, sans compte ni mot de passe.</li>
 *   <li>Chaque téléphone reçoit son jeton de compteur, sans durée limite : il compte, termine, reprend et corrige ses
 *       comptages jusqu'à ce que le responsable le déconnecte ou que l'inventaire soit validé ou annulé (tous les
 *       téléphones sont alors déconnectés). Ses comptages entrent dans {@code inventory_counts} (device_id = compteur,
 *       nom du compteur, péremption lue sur les boîtes), envoi idempotent : un comptage reste sur le téléphone tant
 *       qu'il n'est pas reçu (Wi-Fi coupé).</li>
 *   <li>Le responsable voit les compteurs, leur part (rayons, lettres), leurs comptages en direct, et les produits
 *       inconnus du logiciel qu'ils signalent.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class InventoryPhoneService {

    private static final SecureRandom RANDOM = new SecureRandom();
    /** QR code commun : pour relier de nouveaux téléphones (les téléphones reliés, eux, n'expirent pas). */
    private static final Duration QR_VALIDITY = Duration.ofDays(7);
    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public record SessionResponse(String token, Instant expiresAt, List<String> lanUrls) {
    }

    public record JoinRequest(@Size(max = 200) String token, @Size(max = 120) String name) {
    }

    /** @param expiryDate péremption lue sur les boîtes (AAAA-MM-JJ, ou AAAA-MM : fin du mois ; vide : sans date) */
    public record EntryRequest(@Size(max = 120) String itemId, BigDecimal qty, @Size(max = 120) String zone,
                               @Size(max = 60) String clientKey, @Size(max = 20) String expiryDate) {
    }

    /** @param expiryDate null : péremption inchangée ; vide : retirée ; sinon nouvelle date */
    public record CorrectRequest(BigDecimal qty, @Size(max = 10) String mode, @Size(max = 20) String expiryDate) {
    }

    public record LotRequest(UUID productId, @Size(max = 60) String lotNo, @Size(max = 20) String expiryDate) {
    }

    public record UnknownRequest(@Size(max = 250) String name, @Size(max = 60) String barcode, @Size(max = 60) String lotNo,
                                 @Size(max = 20) String expiryDate, BigDecimal qty, @Size(max = 120) String zone) {
    }

    public record PartRequest(List<String> zones, @Size(max = 10) String rangeFrom, @Size(max = 10) String rangeTo) {
    }

    public record ResolveRequest(@Size(max = 10) String action, UUID productId, Long price) {
    }

    /** Compteur identifié par son jeton (téléphone). */
    record Counter(UUID id, UUID tenantId, UUID campaignId, String name, String via, boolean finished, boolean disconnected,
                   List<String> zones, String rangeFrom, String rangeTo, String campaignStatus) {
    }

    /**
     * Compteurs de la campagne qui portent le même nom que le compteur donné (casse et espaces ignorés) : une personne
     * qui rouvre le lien retrouve ses comptages au lieu de tout recompter.
     */
    static final String SAME_NAME = """
            select c2.id from inventory_counters c2 join inventory_counters me on me.id = ?
            where c2.campaign_id = me.campaign_id
              and lower(regexp_replace(trim(c2.name), '\\s+', ' ', 'g')) = lower(regexp_replace(trim(me.name), '\\s+', ' ', 'g'))""";

    private final JdbcTemplate jdbc;
    private final InventoryService inventories;
    private final AuditService audit;

    private static String newToken() {
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String local(Timestamp t) {
        return t == null ? "" : LOCAL.format(t.toInstant().atZone(ZoneId.of("Africa/Dakar")));
    }

    private void requireCounting(UUID campaignId) {
        List<String> st = jdbc.queryForList("select status from inventory_campaigns where id = ?", String.class, campaignId);
        if (st.isEmpty()) {
            throw ApiException.notFound("Inventaire");
        }
        if (!"IN_PROGRESS".equals(st.get(0))) {
            throw new ApiException(ErrorCode.INVENTORY_NOT_OPEN, "Démarrez le comptage de l'inventaire avant d'y relier des téléphones");
        }
    }

    // ================================================================== côté responsable (connecté)

    @Transactional
    public SessionResponse openSession(UUID campaignId) {
        requireCounting(campaignId);
        String token = newToken();
        Instant expires = Instant.now().plus(QR_VALIDITY);
        jdbc.update("update inventory_phone_sessions set active = false where campaign_id = ? and active", campaignId);
        jdbc.update("""
                insert into inventory_phone_sessions (id, tenant_id, campaign_id, token_hash, created_by, expires_at)
                values (?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), TenantContext.requireTenantId(), campaignId, hash(token), TenantContext.actorName(),
                Timestamp.from(expires));
        audit.record("INVENTORY_QR_OPENED", "Inventory", campaignId, Map.of("expiresAt", expires.toString()));
        return new SessionResponse(token, expires, ScannerService.lanUrls());
    }

    @Transactional
    public void closeSession(UUID campaignId, boolean disconnectPhones) {
        // inventaire d'une autre pharmacie (invisible par la RLS) : introuvable, et rien n'est journalisé
        if (jdbc.queryForList("select id from inventory_campaigns where id = ?", UUID.class, campaignId).isEmpty()) {
            throw ApiException.notFound("Inventaire");
        }
        jdbc.update("update inventory_phone_sessions set active = false where campaign_id = ? and active", campaignId);
        if (disconnectPhones) {
            jdbc.update("update inventory_counters set disconnected = true where campaign_id = ? and via = 'phone'", campaignId);
        }
        audit.record(disconnectPhones ? "INVENTORY_PHONES_DISCONNECTED" : "INVENTORY_QR_CLOSED", "Inventory", campaignId, Map.of());
    }

    /** Ce membre connecté compte avec son propre appareil (sans QR code) : un compteur à son nom. */
    public Map<String, Object> joinSelf(UUID campaignId) {
        return joinSelf(campaignId, null);
    }

    /**
     * Plusieurs postes peuvent compter sous le même compte (poste partagé, même identifiant sur deux ordinateurs) : un
     * poste qui garde son jeton le réutilise ; un compteur de ce membre resté silencieux plus de 2 minutes est repris ;
     * sinon un nouveau compteur « (poste N) » est créé. Un poste qui compte n'est jamais déconnecté par un autre (avant,
     * chaque clic remplaçait le jeton et les comptages de l'autre poste restaient bloqués sur l'appareil).
     */
    @Transactional
    public Map<String, Object> joinSelf(UUID campaignId, String previousToken) {
        requireCounting(campaignId);
        UUID me = TenantContext.actorId();
        String name = TenantContext.actorName() == null ? "Compteur" : TenantContext.actorName();
        if (previousToken != null && !previousToken.isBlank()) {
            List<Map<String, Object>> kept = jdbc.queryForList("""
                    select id, name from inventory_counters
                    where campaign_id = ? and token_hash = ? and via = 'pc' and user_id is not distinct from ?
                    """, campaignId, hash(previousToken), me);
            if (!kept.isEmpty()) {
                jdbc.update("update inventory_counters set disconnected = false, finished = false, last_seen = now() where id = ?",
                        kept.get(0).get("id"));
                return Map.of("counterToken", previousToken, "name", String.valueOf(kept.get(0).get("name")));
            }
        }
        String token = newToken();
        List<Map<String, Object>> idle = me == null ? List.of() : jdbc.queryForList("""
                select id, name from inventory_counters
                where campaign_id = ? and user_id = ? and via = 'pc'
                  and (disconnected or last_seen is null or last_seen < now() - interval '2 minutes')
                order by created_at limit 1
                """, campaignId, me);
        if (!idle.isEmpty()) {
            jdbc.update("""
                    update inventory_counters set token_hash = ?, disconnected = false, finished = false, last_seen = now()
                    where id = ?
                    """, hash(token), idle.get(0).get("id"));
            return Map.of("counterToken", token, "name", String.valueOf(idle.get(0).get("name")));
        }
        Integer others = me == null ? Integer.valueOf(0) : jdbc.queryForObject(
                "select count(*) from inventory_counters where campaign_id = ? and user_id = ? and via = 'pc'",
                Integer.class, campaignId, me);
        String label = others == null || others == 0 ? name : name + " (poste " + (others + 1) + ")";
        label = label.substring(0, Math.min(120, label.length()));
        jdbc.update("""
                insert into inventory_counters (id, tenant_id, campaign_id, via, user_id, name, token_hash, last_seen)
                values (?, ?, ?, 'pc', ?, ?, ?, now())
                """, UUID.randomUUID(), TenantContext.requireTenantId(), campaignId, me, label, hash(token));
        return Map.of("counterToken", token, "name", label);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> phones(UUID campaignId) {
        List<Map<String, Object>> sessions = jdbc.queryForList("""
                select expires_at from inventory_phone_sessions where campaign_id = ? and active and expires_at > now()
                order by created_at desc limit 1
                """, campaignId);
        List<Map<String, Object>> counters = jdbc.query("""
                select c.id, c.name, c.via, c.finished, c.disconnected, c.last_seen, c.current_item, c.zones, c.range_from,
                       c.range_to, (select count(*) from inventory_counts k where k.device_id = c.id) as entries
                from inventory_counters c where c.campaign_id = ? order by c.created_at
                """, (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("CounterID", rs.getObject("id", UUID.class));
            m.put("Name", rs.getString("name"));
            m.put("Via", rs.getString("via"));
            m.put("Finished", rs.getBoolean("finished") ? "YES" : "NO");
            m.put("Disconnected", rs.getBoolean("disconnected") ? "YES" : "NO");
            m.put("LastSeen", local(rs.getTimestamp("last_seen")));
            m.put("current", rs.getString("current_item"));
            m.put("zones", zones(rs.getString("zones")));
            m.put("RangeFrom", rs.getString("range_from") == null ? "" : rs.getString("range_from"));
            m.put("RangeTo", rs.getString("range_to") == null ? "" : rs.getString("range_to"));
            m.put("entries", rs.getLong("entries"));
            return m;
        }, campaignId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("qrActive", !sessions.isEmpty());
        out.put("qrExpiresAt", sessions.isEmpty() ? null : ((Timestamp) sessions.get(0).get("expires_at")).toInstant());
        out.put("counters", counters);
        out.put("unknowns", unknowns(campaignId));
        return out;
    }

    private static List<String> zones(String s) {
        return s == null || s.isBlank() ? List.of() : Arrays.stream(s.split("\\|")).filter(x -> !x.isBlank()).toList();
    }

    private List<Map<String, Object>> unknowns(UUID campaignId) {
        return jdbc.query("""
                select id, counter_name, name, barcode, lot_number, expiry_date, qty, zone, status, created_at
                from inventory_unknowns where campaign_id = ? order by created_at
                """, (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("UnkID", rs.getObject("id", UUID.class));
            m.put("CounterName", rs.getString("counter_name"));
            m.put("Name", rs.getString("name"));
            m.put("Barcode", rs.getString("barcode"));
            m.put("LotNo", rs.getString("lot_number"));
            m.put("ExpiryDate", rs.getDate("expiry_date") == null ? "" : rs.getDate("expiry_date").toString());
            m.put("Qty", rs.getBigDecimal("qty"));
            m.put("Zone", rs.getString("zone"));
            m.put("Status", switch (rs.getString("status")) {
                case "LINKED" -> "Linked";
                case "DISMISSED" -> "Dismissed";
                default -> "Pending";
            });
            m.put("CreatedAt", local(rs.getTimestamp("created_at")));
            return m;
        }, campaignId);
    }

    @Transactional
    public void setPart(UUID campaignId, UUID counterId, PartRequest req) {
        String zs = req.zones() == null ? null : String.join("|", req.zones().stream().map(String::trim).filter(x -> !x.isEmpty()).toList());
        int n = jdbc.update("update inventory_counters set zones = ?, range_from = ?, range_to = ? where id = ? and campaign_id = ?",
                zs == null || zs.isEmpty() ? null : zs, blank(req.rangeFrom()), blank(req.rangeTo()), counterId, campaignId);
        if (n == 0) {
            throw ApiException.notFound("Compteur");
        }
    }

    @Transactional
    public void disconnect(UUID campaignId, UUID counterId) {
        if (jdbc.update("update inventory_counters set disconnected = true where id = ? and campaign_id = ?", counterId, campaignId) == 0) {
            throw ApiException.notFound("Compteur");
        }
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(Locale.ROOT);
    }

    /** Correction d'un comptage depuis l'ordinateur (erreur de saisie ou recomptage). */
    @Transactional
    public void correct(UUID campaignId, UUID countId, CorrectRequest req) {
        requireCounting(campaignId);
        apply(countId, campaignId, null, req);
    }

    private void apply(UUID countId, UUID campaignId, UUID deviceId, CorrectRequest req) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select k.product_id, p.units_per_box, p.retail_enabled, k.counted_at, c.reopened_at
                from inventory_counts k join products p on p.id = k.product_id join inventory_campaigns c on c.id = k.campaign_id
                where k.id = ? and k.campaign_id = ? and (cast(? as uuid) is null or k.device_id in (%s))
                """.formatted(SAME_NAME), countId, campaignId, deviceId, deviceId);
        if (rows.isEmpty()) {
            throw ApiException.notFound("Comptage");
        }
        // reprise d'un inventaire validé : un comptage déjà validé ne se corrige ni ne se recompte
        if (rows.get(0).get("reopened_at") instanceof Timestamp reopened && rows.get(0).get("counted_at") instanceof Timestamp at
                && !at.after(reopened)) {
            throw new ApiException(ErrorCode.INVENTORY_STATE, InventoryService.VALIDATED_COUNT);
        }
        int[] bu = split(req.qty(), rows.get(0));
        boolean recount = "recount".equals(req.mode());
        boolean withExpiry = req.expiryDate() != null;
        LocalDate exp = withExpiry ? expiry(req.expiryDate()) : null;
        List<Object> args = new ArrayList<>(List.of(bu[0], bu[1]));
        if (withExpiry) {
            args.add(exp);
        }
        args.add(countId);
        jdbc.update("update inventory_counts set counted_boxes = ?, counted_units = ?" + (recount ? ", counted_at = now()" : "")
                + (withExpiry ? ", expiry_date = ?" : "") + " where id = ?", args.toArray());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("count", countId.toString());
        details.put("boxes", bu[0]);
        details.put("units", bu[1]);
        details.put("mode", recount ? "recount" : "correct");
        if (withExpiry) {
            details.put("expiryDate", exp == null ? "" : exp.toString());
        }
        audit.record("INVENTORY_COUNT_CORRECTED", "Inventory", campaignId, details);
    }

    /** Péremption envoyée par le téléphone : vide = sans date ; AAAA-MM-JJ, ou AAAA-MM (fin du mois). */
    static LocalDate expiry(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String v = s.trim();
        try {
            return InventoryService.checkExpiry(v.length() == 7 ? java.time.YearMonth.parse(v).atEndOfMonth() : LocalDate.parse(v));
        } catch (java.time.format.DateTimeParseException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Date de péremption invalide : " + v);
        }
    }

    /** Boîtes (fraction possible) → boîtes fermées + unités de la boîte ouverte. */
    private static int[] split(BigDecimal qty, Map<String, Object> product) {
        if (qty == null || qty.signum() < 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Quantité invalide");
        }
        int upb = Math.max(1, ((Number) product.get("units_per_box")).intValue());
        boolean retail = Boolean.TRUE.equals(product.get("retail_enabled")) && upb > 1;
        if (!retail) {
            return new int[]{qty.setScale(0, RoundingMode.HALF_UP).intValue(), 0};
        }
        int total = qty.multiply(BigDecimal.valueOf(upb)).setScale(0, RoundingMode.HALF_UP).intValue();
        return new int[]{total / upb, total % upb};
    }

    @Transactional
    public void addUnknown(UUID campaignId, UnknownRequest req, String counterName) {
        // la clé étrangère vers inventory_campaigns ignore la RLS : on vérifie d'abord que l'inventaire est visible
        // (donc de cette pharmacie) et en cours de comptage
        requireCounting(campaignId);
        if (trim(req.name()) == null && trim(req.barcode()) == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Indiquez le nom lu sur la boîte ou le code-barres");
        }
        jdbc.update("""
                insert into inventory_unknowns (id, tenant_id, campaign_id, counter_name, name, barcode, lot_number, expiry_date, qty, zone)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), TenantContext.requireTenantId(), campaignId, counterName, trim(req.name()),
                trim(req.barcode()), trim(req.lotNo()), date(req.expiryDate()), req.qty() == null ? BigDecimal.ZERO : req.qty(),
                trim(req.zone()));
    }

    @Transactional
    public void resolveUnknown(UUID campaignId, UUID unknownId, ResolveRequest req) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select barcode, qty, status, expiry_date from inventory_unknowns where id = ? and campaign_id = ?", unknownId, campaignId);
        if (rows.isEmpty()) {
            throw ApiException.notFound("Produit signalé");
        }
        if (!"PENDING".equals(rows.get(0).get("status"))) {
            throw new ApiException(ErrorCode.CONFLICT, "Signalement déjà traité");
        }
        String action = req.action() == null ? "" : req.action();
        switch (action) {
            case "dismiss" -> jdbc.update("update inventory_unknowns set status = 'DISMISSED', resolved_by = ?, resolved_at = now() where id = ?",
                    TenantContext.actorName(), unknownId);
            case "link" -> {
                if (req.productId() == null) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choisissez la fiche à associer");
                }
                if ("CLOSED".equals(jdbc.queryForObject("select status from inventory_campaigns where id = ?", String.class, campaignId))) {
                    throw new ApiException(ErrorCode.INVENTORY_NOT_OPEN,
                            "Inventaire validé : cliquez sur « Reprendre l'inventaire » pour associer ce produit et ajouter son comptage");
                }
                requireCounting(campaignId);
                Map<String, Object> p = jdbc.queryForMap("select units_per_box, retail_enabled from products where id = ?", req.productId());
                int[] bu = split((BigDecimal) rows.get(0).get("qty"), p);
                Object exp = rows.get(0).get("expiry_date");
                inventories.addCounts(campaignId, List.of(new InventoryService.CountRequest(
                        UUID.nameUUIDFromBytes(("unknown:" + unknownId).getBytes(StandardCharsets.UTF_8)), req.productId(), null,
                        null, bu[0], bu[1], null, exp instanceof java.sql.Date d ? d.toLocalDate() : null)));
                String code = (String) rows.get(0).get("barcode");
                if (code != null && !code.isBlank()) {
                    jdbc.update("""
                            insert into product_barcodes (id, tenant_id, product_id, code_type, code) values (?, ?, ?, 'EAN', ?)
                            on conflict (tenant_id, code) do nothing
                            """, UUID.randomUUID(), TenantContext.requireTenantId(), req.productId(), code.trim());
                }
                jdbc.update("update inventory_unknowns set status = 'LINKED', product_id = ?, resolved_by = ?, resolved_at = now() where id = ?",
                        req.productId(), TenantContext.actorName(), unknownId);
            }
            // la fiche se crée depuis l'écran de l'inventaire (fiche produit préremplie), puis elle est associée (« link »)
            case "create" -> throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Créez la fiche (bouton « Créer la fiche » de l'inventaire), puis associez-la");
            default -> throw new ApiException(ErrorCode.VALIDATION_FAILED, "Action inconnue");
        }
        audit.record("INVENTORY_UNKNOWN_" + action.toUpperCase(Locale.ROOT), "Inventory", campaignId, Map.of("unknown", unknownId.toString()));
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static LocalDate date(String s) {
        try {
            return s == null || s.isBlank() ? null : LocalDate.parse(s.trim());
        } catch (Exception e) {
            return null;
        }
    }

    // ================================================================== côté téléphone (sans connexion)

    private Counter counter(String token) {
        if (token == null || token.isBlank()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Téléphone non relié : scannez à nouveau le QR code");
        }
        List<Counter> found = TenantContext.asPlatform(() -> jdbc.query("""
                select c.id, c.tenant_id, c.campaign_id, c.name, c.via, c.finished, c.disconnected, c.zones, c.range_from,
                       c.range_to, k.status
                from inventory_counters c join inventory_campaigns k on k.id = c.campaign_id where c.token_hash = ?
                """, (rs, i) -> new Counter(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getString(4), rs.getString(5), rs.getBoolean(6), rs.getBoolean(7), zones(rs.getString(8)),
                rs.getString(9) == null ? "" : rs.getString(9), rs.getString(10) == null ? "" : rs.getString(10),
                rs.getString(11)), hash(token)));
        if (found.isEmpty()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Téléphone non reconnu : scannez à nouveau le QR code de l'inventaire");
        }
        // inventaire validé ou annulé sur l'ordinateur : tous ses téléphones sont déconnectés (sans proposer de revenir)
        String campaign = found.get(0).campaignStatus();
        if ("CLOSED".equals(campaign) || "CANCELLED".equals(campaign)) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "CLOSED".equals(campaign)
                    ? "Inventaire validé : ce téléphone est déconnecté. Merci pour vos comptages !"
                    : "Inventaire annulé : ce téléphone est déconnecté.", Map.of("reason", "INVENTORY_CLOSED"));
        }
        if (found.get(0).disconnected()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Ce téléphone a été déconnecté de l'inventaire : scannez à nouveau le QR code");
        }
        return found.get(0);
    }

    private <T> T as(Counter c, Supplier<T> action) {
        String who = c.name() + ("phone".equals(c.via()) ? " (téléphone)" : "");
        return TenantContext.call(new TenantContext.State(c.tenantId(), null, false, TenantContext.ActorType.SYSTEM, null, who), action);
    }

    public Map<String, Object> join(JoinRequest req) {
        String name = req.name() == null ? "" : req.name().trim();
        if (name.length() < 2) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Tapez votre prénom et votre nom");
        }
        List<Map<String, Object>> s = TenantContext.asPlatform(() -> jdbc.queryForList("""
                select id, tenant_id, campaign_id from inventory_phone_sessions
                where token_hash = ? and active and expires_at > now()
                """, hash(req.token() == null ? "" : req.token())));
        if (s.isEmpty()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "QR code expiré ou désactivé : demandez au responsable d'en afficher un nouveau");
        }
        UUID tenant = (UUID) s.get(0).get("tenant_id");
        UUID campaign = (UUID) s.get(0).get("campaign_id");
        UUID session = (UUID) s.get(0).get("id");
        String token = newToken();
        String clean = name.replaceAll("\\s+", " ");
        Integer already = TenantContext.call(TenantContext.system(tenant, null), () -> {
            requireCounting(campaign);
            UUID id = UUID.randomUUID();
            jdbc.update("""
                    insert into inventory_counters (id, tenant_id, campaign_id, session_id, via, name, token_hash, last_seen)
                    values (?, ?, ?, ?, 'phone', ?, ?, now())
                    """, id, tenant, campaign, session, clean.substring(0, Math.min(120, clean.length())), hash(token));
            // même personne reconnectée (même nom) : ses comptages déjà reçus restent les siens
            return jdbc.queryForObject("select count(*) from inventory_counts where campaign_id = ? and device_id in (" + SAME_NAME + ")",
                    Integer.class, campaign, id);
        });
        return Map.of("ok", true, "counterToken", token, "name", clean, "alreadyCounted", already == null ? 0 : already);
    }

    private static String status(String s) {
        return switch (s) {
            case "IN_PROGRESS" -> "Counting";
            case "CLOSED" -> "Validated";
            case "CANCELLED" -> "Cancelled";
            default -> "Created";
        };
    }

    /** Liste des lots à compter (chargée une fois par le téléphone, puis à la demande). */
    public Map<String, Object> catalog(String token) {
        Counter c = counter(token);
        return as(c, () -> {
            // périmètre de la campagne (rayons choisis, médicaments délivrés sur la période) : null = tout
            java.util.Set<UUID> scope = inventories.scopeProductIds(c.campaignId());
            Map<UUID, String> codes = new LinkedHashMap<>();
            jdbc.query("select product_id, string_agg(code, ' ' order by code) from product_barcodes group by product_id",
                    rs -> {
                        codes.put(rs.getObject(1, UUID.class), rs.getString(2));
                    });
            List<Map<String, Object>> items = new ArrayList<>();
            Map<UUID, Map<String, Object>> products = new LinkedHashMap<>();
            jdbc.query("""
                    select p.id, p.name, p.dosage, p.units_per_box, p.retail_enabled, p.retail_unit_label, sh.name as shelf,
                           b.id as batch_id, b.lot_number, b.expiry_date
                    from products p
                    left join shelves sh on sh.id = p.shelf_id
                    left join batches b on b.product_id = p.id and (b.sealed_boxes <> 0 or b.loose_units <> 0)
                    where p.status = 'ACTIVE' and p.track_stock and p.merged_into_id is null
                    order by p.name, b.expiry_date nulls last
                    """, rs -> {
                UUID pid = rs.getObject("id", UUID.class);
                if (scope != null && !scope.contains(pid)) {
                    return;
                }
                String n = rs.getString("name");
                String d = rs.getString("dosage");
                String name = d != null && !d.isBlank() && !n.toLowerCase(Locale.ROOT).contains(d.toLowerCase(Locale.ROOT)) ? n + " " + d : n;
                int upb = rs.getInt("units_per_box");
                boolean retail = rs.getBoolean("retail_enabled") && upb > 1;
                UUID bid = rs.getObject("batch_id", UUID.class);
                String all = codes.get(pid);
                String first = all == null ? "" : all.split(" ")[0];
                Map<String, Object> it = new LinkedHashMap<>();
                it.put("itemId", pid + "|" + (bid == null ? "" : bid));
                it.put("productId", pid);
                it.put("name", name);
                it.put("lotNo", rs.getString("lot_number") == null ? "" : rs.getString("lot_number"));
                it.put("expiryDate", rs.getDate("expiry_date") == null ? "" : rs.getDate("expiry_date").toString());
                it.put("zone", rs.getString("shelf") == null ? "" : rs.getString("shelf"));
                it.put("barcode", all == null ? "" : all);
                it.put("packs", retail ? List.of(Map.of("name", rs.getString("retail_unit_label") == null
                        || rs.getString("retail_unit_label").isBlank() ? "unité" : rs.getString("retail_unit_label"), "per", upb)) : List.of());
                items.add(it);
                products.computeIfAbsent(pid, k -> {
                    Map<String, Object> p = new LinkedHashMap<>();
                    p.put("ProductID", pid);
                    p.put("ProductName", name);
                    p.put("Barcode", first);
                    p.put("Codes", all == null ? List.of() : List.of(all.split(" ")));
                    return p;
                });
            });
            List<String> zones = jdbc.queryForList("select name from shelves order by name", String.class);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("items", items);
            out.put("products", new ArrayList<>(products.values()));
            out.put("zones", zones);
            return out;
        });
    }

    /** État léger (toutes les 6 s) : campagne, compteur, mes comptages, lots déjà comptés. */
    public Map<String, Object> state(String token) {
        Counter c = counter(token);
        return as(c, () -> {
            jdbc.update("update inventory_counters set last_seen = now() where id = ?", c.id());
            Map<String, Object> camp = jdbc.queryForMap("select name, status, default_expiry from inventory_campaigns where id = ?",
                    c.campaignId());
            String pharmacy = jdbc.queryForObject("select name from tenants where id = ?", String.class, c.tenantId());
            Map<String, Object> inv = new LinkedHashMap<>();
            inv.put("Title", camp.get("name"));
            inv.put("KindLabel", "Inventaire du stock");
            inv.put("pharmacy", pharmacy);
            inv.put("Status", status((String) camp.get("status")));
            inv.put("Mode", "count");
            // péremption proposée quand le lot n'a pas de date (le compteur l'ajuste à la lecture de la boîte)
            inv.put("DefaultExpiry", camp.get("default_expiry") == null ? "" : camp.get("default_expiry").toString());
            Map<String, Object> counter = new LinkedHashMap<>();
            counter.put("name", c.name());
            counter.put("finished", c.finished());
            counter.put("zones", c.zones());
            counter.put("rangeFrom", c.rangeFrom());
            counter.put("rangeTo", c.rangeTo());
            List<Map<String, Object>> mine = jdbc.query("""
                    select k.id, k.product_id, k.batch_id, p.name, p.units_per_box, p.retail_enabled, b.lot_number,
                           k.counted_boxes, k.counted_units, k.counted_at, sh.name as shelf, k.expiry_date,
                           (ic.status = 'IN_PROGRESS' and ic.reopened_at is not null and k.counted_at <= ic.reopened_at) as locked
                    from inventory_counts k join products p on p.id = k.product_id join inventory_campaigns ic on ic.id = k.campaign_id
                    left join batches b on b.id = k.batch_id left join shelves sh on sh.id = k.shelf_id
                    where k.campaign_id = ? and k.device_id in (%s) order by k.counted_at desc limit 300
                    """.formatted(SAME_NAME), (rs, i) -> {
                int upb = Math.max(1, rs.getInt("units_per_box"));
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("EntryID", rs.getObject("id", UUID.class));
                m.put("ItemID", rs.getObject("product_id", UUID.class) + "|" + (rs.getObject("batch_id") == null ? "" : rs.getObject("batch_id", UUID.class)));
                m.put("ProductName", rs.getString("name"));
                m.put("LotNo", rs.getString("lot_number") == null ? "" : rs.getString("lot_number"));
                m.put("Qty", BigDecimal.valueOf(rs.getInt("counted_boxes")).add(BigDecimal.valueOf(rs.getInt("counted_units"))
                        .divide(BigDecimal.valueOf(upb), 4, RoundingMode.HALF_UP)).stripTrailingZeros());
                m.put("Zone", rs.getString("shelf") == null ? "" : rs.getString("shelf"));
                m.put("CountedAt", local(rs.getTimestamp("counted_at")));
                m.put("ExpiryDate", rs.getDate("expiry_date") == null ? "" : rs.getDate("expiry_date").toString());
                // reprise d'un inventaire validé : comptage déjà appliqué au stock, il ne se modifie plus
                m.put("Locked", rs.getBoolean("locked"));
                return m;
            }, c.campaignId(), c.id());
            // lots déjà comptés par toute l'équipe, avec le nom des compteurs : les autres téléphones les voient cochés
            // (« ✓ compté par … ») et ne les recomptent pas
            Map<String, String> countedBy = new LinkedHashMap<>();
            jdbc.query("""
                    select product_id::text || '|' || coalesce(batch_id::text, '') as item,
                           string_agg(distinct coalesce(nullif(trim(counted_by_name), ''), 'un compteur'), ', ') as names
                    from inventory_counts where campaign_id = ? group by 1
                    """, rs -> {
                countedBy.put(rs.getString("item"), rs.getString("names"));
            }, c.campaignId());
            List<String> counted = new ArrayList<>(countedBy.keySet());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("inventory", inv);
            out.put("counter", counter);
            out.put("mine", mine);
            out.put("counted", counted);
            out.put("countedBy", countedBy);
            out.put("asks", List.of());
            return out;
        });
    }

    public Map<String, Object> current(String token, String itemLabel) {
        Counter c = counter(token);
        return as(c, () -> {
            jdbc.update("update inventory_counters set current_item = ?, last_seen = now() where id = ?",
                    itemLabel == null || itemLabel.isBlank() ? null : itemLabel.substring(0, Math.min(250, itemLabel.length())), c.id());
            return Map.of("ok", true);
        });
    }

    public Map<String, Object> entry(String token, EntryRequest req) {
        Counter c = counter(token);
        if (req.itemId() == null || req.qty() == null || req.clientKey() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Comptage incomplet");
        }
        String[] parts = req.itemId().split("\\|", -1);
        UUID productId;
        UUID batchId;
        try {
            productId = UUID.fromString(parts[0]);
            batchId = parts.length > 1 && !parts[1].isBlank() ? UUID.fromString(parts[1]) : null;
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Lot inconnu");
        }
        LocalDate exp = expiry(req.expiryDate());
        return as(c, () -> {
            requireCounting(c.campaignId());
            Map<String, Object> p = jdbc.queryForMap("select units_per_box, retail_enabled from products where id = ?", productId);
            int[] bu = split(req.qty(), p);
            UUID shelf = null;
            if (req.zone() != null && !req.zone().isBlank()) {
                List<UUID> s = jdbc.queryForList("select id from shelves where lower(name) = lower(?) limit 1", UUID.class, req.zone().trim());
                shelf = s.isEmpty() ? null : s.get(0);
            }
            UUID clientUuid = UUID.nameUUIDFromBytes((c.id() + ":" + req.clientKey()).getBytes(StandardCharsets.UTF_8));
            inventories.addCounts(c.campaignId(), List.of(new InventoryService.CountRequest(clientUuid, productId, batchId, shelf,
                    bu[0], bu[1], c.id(), exp)));
            jdbc.update("update inventory_counters set last_seen = now(), current_item = null where id = ?", c.id());
            return Map.of("ok", true);
        });
    }

    /** Comptages déjà reçus pour un article, tous compteurs confondus (mine : faits sous mon nom). */
    public Map<String, Object> productCounts(String token, UUID productId) {
        Counter c = counter(token);
        return as(c, () -> {
            List<Map<String, Object>> rows = jdbc.query("""
                    select k.id, k.product_id, k.batch_id, b.lot_number, p.units_per_box, k.counted_boxes, k.counted_units,
                           k.counted_by_name, k.counted_at, coalesce(k.expiry_date, b.expiry_date) as expiry, sh.name as shelf,
                           k.device_id in (%s) as mine,
                           (ic.status = 'IN_PROGRESS' and ic.reopened_at is not null and k.counted_at <= ic.reopened_at) as locked
                    from inventory_counts k join products p on p.id = k.product_id join inventory_campaigns ic on ic.id = k.campaign_id
                    left join batches b on b.id = k.batch_id left join shelves sh on sh.id = k.shelf_id
                    where k.campaign_id = ? and k.product_id = ? order by k.counted_at
                    """.formatted(SAME_NAME), (rs, i) -> {
                int upb = Math.max(1, rs.getInt("units_per_box"));
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("EntryID", rs.getObject("id", UUID.class));
                m.put("ItemID", rs.getObject("product_id", UUID.class) + "|" + (rs.getObject("batch_id") == null ? "" : rs.getObject("batch_id", UUID.class)));
                m.put("LotNo", rs.getString("lot_number") == null ? "" : rs.getString("lot_number"));
                m.put("ExpiryDate", rs.getDate("expiry") == null ? "" : rs.getDate("expiry").toString());
                m.put("Qty", BigDecimal.valueOf(rs.getInt("counted_boxes")).add(BigDecimal.valueOf(rs.getInt("counted_units"))
                        .divide(BigDecimal.valueOf(upb), 4, RoundingMode.HALF_UP)).stripTrailingZeros());
                m.put("CounterName", rs.getString("counted_by_name") == null ? "" : rs.getString("counted_by_name"));
                m.put("CountedAt", local(rs.getTimestamp("counted_at")));
                m.put("Zone", rs.getString("shelf") == null ? "" : rs.getString("shelf"));
                m.put("Mine", rs.getBoolean("mine"));
                m.put("Locked", rs.getBoolean("locked"));
                return m;
            }, c.id(), c.campaignId(), productId);
            return Map.of("ok", true, "counts", rows);
        });
    }

    public Map<String, Object> correctOwn(String token, UUID countId, CorrectRequest req) {
        Counter c = counter(token);
        return as(c, () -> {
            requireCounting(c.campaignId());
            apply(countId, c.campaignId(), c.id(), req);
            return Map.of("ok", true);
        });
    }

    /** Lot absent de la liste : il est compté sans n° de lot (l'écart se répartit à la validation). */
    public Map<String, Object> lot(String token, LotRequest req) {
        Counter c = counter(token);
        if (req.productId() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choisissez le médicament");
        }
        return as(c, () -> {
            Map<String, Object> p = jdbc.queryForMap("select id, name from products where id = ?", req.productId());
            Map<String, Object> it = new LinkedHashMap<>();
            it.put("itemId", p.get("id") + "|");
            it.put("productId", p.get("id"));
            it.put("name", p.get("name"));
            it.put("lotNo", req.lotNo() == null ? "" : req.lotNo());
            it.put("expiryDate", req.expiryDate() == null ? "" : req.expiryDate());
            it.put("zone", "");
            it.put("packs", List.of());
            return Map.of("ok", true, "itemId", p.get("id") + "|", "item", it);
        });
    }

    public Map<String, Object> unknown(String token, UnknownRequest req) {
        Counter c = counter(token);
        return as(c, () -> {
            requireCounting(c.campaignId());
            addUnknown(c.campaignId(), req, c.name());
            return Map.of("ok", true);
        });
    }

    public Map<String, Object> finish(String token, boolean done) {
        Counter c = counter(token);
        return as(c, () -> {
            jdbc.update("update inventory_counters set finished = ?, last_seen = now() where id = ?", done, c.id());
            return Map.of("ok", true);
        });
    }
}
