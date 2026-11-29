package com.igspharma.attendance;

import com.igspharma.common.persistence.TenantScoped;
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

/** Pointage (arrivée ou départ) : contrôlé par le QR tournant de la caisse principale et par le GPS. */
@Getter
@Setter
@Entity
@Table(name = "attendance_records")
public class AttendanceRecord extends TenantScoped {

    public enum Kind { IN, OUT }

    public enum LocationStatus { IN_ZONE, OUT_OF_ZONE, NO_POSITION, NO_REFERENCE }

    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID userId;
    @Column(nullable = false)
    private String userName;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind;
    @Column(nullable = false)
    private Instant recordedAt;
    private UUID clientUuid;
    private UUID deviceId;
    private String channel;
    private Double latitude;
    private Double longitude;
    @Column(name = "accuracy_m")
    private Double accuracyM;
    @Column(name = "distance_m")
    private Integer distanceM;
    @Column(name = "radius_m", nullable = false)
    private int radiusM;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private LocationStatus locationStatus;
    @Column(nullable = false)
    private boolean qrVerified;
    private String note;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
