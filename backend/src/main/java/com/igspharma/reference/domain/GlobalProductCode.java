package com.igspharma.reference.domain;

import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.util.UUID;

/** Code d'une fiche de référence : EAN, CIP, code propre à un fournisseur, code interne. */
@Getter
@Setter
@Entity
@Table(name = "global_product_codes")
public class GlobalProductCode {
    @Id
    @GeneratedValue
    @UuidGenerator
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "global_product_id")
    private GlobalProduct globalProduct;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CodeType codeType;
    @Column(nullable = false)
    private String code;
    private UUID supplierId;

    public static GlobalProductCode of(CodeType type, String code, UUID supplierId) {
        GlobalProductCode c = new GlobalProductCode();
        c.setCodeType(type);
        c.setCode(code.trim());
        c.setSupplierId(supplierId);
        return c;
    }
}
