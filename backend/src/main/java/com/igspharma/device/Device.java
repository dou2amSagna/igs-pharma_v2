package com.igspharma.device;

import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Appareil d'une pharmacie. L'appareil de référence (caisse principale) porte la position GPS. */
@Getter
@Setter
@Entity
@Table(name = "devices")
public class Device extends TenantAuditedEntity {

    public enum Kind { POS, MOBILE, OTHER }

    @Column(nullable = false)
    private String name;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind;
    @Column(nullable = false)
    private boolean reference;
    private Double latitude;
    private Double longitude;
    @Column(nullable = false)
    private boolean approved = true;
    private String userAgent;
    private Instant lastSeenAt;
}
