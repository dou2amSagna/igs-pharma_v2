package com.igspharma.chat;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Flux temps réel de la messagerie (Server-Sent Events) : messages, accusés de lecture, saisie en cours, présence et
 * signalisation des appels WebRTC.
 * <p>
 * Le navigateur ouvre le flux avec un ticket à usage unique (2 min) obtenu par un appel authentifié : EventSource ne
 * sait pas envoyer l'en-tête Authorization et le jeton d'accès ne doit pas apparaître dans une URL.
 * Les connexions sont gardées en mémoire : une seule instance de l'API (cas du déploiement actuel).
 */
@Slf4j
@Component
public class ChatHub {

    record Client(UUID userId, UUID tenantId, String name, SseEmitter emitter) {
    }

    record Ticket(UUID userId, UUID tenantId, String name, Instant expires) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_STREAMS_PER_USER = 4;

    private final Map<UUID, List<Client>> byUser = new ConcurrentHashMap<>();
    private final Map<String, Ticket> tickets = new ConcurrentHashMap<>();

    public String ticket(UUID userId, UUID tenantId, String name) {
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        String key = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        tickets.put(key, new Ticket(userId, tenantId, name, Instant.now().plus(Duration.ofMinutes(2))));
        return key;
    }

    public SseEmitter connect(String key) {
        Ticket t = key == null ? null : tickets.remove(key);
        if (t == null || t.expires().isBefore(Instant.now())) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Ticket de messagerie expiré");
        }
        SseEmitter emitter = new SseEmitter(Duration.ofHours(1).toMillis());
        Client c = new Client(t.userId(), t.tenantId(), t.name(), emitter);
        List<Client> list = byUser.computeIfAbsent(t.userId(), k -> new CopyOnWriteArrayList<>());
        boolean firstConnection = list.isEmpty();
        while (list.size() >= MAX_STREAMS_PER_USER) {
            Client old = list.remove(0);
            old.emitter().complete();
        }
        list.add(c);
        Runnable remove = () -> drop(c);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        sendTo(c, "hello", Map.of("online", online(t.tenantId()), "at", Instant.now().toString()));
        if (firstConnection) {
            broadcastTenant(t.tenantId(), "presence", Map.of("userId", t.userId(), "online", true), t.userId());
        }
        return emitter;
    }

    private void drop(Client c) {
        List<Client> list = byUser.get(c.userId());
        if (list == null) {
            return;
        }
        list.remove(c);
        if (list.isEmpty()) {
            byUser.remove(c.userId(), list);
            broadcastTenant(c.tenantId(), "presence", Map.of("userId", c.userId(), "online", false), c.userId());
        }
    }

    public boolean isOnline(UUID userId) {
        List<Client> l = byUser.get(userId);
        return l != null && !l.isEmpty();
    }

    public Set<UUID> online(UUID tenantId) {
        Set<UUID> out = new HashSet<>();
        byUser.forEach((u, l) -> {
            if (!l.isEmpty() && l.get(0).tenantId().equals(tenantId)) {
                out.add(u);
            }
        });
        return out;
    }

    /** Envoi immédiat (signalisation d'appel, saisie en cours). */
    public void send(Collection<UUID> users, String event, Object data) {
        for (UUID u : users) {
            List<Client> l = byUser.get(u);
            if (l != null) {
                l.forEach(c -> sendTo(c, event, data));
            }
        }
    }

    /** Envoi après validation de la transaction en cours (message enregistré), immédiat sinon. */
    public void sendAfterCommit(Collection<UUID> users, String event, Object data) {
        List<UUID> copy = List.copyOf(users);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send(copy, event, data);
                }
            });
        } else {
            send(copy, event, data);
        }
    }

    private void broadcastTenant(UUID tenantId, String event, Object data, UUID except) {
        byUser.forEach((u, l) -> {
            if (!u.equals(except)) {
                l.stream().filter(c -> c.tenantId().equals(tenantId)).forEach(c -> sendTo(c, event, data));
            }
        });
    }

    private void sendTo(Client c, String event, Object data) {
        try {
            synchronized (c.emitter()) {
                c.emitter().send(SseEmitter.event().name(event).data(data));
            }
        } catch (IOException | IllegalStateException e) {
            drop(c);
        }
    }

    /** Toutes les 20 s : maintien des connexions à travers les relais (Traefik, nginx) ; tickets expirés retirés. */
    @Scheduled(fixedDelay = 20_000)
    public void heartbeat() {
        byUser.values().forEach(l -> l.forEach(c -> {
            try {
                synchronized (c.emitter()) {
                    c.emitter().send(SseEmitter.event().comment("ping"));
                }
            } catch (IOException | IllegalStateException e) {
                drop(c);
            }
        }));
        Instant now = Instant.now();
        tickets.entrySet().removeIf(e -> e.getValue().expires().isBefore(now));
    }
}
