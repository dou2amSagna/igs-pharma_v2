package com.igspharma.dashboard;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@Tag(name = "Tableau de bord et statistiques", description = "CRJ par équipe, comparaisons, alertes, graphiques, "
        + "palmarès, fréquentation, classement des caisses, valeur du stock, relances")
@SecurityRequirement(name = "bearer")
@RestController
@RequestMapping("/api/v1/dashboard")
@PreAuthorize("hasAnyAuthority('PERM_finance:read','PERM_cash:validate')")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService service;
    private final StatsService stats;

    @Operation(summary = "CRJ du jour : indicateurs, comparaisons (veille, semaine, année), équipes, modes de paiement, alertes")
    @GetMapping("/overview")
    public DashboardService.Overview overview(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.overview(date == null ? LocalDate.now() : date);
    }

    @Operation(summary = "Page de vente (« Détails ») : journée, équipe (MATIN, SOIR, GARDE) ou caisse ; un vendeur ne voit que "
            + "sa caisse, le titulaire toutes")
    @GetMapping("/activity")
    public DashboardService.Activity activity(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                              @RequestParam(required = false) String team,
                                              @RequestParam(required = false) java.util.UUID sessionId) {
        com.igspharma.pos.SellerContext seller = com.igspharma.pos.SellerContext.current(null);
        boolean full = seller.has("cash:validate") || !seller.has("pos:sell");
        return service.activity(date, team, sessionId, seller.userId(), full);
    }

    @Operation(summary = "Statistiques d'une période comparée à la précédente (évolution, fréquentation, répartitions, palmarès)")
    @GetMapping("/stats")
    public StatsService.Stats stats(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return stats.stats(from, to);
    }

    @Operation(summary = "Encaissements par mode de paiement sur une période : encaissé, remboursé (avoirs répartis par mode) et net")
    @GetMapping("/payments")
    public List<DashboardService.PaymentLine> payments(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.payments(from, to);
    }

    @Operation(summary = "Prix modifiés à la caisse sur la période (prix catalogue, prix vendu, écart, motif, vendeur)")
    @GetMapping("/price-overrides")
    public List<DashboardService.PriceOverrideLine> priceOverrides(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.priceOverrides(from, to);
    }

    @Operation(summary = "Indicateurs d'une période libre")
    @GetMapping("/kpis")
    public DashboardService.Kpis kpis(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.kpis(from, to);
    }

    @Operation(summary = "Série pour les graphiques (CA, ventes, marge, panier moyen) par jour, semaine ou mois")
    @GetMapping("/series")
    public List<DashboardService.SeriesPoint> series(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                     @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                     @RequestParam(defaultValue = "DAY") DashboardService.Granularity granularity) {
        return service.series(from, to, granularity);
    }

    @Operation(summary = "Articles les plus vendus (CA, quantité ou marge)")
    @GetMapping("/top-products")
    public List<DashboardService.TopProduct> top(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                 @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                 @RequestParam(defaultValue = "REVENUE") DashboardService.TopBy by,
                                                 @RequestParam(defaultValue = "20") int limit) {
        return service.topProducts(from, to, by, limit);
    }

    @Operation(summary = "Fréquentation par heure")
    @GetMapping("/hourly")
    public List<DashboardService.HourPoint> hourly(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.hourly(from, to);
    }

    @Operation(summary = "Classement des caisses (CA, panier, remises, annulations)")
    @GetMapping("/cashiers")
    public List<DashboardService.CashierStat> cashiers(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.cashiers(from, to);
    }

    @Operation(summary = "Valeur du stock, valeur périmée et articles dormants")
    @GetMapping("/stock-value")
    public DashboardService.StockValue stockValue(@RequestParam(defaultValue = "90") int dormantDays) {
        return service.stockValue(Math.max(1, dormantDays));
    }

    @Operation(summary = "Créances clients à relancer (lien WhatsApp prérempli)")
    @PreAuthorize("hasAnyAuthority('PERM_finance:read','PERM_credit:manage')")
    @GetMapping("/receivables")
    public List<DashboardService.Receivable> receivables(@RequestParam(defaultValue = "0") int minDays) {
        return service.receivables(Math.max(0, minDays));
    }

    @Operation(summary = "Export d'un rapport (top-products, cashiers, sales) en CSV ou Excel")
    @GetMapping("/exports/{report}")
    public ResponseEntity<byte[]> export(@PathVariable String report,
                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                         @RequestParam(defaultValue = "CSV") String format) {
        DashboardService.ExportFile f = service.export(report, from, to, format);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.filename()).build().toString())
                .body(f.content());
    }
}
