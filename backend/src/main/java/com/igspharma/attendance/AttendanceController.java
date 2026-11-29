package com.igspharma.attendance;

import com.igspharma.common.api.PageResponse;
import com.igspharma.security.Claims;
import com.igspharma.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/attendance")
@RequiredArgsConstructor
@Tag(name = "Pointage", description = "Pointage géolocalisé avec QR tournant de la caisse principale")
@SecurityRequirement(name = "bearer")
public class AttendanceController {

    private final AttendanceService service;

    public record RadiusRequest(@Min(20) @Max(5000) int radiusM) {
    }

    @Operation(summary = "QR de pointage (caisse principale uniquement, renouvelé toutes les 30 s)")
    @GetMapping("/qr")
    @PreAuthorize("hasAnyAuthority('PERM_cash:session','PERM_device:manage')")
    public AttendanceQr.Code qr(@RequestHeader(value = "X-Device-Id", required = false) UUID deviceId) {
        return service.currentQr(deviceId);
    }

    @Operation(summary = "Pointer l'arrivée ou le départ (QR scanné + position GPS)")
    @PostMapping("/check")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_attendance:self')")
    public AttendanceService.RecordResponse check(@Valid @RequestBody AttendanceService.CheckRequest req,
                                                  @RequestHeader(value = "X-Device-Id", required = false) UUID deviceId) {
        return service.check(req, deviceId, CurrentUser.jwt().getClaimAsString(Claims.CHANNEL));
    }

    @Operation(summary = "Mes pointages")
    @GetMapping("/me")
    @PreAuthorize("hasAuthority('PERM_attendance:self')")
    public PageResponse<AttendanceService.RecordResponse> mine(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return service.mine(from, to, PageRequest.of(page, Math.min(size, 200)));
    }

    @Operation(summary = "Pointages du personnel (filtre sur les anomalies : hors zone, sans position)")
    @GetMapping
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public PageResponse<AttendanceService.RecordResponse> search(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID userId,
            @RequestParam(defaultValue = "false") boolean anomaliesOnly,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return service.search(from, to, userId, anomaliesOnly, PageRequest.of(page, Math.min(size, 200)));
    }

    @Operation(summary = "Présences du jour (présents, temps travaillé, anomalies)")
    @GetMapping("/presence")
    @PreAuthorize("hasAuthority('PERM_hr:manage')")
    public List<AttendanceService.PresenceLine> presence(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day) {
        return service.presence(day);
    }

    @Operation(summary = "Point de référence et rayon autorisé")
    @GetMapping("/reference")
    @PreAuthorize("hasAnyAuthority('PERM_hr:manage','PERM_settings:write','PERM_device:manage')")
    public AttendanceService.ReferencePoint reference() {
        return service.referencePoint();
    }

    @Operation(summary = "Modifier le rayon autorisé (200 m par défaut)")
    @PutMapping("/radius")
    @PreAuthorize("hasAuthority('PERM_settings:write')")
    public AttendanceService.ReferencePoint radius(@Valid @RequestBody RadiusRequest req) {
        return service.setRadius(req.radiusM());
    }
}
