package com.igspharma.reference.domain;

import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.common.persistence.AuditedEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.BatchSize;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Fiche du catalogue de référence (commun à toutes les pharmacies). */
@Getter
@Setter
@Entity
@Table(name = "global_products")
public class GlobalProduct extends AuditedEntity {

    public enum Status { ACTIVE, WITHDRAWN }

    @Column(nullable = false)
    private String designation;
    private String dci;
    private String dosage;
    private String form;
    private String packaging;
    @Column(nullable = false)
    private int unitsPerBox = 1;
    private String retailUnitLabel;
    private String laboratory;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DrugSchedule drugSchedule = DrugSchedule.NONE;
    private String rubric;
    private String therapeuticClass;
    private UUID categoryId;
    private Long publicPriceBox;
    private Long publicPriceRetail;
    /** Prix d'achat indicatif (prix de cession grossiste), repris de la v1. */
    private Long purchasePriceBox;
    /** Famille de produit (liste PRODUCT_FAMILY). */
    private String productFamily;
    @Column(nullable = false)
    private boolean vatApplicable;
    @Column(nullable = false)
    private boolean socialList;
    @Column(nullable = false)
    private boolean rxRequired;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;
    private UUID imageMediaId;

    @BatchSize(size = 200)
    @OneToMany(mappedBy = "globalProduct", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    private List<GlobalProductCode> codes = new ArrayList<>();

    public void addCode(GlobalProductCode code) {
        code.setGlobalProduct(this);
        codes.add(code);
    }
}
