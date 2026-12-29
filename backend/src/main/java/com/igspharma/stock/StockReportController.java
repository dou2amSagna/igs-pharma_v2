package com.igspharma.stock;

import com.igspharma.documents.DocumentMailService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

@Tag(name = "Rapport de stock", description = "Statistiques du stock (valeur, péremptions, rayons) et de la période (mouvements, ventes, pertes), en PDF")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/stock/report")
@RequiredArgsConstructor
public class StockReportController {

    private final StockReportService reports;

    @Operation(summary = "Rapport de stock : état du jour (valeurs, péremptions, rayons) et période (mouvements, ventes, pertes) ; "
            + "période par défaut : du 1er du mois à aujourd'hui")
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_finance:read')")
    @GetMapping
    public Map<String, Object> report(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return reports.report(from, to);
    }

    @Operation(summary = "Rapport de stock en PDF, au format des rapports (Administration › Format des documents)")
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_finance:read')")
    @GetMapping("/pdf")
    public ResponseEntity<byte[]> pdf(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        StockReportService.Pdf pdf = reports.pdf(from, to);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(pdf.fileName()).build().toString())
                .body(pdf.content());
    }

    @Operation(summary = "Envoyer le rapport de stock en PDF par e-mail (au comptable, par exemple)")
    @PreAuthorize("hasAnyAuthority('PERM_stock:read','PERM_finance:read')")
    @PostMapping("/email")
    public DocumentMailService.MailResult email(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                @Valid @RequestBody StockReportService.EmailRequest req) {
        return reports.email(from, to, req);
    }
}
