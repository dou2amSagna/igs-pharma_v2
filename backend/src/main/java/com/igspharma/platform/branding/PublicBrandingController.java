package com.igspharma.platform.branding;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.media.MediaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Logo, signature et cachet de la pharmacie, lisibles sans connexion par leur identifiant (impossible à deviner) : les
 * documents imprimés, les PDF du poste et la page de connexion les chargent comme une image ordinaire. Seuls les médias
 * déclarés dans l'identité visuelle d'une pharmacie sont servis.
 */
@Tag(name = "Identité visuelle (public)")
@RestController
@RequestMapping("/api/v1/public/branding")
@RequiredArgsConstructor
public class PublicBrandingController {

    private final JdbcTemplate jdbc;
    private final MediaService media;

    @Operation(summary = "Image de l'identité visuelle d'une pharmacie (logo, signature, cachet)")
    @GetMapping("/{mediaId}")
    public ResponseEntity<InputStreamResource> image(@PathVariable UUID mediaId) {
        List<UUID> owner = TenantContext.asPlatform(() -> jdbc.queryForList("""
                select tenant_id from tenant_branding
                where ? in (logo_media_id, logo_mono_media_id, signature_media_id, stamp_media_id)
                """, UUID.class, mediaId));
        if (owner.isEmpty()) {
            throw ApiException.notFound("Image");
        }
        MediaService.MediaContent c = TenantContext.call(TenantContext.system(owner.get(0), null), () -> media.open(mediaId));
        String type = c.media().getContentType();
        if (type == null || !type.startsWith("image/") || type.contains("svg")) {
            type = MediaType.APPLICATION_OCTET_STREAM_VALUE;
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(type))
                .contentLength(c.media().getSizeBytes())
                .cacheControl(CacheControl.maxAge(Duration.ofHours(6)).cachePublic())
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .header("X-Content-Type-Options", "nosniff")
                .body(new InputStreamResource(c.stream()));
    }
}
