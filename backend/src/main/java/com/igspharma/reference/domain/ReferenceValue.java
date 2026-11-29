package com.igspharma.reference.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.util.UUID;

/** Valeur d'une liste de référence globale (formes, unités de détail, motifs d'ajustement…). */
@Getter
@Setter
@Entity
@Table(name = "reference_values")
public class ReferenceValue {
    @Id
    @GeneratedValue
    @UuidGenerator
    private UUID id;
    @Column(nullable = false)
    private String listType;
    @Column(nullable = false)
    private String code;
    @Column(nullable = false)
    private String label;
    @Column(nullable = false)
    private int sortOrder;
    @Column(nullable = false)
    private boolean active = true;
}
