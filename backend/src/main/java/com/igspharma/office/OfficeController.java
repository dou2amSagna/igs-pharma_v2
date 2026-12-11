package com.igspharma.office;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.media.MediaService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Tag(name = "Bureau", description = "Produits demandés, registre du courrier, numéros des documents utiles")
@SecurityRequirement(name = "bearer")
public class OfficeController {

    private final OfficeService service;
    private final MediaService media;

    @Operation(summary = "Produits demandés (rupture constatée à la caisse)")
    @GetMapping("/product-requests")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_purchase:manage','PERM_stock:read')")
    public List<OfficeService.RequestRow> requests(@RequestParam(defaultValue = "OPEN") String status) {
        return service.requests(status);
    }

    @Operation(summary = "« + Demandé » : note une demande de produit épuisé ou absent")
    @PostMapping("/product-requests")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_purchase:manage')")
    public OfficeService.RequestRow createRequest(@Valid @RequestBody OfficeService.RequestCreate req) {
        return service.createRequest(req);
    }

    @PutMapping("/product-requests/{id}")
    @PreAuthorize("hasAnyAuthority('PERM_purchase:manage','PERM_stock:adjust')")
    public OfficeService.RequestRow updateRequest(@PathVariable UUID id, @Valid @RequestBody OfficeService.RequestUpdate req) {
        return service.updateRequest(id, req);
    }

    @Operation(summary = "Scan d'un courrier (PDF ou photo) : renvoie l'identifiant du média à joindre à la fiche")
    @PostMapping(value = "/mail-register/scans", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyAuthority('PERM_settings:write','PERM_hr:manage','PERM_finance:write')")
    public MediaService.MediaInfo scan(@RequestPart("file") MultipartFile file) {
        if (!MediaService.DOCUMENT_TYPES.contains(file.getContentType())) {
            throw new ApiException(ErrorCode.BAD_FILE, "PDF ou image attendu");
        }
        return media.store(file, "MAIL", null, false);
    }

    @Operation(summary = "Registre du courrier (arrivée IN / départ OUT)")
    @GetMapping("/mail-register")
    @PreAuthorize("hasAnyAuthority('PERM_settings:write','PERM_hr:manage','PERM_finance:write')")
    public List<OfficeService.MailRow> mails(@RequestParam(required = false) String direction,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.mails(direction, from, to);
    }

    @PostMapping("/mail-register")
    @PreAuthorize("hasAnyAuthority('PERM_settings:write','PERM_hr:manage','PERM_finance:write')")
    public OfficeService.MailRow createMail(@Valid @RequestBody OfficeService.MailRequest req) {
        return service.createMail(req);
    }

    @PutMapping("/mail-register/{id}")
    @PreAuthorize("hasAnyAuthority('PERM_settings:write','PERM_hr:manage','PERM_finance:write')")
    public OfficeService.MailRow updateMail(@PathVariable UUID id, @Valid @RequestBody OfficeService.MailRequest req) {
        return service.updateMail(id, req);
    }

    @DeleteMapping("/mail-register/{id}")
    @PreAuthorize("hasAnyAuthority('PERM_settings:write','PERM_hr:manage')")
    public Map<String, Object> deleteMail(@PathVariable UUID id) {
        service.deleteMail(id);
        return Map.of("ok", true);
    }

    @Operation(summary = "Réserve des numéros (facturier numéroté des documents utiles) : jamais deux fois le même")
    @PostMapping("/documents/numbers")
    @PreAuthorize("hasAnyAuthority('PERM_pos:sell','PERM_finance:read','PERM_settings:write')")
    public Map<String, Object> numbers(@Valid @RequestBody OfficeService.NumbersRequest req) {
        return service.reserveNumbers(req);
    }
}
