package com.igspharma.chat;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.config.AppProperties;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Messagerie interne de la pharmacie : conversations directes et de groupe, pièces jointes, notes vocales, accusés de
 * lecture, et appels audio / vidéo WebRTC (pair à pair ; le serveur ne fait que relayer la signalisation).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    public record Contact(UUID id, String name, String jobTitle, String phone, UUID avatarMediaId, boolean online) {
    }

    public record Member(UUID userId, String name, String role, Instant lastReadAt, boolean online) {
    }

    public record MessageView(UUID id, UUID threadId, UUID senderId, String senderName, String kind, String body,
                              UUID mediaId, String fileName, Long fileSize, String mime, Integer durationSec,
                              UUID replyTo, Instant createdAt, Instant editedAt, boolean deleted) {
    }

    public record ThreadView(UUID id, String kind, String title, List<Member> members, MessageView last, int unread,
                             Instant lastMessageAt, boolean muted) {
    }

    public record GroupRequest(@NotNull @Size(min = 1, max = 120) String title, @Size(max = 100) List<UUID> members) {
    }

    public record GroupUpdate(@Size(max = 120) String title, @Size(max = 100) List<UUID> add, @Size(max = 100) List<UUID> remove) {
    }

    public record SendRequest(@Pattern(regexp = "TEXT|FILE|IMAGE|VOICE") String kind, @Size(max = 4000) String body,
                              UUID mediaId, @Size(max = 250) String fileName, Long fileSize, @Size(max = 120) String mime,
                              Integer durationSec, UUID replyTo) {
    }

    public record CallRequest(@NotNull UUID threadId, boolean video) {
    }

    public record SignalRequest(@NotNull @Pattern(regexp = "offer|answer|ice|accept|reject|hangup|busy|join|leave|media")
                                String type, UUID to, Object payload) {
    }

    public record CallView(UUID id, UUID threadId, UUID callerId, String callerName, boolean video, boolean group,
                           List<UUID> participants, String status, Instant startedAt) {
    }

    /** Appel en cours (mémoire). */
    static final class Call {
        final UUID id = UUID.randomUUID();
        final UUID tenantId;
        final UUID threadId;
        final UUID callerId;
        final String callerName;
        final boolean video;
        final boolean group;
        final Set<UUID> invited;
        final Set<UUID> participants = ConcurrentHashMap.newKeySet();
        final Instant startedAt = Instant.now();
        volatile Instant answeredAt;
        volatile boolean ended;

        Call(UUID tenantId, UUID threadId, UUID callerId, String callerName, boolean video, boolean group, Set<UUID> invited) {
            this.tenantId = tenantId;
            this.threadId = threadId;
            this.callerId = callerId;
            this.callerName = callerName;
            this.video = video;
            this.group = group;
            this.invited = invited;
            participants.add(callerId);
        }

        CallView view() {
            return new CallView(id, threadId, callerId, callerName, video, group, List.copyOf(participants),
                    ended ? "ENDED" : answeredAt == null ? "RINGING" : "ACTIVE", startedAt);
        }
    }

    private static final Duration RING_TIMEOUT = Duration.ofSeconds(45);
    private static final Set<String> ALLOWED_TYPES = Set.of("image/png", "image/jpeg", "image/webp", "image/gif",
            "application/pdf", "audio/webm", "audio/ogg", "audio/mpeg", "audio/mp4", "audio/wav", "audio/x-wav",
            "video/webm", "video/mp4", "text/plain", "text/csv",
            "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-powerpoint", "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/zip");

    private final JdbcTemplate jdbc;
    private final ChatHub hub;
    private final AppProperties props;
    private final Map<UUID, Call> calls = new ConcurrentHashMap<>();

    public static boolean allowedType(String contentType) {
        if (contentType == null) {
            return false;
        }
        String base = contentType.split(";")[0].trim().toLowerCase();
        return ALLOWED_TYPES.contains(base);
    }

    private static UUID me() {
        UUID id = TenantContext.actorId();
        if (id == null) {
            throw new ApiException(ErrorCode.UNAUTHORIZED);
        }
        return id;
    }

    // ------------------------------------------------------------------ flux

    public String streamTicket() {
        return hub.ticket(me(), TenantContext.requireTenantId(), TenantContext.actorName());
    }

    public Map<String, Object> iceServers() {
        AppProperties.Calls c = props.calls();
        List<Map<String, Object>> servers = new ArrayList<>();
        List<String> stun = split(c.stunUrls());
        if (stun.isEmpty()) {
            stun = List.of("stun:stun.l.google.com:19302");
        }
        servers.add(Map.of("urls", stun));
        List<String> turn = split(c.turnUrls());
        if (!turn.isEmpty()) {
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("urls", turn);
            if (c.turnUsername() != null && !c.turnUsername().isBlank()) {
                t.put("username", c.turnUsername());
                t.put("credential", c.turnCredential() == null ? "" : c.turnCredential());
            }
            servers.add(t);
        }
        return Map.of("iceServers", servers, "relay", !turn.isEmpty());
    }

    private static List<String> split(String s) {
        return s == null || s.isBlank() ? List.of()
                : Arrays.stream(s.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    // ------------------------------------------------------------------ contacts / conversations

    @Transactional(readOnly = true)
    public List<Contact> contacts() {
        UUID me = me();
        return jdbc.query("""
                select id, trim(coalesce(first_name, '') || ' ' || coalesce(last_name, '')) as name, job_title,
                       coalesce(nullif(whatsapp, ''), phone) as phone, avatar_media_id
                from users where status = 'ACTIVE' and id <> ? order by first_name, last_name
                """, (rs, i) -> {
            UUID id = rs.getObject(1, UUID.class);
            return new Contact(id, rs.getString(2), rs.getString(3), rs.getString(4), rs.getObject(5, UUID.class), hub.isOnline(id));
        }, me);
    }

    private List<UUID> memberIds(UUID threadId) {
        return jdbc.queryForList("select user_id from chat_members where thread_id = ? and left_at is null", UUID.class, threadId);
    }

    private void requireMember(UUID threadId) {
        Integer n = jdbc.queryForObject("select count(*) from chat_members where thread_id = ? and user_id = ? and left_at is null",
                Integer.class, threadId, me());
        if (n == null || n == 0) {
            throw ApiException.notFound("Conversation");
        }
    }

    @Transactional(readOnly = true)
    public List<ThreadView> threads() {
        UUID me = me();
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select t.id, t.kind, t.title, t.last_message_at, m.last_read_at, m.muted,
                       (select count(*) from chat_messages x where x.thread_id = t.id and x.deleted_at is null
                          and x.sender_id is distinct from ? and x.created_at > coalesce(m.last_read_at, 'epoch')) as unread
                from chat_threads t join chat_members m on m.thread_id = t.id and m.user_id = ? and m.left_at is null
                order by t.last_message_at desc limit 300
                """, me, me);
        if (rows.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = rows.stream().map(r -> (UUID) r.get("id")).toList();
        Map<UUID, List<Member>> members = membersOf(ids);
        Map<UUID, MessageView> last = lastMessages(ids);
        List<ThreadView> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            UUID id = (UUID) r.get("id");
            List<Member> ms = members.getOrDefault(id, List.of());
            String kind = (String) r.get("kind");
            String title = (String) r.get("title");
            if ("DIRECT".equals(kind)) {
                title = ms.stream().filter(x -> !x.userId().equals(me)).map(Member::name).findFirst().orElse("Conversation");
            }
            out.add(new ThreadView(id, kind, title, ms, last.get(id), ((Number) r.get("unread")).intValue(),
                    ((Timestamp) r.get("last_message_at")).toInstant(), Boolean.TRUE.equals(r.get("muted"))));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public ThreadView thread(UUID id) {
        requireMember(id);
        return threads().stream().filter(t -> t.id().equals(id)).findFirst().orElseThrow(() -> ApiException.notFound("Conversation"));
    }

    private Map<UUID, List<Member>> membersOf(List<UUID> threadIds) {
        String in = String.join(",", java.util.Collections.nCopies(threadIds.size(), "?"));
        Map<UUID, List<Member>> out = new LinkedHashMap<>();
        jdbc.query("""
                select m.thread_id, m.user_id, trim(coalesce(u.first_name, '') || ' ' || coalesce(u.last_name, '')) as name,
                       m.role, m.last_read_at
                from chat_members m join users u on u.id = m.user_id
                where m.left_at is null and m.thread_id in (""" + in + ") order by u.first_name", rs -> {
            UUID uid = rs.getObject(2, UUID.class);
            out.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>()).add(new Member(uid, rs.getString(3),
                    rs.getString(4), rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant(), hub.isOnline(uid)));
        }, threadIds.toArray());
        return out;
    }

    private static final String MSG_COLS = """
            id, thread_id, sender_id, sender_name, kind, body, media_id, file_name, file_size, mime, duration_sec, reply_to,
            created_at, edited_at, deleted_at
            """;

    private static MessageView msg(java.sql.ResultSet rs) throws java.sql.SQLException {
        boolean deleted = rs.getTimestamp("deleted_at") != null;
        return new MessageView(rs.getObject("id", UUID.class), rs.getObject("thread_id", UUID.class),
                rs.getObject("sender_id", UUID.class), rs.getString("sender_name"), rs.getString("kind"),
                deleted ? null : rs.getString("body"), deleted ? null : rs.getObject("media_id", UUID.class),
                deleted ? null : rs.getString("file_name"), (Long) rs.getObject("file_size"), rs.getString("mime"),
                (Integer) rs.getObject("duration_sec"), rs.getObject("reply_to", UUID.class),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("edited_at") == null ? null : rs.getTimestamp("edited_at").toInstant(), deleted);
    }

    private Map<UUID, MessageView> lastMessages(List<UUID> threadIds) {
        String in = String.join(",", java.util.Collections.nCopies(threadIds.size(), "?"));
        Map<UUID, MessageView> out = new LinkedHashMap<>();
        jdbc.query("select distinct on (thread_id) " + MSG_COLS + " from chat_messages where thread_id in (" + in
                + ") order by thread_id, created_at desc", rs -> {
            MessageView m = msg(rs);
            out.put(m.threadId(), m);
        }, threadIds.toArray());
        return out;
    }

    @Transactional
    public ThreadView openDirect(UUID userId) {
        UUID me = me();
        if (userId == null || userId.equals(me)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choisissez un autre membre de l'équipe");
        }
        Integer exists = jdbc.queryForObject("select count(*) from users where id = ? and status = 'ACTIVE'", Integer.class, userId);
        if (exists == null || exists == 0) {
            throw ApiException.notFound("Utilisateur");
        }
        String key = me.compareTo(userId) < 0 ? me + ":" + userId : userId + ":" + me;
        List<UUID> found = jdbc.queryForList("select id from chat_threads where direct_key = ?", UUID.class, key);
        UUID id;
        if (found.isEmpty()) {
            id = UUID.randomUUID();
            UUID tenant = TenantContext.requireTenantId();
            jdbc.update("""
                    insert into chat_threads (id, tenant_id, kind, direct_key, created_by) values (?, ?, 'DIRECT', ?, ?)
                    on conflict (tenant_id, direct_key) do nothing
                    """, id, tenant, key, me);
            id = jdbc.queryForObject("select id from chat_threads where direct_key = ?", UUID.class, key);
            for (UUID u : List.of(me, userId)) {
                jdbc.update("insert into chat_members (thread_id, user_id, tenant_id) values (?, ?, ?) on conflict do nothing",
                        id, u, tenant);
            }
        } else {
            id = found.get(0);
            jdbc.update("update chat_members set left_at = null where thread_id = ? and user_id = ?", id, me);
        }
        return thread(id);
    }

    @Transactional
    public ThreadView createGroup(GroupRequest req) {
        UUID me = me();
        UUID tenant = TenantContext.requireTenantId();
        UUID id = UUID.randomUUID();
        jdbc.update("insert into chat_threads (id, tenant_id, kind, title, created_by) values (?, ?, 'GROUP', ?, ?)",
                id, tenant, req.title().trim(), me);
        jdbc.update("insert into chat_members (thread_id, user_id, tenant_id, role, last_read_at) values (?, ?, ?, 'ADMIN', now())",
                id, me, tenant);
        Set<UUID> add = new LinkedHashSet<>(req.members() == null ? List.of() : req.members());
        add.remove(me);
        addMembers(id, tenant, add);
        system(id, TenantContext.actorName() + " a créé le groupe « " + req.title().trim() + " »");
        notifyThread(id);
        return thread(id);
    }

    private void addMembers(UUID threadId, UUID tenant, Set<UUID> users) {
        for (UUID u : users) {
            Integer ok = jdbc.queryForObject("select count(*) from users where id = ? and status = 'ACTIVE'", Integer.class, u);
            if (ok != null && ok > 0) {
                jdbc.update("""
                        insert into chat_members (thread_id, user_id, tenant_id) values (?, ?, ?)
                        on conflict (thread_id, user_id) do update set left_at = null, joined_at = now()
                        """, threadId, u, tenant);
            }
        }
    }

    @Transactional
    public ThreadView updateGroup(UUID id, GroupUpdate req) {
        requireMember(id);
        String kind = jdbc.queryForObject("select kind from chat_threads where id = ?", String.class, id);
        if (!"GROUP".equals(kind)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Seul un groupe peut être modifié");
        }
        if (req.title() != null && !req.title().isBlank()) {
            jdbc.update("update chat_threads set title = ? where id = ?", req.title().trim(), id);
            system(id, TenantContext.actorName() + " a renommé le groupe « " + req.title().trim() + " »");
        }
        if (req.add() != null && !req.add().isEmpty()) {
            addMembers(id, TenantContext.requireTenantId(), new LinkedHashSet<>(req.add()));
            system(id, TenantContext.actorName() + " a ajouté " + names(req.add()));
        }
        if (req.remove() != null && !req.remove().isEmpty()) {
            for (UUID u : req.remove()) {
                jdbc.update("update chat_members set left_at = now() where thread_id = ? and user_id = ?", id, u);
            }
            system(id, TenantContext.actorName() + " a retiré " + names(req.remove()));
        }
        notifyThread(id);
        return thread(id);
    }

    @Transactional
    public void leave(UUID id) {
        requireMember(id);
        String kind = jdbc.queryForObject("select kind from chat_threads where id = ?", String.class, id);
        jdbc.update("update chat_members set left_at = now() where thread_id = ? and user_id = ?", id, me());
        if ("GROUP".equals(kind)) {
            system(id, TenantContext.actorName() + " a quitté le groupe");
            notifyThread(id);
        }
    }

    private String names(List<UUID> ids) {
        if (ids.isEmpty()) {
            return "";
        }
        String in = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        return String.join(", ", jdbc.queryForList("select trim(coalesce(first_name, '') || ' ' || coalesce(last_name, '')) from users where id in ("
                + in + ")", String.class, ids.toArray()));
    }

    private void notifyThread(UUID id) {
        hub.sendAfterCommit(memberIds(id), "thread", Map.of("threadId", id));
    }

    // ------------------------------------------------------------------ messages

    @Transactional(readOnly = true)
    public List<MessageView> messages(UUID threadId, Instant before, int limit) {
        requireMember(threadId);
        int n = Math.min(Math.max(limit, 1), 200);
        List<MessageView> list = before == null
                ? jdbc.query("select " + MSG_COLS + " from chat_messages where thread_id = ? order by created_at desc limit ?",
                (rs, i) -> msg(rs), threadId, n)
                : jdbc.query("select " + MSG_COLS + " from chat_messages where thread_id = ? and created_at < ? order by created_at desc limit ?",
                (rs, i) -> msg(rs), threadId, Timestamp.from(before), n);
        List<MessageView> asc = new ArrayList<>(list);
        java.util.Collections.reverse(asc);
        return asc;
    }

    @Transactional
    public MessageView send(UUID threadId, SendRequest req) {
        requireMember(threadId);
        String kind = req.kind() == null ? "TEXT" : req.kind();
        String body = req.body() == null ? null : req.body().strip();
        if ("TEXT".equals(kind) && (body == null || body.isEmpty())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Message vide");
        }
        if (!"TEXT".equals(kind)) {
            if (req.mediaId() == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Pièce jointe manquante");
            }
            Integer ok = jdbc.queryForObject("select count(*) from media where id = ? and owner_type = 'CHAT'", Integer.class, req.mediaId());
            if (ok == null || ok == 0) {
                throw ApiException.notFound("Pièce jointe");
            }
        }
        return insert(threadId, me(), TenantContext.actorName(), kind, body, req.mediaId(), req.fileName(), req.fileSize(),
                req.mime(), req.durationSec(), req.replyTo());
    }

    private MessageView insert(UUID threadId, UUID senderId, String senderName, String kind, String body, UUID mediaId,
                               String fileName, Long fileSize, String mime, Integer duration, UUID replyTo) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                insert into chat_messages (id, tenant_id, thread_id, sender_id, sender_name, kind, body, media_id, file_name,
                                           file_size, mime, duration_sec, reply_to, created_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, TenantContext.requireTenantId(), threadId, senderId, senderName, kind, body, mediaId, fileName,
                fileSize, mime, duration, replyTo, Timestamp.from(now));
        jdbc.update("update chat_threads set last_message_at = ? where id = ?", Timestamp.from(now), threadId);
        if (senderId != null) {
            jdbc.update("update chat_members set last_read_at = ? where thread_id = ? and user_id = ?", Timestamp.from(now), threadId, senderId);
        }
        // une conversation directe quittée réapparaît chez l'autre au premier nouveau message
        jdbc.update("""
                update chat_members m set left_at = null from chat_threads t
                where t.id = m.thread_id and t.id = ? and t.kind = 'DIRECT' and m.left_at is not null
                """, threadId);
        MessageView view = new MessageView(id, threadId, senderId, senderName, kind, body, mediaId, fileName, fileSize, mime,
                duration, replyTo, now, null, false);
        hub.sendAfterCommit(memberIds(threadId), "message", view);
        return view;
    }

    private void system(UUID threadId, String text) {
        insert(threadId, null, null, "SYSTEM", text, null, null, null, null, null, null);
    }

    @Transactional
    public Map<String, Object> read(UUID threadId) {
        requireMember(threadId);
        UUID me = me();
        Instant now = Instant.now();
        jdbc.update("update chat_members set last_read_at = ? where thread_id = ? and user_id = ?", Timestamp.from(now), threadId, me);
        hub.sendAfterCommit(memberIds(threadId), "read", Map.of("threadId", threadId, "userId", me, "at", now.toString()));
        return Map.of("ok", true, "at", now);
    }

    @Transactional(readOnly = true)
    public void typing(UUID threadId) {
        requireMember(threadId);
        UUID me = me();
        List<UUID> others = memberIds(threadId).stream().filter(u -> !u.equals(me)).toList();
        hub.send(others, "typing", Map.of("threadId", threadId, "userId", me, "name", String.valueOf(TenantContext.actorName())));
    }

    @Transactional
    public MessageView delete(UUID messageId) {
        List<Map<String, Object>> rows = jdbc.queryForList("select thread_id, sender_id from chat_messages where id = ?", messageId);
        if (rows.isEmpty()) {
            throw ApiException.notFound("Message");
        }
        UUID threadId = (UUID) rows.get(0).get("thread_id");
        requireMember(threadId);
        if (!me().equals(rows.get(0).get("sender_id"))) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Seul l'auteur peut supprimer son message");
        }
        jdbc.update("update chat_messages set deleted_at = now() where id = ?", messageId);
        hub.sendAfterCommit(memberIds(threadId), "deleted", Map.of("threadId", threadId, "messageId", messageId));
        return jdbc.queryForObject("select " + MSG_COLS + " from chat_messages where id = ?", (rs, i) -> msg(rs), messageId);
    }

    @Transactional
    public void mute(UUID threadId, boolean muted) {
        requireMember(threadId);
        jdbc.update("update chat_members set muted = ? where thread_id = ? and user_id = ?", muted, threadId, me());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> unread() {
        UUID me = me();
        Long n = jdbc.queryForObject("""
                select count(*) from chat_messages x join chat_members m on m.thread_id = x.thread_id and m.user_id = ?
                where m.left_at is null and not m.muted and x.deleted_at is null and x.sender_id is distinct from ?
                  and x.created_at > coalesce(m.last_read_at, 'epoch')
                """, Long.class, me, me);
        return Map.of("unread", n == null ? 0 : n);
    }

    // ------------------------------------------------------------------ appels

    @Transactional(readOnly = true)
    public CallView startCall(CallRequest req) {
        requireMember(req.threadId());
        UUID me = me();
        String kind = jdbc.queryForObject("select kind from chat_threads where id = ?", String.class, req.threadId());
        Set<UUID> others = memberIds(req.threadId()).stream().filter(u -> !u.equals(me)).collect(Collectors.toCollection(LinkedHashSet::new));
        if (others.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Personne à appeler dans cette conversation");
        }
        // déjà en ligne avec quelqu'un : un seul appel à la fois par personne
        for (Call c : calls.values()) {
            if (!c.ended && c.participants.contains(me)) {
                throw new ApiException(ErrorCode.CONFLICT, "Vous êtes déjà en communication");
            }
        }
        Call call = new Call(TenantContext.requireTenantId(), req.threadId(), me, TenantContext.actorName(), req.video(),
                "GROUP".equals(kind), others);
        calls.put(call.id, call);
        Map<String, Object> ring = new LinkedHashMap<>();
        ring.put("type", "ring");
        ring.put("call", call.view());
        ring.put("threadTitle", "GROUP".equals(kind)
                ? jdbc.queryForObject("select title from chat_threads where id = ?", String.class, req.threadId()) : null);
        hub.send(others, "call", ring);
        return call.view();
    }

    private Call loadCall(UUID callId) {
        Call c = calls.get(callId);
        if (c == null || c.ended || !c.tenantId.equals(TenantContext.requireTenantId())) {
            throw ApiException.notFound("Appel");
        }
        UUID me = me();
        if (!c.participants.contains(me) && !c.invited.contains(me)) {
            throw ApiException.notFound("Appel");
        }
        return c;
    }

    @Transactional
    public CallView signal(UUID callId, SignalRequest req) {
        Call c = loadCall(callId);
        UUID me = me();
        String name = TenantContext.actorName();
        switch (req.type()) {
            case "offer", "answer", "ice", "media" -> {
                if (req.to() == null || !(c.participants.contains(req.to()) || c.invited.contains(req.to()))) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Destinataire absent de l'appel");
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("callId", callId);
                m.put("from", me);
                m.put("fromName", name);
                m.put("type", req.type());
                m.put("payload", req.payload());
                hub.send(List.of(req.to()), "signal", m);
            }
            case "accept", "join" -> {
                List<UUID> before = List.copyOf(c.participants);
                c.participants.add(me);
                if (c.answeredAt == null) {
                    c.answeredAt = Instant.now();
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("type", "joined");
                m.put("call", c.view());
                m.put("userId", me);
                m.put("name", name);
                // le nouvel arrivant envoie une offre à chacun des participants déjà présents (maillage)
                m.put("peers", before);
                hub.send(c.participants, "call", m);
                // les autres appareils de l'invité arrêtent de sonner
                hub.send(List.of(me), "call", Map.of("type", "answered-elsewhere", "callId", callId));
            }
            case "reject", "busy" -> {
                c.invited.remove(me);
                hub.send(c.participants, "call", Map.of("type", req.type(), "callId", callId, "userId", me, "name", String.valueOf(name)));
                if (!c.group || (c.invited.isEmpty() && c.participants.size() <= 1)) {
                    end(c, "busy".equals(req.type()) ? "Occupé" : "Refusé");
                }
            }
            case "hangup", "leave" -> {
                c.participants.remove(me);
                c.invited.remove(me);
                hub.send(union(c), "call", Map.of("type", "left", "callId", callId, "userId", me, "name", String.valueOf(name)));
                boolean callerCancelled = c.answeredAt == null && me.equals(c.callerId);
                if (!c.group || callerCancelled || c.participants.size() <= 1) {
                    end(c, callerCancelled ? "Annulé" : null);
                }
            }
            default -> throw new ApiException(ErrorCode.VALIDATION_FAILED, "Signal inconnu");
        }
        return c.view();
    }

    private Set<UUID> union(Call c) {
        Set<UUID> s = new LinkedHashSet<>(c.participants);
        s.addAll(c.invited);
        s.add(c.callerId);
        return s;
    }

    /** Fin d'appel : message « appel » dans la conversation (durée, manqué, refusé). */
    private void end(Call c, String outcome) {
        if (c.ended) {
            return;
        }
        c.ended = true;
        calls.remove(c.id);
        Integer duration = c.answeredAt == null ? null : (int) Duration.between(c.answeredAt, Instant.now()).getSeconds();
        String label = (c.video ? "Appel vidéo" : "Appel audio") + (c.group ? " de groupe" : "");
        String body = duration != null ? label + " · " + fmtDuration(duration)
                : label + " · " + (outcome == null ? "manqué" : outcome.toLowerCase());
        hub.send(union(c), "call", Map.of("type", "ended", "callId", c.id, "reason", outcome == null ? "" : outcome));
        TenantContext.run(TenantContext.system(c.tenantId, null), () ->
                insert(c.threadId, c.callerId, c.callerName, "CALL", body, null, null, null, c.video ? "video" : "audio", duration, null));
    }

    private static String fmtDuration(int s) {
        return s >= 3600 ? String.format("%d h %02d min", s / 3600, (s % 3600) / 60)
                : String.format("%d min %02d s", s / 60, s % 60);
    }

    @Transactional(readOnly = true)
    public List<CallView> activeCalls() {
        UUID me = me();
        UUID tenant = TenantContext.requireTenantId();
        return calls.values().stream().filter(c -> !c.ended && c.tenantId.equals(tenant)
                && (c.participants.contains(me) || c.invited.contains(me))).map(Call::view).toList();
    }

    /** Appels sans réponse au-delà de 45 s : appel manqué. */
    @Scheduled(fixedDelay = 5_000)
    public void expireRinging() {
        Instant limit = Instant.now().minus(RING_TIMEOUT);
        for (Call c : List.copyOf(calls.values())) {
            if (!c.ended && c.answeredAt == null && c.startedAt.isBefore(limit)) {
                try {
                    endScheduled(c);
                } catch (RuntimeException e) {
                    log.warn("Fin d'appel {} : {}", c.id, e.getMessage());
                }
            } else if (!c.ended && c.answeredAt != null && c.participants.isEmpty()) {
                endScheduled(c);
            }
        }
    }

    private void endScheduled(Call c) {
        TenantContext.run(TenantContext.system(c.tenantId, null), () -> end(c, null));
    }
}
