package com.igspharma.catalog.domain;

import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.util.UUID;

/** Code-barres d'un article (plusieurs codes par article : EAN, CIP, codes grossistes…). */
@Getter
@Setter
@Entity
@Table(name = "product_barcodes")
public class ProductBarcode extends TenantScoped {
    @Id
    @GeneratedValue
    @UuidGenerator
    private UUID id;
    @Column(nullable = false)
    private UUID productId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CodeType codeType = CodeType.EAN;
    @Column(nullable = false)
    private String code;
}
