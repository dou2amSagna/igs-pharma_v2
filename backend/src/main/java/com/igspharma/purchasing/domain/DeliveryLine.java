package com.igspharma.purchasing.domain;

import com.igspharma.common.persistence.TenantScoped;
import com.igspharma.purchasing.domain.PurchasingEnums.MatchMethod;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "delivery_lines")
public class DeliveryLine extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID deliveryId;
    @Column(nullable = false)
    private int lineNo;
    private UUID productId;
    private String rawCode;
    private String rawLabel;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private MatchMethod matchMethod = MatchMethod.NONE;
    @Column(nullable = false)
    private int quantity;
    @Column(nullable = false)
    private int freeQuantity;
    private String lotNumber;
    private LocalDate expiryDate;
    @Column(nullable = false)
    private long unitPrice;
    @Column(nullable = false)
    private BigDecimal vatRate = BigDecimal.ZERO;
    private Integer orderedQty;
    private UUID orderLineId;
    @Column(nullable = false)
    private boolean forRetail;
    private Long retailPrice;
    /** Détail (CH) réglé depuis la ligne : unités dans la boîte et nom de l'unité, reportés sur une fiche sans détail. */
    private Integer unitsPerBox;
    private String retailUnitLabel;
    /** Prix public saisi sur la ligne : prix de vente de la fiche, mis à jour à l'entrée en stock. */
    private Long salePrice;
    /** Ligne facturée mais non livrée : hors stock, comptée dans la facture (avoir à réclamer). */
    @Column(nullable = false)
    private boolean notDelivered;
    @Column(nullable = false)
    private boolean ignored;
    private UUID batchId;
    /** Ligne enregistrée sans péremption valide : pas encore entrée en stock, à compléter. */
    @Column(nullable = false)
    private boolean awaitingCompletion;
}
