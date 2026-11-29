package com.igspharma.iam;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.HashSet;
import java.util.Set;

/** Modèle de profil défini dans la console, copié dans chaque pharmacie à sa création. */
@Getter
@Setter
@Entity
@Table(name = "role_templates")
public class RoleTemplate {
    @Id
    private String code;
    @Column(nullable = false)
    private String name;
    private String description;
    @Column(nullable = false)
    private int sortOrder;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "role_template_permissions", joinColumns = @JoinColumn(name = "template_code"))
    @Column(name = "permission_code")
    private Set<String> permissions = new HashSet<>();
}
