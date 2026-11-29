package com.igspharma.importexport;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.notification.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Imports CSV / Excel en arrière-plan :
 * dépôt → lecture → contrôle à blanc (transaction annulée) ou validation → rapport
 * (insérés / mis à jour / ignorés + erreurs ligne par ligne).
 */
@Slf4j
@Service
public class ImportService {

    public record JobResponse(UUID id, ImportJob.Type type, ImportJob.Status status, boolean dryRun, String fileName,
                              int totalRows, int inserted, int updated, int skipped, int errorCount,
                              List<ImportJob.RowError> errors, String message, String createdBy, Instant createdAt,
                              Instant finishedAt) {
        static JobResponse of(ImportJob j) {
            return new JobResponse(j.getId(), j.getImportType(), j.getStatus(), j.isDryRun(), j.getFileName(),
                    j.getTotalRows(), j.getInserted(), j.getUpdated(), j.getSkipped(), j.getErrorCount(), j.getErrors(),
                    j.getMessage(), j.getCreatedBy(), j.getCreatedAt(), j.getFinishedAt());
        }
    }

    private final ImportJobRepository jobs;
    private final ImportProcessor processor;
    private final NotificationService notifications;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final ImportService self;

    public ImportService(ImportJobRepository jobs, ImportProcessor processor, NotificationService notifications,
                         AuditService audit, PlatformTransactionManager txManager, @Lazy ImportService self) {
        this.jobs = jobs;
        this.processor = processor;
        this.notifications = notifications;
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
        this.self = self;
    }

    /**
     * Lit le fichier (erreur immédiate si illisible), crée le suivi puis lance le traitement en
     * arrière-plan dans le contexte courant (pharmacie, ou plateforme pour le référentiel global).
     */
    public JobResponse start(ImportJob.Type type, MultipartFile file, boolean dryRun) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(ErrorCode.BAD_FILE, "Fichier vide");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new ApiException(ErrorCode.BAD_FILE);
        }
        List<Map<String, String>> rows = Tabular.read(content, file.getOriginalFilename());
        if (rows.isEmpty()) {
            throw new ApiException(ErrorCode.BAD_FILE, "Aucune ligne de données");
        }
        TenantContext.State ctx = TenantContext.get();
        if (type == ImportJob.Type.GLOBAL_PRODUCTS) {
            ctx = ctx.withBypass();
        } else if (ctx.tenantId() == null) {
            throw new ApiException(ErrorCode.TENANT_REQUIRED);
        }
        ImportJob job = new ImportJob();
        job.setId(UUID.randomUUID());
        job.setTenantId(ctx.tenantId());
        job.setImportType(type);
        job.setDryRun(dryRun);
        job.setFileName(file.getOriginalFilename());
        job.setTotalRows(rows.size());
        job.setCreatedBy(ctx.actorName());
        TenantContext.State finalCtx = ctx;
        TenantContext.run(finalCtx, () -> tx.executeWithoutResult(s -> jobs.save(job)));
        self.runAsync(job.getId(), type, rows, dryRun, finalCtx);
        return JobResponse.of(job);
    }

    @Async
    public void runAsync(UUID jobId, ImportJob.Type type, List<Map<String, String>> rows, boolean dryRun,
                         TenantContext.State ctx) {
        TenantContext.run(ctx, () -> execute(jobId, type, rows, dryRun, ctx));
    }

    void execute(UUID jobId, ImportJob.Type type, List<Map<String, String>> rows, boolean dryRun,
                 TenantContext.State ctx) {
        updateJob(jobId, j -> j.setStatus(ImportJob.Status.RUNNING));
        try {
            ImportProcessor.Stats stats = tx.execute(status -> {
                ImportProcessor.Stats s = processor.process(type, rows, jobId.toString());
                if (dryRun) {
                    status.setRollbackOnly();
                }
                return s;
            });
            updateJob(jobId, j -> {
                j.setStatus(dryRun ? ImportJob.Status.VALIDATED : ImportJob.Status.COMPLETED);
                j.setInserted(stats.inserted());
                j.setUpdated(stats.updated());
                j.setSkipped(stats.skipped());
                j.setErrorCount(stats.errors().size());
                j.setErrors(stats.errors());
                j.setMessage(dryRun ? "Contrôle à blanc terminé : aucune donnée enregistrée" : "Import terminé");
                j.setFinishedAt(Instant.now());
            });
            if (!dryRun) {
                tx.executeWithoutResult(s -> {
                    audit.record(ctx.tenantId(), "IMPORT_COMPLETED", "ImportJob", jobId, Map.of("type", type.name(),
                            "inserted", stats.inserted(), "updated", stats.updated(), "skipped", stats.skipped()));
                    if (ctx.tenantId() != null && ctx.actorType() == TenantContext.ActorType.USER && ctx.actorId() != null) {
                        notifications.notifyUser(ctx.actorId(), "IMPORT_FINISHED", "Import terminé",
                                stats.inserted() + " ajout(s), " + stats.updated() + " mise(s) à jour, "
                                        + stats.skipped() + " ligne(s) ignorée(s)", "/imports/" + jobId);
                    }
                });
            }
        } catch (RuntimeException e) {
            log.error("Échec de l'import {}", jobId, e);
            updateJob(jobId, j -> {
                j.setStatus(ImportJob.Status.FAILED);
                j.setMessage("Échec de l'import : " + (e.getMessage() == null ? e.getClass().getSimpleName()
                        : e.getMessage().substring(0, Math.min(500, e.getMessage().length()))));
                j.setFinishedAt(Instant.now());
            });
        }
    }

    private void updateJob(UUID jobId, java.util.function.Consumer<ImportJob> change) {
        tx.executeWithoutResult(s -> jobs.findById(jobId).ifPresent(j -> {
            change.accept(j);
            jobs.save(j);
        }));
    }

    @Transactional(readOnly = true)
    public JobResponse get(UUID id) {
        return JobResponse.of(jobs.findById(id).orElseThrow(() -> new ApiException(ErrorCode.IMPORT_NOT_FOUND)));
    }

    @Transactional(readOnly = true)
    public PageResponse<JobResponse> list(Pageable pageable) {
        return PageResponse.of(jobs.findAllByOrderByCreatedAtDesc(pageable), JobResponse::of);
    }
}
