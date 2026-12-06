package com.igspharma.console;

import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.importexport.ExportService;
import com.igspharma.importexport.ImportJob;
import com.igspharma.importexport.ImportService;
import com.igspharma.importexport.Tabular;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Données d'une pharmacie depuis la console : historique de ses imports, modèles de fichiers, exports du catalogue et du
 * stock (tableur). Tout s'exécute dans le contexte de la pharmacie (isolation des données par la base).
 */
@Tag(name = "Console - Imports et exports", description = "Historique des imports, modèles, exports d'une pharmacie")
@SecurityRequirement(name = "bearer-console")
@RestController
@RequestMapping("/api/console/v1/tenants/{tenantId}")
@RequiredArgsConstructor
public class ConsoleTenantDataController {

    private final TenantAdminService tenants;
    private final ImportService imports;
    private final ExportService exports;

    @Operation(summary = "Imports de la pharmacie (les plus récents d'abord)")
    @GetMapping("/imports")
    public PageResponse<ImportService.JobResponse> imports(@PathVariable UUID tenantId, @RequestParam(defaultValue = "0") int page,
                                                           @RequestParam(defaultValue = "30") int size) {
        Tenant t = tenants.load(tenantId);
        return TenantContext.asTenant(t.getId(), t.getCode(), () -> imports.list(PageRequest.of(page, Math.min(size, 100))));
    }

    @Operation(summary = "Modèle de fichier d'import (catalogue, inventaire d'ouverture, catégories)")
    @GetMapping("/imports/templates/{type}")
    public void template(@PathVariable UUID tenantId, @PathVariable ImportJob.Type type,
                         @RequestParam(defaultValue = "XLSX") Tabular.Format format, HttpServletResponse response) throws IOException {
        Tenant t = tenants.load(tenantId);
        prepare(response, "modele-" + type.name().toLowerCase(), format);
        stream(t, () -> exports.template(type, format, response.getOutputStream()));
    }

    @Operation(summary = "Exporter le catalogue de la pharmacie")
    @GetMapping("/exports/products")
    public void products(@PathVariable UUID tenantId, @RequestParam(defaultValue = "XLSX") Tabular.Format format,
                         HttpServletResponse response) throws IOException {
        Tenant t = tenants.load(tenantId);
        prepare(response, t.getCode() + "-articles-" + LocalDate.now(), format);
        stream(t, () -> exports.products(format, response.getOutputStream()));
    }

    @Operation(summary = "Exporter le stock de la pharmacie (lots, péremptions, quantités)")
    @GetMapping("/exports/stock")
    public void stock(@PathVariable UUID tenantId, @RequestParam(defaultValue = "XLSX") Tabular.Format format,
                      HttpServletResponse response) throws IOException {
        Tenant t = tenants.load(tenantId);
        prepare(response, t.getCode() + "-stock-" + LocalDate.now(), format);
        stream(t, () -> exports.stock(format, response.getOutputStream()));
    }

    private interface IoWork {
        void run() throws IOException;
    }

    private static void stream(Tenant t, IoWork work) {
        TenantContext.asTenant(t.getId(), t.getCode(), () -> {
            try {
                work.run();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return null;
        });
    }

    private static void prepare(HttpServletResponse response, String baseName, Tabular.Format format) {
        boolean xlsx = format == Tabular.Format.XLSX;
        response.setContentType(xlsx ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" : "text/csv;charset=UTF-8");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + baseName + (xlsx ? ".xlsx" : ".csv") + "\"");
    }
}
