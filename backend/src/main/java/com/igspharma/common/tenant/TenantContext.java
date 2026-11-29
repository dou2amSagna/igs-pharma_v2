package com.igspharma.common.tenant;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Contexte d'exécution de la requête : pharmacie courante, acteur, contournement RLS.
 * <p>
 * Le contexte est lu par {@link TenantAwareDataSource} à chaque obtention d'une connexion :
 * il faut donc le positionner <b>avant</b> l'ouverture d'une transaction (au niveau contrôleur
 * ou filtre, jamais à l'intérieur d'une méthode {@code @Transactional}).
 */
public final class TenantContext {

    public enum ActorType { ANONYMOUS, USER, PLATFORM_USER, SYSTEM }

    public record State(UUID tenantId, String tenantCode, boolean bypassRls,
                        ActorType actorType, UUID actorId, String actorName) {

        public static final State EMPTY = new State(null, null, false, ActorType.ANONYMOUS, null, null);

        public State withTenant(UUID id, String code) {
            return new State(id, code, false, actorType, actorId, actorName);
        }

        public State withBypass() {
            return new State(null, null, true, actorType, actorId, actorName);
        }
    }

    private static final ThreadLocal<State> CURRENT = ThreadLocal.withInitial(() -> State.EMPTY);

    /**
     * Notifié lors d'un changement de contexte via {@link #call} : permet de vider la session JPA et
     * de réappliquer les variables RLS sur la connexion d'une transaction déjà ouverte.
     */
    public interface SwitchListener {
        void beforeSwitch();

        void afterSwitch(State state);
    }

    private static volatile SwitchListener listener;

    private TenantContext() {
    }

    public static void setSwitchListener(SwitchListener l) {
        listener = l;
    }

    public static State get() {
        return CURRENT.get();
    }

    public static void set(State state) {
        CURRENT.set(state == null ? State.EMPTY : state);
    }

    public static void clear() {
        CURRENT.remove();
    }

    public static UUID tenantId() {
        return CURRENT.get().tenantId();
    }

    public static UUID requireTenantId() {
        UUID id = CURRENT.get().tenantId();
        if (id == null) {
            throw new ApiException(ErrorCode.TENANT_REQUIRED);
        }
        return id;
    }

    public static String actorName() {
        State s = CURRENT.get();
        return s.actorName() != null ? s.actorName() : s.actorType().name().toLowerCase();
    }

    public static UUID actorId() {
        return CURRENT.get().actorId();
    }

    /** Exécute un traitement dans un contexte donné, puis restaure le contexte précédent. */
    public static <T> T call(State state, Supplier<T> action) {
        State previous = CURRENT.get();
        switchTo(state);
        try {
            return action.get();
        } finally {
            switchTo(previous);
        }
    }

    private static void switchTo(State state) {
        SwitchListener l = listener;
        if (l != null) {
            l.beforeSwitch();
        }
        CURRENT.set(state);
        if (l != null) {
            l.afterSwitch(state);
        }
    }

    public static void run(State state, Runnable action) {
        call(state, () -> {
            action.run();
            return null;
        });
    }

    /** Exécute pour une pharmacie donnée (acteur conservé, sans contournement RLS). */
    public static <T> T asTenant(UUID tenantId, String tenantCode, Supplier<T> action) {
        return call(CURRENT.get().withTenant(tenantId, tenantCode), action);
    }

    public static void asTenant(UUID tenantId, String tenantCode, Runnable action) {
        run(CURRENT.get().withTenant(tenantId, tenantCode), action);
    }

    /** Exécute une opération plateforme transverse (contournement RLS). À réserver à la console. */
    public static <T> T asPlatform(Supplier<T> action) {
        return call(CURRENT.get().withBypass(), action);
    }

    public static State system(UUID tenantId, String tenantCode) {
        return new State(tenantId, tenantCode, tenantId == null, ActorType.SYSTEM, null, "system");
    }
}
