package com.igspharma.iam;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Droit élémentaire {@code module:action} (catalogue géré par la plateforme). */
@Getter
@Setter
@Entity
@Table(name = "permissions")
public class Permission {
    @Id
    private String code;
    @Column(nullable = false)
    private String module;
    @Column(nullable = false)
    private String description;
    @Column(nullable = false)
    private boolean mobileAllowed;
    @Column(nullable = false)
    private int sortOrder;
}
