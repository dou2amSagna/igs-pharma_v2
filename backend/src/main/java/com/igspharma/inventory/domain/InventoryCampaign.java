package com.igspharma.inventory.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

/** Campagne d'inventaire (comptage possible à plusieurs, simultanément, sur mobile). */
@Getter
@Setter
@Entity
@Table(name = "inventory_campaigns")
public class InventoryCampaign extends TenantAuditedEntity {

    public enum Location { SALES_FLOOR, STOREROOM, ALL }

    /** FULL : les lots non comptés sont considérés à zéro ; PARTIAL : seuls les articles comptés sont ajustés. */
    public enum Scope { FULL, PARTIAL }

    public enum Status { PLANNED, IN_PROGRESS, CLOSED, CANCELLED }

    @Column(nullable = false)
    private String name;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Location location;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Scope scope = Scope.PARTIAL;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PLANNED;
    private LocalDate plannedFor;
    private Instant startedAt;
    private Instant closedAt;
    private String closedBy;
    /** Dernière reprise d'un inventaire validé : les comptages faits après cette heure sont ceux de la reprise. */
    private Instant reopenedAt;
    private String reopenedBy;
    private int reopenCount;
    /** Validation de la dernière reprise (closedAt garde la première validation). */
    private Instant completedAt;
    private String completedBy;
    private String notes;
    /** STOCK, DISPENSATION (médicaments délivrés sur la période) ou OPENING (stock de départ). */
    @Column(nullable = false)
    private String kind = "STOCK";
    /** Rayons du périmètre, séparés par « | » (vide : tous les rayons). */
    private String zones;
    /** Avec des rayons choisis : inclure aussi les articles sans rayon. */
    @Column(nullable = false)
    private boolean includeNoZone;
    private LocalDate periodFrom;
    private LocalDate periodTo;
    /** Péremption proposée aux compteurs quand le lot n'a pas de date connue (ajustable à chaque comptage). */
    private LocalDate defaultExpiry;
    /** Chiffres du rapport, figés à la validation (comptages, valeurs, péremptions, marge) : voir InventoryReportService. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> report;
    /** Chiffres de l'ancien logiciel (inventaire de démarrage sans inventaire global précédent). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> legacyFigures;
    /** Référence dans l'ancien logiciel : inventaire repris (PillTrack, Meditect, IGS v1), écrite par la reprise seulement. */
    @Column(updatable = false, insertable = false)
    private String legacyRef;
}
