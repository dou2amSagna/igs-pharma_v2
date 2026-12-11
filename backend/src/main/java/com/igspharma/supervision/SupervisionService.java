package com.igspharma.supervision;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Supervision (droit {@code supervision:access}, titulaire par défaut) :
 * <ul>
 *   <li>postes : chaque navigateur connecté envoie son état toutes les 20 s ({@link #heartbeat}) ; la supervision voit
 *   l'utilisateur, l'écran ouvert, la caisse, l'imprimante, le tiroir, et peut envoyer un message, fermer la session
 *   ou verrouiller le poste (ordre remis au prochain signal du poste) ; la prise en main passe par le lien
 *   Chrome Remote Desktop du poste ;</li>
 *   <li>caméras : flux des caméras IP ou de l'enregistreur (NVR/DVR) affichés en mosaïque.</li>
 * </ul>
 * Chaque ouverture, ordre, prise en main et changement de caméra est noté dans le journal d'audit.
 */
@Service
@RequiredArgsConstructor
public class SupervisionService {

    /**
     * Au-delà, le poste est « hors ligne » (navigateur fermé, ordinateur éteint, coupure réseau). Un onglet en arrière-plan
     * n'envoie plus qu'un signal par minute (économie d'énergie du navigateur) : la marge en tient compte.
     */
    static final Duration ONLINE = Duration.ofSeconds(130);
    private static final String CRD = "https://remotedesktop.google.com/";
    private static final List<String[]> KIT = List.of(
            new String[]{"Entrée", "Porte et trottoir"}, new String[]{"Vitrine", "Vitrine et présentoirs"},
            new String[]{"Comptoir 1", "Poste de dispensation 1"}, new String[]{"Comptoir 2", "Poste de dispensation 2"},
            new String[]{"Caisse", "Tiroir-caisse et terminal"}, new String[]{"Réserve", "Stock et étagères"},
            new String[]{"Réfrigérateur", "Produits froids"}, new String[]{"Arrière-boutique", "Réception des livraisons"});

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AuditService audit;

    // ------------------------------------------------------------------ requêtes et réponses

    public record Heartbeat(@NotBlank @Size(max = 64) @Pattern(regexp = "[A-Za-z0-9_-]+") String stationKey,
                            @Size(max = 80) String name, @Size(max = 120) String page, @Size(max = 40) String version,
                            @Size(max = 120) String printer, @Size(max = 120) String drawer, @Size(max = 120) String cash,
                            @Size(max = 300) String userAgent) {
    }

    public record Command(String action, String text, String by, Instant at) {
    }

    public record HeartbeatResponse(UUID stationId, String name, Command command) {
    }

    public record Station(UUID id, String name, boolean online, Instant lastSeenAt, String userName, String page,
                          String ip, String version, String printer, String drawer, String cash, String remoteUrl,
                          String userAgent, boolean commandPending) {
    }

    public record StationUpdate(@NotBlank @Size(max = 80) String name, @Size(max = 500) String remoteUrl) {
    }

    public record CommandRequest(@NotNull @Pattern(regexp = "MESSAGE|LOGOUT|LOCK") String action, @Size(max = 300) String text) {
    }

    public record CameraRequest(@NotBlank @Size(max = 80) String name, @Size(max = 120) String location,
                                @NotNull @Pattern(regexp = "DEMO|MJPEG|SNAPSHOT|HLS|LINK") String kind,
                                @Size(max = 500) String url, Integer channel) {
    }

    public record Camera(UUID id, String name, String location, String kind, String url, Integer channel, int sortOrder) {
    }

    public record KitRequest(@NotNull @Pattern(regexp = "DEMO|NVR") String source, @Size(max = 500) String template,
                             @Pattern(regexp = "MJPEG|SNAPSHOT|HLS") String kind) {
    }

    // ------------------------------------------------------------------ postes

    /** Signal d'un poste : met à jour son état et lui remet l'ordre en attente (une seule fois). */
    @Transactional
    public HeartbeatResponse heartbeat(Heartbeat hb, String ip) {
        UUID tenant = TenantContext.requireTenantId();
        String name = blank(hb.name()) ? "Poste " + hb.stationKey().substring(0, Math.min(6, hb.stationKey().length())).toUpperCase() : hb.name().trim();
        jdbc.update("""
                        insert into workstations (id, tenant_id, station_key, name, last_seen_at, last_user_id, last_user_name,
                                                  last_page, ip, user_agent, app_version, printer, drawer, cash_label, updated_by)
                        values (?, ?, ?, ?, now(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        on conflict (tenant_id, station_key) do update set last_seen_at = now(),
                            last_user_id = excluded.last_user_id, last_user_name = excluded.last_user_name,
                            last_page = excluded.last_page, ip = excluded.ip, user_agent = excluded.user_agent,
                            app_version = excluded.app_version, printer = excluded.printer, drawer = excluded.drawer,
                            cash_label = excluded.cash_label, updated_at = now()""",
                UUID.randomUUID(), tenant, hb.stationKey(), cut(name, 80), TenantContext.actorId(), cut(TenantContext.actorName(), 160),
                cut(hb.page(), 120), cut(ip, 64), cut(hb.userAgent(), 300), cut(hb.version(), 40), cut(hb.printer(), 120),
                cut(hb.drawer(), 120), cut(hb.cash(), 120), cut(TenantContext.actorName(), 160));
        Map<String, Object> row = jdbc.queryForMap("select id, name, pending_command::text as cmd from workstations "
                + "where tenant_id = ? and station_key = ? for update", tenant, hb.stationKey());
        Command cmd = null;
        if (row.get("cmd") != null) {
            cmd = read((String) row.get("cmd"));
            jdbc.update("update workstations set pending_command = null where id = ?", row.get("id"));
        }
        return new HeartbeatResponse((UUID) row.get("id"), (String) row.get("name"), cmd);
    }

    @Transactional(readOnly = true)
    public List<Station> stations() {
        Instant limit = Instant.now().minus(ONLINE);
        return jdbc.query("""
                select id, name, last_seen_at, last_user_name, last_page, ip, app_version, printer, drawer, cash_label,
                       remote_url, user_agent, pending_command is not null as pending
                from workstations order by last_seen_at desc""", (rs, i) -> {
            Instant seen = rs.getTimestamp("last_seen_at").toInstant();
            return new Station(rs.getObject("id", UUID.class), rs.getString("name"), seen.isAfter(limit), seen,
                    rs.getString("last_user_name"), rs.getString("last_page"), rs.getString("ip"), rs.getString("app_version"),
                    rs.getString("printer"), rs.getString("drawer"), rs.getString("cash_label"), rs.getString("remote_url"),
                    rs.getString("user_agent"), rs.getBoolean("pending"));
        });
    }

    @Transactional
    public Station update(UUID id, StationUpdate req) {
        String url = blank(req.remoteUrl()) ? null : req.remoteUrl().trim();
        if (url != null && !url.startsWith(CRD)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Le lien doit commencer par " + CRD);
        }
        String before = station(id).name();
        jdbc.update("update workstations set name = ?, remote_url = ?, updated_at = now(), updated_by = ? where id = ?",
                req.name().trim(), url, TenantContext.actorName(), id);
        audit.record("WORKSTATION_UPDATED", "Workstation", id, Map.of("name", req.name().trim(), "before", before,
                "remoteAccess", url != null));
        return station(id);
    }

    @Transactional
    public void remove(UUID id) {
        Station s = station(id);
        jdbc.update("delete from workstations where id = ?", id);
        audit.record("WORKSTATION_REMOVED", "Workstation", id, Map.of("name", s.name()));
    }

    /** Message, fermeture de session ou verrouillage : remis au poste à son prochain signal (≤ 20 s). */
    @Transactional
    public Station command(UUID id, CommandRequest req) {
        Station s = station(id);
        if ("MESSAGE".equals(req.action()) && blank(req.text())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Message vide");
        }
        if (!s.online()) {
            throw new ApiException(ErrorCode.CONFLICT, "Le poste « " + s.name() + " » est hors ligne");
        }
        Command c = new Command(req.action(), blank(req.text()) ? null : req.text().trim(), TenantContext.actorName(), Instant.now());
        jdbc.update("update workstations set pending_command = ?::jsonb where id = ?", write(c), id);
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("station", s.name());
        d.put("action", req.action());
        d.put("user", s.userName() == null ? "" : s.userName());
        if (c.text() != null) {
            d.put("text", c.text());
        }
        audit.record("WORKSTATION_COMMAND", "Workstation", id, d);
        return station(id);
    }

    /** Ouverture de la supervision ou prise en main à distance d'un poste : notée dans le journal. */
    @Transactional
    public void log(String what, UUID stationId) {
        if (stationId == null) {
            audit.record("SUPERVISION_OPENED", "Supervision", TenantContext.requireTenantId(), Map.of("view", cut(what, 40)));
            return;
        }
        Station s = station(stationId);
        audit.record("WORKSTATION_REMOTE_CONTROL", "Workstation", stationId, Map.of("station", s.name(),
                "user", s.userName() == null ? "" : s.userName()));
    }

    private Station station(UUID id) {
        return stations().stream().filter(s -> s.id().equals(id)).findFirst()
                .orElseThrow(() -> ApiException.notFound("Poste"));
    }

    // ------------------------------------------------------------------ caméras

    @Transactional(readOnly = true)
    public List<Camera> cameras() {
        return jdbc.query("select id, name, location, kind, url, channel, sort_order from supervision_cameras "
                + "order by sort_order, name", (rs, i) -> new Camera(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getString("location"), rs.getString("kind"), rs.getString("url"), (Integer) rs.getObject("channel"),
                rs.getInt("sort_order")));
    }

    @Transactional
    public Camera saveCamera(UUID id, CameraRequest req) {
        String url = blank(req.url()) ? null : req.url().trim();
        if (!"DEMO".equals(req.kind()) && (url == null || !url.matches("(?i)https?://.+"))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Adresse du flux : http:// ou https:// obligatoire");
        }
        String actor = TenantContext.actorName();
        if (id == null) {
            id = UUID.randomUUID();
            Integer next = jdbc.queryForObject("select coalesce(max(sort_order), 0) + 1 from supervision_cameras", Integer.class);
            jdbc.update("""
                    insert into supervision_cameras (id, tenant_id, name, location, kind, url, channel, sort_order, created_by, updated_by)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", id, TenantContext.requireTenantId(), req.name().trim(),
                    cut(req.location(), 120), req.kind(), url, req.channel(), next, actor, actor);
        } else if (jdbc.update("update supervision_cameras set name = ?, location = ?, kind = ?, url = ?, channel = ?, "
                + "updated_at = now(), updated_by = ? where id = ?", req.name().trim(), cut(req.location(), 120), req.kind(), url,
                req.channel(), actor, id) == 0) {
            throw ApiException.notFound("Caméra");
        }
        // l'adresse peut contenir l'identifiant de la caméra : jamais dans le journal
        audit.record("CAMERA_SAVED", "Camera", id, Map.of("name", req.name().trim(), "kind", req.kind()));
        UUID cid = id;
        return cameras().stream().filter(c -> c.id().equals(cid)).findFirst().orElseThrow();
    }

    @Transactional
    public void removeCamera(UUID id) {
        if (jdbc.update("delete from supervision_cameras where id = ?", id) == 0) {
            throw ApiException.notFound("Caméra");
        }
        audit.record("CAMERA_REMOVED", "Camera", id, Map.of());
    }

    /** Kit 8 caméras : 8 emplacements types, simulés ou sur les 8 voies d'un enregistreur ({n} = numéro de voie). */
    @Transactional
    public List<Camera> kit(KitRequest req) {
        boolean nvr = "NVR".equals(req.source());
        if (nvr && (blank(req.template()) || !req.template().contains("{n}") || !req.template().matches("(?i)https?://.+"))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Adresse modèle : http(s)://… avec {n} pour le numéro de voie");
        }
        jdbc.update("delete from supervision_cameras");
        String actor = TenantContext.actorName();
        for (int i = 0; i < KIT.size(); i++) {
            String[] k = KIT.get(i);
            jdbc.update("""
                    insert into supervision_cameras (id, tenant_id, name, location, kind, url, channel, sort_order, created_by, updated_by)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", UUID.randomUUID(), TenantContext.requireTenantId(), k[0], k[1],
                    nvr ? (req.kind() == null ? "SNAPSHOT" : req.kind()) : "DEMO",
                    nvr ? req.template().trim().replace("{n}", String.valueOf(i + 1)) : null, i + 1, i + 1, actor, actor);
        }
        audit.record("CAMERA_KIT_INSTALLED", "Supervision", TenantContext.requireTenantId(),
                Map.of("source", nvr ? "Enregistreur 8 voies" : "Caméras simulées"));
        return cameras();
    }

    // ------------------------------------------------------------------ utilitaires

    private Command read(String json) {
        try {
            return mapper.readValue(json, Command.class);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private String write(Command c) {
        try {
            return mapper.writeValueAsString(c);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

}
