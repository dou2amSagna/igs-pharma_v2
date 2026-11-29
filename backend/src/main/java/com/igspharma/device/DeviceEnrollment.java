package com.igspharma.device;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** Jeton à usage unique encodé dans le QR d'enregistrement d'un appareil. */
@Getter
@Setter
@Entity
@Table(name = "device_enrollments")
public class DeviceEnrollment {
    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID tenantId;
    @Column(nullable = false, unique = true)
    private String tokenHash;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Device.Kind kind = Device.Kind.MOBILE;
    @Column(nullable = false)
    private Instant expiresAt;
    private Instant usedAt;
    private UUID deviceId;
    private String createdBy;
    @Column(nullable = false)
    private Instant createdAt;
}
