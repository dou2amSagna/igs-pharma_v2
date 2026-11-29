package com.igspharma.inventory.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;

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
    private String notes;
}
