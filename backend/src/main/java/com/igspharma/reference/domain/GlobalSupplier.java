package com.igspharma.reference.domain;

import com.igspharma.common.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Fournisseur local (grossiste répartiteur) avec le lien vers son extranet. */
@Getter
@Setter
@Entity
@Table(name = "global_suppliers")
public class GlobalSupplier extends AuditedEntity {
    @Column(nullable = false, unique = true)
    private String code;
    @Column(nullable = false)
    private String name;
    private String extranetUrl;
    private String phone;
    private String email;
    @Column(nullable = false)
    private boolean active = true;
}
