package com.igspharma.regulatory.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** Prescripteur (médecin, sage-femme, chirurgien-dentiste…) de l'annuaire de la pharmacie. */
@Getter
@Setter
@Entity
@Table(name = "prescribers")
public class Prescriber extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private String name;
    private String specialty;
    private String orderNumber;
    private String phone;
    private String facility;
    @Column(nullable = false)
    private boolean active = true;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    @Column(updatable = false)
    private String createdBy;
}
