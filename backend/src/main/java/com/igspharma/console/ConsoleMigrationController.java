package com.igspharma.console;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.migration.IgsV1MigrationJobs;
import com.igspharma.migration.PilltrackMigrationJobs;
import com.igspharma.migration.PilltrackMigrationService;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Tag(name = "Console - Reprise de données", description = "Migration d'une pharmacie depuis IGS v1 (extraction MySQL) ou PillTrack (archive d'export ZIP)")
@SecurityRequirement(name = "bearer-console")
@RestController
@RequestMapping("/api/console/v1/tenants/{tenantId}/migrations")
@RequiredArgsConstructor
public class ConsoleMigrationController {

    private final TenantAdminService tenants;
    private final IgsV1MigrationJobs jobs;
    private final PilltrackMigrationJobs pilltrack;

    @Operation(summary = "Lancer une reprise IGS v1 depuis l'extraction MySQL (.sql)",
            description = "Tâche de fond : suivre avec GET …/migrations/{jobId}. Par défaut, contrôle à blanc (rien n'est "
                    + "enregistré, le rapport détaille ce qui serait repris et les anomalies). apply=true enregistre "
                    + "(transaction unique). Rejouable sans doublon.")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping(value = "/igs-v1", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public IgsV1MigrationJobs.Job start(@PathVariable UUID tenantId, @RequestPart("file") MultipartFile file,
                                        @RequestParam(defaultValue = "false") boolean apply) throws IOException {
        if (file.isEmpty()) {
            throw new ApiException(ErrorCode.BAD_FILE, "Fichier vide");
        }
        Tenant t = tenants.load(tenantId);
        IgsV1MigrationJobs.Job job = jobs.register(t.getId(), apply);
        TenantContext.State state = TenantContext.get().withTenant(t.getId(), t.getCode());
        jobs.execute(job.id(), state, file.getBytes());
        return job;
    }

    @Operation(summary = "Lancer une reprise PillTrack depuis l'archive d'export (ZIP de CSV)",
            description = "Tâche de fond : suivre avec GET …/migrations/{jobId}. Par défaut, contrôle à blanc (rien n'est "
                    + "enregistré ; le rapport donne les volumes, les contrôles chiffrés et les anomalies). apply=true enregistre. "
                    + "Rejouable sans doublon (références d'origine) : relancer avec l'export du soir de la bascule et "
                    + "refreshStock=true pour aligner le stock. allProducts=true reprend aussi les fiches jamais reçues. "
                    + "mobileMoney=WAVE|ORANGE_MONEY : moyen d'IGS pour « Mobile Money ». unitFixes=CODE:N[,CODE:N] : boîte de N unités "
                    + "vendue à l'unité au prix public PillTrack (ex. PARACE9:100). source=MEDITECT : archive Meditect convertie au format "
                    + "PillTrack (numéros préfixés MD- au lieu de PT-).")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping(value = "/pilltrack", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public PilltrackMigrationJobs.Job startPilltrack(@PathVariable UUID tenantId, @RequestPart("file") MultipartFile file,
                                                     @RequestParam(defaultValue = "false") boolean apply,
                                                     @RequestParam(defaultValue = "false") boolean allProducts,
                                                     @RequestParam(defaultValue = "false") boolean refreshStock,
                                                     @RequestParam(defaultValue = "WAVE") String mobileMoney,
                                                     @RequestParam(required = false) String unitFixes,
                                                     @RequestParam(defaultValue = "PILLTRACK") String source) throws IOException {
        if (file.isEmpty()) {
            throw new ApiException(ErrorCode.BAD_FILE, "Fichier vide");
        }
        Tenant t = tenants.load(tenantId);
        PilltrackMigrationJobs.Job job = pilltrack.register(t.getId(),
                new PilltrackMigrationService.Options(apply, allProducts, refreshStock, mobileMoney,
                        PilltrackMigrationService.Options.parseUnitFixes(unitFixes), source));
        TenantContext.State state = TenantContext.get().withTenant(t.getId(), t.getCode());
        pilltrack.execute(job.id(), state, file.getBytes());
        return job;
    }

    @Operation(summary = "Suivi et rapport d'une reprise (IGS v1 ou PillTrack)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @GetMapping("/{jobId}")
    public Object get(@PathVariable UUID tenantId, @PathVariable UUID jobId) {
        PilltrackMigrationJobs.Job p = pilltrack.find(tenantId, jobId);
        return p != null ? p : jobs.get(tenantId, jobId);
    }

    @Operation(summary = "Reprises lancées depuis le démarrage du serveur")
    @PreAuthorize(ConsoleRoles.WRITE)
    @GetMapping
    public List<Object> list(@PathVariable UUID tenantId) {
        List<Object> out = new ArrayList<>(pilltrack.list(tenantId));
        out.addAll(jobs.list(tenantId));
        return out;
    }
}
