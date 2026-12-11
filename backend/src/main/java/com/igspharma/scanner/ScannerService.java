package com.igspharma.scanner;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.common.util.Tokens;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Téléphone utilisé comme lecteur de codes-barres de la caisse (vente au comptoir ou dans les rayons) :
 * <ol>
 *   <li>la caisse crée un appairage : jeton secret (dans le QR), code à 6 chiffres (10 min) et clé du flux ;</li>
 *   <li>le téléphone ouvre le lien du QR (ou saisit le code) sans se connecter : le jeton ne permet que
 *       d'envoyer des codes-barres vers ce panier ;</li>
 *   <li>chaque code lu est recherché dans le catalogue de la pharmacie et poussé en temps réel vers la
 *       caisse (Server-Sent Events) qui l'ajoute au panier avec ses contrôles habituels.</li>
 * </ol>
 * Les appairages vivent en mémoire (une instance d'API) et expirent après {@link #IDLE_TTL} sans activité.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScannerService {

    static final Duration CODE_TTL = Duration.ofMinutes(10);
    static final Duration IDLE_TTL = Duration.ofHours(12);
    static final int MAX_PAIRINGS_PER_TENANT = 30;
    static final int MAX_PHONES = 8;
    static final int MAX_JOIN_ATTEMPTS = 20;

    public record PairResponse(String token, String code, long codeExpiresAt, String streamKey, List<String> lanUrls) {
    }

    public record CodeResponse(String code, long codeExpiresAt) {
    }

    public record PhoneView(String id, String label, int scans, long lastSeen) {
    }

    public record PhonesResponse(List<PhoneView> phones) {
    }

    public record JoinResponse(String token) {
    }

    public record HelloRequest(String deviceId, String label) {
    }

    public record HelloResponse(String pharmacy, String cashier, int phoneNumber) {
    }

    public record ScanRequest(String code, String deviceId) {
    }

    public record ScanResponse(String state, String code, UUID productId, String name, Long price, boolean duplicate) {
    }

    static final class Phone {
        final String id;
        final int number;
        volatile String label;
        volatile int scans;
        volatile Instant lastSeen = Instant.now();

        Phone(String id, int number, String label) {
            this.id = id;
            this.number = number;
            this.label = label;
        }

        PhoneView view() {
            return new PhoneView(id, label, scans, lastSeen.toEpochMilli());
        }
    }

    static final class Pairing {
        final String token;
        final UUID tenantId;
        final String tenantCode;
        final String pharmacy;
        final UUID cashierId;
        final String cashierName;
        final String streamKey;
        volatile String code;
        volatile Instant codeExpiresAt;
        volatile Instant lastActivity = Instant.now();
        final Map<String, Phone> phones = Collections.synchronizedMap(new LinkedHashMap<>());
        final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
        int phoneCounter;

        Pairing(String token, UUID tenantId, String tenantCode, String pharmacy, UUID cashierId, String cashierName,
                String streamKey) {
            this.token = token;
            this.tenantId = tenantId;
            this.tenantCode = tenantCode;
            this.pharmacy = pharmacy;
            this.cashierId = cashierId;
            this.cashierName = cashierName;
            this.streamKey = streamKey;
        }

        List<PhoneView> phoneViews() {
            synchronized (phones) {
                return phones.values().stream().map(Phone::view).toList();
            }
        }
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final Map<String, Pairing> byToken = new ConcurrentHashMap<>();
    private final Map<String, String> byCode = new ConcurrentHashMap<>();
    private final Map<String, Deque<Instant>> joinAttempts = new ConcurrentHashMap<>();

    private final TenantRepository tenants;
    private final CatalogService catalog;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    // ------------------------------------------------------------------ côté caisse (connecté)

    @org.springframework.transaction.annotation.Transactional
    public PairResponse pair(UUID userId, String userName) {
        UUID tenantId = TenantContext.requireTenantId();
        long mine = byToken.values().stream().filter(p -> p.tenantId.equals(tenantId)).count();
        if (mine >= MAX_PAIRINGS_PER_TENANT) {
            purgeTenant(tenantId);
        }
        Tenant t = tenants.findById(tenantId).orElseThrow(() -> new ApiException(ErrorCode.TENANT_NOT_FOUND));
        Pairing p = new Pairing(Tokens.randomToken(), tenantId, t.getCode(), t.getName(), userId, userName, Tokens.randomToken());
        byToken.put(p.token, p);
        assignCode(p);
        audit.record("SCANNER_PAIRED", "User", userId, Map.of("phones", 0));
        return new PairResponse(p.token, p.code, p.codeExpiresAt.toEpochMilli(), p.streamKey, lanUrls());
    }

    public CodeResponse newCode(String token) {
        Pairing p = own(token);
        assignCode(p);
        return new CodeResponse(p.code, p.codeExpiresAt.toEpochMilli());
    }

    public PhonesResponse removePhone(String token, String phoneId) {
        Pairing p = own(token);
        p.phones.remove(phoneId);
        broadcast(p, "phones", Map.of("phones", p.phoneViews()));
        return new PhonesResponse(p.phoneViews());
    }

    public void close(String token) {
        Pairing p = own(token);
        remove(p);
    }

    /** Pairing de la pharmacie courante (un autre jeton est traité comme inconnu). */
    private Pairing own(String token) {
        Pairing p = token == null ? null : byToken.get(token);
        if (p == null || !p.tenantId.equals(TenantContext.requireTenantId())) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Appairage expiré : générez un nouveau QR code");
        }
        p.lastActivity = Instant.now();
        return p;
    }

    // ------------------------------------------------------------------ flux temps réel (caisse)

    public SseEmitter events(String token, String streamKey) {
        Pairing p = token == null ? null : byToken.get(token);
        if (p == null || streamKey == null
                || !MessageDigest.isEqual(p.streamKey.getBytes(StandardCharsets.UTF_8), streamKey.getBytes(StandardCharsets.UTF_8))) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Appairage expiré : générez un nouveau QR code");
        }
        SseEmitter emitter = new SseEmitter(Duration.ofHours(1).toMillis());
        // un onglet de caisse rechargé rouvre un flux : on garde les deux plus récents
        while (p.emitters.size() >= 2) {
            SseEmitter old = p.emitters.remove(0);
            old.complete();
        }
        p.emitters.add(emitter);
        emitter.onCompletion(() -> p.emitters.remove(emitter));
        emitter.onTimeout(() -> p.emitters.remove(emitter));
        emitter.onError(e -> p.emitters.remove(emitter));
        send(p, emitter, "ready", Map.of("phones", p.phoneViews()));
        return emitter;
    }

    /** Toutes les 20 s : commentaire SSE pour garder la connexion ouverte à travers les relais (nginx, Traefik). */
    @Scheduled(fixedDelay = 20_000)
    public void heartbeat() {
        for (Pairing p : byToken.values()) {
            for (SseEmitter e : p.emitters) {
                try {
                    synchronized (e) {
                        e.send(SseEmitter.event().comment("ping"));
                    }
                } catch (IOException | IllegalStateException ex) {
                    p.emitters.remove(e);
                }
            }
        }
    }

    // ------------------------------------------------------------------ côté téléphone (sans connexion)

    public JoinResponse join(String code, String ip) {
        String digits = code == null ? "" : code.replaceAll("\\D", "");
        if (throttled(ip)) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Trop d'essais : attendez quelques minutes puis réessayez");
        }
        String token = digits.length() == 6 ? byCode.get(digits) : null;
        Pairing p = token == null ? null : byToken.get(token);
        if (p == null || p.codeExpiresAt.isBefore(Instant.now())) {
            joinAttempts.computeIfAbsent(ip == null ? "?" : ip, k -> new ArrayDeque<>()).add(Instant.now());
            throw new ApiException(ErrorCode.NOT_FOUND, "Code inconnu ou expiré : affichez un nouveau code sur la caisse");
        }
        return new JoinResponse(p.token);
    }

    public HelloResponse hello(String token, HelloRequest req) {
        Pairing p = phoneSide(token);
        String id = clean(req == null ? null : req.deviceId(), 64);
        if (id == null) {
            id = UUID.randomUUID().toString();
        }
        String label = clean(req == null ? null : req.label(), 60);
        Phone phone;
        boolean joined = false;
        synchronized (p.phones) {
            phone = p.phones.get(id);
            if (phone == null) {
                if (p.phones.size() >= MAX_PHONES) {
                    throw new ApiException(ErrorCode.CONFLICT, "Nombre maximal de téléphones atteint pour cette caisse");
                }
                phone = new Phone(id, ++p.phoneCounter, label == null ? "Téléphone " + (p.phoneCounter) : label);
                p.phones.put(id, phone);
                joined = true;
            } else if (label != null) {
                phone.label = label;
            }
            phone.lastSeen = Instant.now();
        }
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("phones", p.phoneViews());
        if (joined) {
            ev.put("joined", phone.label);
        }
        broadcast(p, "phones", ev);
        return new HelloResponse(p.pharmacy, p.cashierName, phone.number);
    }

    public ScanResponse scan(String token, ScanRequest req) {
        Pairing p = phoneSide(token);
        String code = clean(req == null ? null : req.code(), 80);
        if (code == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Code-barres vide");
        }
        String phoneId = clean(req.deviceId(), 64);
        Phone phone = phoneId == null ? null : p.phones.get(phoneId);
        if (phone == null) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Téléphone déconnecté de la caisse : scannez à nouveau le QR code");
        }
        phone.lastSeen = Instant.now();
        // pas de transaction englobante : un code inconnu (exception de la recherche) ne doit pas l'invalider
        ScanResponse r = TenantContext.call(TenantContext.system(p.tenantId, p.tenantCode), () -> lookup(code));
        if (!"unknown".equals(r.state())) {
            phone.scans++;
        }
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("state", r.state());
        ev.put("code", code);
        ev.put("productId", r.productId());
        ev.put("name", r.name());
        ev.put("phone", phone.label);
        broadcast(p, "scan", ev);
        return r;
    }

    private ScanResponse lookup(String code) {
        CatalogDtos.ProductResponse prod;
        try {
            prod = catalog.lookup(code);
        } catch (ApiException e) {
            return new ScanResponse("unknown", code, null, null, null, false);
        }
        String state = "ok";
        if (prod.trackStock()) {
            Map<String, Object> s = jdbc.queryForMap("""
                    select coalesce(sum(sealed_boxes + loose_units) filter (where not blocked
                                    and (expiry_date is null or expiry_date >= current_date)), 0) as available,
                           coalesce(sum(sealed_boxes + loose_units) filter (where expiry_date < current_date), 0) as expired
                    from batches where product_id = ?
                    """, prod.id());
            long available = ((Number) s.get("available")).longValue();
            long expired = ((Number) s.get("expired")).longValue();
            state = available > 0 ? "ok" : expired > 0 ? "expired" : "out";
        }
        return new ScanResponse(state, code, prod.id(), prod.name() + (prod.dosage() == null ? "" : " " + prod.dosage()),
                prod.salePriceBox(), false);
    }

    private Pairing phoneSide(String token) {
        Pairing p = token == null ? null : byToken.get(token);
        if (p == null) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Lien expiré ou caisse déconnectée : scannez à nouveau le QR code de la caisse");
        }
        p.lastActivity = Instant.now();
        return p;
    }

    // ------------------------------------------------------------------ outils

    private void assignCode(Pairing p) {
        if (p.code != null) {
            byCode.remove(p.code, p.token);
        }
        String c;
        do {
            c = String.format("%06d", RANDOM.nextInt(1_000_000));
        } while (byCode.putIfAbsent(c, p.token) != null);
        p.code = c;
        p.codeExpiresAt = Instant.now().plus(CODE_TTL);
    }

    private void broadcast(Pairing p, String name, Object data) {
        for (SseEmitter e : p.emitters) {
            send(p, e, name, data);
        }
    }

    private void send(Pairing p, SseEmitter e, String name, Object data) {
        try {
            synchronized (e) {
                e.send(SseEmitter.event().name(name).data(data));
            }
        } catch (IOException | IllegalStateException ex) {
            p.emitters.remove(e);
        }
    }

    private void remove(Pairing p) {
        byToken.remove(p.token);
        if (p.code != null) {
            byCode.remove(p.code, p.token);
        }
        for (SseEmitter e : p.emitters) {
            send(p, e, "closed", Map.of());
            e.complete();
        }
        p.emitters.clear();
    }

    private void purgeTenant(UUID tenantId) {
        byToken.values().stream().filter(p -> p.tenantId.equals(tenantId))
                .sorted((a, b) -> a.lastActivity.compareTo(b.lastActivity)).limit(5).toList().forEach(this::remove);
    }

    /** Toutes les 10 min : appairages inactifs depuis plus de 12 h, essais de code anciens. */
    @Scheduled(fixedDelay = 600_000)
    public void cleanup() {
        Instant limit = Instant.now().minus(IDLE_TTL);
        byToken.values().stream().filter(p -> p.lastActivity.isBefore(limit) && p.emitters.isEmpty()).toList()
                .forEach(this::remove);
        byCode.entrySet().removeIf(e -> {
            Pairing p = byToken.get(e.getValue());
            return p == null || p.codeExpiresAt.isBefore(Instant.now().minus(CODE_TTL));
        });
        Instant attempts = Instant.now().minus(Duration.ofMinutes(10));
        joinAttempts.values().forEach(q -> {
            synchronized (q) {
                q.removeIf(i -> i.isBefore(attempts));
            }
        });
        joinAttempts.entrySet().removeIf(e -> e.getValue().isEmpty());
    }

    private boolean throttled(String ip) {
        Deque<Instant> q = joinAttempts.get(ip == null ? "?" : ip);
        if (q == null) {
            return false;
        }
        synchronized (q) {
            Instant limit = Instant.now().minus(Duration.ofMinutes(10));
            q.removeIf(i -> i.isBefore(limit));
            return q.size() >= MAX_JOIN_ATTEMPTS;
        }
    }

    private static String clean(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.replaceAll("[\\p{Cntrl}]", "").trim();
        if (t.isEmpty()) {
            return null;
        }
        return t.length() > max ? t.substring(0, max) : t;
    }

    /** Adresses du poste sur le réseau local (le téléphone ne peut pas joindre « localhost »). */
    public static List<String> lanUrls() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) {
                    continue;
                }
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress() && !isDockerRange(a)) {
                        out.add("http://" + a.getHostAddress() + ":8094");
                    }
                }
            }
        } catch (SocketException e) {
            log.debug("Adresses locales indisponibles", e);
        }
        return out;
    }

    private static boolean isDockerRange(InetAddress a) {
        byte[] b = a.getAddress();
        int first = b[0] & 0xff;
        int second = b[1] & 0xff;
        return first == 172 && second >= 17 && second <= 31;
    }

    /** Nombre d'appairages actifs (supervision, tests). */
    int activePairings() {
        return byToken.size();
    }
}
