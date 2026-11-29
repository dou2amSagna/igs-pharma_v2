package com.igspharma.device;

import com.igspharma.common.tenant.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@Tag(name = "Appareils", description = "Enregistrement par QR, appareil de référence (pointage)")
@RestController
@RequestMapping("/api/v1/devices")
@RequiredArgsConstructor
public class DeviceController {

    private final DeviceService service;

    @Operation(summary = "Liste des appareils", security = @SecurityRequirement(name = "bearer"))
    @PreAuthorize("hasAuthority('PERM_device:manage')")
    @GetMapping
    public List<DeviceService.DeviceResponse> list() {
        return service.list();
    }

    @Operation(summary = "Générer un QR d'enregistrement (valable 15 minutes)", security = @SecurityRequirement(name = "bearer"))
    @PreAuthorize("hasAuthority('PERM_device:manage')")
    @PostMapping("/enrollments")
    @ResponseStatus(HttpStatus.CREATED)
    public DeviceService.EnrollmentResponse createEnrollment(@RequestParam(required = false) Device.Kind kind) {
        return service.createEnrollment(kind);
    }

    @Operation(summary = "Enregistrer cet appareil à partir du QR scanné (public)")
    @PostMapping("/enroll")
    @ResponseStatus(HttpStatus.CREATED)
    public DeviceService.EnrolledResponse enroll(@Valid @RequestBody DeviceService.EnrollRequest req,
                                                 HttpServletRequest request) {
        DeviceEnrollment e = service.consumeEnrollment(req.token());
        return TenantContext.asTenant(e.getTenantId(), null,
                () -> service.registerDevice(e, req.name(), request.getHeader("User-Agent")));
    }

    @Operation(summary = "Définir l'appareil de référence et sa position", security = @SecurityRequirement(name = "bearer"))
    @PreAuthorize("hasAuthority('PERM_device:manage')")
    @PutMapping("/{id}/reference")
    public DeviceService.DeviceResponse setReference(@PathVariable UUID id,
                                                     @Valid @RequestBody DeviceService.ReferenceLocationRequest req) {
        return service.setReference(id, req);
    }

    @Operation(summary = "Bloquer un appareil", security = @SecurityRequirement(name = "bearer"))
    @PreAuthorize("hasAuthority('PERM_device:manage')")
    @PostMapping("/{id}/block")
    public DeviceService.DeviceResponse block(@PathVariable UUID id) {
        return service.setApproved(id, false);
    }

    @Operation(summary = "Débloquer un appareil", security = @SecurityRequirement(name = "bearer"))
    @PreAuthorize("hasAuthority('PERM_device:manage')")
    @PostMapping("/{id}/approve")
    public DeviceService.DeviceResponse approve(@PathVariable UUID id) {
        return service.setApproved(id, true);
    }
}
