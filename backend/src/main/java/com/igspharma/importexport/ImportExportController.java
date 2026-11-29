package com.igspharma.importexport;

import com.igspharma.common.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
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
import java.time.LocalDate;
import java.util.UUID;

@Tag(name = "Imports / exports", description = "Imports CSV / Excel (contrôle à blanc puis validation), exports, modèles")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ImportExportController {

    private final ImportService imports;
    private final ExportService exports;

    @Operation(summary = "Lancer un import (PRODUCTS, OPENING_STOCK, CATEGORIES) ; dryRun=true par défaut")
    @PreAuthorize("hasAuthority('PERM_import:run')")
    @PostMapping(value = "/imports", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ImportService.JobResponse start(@RequestParam ImportJob.Type type, @RequestPart("file") MultipartFile file,
                                           @RequestParam(defaultValue = "true") boolean dryRun) {
        if (type == ImportJob.Type.GLOBAL_PRODUCTS) {
            throw new com.igspharma.common.api.ApiException(com.igspharma.common.api.ErrorCode.FORBIDDEN,
                    "Le référentiel global s'importe depuis la console");
        }
        return imports.start(type, file, dryRun);
    }

    @Operation(summary = "Suivi d'un import (statut, compteurs, erreurs ligne par ligne)")
    @PreAuthorize("hasAuthority('PERM_import:run')")
    @GetMapping("/imports/{id}")
    public ImportService.JobResponse get(@PathVariable UUID id) {
        return imports.get(id);
    }

    @PreAuthorize("hasAuthority('PERM_import:run')")
    @GetMapping("/imports")
    public PageResponse<ImportService.JobResponse> list(@RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "20") int size) {
        return imports.list(PageRequest.of(page, Math.min(size, 100)));
    }

    @Operation(summary = "Télécharger le modèle d'import (CSV ou XLSX)")
    @GetMapping("/imports/templates/{type}")
    @PreAuthorize("hasAuthority('PERM_import:run')")
    public void template(@PathVariable ImportJob.Type type, @RequestParam(defaultValue = "XLSX") Tabular.Format format,
                         HttpServletResponse response) throws IOException {
        prepare(response, "modele-" + type.name().toLowerCase(), format);
        exports.template(type, format, response.getOutputStream());
    }

    @Operation(summary = "Exporter le catalogue")
    @PreAuthorize("hasAuthority('PERM_export:run')")
    @GetMapping("/exports/products")
    public void exportProducts(@RequestParam(defaultValue = "XLSX") Tabular.Format format,
                               HttpServletResponse response) throws IOException {
        prepare(response, "articles-" + LocalDate.now(), format);
        exports.products(format, response.getOutputStream());
    }

    @Operation(summary = "Exporter le stock par lot")
    @PreAuthorize("hasAuthority('PERM_export:run')")
    @GetMapping("/exports/stock")
    public void exportStock(@RequestParam(defaultValue = "XLSX") Tabular.Format format,
                            HttpServletResponse response) throws IOException {
        prepare(response, "stock-" + LocalDate.now(), format);
        exports.stock(format, response.getOutputStream());
    }

    static void prepare(HttpServletResponse response, String baseName, Tabular.Format format) {
        boolean xlsx = format == Tabular.Format.XLSX;
        response.setContentType(xlsx ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                : "text/csv;charset=UTF-8");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"" + baseName + (xlsx ? ".xlsx" : ".csv") + "\"");
    }
}
