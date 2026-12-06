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

/** Reprises PillTrack en tâche de fond (même fonctionnement que les reprises IGS v1). */
@Slf4j
@Component
@RequiredArgsConstructor
public class PilltrackMigrationJobs {

    public enum Status { RUNNING, DONE, FAILED }

    public record Job(UUID id, UUID tenantId, String source, PilltrackMigrationService.Options options, Status status,
                      String startedBy, Instant startedAt, Instant finishedAt, String error, PilltrackMigrationService.Report report) {
        Job finish(Status s, String err, PilltrackMigrationService.Report r) {
            return new Job(id, tenantId, source, options, s, startedBy, startedAt, Instant.now(), err, r);
        }
    }

    private final PilltrackMigrationService migration;
    private final Map<UUID, Job> jobs = new ConcurrentHashMap<>();

    public synchronized Job register(UUID tenantId, PilltrackMigrationService.Options options) {
        if (jobs.values().stream().anyMatch(j -> j.tenantId().equals(tenantId) && j.status() == Status.RUNNING)) {
            throw new ApiException(ErrorCode.CONFLICT, "Une reprise est déjà en cours pour cette pharmacie");
        }
        Job job = new Job(UUID.randomUUID(), tenantId, PilltrackMigrationService.SOURCE, options, Status.RUNNING,
                TenantContext.actorName(), Instant.now(), null, null, null);
        jobs.put(job.id(), job);
        return job;
    }

    @Async
    public void execute(UUID jobId, TenantContext.State state, byte[] content) {
        Job job = jobs.get(jobId);
        try {
            PilltrackMigrationService.Report r = TenantContext.call(state, () -> migration.run(content, job.options()));
            jobs.put(jobId, job.finish(Status.DONE, null, r));
        } catch (ApiException e) {
            jobs.put(jobId, job.finish(Status.FAILED, e.getMessage(), null));
        } catch (RuntimeException e) {
            log.error("Reprise PillTrack {} en échec", jobId, e);
            jobs.put(jobId, job.finish(Status.FAILED, "Erreur inattendue : " + e.getMessage(), null));
        }
    }

    public Job find(UUID tenantId, UUID jobId) {
        Job j = jobs.get(jobId);
        return j != null && j.tenantId().equals(tenantId) ? j : null;
    }

    public List<Job> list(UUID tenantId) {
        return jobs.values().stream().filter(j -> j.tenantId().equals(tenantId))
                .sorted(Comparator.comparing(Job::startedAt).reversed()).toList();
    }
}
