package com.igspharma.hr.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Réglages RH de la pharmacie. */
@Getter
@Setter
@Entity
@Table(name = "hr_settings")
public class HrSettings extends TenantScoped {

    /** Besoin du planning : jour (1-7), créneau, poste, effectif dont pharmaciens, garde. */
    public record Need(int day, String start, String end, String post, int count, int pharmacists, boolean guard) {
    }

    @Id
    private UUID id;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<Need> planningNeeds = new ArrayList<>();
    /** Heures d'ouverture : jour (1-7) -> ["08:00","21:00"]. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, List<String>> openingHours = new LinkedHashMap<>();
    @Column(nullable = false)
    private boolean notifyEmail = true;
    @Column(nullable = false)
    private boolean notifyWhatsapp = true;
    @Column(nullable = false)
    private int leaveAlertThreshold = 30;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> payrollParams = new LinkedHashMap<>();
    @Column(nullable = false)
    private Instant updatedAt = Instant.now();
}
