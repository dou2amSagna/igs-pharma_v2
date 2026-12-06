package com.igspharma.report;

import com.igspharma.importexport.Tabular;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

/**
 * Rapports de gestion calculés par le serveur, avec export CSV / Excel. Le droit de lecture est vérifié
 * rapport par rapport (ventes et marges : finance ou validation de caisse ; stock : stock ou finance...).
 */
@Tag(name = "Rapports", description = "Rapports de gestion (ventes, marges, stock, finance, contrôle) et exports")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/reports")
@RequiredArgsConstructor
@PreAuthorize("hasAnyAuthority('PERM_finance:read','PERM_cash:validate','PERM_stock:read','PERM_audit:read','PERM_credit:manage')")
public class ReportController {

    private final ReportService reports;
    private final FullExportService fullExport;

    @Operation(summary = "Rapports disponibles pour l'utilisateur connecté")
    @GetMapping
    public List<ReportDtos.ReportInfo> catalog() {
        return reports.catalog();
    }

    @Operation(summary = "Calculer un rapport sur une période (dates incluses)")
    @GetMapping("/{key}")
    public ReportDtos.ReportResult run(@PathVariable String key,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return reports.run(key, from, to);
    }

    @Operation(summary = "Exporter un rapport en CSV (séparateur ;) ou en Excel")
    @GetMapping("/{key}/export")
    public ResponseEntity<byte[]> export(@PathVariable String key,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                         @RequestParam(defaultValue = "CSV") Tabular.Format format) throws IOException {
        boolean xlsx = format == Tabular.Format.XLSX;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        reports.export(key, from, to, format, out); // calculé avant les en-têtes : une erreur reste une réponse JSON
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(xlsx ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        : "text/csv; charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(reports.filename(key, from, to) + (xlsx ? ".xlsx" : ".csv"), StandardCharsets.UTF_8).build().toString())
                .body(out.toByteArray());
    }

    @Operation(summary = "Export complet des données de la pharmacie (archive ZIP de fichiers CSV et LISEZ-MOI)")
    @GetMapping("/full-export")
    @PreAuthorize("hasAuthority('PERM_export:run')")
    public void full(HttpServletResponse response) throws IOException {
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(fullExport.filename(), StandardCharsets.UTF_8).build().toString());
        fullExport.write(response.getOutputStream());
    }
}
