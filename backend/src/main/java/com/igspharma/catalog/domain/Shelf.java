package com.igspharma.catalog.domain;

import com.igspharma.catalog.domain.CatalogEnums.Location;
import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Rayon (en salle de vente ou en magasin). */
@Getter
@Setter
@Entity
@Table(name = "shelves")
public class Shelf extends TenantAuditedEntity {
    @Column(nullable = false)
    private String code;
    @Column(nullable = false)
    private String name;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Location location = Location.SALES_FLOOR;
    @Column(nullable = false)
    private boolean active = true;
    /** Meuble : RAYON, VITRINE, COMPTOIR (derrière le comptoir), FRIGO, RESERVE, COFFRE (armoire fermée). */
    @Column(nullable = false)
    private String kind = "RAYON";
    /** Couleur de la colonne et de l'étiquette (#RRGGBB). */
    private String color;
    /** Ordre d'affichage (classement par rayon, listes de comptage). */
    private Integer sortOrder;
}
