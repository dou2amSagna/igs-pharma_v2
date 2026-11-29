package com.igspharma.media;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** Fichier stocké (logo, photo d'article, avatar, pièce jointe). tenant_id NULL = média global. */
@Getter
@Setter
@Entity
@Table(name = "media")
public class Media {
    @Id
    private UUID id;
    private UUID tenantId;
    private String ownerType;
    private String ownerId;
    @Column(nullable = false)
    private String objectKey;
    @Column(nullable = false)
    private String contentType;
    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;
    private String originalName;
    @Column(nullable = false)
    private Instant createdAt;
    private String createdBy;
}
