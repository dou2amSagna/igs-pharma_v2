package com.igspharma.catalog.domain;

import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.catalog.domain.CatalogEnums.ProductStatus;
import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Article de la pharmacie. Prix en unités de la devise (XOF : entiers).
 * <ul>
 *   <li>purchasePriceBox : prix d'achat en gros (par boîte)</li>
 *   <li>salePriceBox : prix de vente en gros (par boîte)</li>
 *   <li>retailPrice : prix de vente au détail (CH, par unité : plaquette, comprimé…)</li>
 * </ul>
 */
@Getter
@Setter
@Entity
@Table(name = "products")
public class Product extends TenantAuditedEntity {
    private UUID globalProductId;
    private String internalCode;
    @Column(nullable = false)
    private String name;
    private String dci;
    private String dosage;
    private String form;
    private String packaging;
    private String laboratory;
    private UUID categoryId;
    private UUID shelfId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DrugSchedule drugSchedule = DrugSchedule.NONE;
    private String rubric;
    @Column(nullable = false)
    private boolean socialList;
    @Column(nullable = false)
    private boolean rxRequired;
    @Column(nullable = false)
    private BigDecimal vatRate = BigDecimal.ZERO;
    @Column(nullable = false)
    private long purchasePriceBox;
    @Column(nullable = false)
    private long salePriceBox;
    @Column(nullable = false)
    private boolean retailEnabled;
    @Column(nullable = false)
    private int unitsPerBox = 1;
    private String retailUnitLabel;
    private Long retailPrice;
    @Column(nullable = false)
    private int reorderMin;
    @Column(nullable = false)
    private int reorderMax;
    @Column(nullable = false)
    private boolean trackStock = true;
    /** Produit suivi : le titulaire est prévenu à chaque vente (par défaut au-delà de 5 000 F la boîte). */
    @Column(nullable = false)
    private boolean watched;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ProductStatus status = ProductStatus.ACTIVE;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> attributes = new HashMap<>();
    @Column(nullable = false)
    private short completeness;
    private UUID imageMediaId;
    /** Article conservé lorsque celui-ci a été fusionné (doublon). */
    private UUID mergedIntoId;
    private java.time.Instant mergedAt;
    /** Famille de produit (liste PRODUCT_FAMILY). */
    private String productFamily;
    /** Identifiant d'origine (reprise IGS v1 : « v1:<articleID> »). */
    private String legacyRef;
    /** Conditionnement à vérifier (reprise) : invendable tant que la fiche n'a pas été revue et enregistrée. */
    @Column(nullable = false)
    private boolean unitSetupRequired;
    private String unitSetupNote;

    /** Coût d'une unité de détail (pour valoriser les unités ouvertes). */
    public long unitCost() {
        return unitsPerBox <= 1 ? purchasePriceBox : Math.round((double) purchasePriceBox / unitsPerBox);
    }

    /** Nombre d'unités de base d'une boîte (1 si la vente au détail n'est pas activée). */
    public int effectiveUnitsPerBox() {
        return retailEnabled ? Math.max(1, unitsPerBox) : 1;
    }
}
