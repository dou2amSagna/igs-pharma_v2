package com.igspharma.migration;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reprises IGS v1 exécutées en tâche de fond (plusieurs minutes pour une pharmacie complète : pas de
 * requête HTTP bloquée, pas d'expiration au niveau du proxy). Le suivi est gardé en mémoire ; le résultat
 * d'une reprise appliquée est aussi tracé dans le journal d'audit de la pharmacie.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IgsV1MigrationJobs {

    public enum Status { RUNNING, DONE, FAILED }

    public record Job(UUID id, UUID tenantId, boolean apply, Status status, String startedBy, Instant startedAt,
                      Instant finishedAt, String error, IgsV1MigrationService.Report report) {
        Job finish(Status s, String err, IgsV1MigrationService.Report r) {
            return new Job(id, tenantId, apply, s, startedBy, startedAt, Instant.now(), err, r);
        }
    }

    private final IgsV1MigrationService migration;
    private final Map<UUID, Job> jobs = new ConcurrentHashMap<>();

    /** Enregistre une reprise ; refusée si une autre est en cours pour la même pharmacie. */
    public synchronized Job register(UUID tenantId, boolean apply) {
        if (jobs.values().stream().anyMatch(j -> j.tenantId().equals(tenantId) && j.status() == Status.RUNNING)) {
            throw new ApiException(ErrorCode.CONFLICT, "Une reprise est déjà en cours pour cette pharmacie");
        }
        Job job = new Job(UUID.randomUUID(), tenantId, apply, Status.RUNNING, TenantContext.actorName(), Instant.now(),
                null, null, null);
        jobs.put(job.id(), job);
        return job;
    }

    @Async
    public void execute(UUID jobId, TenantContext.State state, byte[] content) {
        Job job = jobs.get(jobId);
        try {
            IgsV1MigrationService.Report r = TenantContext.call(state, () -> migration.run(content, job.apply()));
            jobs.put(jobId, job.finish(Status.DONE, null, r));
        } catch (ApiException e) {
            jobs.put(jobId, job.finish(Status.FAILED, e.getMessage(), null));
        } catch (RuntimeException e) {
            log.error("Reprise IGS v1 {} en échec", jobId, e);
            jobs.put(jobId, job.finish(Status.FAILED, "Erreur inattendue : " + e.getMessage(), null));
        }
    }

    public Job get(UUID tenantId, UUID jobId) {
        Job j = jobs.get(jobId);
        if (j == null || !j.tenantId().equals(tenantId)) {
            throw ApiException.notFound("Reprise");
        }
        return j;
    }

    public List<Job> list(UUID tenantId) {
        return jobs.values().stream().filter(j -> j.tenantId().equals(tenantId))
                .sorted(Comparator.comparing(Job::startedAt).reversed()).toList();
    }
}
