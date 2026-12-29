package com.igspharma.hr.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Dossier du personnel (avec ou sans compte utilisateur). */
@Getter
@Setter
@Entity
@Table(name = "employees")
public class Employee extends TenantScoped {

    public enum Status { ACTIVE, EXITED, DELETED }

    /** Pièce du dossier (contrat signé, diplôme, CNI…). */
    public record Document(String name, String url, String addedAt, String addedBy) {
    }

    /** Prime ou indemnité fixe : libellé, montant, imposable. */
    public record Allowance(String label, long amount, boolean taxable) {
    }

    @Id
    private UUID id;
    private String matricule;
    @Column(nullable = false)
    private String firstName = "";
    @Column(nullable = false)
    private String lastName = "";
    private String gender;
    private LocalDate birthDate;
    private String birthPlace;
    private String nationality;
    private String idNumber;
    private String phone;
    private String email;
    private String address;
    private String emergencyContact;
    private String position;
    private String department;
    private String category;
    private String empCategory;
    private String qualification;
    private String ordreNo;
    @Column(nullable = false)
    private boolean isPharmacist;
    private LocalDate hireDate;
    private LocalDate trialEnd;
    @Column(nullable = false)
    private String contractType = "CDI";
    private LocalDate contractEnd;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;
    private LocalDate exitDate;
    private String exitReason;
    @Column(nullable = false)
    private long baseSalary;
    @Column(nullable = false)
    private long sursalaire;
    @Column(nullable = false)
    private long transportAllowance;
    @Column(nullable = false)
    private long housingAllowance;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<Allowance> otherAllowances = new ArrayList<>();
    @Column(nullable = false)
    private long minCategorySalary;
    private String maritalStatus;
    @Column(nullable = false)
    private int children;
    @Column(nullable = false)
    private boolean spouseWorks;
    @Column(nullable = false)
    private BigDecimal parts = BigDecimal.ZERO;
    @Column(nullable = false)
    private boolean isCadre;
    @Column(name = "is_foreign", nullable = false)
    private boolean foreign;
    @Column(nullable = false)
    private boolean ipmMember = true;
    private String ipresNo;
    private String cssNo;
    private String paymentMethod;
    private String paymentAccount;
    @Column(nullable = false)
    private long savingsMonthly;
    @Column(nullable = false)
    private BigDecimal workHoursWeek = BigDecimal.valueOf(40);
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<String> planningPosts = new ArrayList<>(List.of("Officine"));
    /** Semaine type : jour (1 = lundi … 7 = dimanche) -> créneaux [["08:00","14:00"], …]. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, List<List<String>>> weekTemplate = new LinkedHashMap<>();
    /** Disponibilités : off (jours de repos souhaités), prefer, avoid, impossible (dates), note. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> availability = new LinkedHashMap<>();
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<Document> documents = new ArrayList<>();
    @Column(nullable = false)
    private BigDecimal leaveDaysTaken0 = BigDecimal.ZERO;
    private UUID userId;
    @Column(nullable = false)
    private boolean notifyEmail = true;
    @Column(nullable = false)
    private boolean notifyWhatsapp = true;
    private String notes;
    /** Fiche créée d'office avec le compte (ou par la reprise des comptes) : le titulaire doit la compléter. */
    @Column(nullable = false)
    private boolean toComplete;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    public String fullName() {
        return (firstName + " " + lastName).trim();
    }
}
