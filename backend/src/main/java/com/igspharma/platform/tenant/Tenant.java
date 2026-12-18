package com.igspharma.platform.tenant;

import com.igspharma.common.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
@Entity
@Table(name = "tenants")
public class Tenant extends AuditedEntity {

    public enum Status { TRIAL, ACTIVE, INACTIVE, TERMINATED }

    @Column(nullable = false, unique = true)
    private String code;
    @Column(nullable = false)
    private String name;
    private String legalName;
    private String arreteNumber;
    private LocalDate authorizationDate;
    private String dpmNumber;
    private String ninea;
    private String rcNumber;
    private String address;
    private String city;
    private String region;
    @Column(nullable = false)
    private String country = "SN";
    private String phone;
    private String phone2;
    private String email;
    private String website;
    private Double latitude;
    private Double longitude;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.TRIAL;
    private String statusReason;

    @Column(nullable = false)
    private String defaultLanguage = "fr";
    @Column(nullable = false)
    private boolean allowUserLanguage = true;
    @Column(nullable = false)
    private String currencyCode = "XOF";
    @Column(nullable = false)
    private String timezone = "Africa/Dakar";

    private String subscriptionPlan;
    private LocalDate subscriptionStart;
    private LocalDate subscriptionEnd;
    private Long subscriptionAmount;
    private String subscriptionNotes;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<String> modules = new ArrayList<>();

    private Integer maxUsers;
    private Integer maxDevices;
    @Column(name = "attendance_radius_m", nullable = false)
    private int attendanceRadiusM = 200;
    @Column(name = "offline_max_hours", nullable = false)
    private int offlineMaxHours = 72;
    @Column(nullable = false)
    private int expiryWarningDays = 90;
    @Column(nullable = false)
    private int expiryRiskDays = 60;
    @Column(nullable = false)
    private int orderCoverDays = 15;
    @Column(nullable = false)
    private int orderHistoryDays = 30;
    @Column(nullable = false)
    private int dutyAlertDays = 2;
    /** Produit dormant : en stock et non vendu depuis ce nombre de mois. */
    @Column(nullable = false)
    private int dormantMonths = 6;
    /** BL reçu avec une péremption à moins de ce nombre de mois : produit à retourner au fournisseur. */
    @Column(nullable = false)
    private int returnExpiryMonths = 6;

    public boolean isOperational() {
        return status == Status.ACTIVE || status == Status.TRIAL;
    }

    public boolean isSubscriptionExpired(LocalDate today) {
        return subscriptionEnd != null && subscriptionEnd.isBefore(today);
    }
}
