package com.igspharma.pos.domain;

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

/** Comptoir de l'officine : un panier préparé par le pharmacien y attend l'encaissement. */
@Getter
@Setter
@Entity
@Table(name = "counters")
public class Counter extends TenantScoped {

    public enum Status { AVAILABLE, OCCUPIED, ON_HOLD, BILLING }

    @Id
    private UUID id;
    @Column(nullable = false)
    private String number;
    private String area;
    @Column(nullable = false)
    private int capacity = 1;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.AVAILABLE;
    private UUID currentSaleId;
    private String notes;
    @Column(nullable = false)
    private boolean active = true;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
}
