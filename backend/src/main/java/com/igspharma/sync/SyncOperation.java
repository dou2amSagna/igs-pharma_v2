package com.igspharma.sync;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Opération réalisée hors ligne par un poste et envoyée au retour de la connexion. */
@Getter
@Setter
@Entity
@Table(name = "sync_operations")
public class SyncOperation extends TenantScoped {

    /**
     * CASH_SESSION_OPEN / CASH_SESSION_CLOSE : caisse ouverte ou clôturée pendant une coupure (V59).
     * PURCHASE_ENTRY : BL saisi ou chargé pendant une coupure ; AVOIR_CREATE / AVOIR_MONEY / AVOIR_ACTION : avoirs
     * clients faits pendant une coupure (V70).
     */
    public enum Type { SALE, INVENTORY_COUNTS, CASH_SESSION_OPEN, CASH_SESSION_CLOSE, PURCHASE_ENTRY, AVOIR_CREATE,
        AVOIR_MONEY, AVOIR_ACTION }

    public enum Status { APPLIED, CONFLICT, REJECTED, DISCARDED }

    @Id
    private UUID id;
    @Column(nullable = false, updatable = false)
    private UUID clientUuid;
    @Enumerated(EnumType.STRING)
    @Column(name = "op_type", nullable = false, updatable = false)
    private Type type;
    private UUID deviceId;
    @Column(nullable = false)
    private UUID userId;
    @Column(nullable = false)
    private String userName;
    private String offlineNumber;
    private Instant offlineAt;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> payload = new HashMap<>();
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;
    private String errorCode;
    private String errorMessage;
    private UUID resultId;
    private String resultNumber;
    @Column(nullable = false)
    private int attempts = 1;
    @Column(nullable = false, updatable = false)
    private Instant receivedAt = Instant.now();
    @Column(nullable = false)
    private Instant updatedAt = Instant.now();
    private Instant resolvedAt;
    private String resolvedBy;
    private String resolutionNote;
}
