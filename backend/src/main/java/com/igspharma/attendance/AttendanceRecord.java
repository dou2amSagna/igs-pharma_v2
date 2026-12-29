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

/**
 * Pointage (arrivée ou départ) : QR tournant de la caisse principale (ou son code à 6 chiffres) ou position du
 * téléphone seule, toujours à moins du rayon autorisé (300 m au plus) du poste de pointage ou de la pharmacie.
 */
@Getter
@Setter
@Entity
@Table(name = "attendance_records")
public class AttendanceRecord extends TenantScoped {

    public enum Kind { IN, OUT }

    public enum LocationStatus { IN_ZONE, OUT_OF_ZONE, NO_POSITION, NO_REFERENCE }

    /** Moyen de pointage : QR scanné, code à 6 chiffres tapé, ou position du téléphone seule. */
    public enum Method { QR, CODE, GPS }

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
    @Enumerated(EnumType.STRING)
    private Method method;
    @Column(nullable = false)
    private boolean qrVerified;
    private String note;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
