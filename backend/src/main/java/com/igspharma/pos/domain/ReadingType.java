package com.igspharma.pos.domain;

import com.igspharma.common.persistence.TenantAuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/** Type de relevé (température, humidité, compteur…) avec plage autorisée. */
@Getter
@Setter
@Entity
@Table(name = "reading_types")
public class ReadingType extends TenantAuditedEntity {
    @Column(nullable = false)
    private String code;
    @Column(nullable = false)
    private String label;
    @Column(nullable = false)
    private String unit;
    private BigDecimal minValue;
    private BigDecimal maxValue;
    @Column(name = "required_at_close", nullable = false)
    private boolean requiredAtClose;
    @Column(nullable = false)
    private boolean active = true;
    @Column(nullable = false)
    private int sortOrder;

    public boolean isOutOfRange(BigDecimal value) {
        return (minValue != null && value.compareTo(minValue) < 0) || (maxValue != null && value.compareTo(maxValue) > 0);
    }
}
