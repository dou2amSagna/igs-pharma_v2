package com.igspharma.customfield;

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

import java.util.ArrayList;
import java.util.List;

/** Champ personnalisé défini par la pharmacie ; la valeur est stockée dans {@code attributes[code]}. */
@Getter
@Setter
@Entity
@Table(name = "custom_field_definitions")
public class CustomFieldDefinition extends TenantAuditedEntity {

    public enum EntityType { PRODUCT }

    public enum FieldType { TEXT, NUMBER, DATE, BOOLEAN, LIST }

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private EntityType entityType = EntityType.PRODUCT;
    @Column(nullable = false, updatable = false)
    private String code;
    @Column(nullable = false)
    private String label;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private FieldType fieldType;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<String> options = new ArrayList<>();
    @Column(nullable = false)
    private boolean required;
    @Column(nullable = false)
    private boolean searchable;
    @Column(nullable = false)
    private boolean showInList;
    @Column(nullable = false)
    private int sortOrder;
    @Column(nullable = false)
    private boolean active = true;
}
