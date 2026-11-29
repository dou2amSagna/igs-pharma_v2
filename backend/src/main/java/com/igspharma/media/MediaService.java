package com.igspharma.media;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class MediaService {

    /** SVG volontairement exclu (risque de script embarqué). */
    public static final Set<String> IMAGE_TYPES = Set.of("image/png", "image/jpeg", "image/webp");
    public static final Set<String> DOCUMENT_TYPES = Set.of("application/pdf", "image/png", "image/jpeg", "image/webp");
    private static final long MAX_IMAGE = 4L * 1024 * 1024;

    public record MediaInfo(UUID id, String contentType, long sizeBytes, String originalName, String url) {
        static MediaInfo of(Media m) {
            return new MediaInfo(m.getId(), m.getContentType(), m.getSizeBytes(), m.getOriginalName(),
                    "/api/v1/media/" + m.getId() + "/content");
        }
    }

    public record MediaContent(Media media, InputStream stream) {
    }

    private final MediaRepository repository;
    private final StorageService storage;

    /** Enregistre une image pour la pharmacie courante (ou globale si {@code global}). */
    @Transactional
    public MediaInfo storeImage(MultipartFile file, String ownerType, String ownerId, boolean global) {
        if (file == null || file.isEmpty() || !IMAGE_TYPES.contains(file.getContentType())) {
            throw new ApiException(ErrorCode.BAD_FILE, "Image attendue (PNG, JPEG ou WEBP)");
        }
        if (file.getSize() > MAX_IMAGE) {
            throw new ApiException(ErrorCode.BAD_FILE, "Image trop volumineuse (4 Mo maximum)");
        }
        return store(file, ownerType, ownerId, global);
    }

    @Transactional
    public MediaInfo store(MultipartFile file, String ownerType, String ownerId, boolean global) {
        UUID tenantId = global ? null : TenantContext.requireTenantId();
        UUID id = UUID.randomUUID();
        String key = (tenantId == null ? "global" : tenantId.toString()) + "/" + ownerType.toLowerCase() + "/" + id;
        try (InputStream in = file.getInputStream()) {
            storage.put(key, in, file.getSize(), file.getContentType());
        } catch (IOException e) {
            throw new ApiException(ErrorCode.BAD_FILE);
        }
        Media m = new Media();
        m.setId(id);
        m.setTenantId(tenantId);
        m.setOwnerType(ownerType);
        m.setOwnerId(ownerId);
        m.setObjectKey(key);
        m.setContentType(file.getContentType());
        m.setSizeBytes(file.getSize());
        m.setOriginalName(file.getOriginalFilename());
        m.setCreatedAt(Instant.now());
        m.setCreatedBy(TenantContext.actorName());
        repository.save(m);
        return MediaInfo.of(m);
    }

    /** Lecture : la RLS limite aux médias globaux et à ceux de la pharmacie courante. */
    @Transactional(readOnly = true)
    public MediaContent open(UUID id) {
        Media m = repository.findById(id).orElseThrow(() -> ApiException.notFound("Média"));
        return new MediaContent(m, storage.get(m.getObjectKey()));
    }
}
