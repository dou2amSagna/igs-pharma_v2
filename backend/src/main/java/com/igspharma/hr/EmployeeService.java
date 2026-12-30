package com.igspharma.hr;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.hr.domain.Employee;
import com.igspharma.hr.domain.EmployeeRepository;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Dossiers du personnel : identité, poste, contrat, rémunération, planning (postes, semaine type, disponibilités),
 * pièces, compte utilisateur lié, préférences de notification. Les champs de rémunération ne sont lus et modifiés
 * qu'avec le droit RH ; une fiche n'est jamais effacée (sortie ou suppression marquée).
 */
@Service
@RequiredArgsConstructor
public class EmployeeService {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    public static final List<String> CONTRACTS = List.of("CDI", "CDD", "Stage", "Journalier / temporaire", "Contrat de prestation");

    /** Données modifiables d'un salarié (null : champ inchangé lors d'une mise à jour). */
    public record EmployeeData(
            @Size(max = 30) String matricule, @Size(max = 80) String firstName, @Size(max = 80) String lastName,
            @Size(max = 10) String gender, LocalDate birthDate, @Size(max = 100) String birthPlace,
            @Size(max = 60) String nationality, @Size(max = 40) String idNumber, @Size(max = 40) String phone,
            @Email @Size(max = 160) String email, @Size(max = 300) String address, @Size(max = 200) String emergencyContact,
            @Size(max = 100) String position, @Size(max = 100) String department, @Size(max = 60) String category,
            @Size(max = 30) String empCategory, @Size(max = 150) String qualification, @Size(max = 40) String ordreNo,
            Boolean isPharmacist, LocalDate hireDate, LocalDate trialEnd, @Size(max = 40) String contractType,
            LocalDate contractEnd, @Min(0) Long baseSalary, @Min(0) Long sursalaire, @Min(0) Long transportAllowance,
            @Min(0) Long housingAllowance, List<Employee.Allowance> otherAllowances, @Min(0) Long minCategorySalary,
            @Size(max = 30) String maritalStatus, @Min(0) Integer children, Boolean spouseWorks, BigDecimal parts,
            Boolean isCadre, Boolean foreign, Boolean ipmMember, @Size(max = 40) String ipresNo, @Size(max = 40) String cssNo,
            @Size(max = 30) String paymentMethod, @Size(max = 100) String paymentAccount, @Min(0) Long savingsMonthly,
            BigDecimal workHoursWeek, List<String> planningPosts, Map<String, List<List<String>>> weekTemplate,
            UUID userId, Boolean notifyEmail, Boolean notifyWhatsapp, @Size(max = 1000) String notes) {
    }

    /** @param toComplete fiche créée d'office avec le compte : à compléter par le titulaire (contrat, salaire, identité) */
    public record EmployeeResponse(UUID id, String status, LocalDate exitDate, String exitReason, String username,
                                   String endingSoon, Map<String, Object> availability, List<Employee.Document> documents,
                                   EmployeeData data, Instant createdAt, boolean toComplete) {
    }

    public record DocumentRequest(@Size(max = 150) String name, @Size(max = 500) String url) {
    }

    private final EmployeeRepository employees;
    private final UserRepository users;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public List<EmployeeResponse> list(boolean withLeft, boolean full) {
        List<Employee> list = withLeft
                ? employees.findByStatusInOrderByStatusAscLastNameAscFirstNameAsc(EnumSet.of(Employee.Status.ACTIVE, Employee.Status.EXITED))
                : employees.findByStatusOrderByLastNameAscFirstNameAsc(Employee.Status.ACTIVE);
        return list.stream().map(e -> toResponse(e, full)).toList();
    }

    @Transactional(readOnly = true)
    public EmployeeResponse get(UUID id, boolean full) {
        return toResponse(load(id), full);
    }

    @Transactional
    public EmployeeResponse save(UUID id, EmployeeData d, boolean full) {
        Employee e = id == null ? new Employee() : load(id);
        boolean creating = id == null;
        if (creating) {
            e.setId(UUID.randomUUID());
        }
        String first = d.firstName() != null ? d.firstName().trim() : e.getFirstName();
        String last = d.lastName() != null ? d.lastName().trim() : e.getLastName();
        if ((first == null || first.isEmpty()) && (last == null || last.isEmpty())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Le nom du salarié est obligatoire.");
        }
        if (d.contractType() != null && !CONTRACTS.contains(d.contractType())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Type de contrat invalide.");
        }
        if (d.userId() != null && full) {
            users.findById(d.userId()).orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "Compte utilisateur introuvable."));
            employees.findByUserId(d.userId()).filter(o -> !o.getId().equals(e.getId())).ifPresent(o -> {
                throw new ApiException(ErrorCode.CONFLICT, "Ce compte est déjà relié à la fiche de " + o.fullName() + ".");
            });
        }
        e.setFirstName(first == null ? "" : first);
        e.setLastName(last == null ? "" : last);
        if (d.matricule() != null) e.setMatricule(blank(d.matricule()));
        if (d.gender() != null) e.setGender(blank(d.gender()));
        if (d.birthDate() != null) e.setBirthDate(d.birthDate());
        if (d.birthPlace() != null) e.setBirthPlace(blank(d.birthPlace()));
        if (d.nationality() != null) e.setNationality(blank(d.nationality()));
        if (d.idNumber() != null) e.setIdNumber(blank(d.idNumber()));
        if (d.phone() != null) e.setPhone(blank(d.phone()));
        if (d.email() != null) e.setEmail(blank(d.email()));
        if (d.address() != null) e.setAddress(blank(d.address()));
        if (d.emergencyContact() != null) e.setEmergencyContact(blank(d.emergencyContact()));
        if (d.position() != null) e.setPosition(blank(d.position()));
        if (d.department() != null) e.setDepartment(blank(d.department()));
        if (d.qualification() != null) e.setQualification(blank(d.qualification()));
        if (d.ordreNo() != null) e.setOrdreNo(blank(d.ordreNo()));
        if (d.isPharmacist() != null) e.setPharmacist(d.isPharmacist());
        if (d.hireDate() != null) e.setHireDate(d.hireDate());
        if (d.trialEnd() != null) e.setTrialEnd(d.trialEnd());
        if (d.contractType() != null) e.setContractType(d.contractType());
        if (d.contractEnd() != null) e.setContractEnd(d.contractEnd());
        if (d.workHoursWeek() != null) e.setWorkHoursWeek(d.workHoursWeek());
        if (d.planningPosts() != null) e.setPlanningPosts(new ArrayList<>(d.planningPosts()));
        if (d.weekTemplate() != null) e.setWeekTemplate(new LinkedHashMap<>(d.weekTemplate()));
        if (d.notifyEmail() != null) e.setNotifyEmail(d.notifyEmail());
        if (d.notifyWhatsapp() != null) e.setNotifyWhatsapp(d.notifyWhatsapp());
        if (d.notes() != null) e.setNotes(blank(d.notes()));
        if (full) {
            if (d.category() != null) e.setCategory(blank(d.category()));
            if (d.empCategory() != null) e.setEmpCategory(blank(d.empCategory()));
            if (d.baseSalary() != null) e.setBaseSalary(d.baseSalary());
            if (d.sursalaire() != null) e.setSursalaire(d.sursalaire());
            if (d.transportAllowance() != null) e.setTransportAllowance(d.transportAllowance());
            if (d.housingAllowance() != null) e.setHousingAllowance(d.housingAllowance());
            if (d.otherAllowances() != null) e.setOtherAllowances(new ArrayList<>(d.otherAllowances()));
            if (d.minCategorySalary() != null) e.setMinCategorySalary(d.minCategorySalary());
            if (d.maritalStatus() != null) e.setMaritalStatus(blank(d.maritalStatus()));
            if (d.children() != null) e.setChildren(d.children());
            if (d.spouseWorks() != null) e.setSpouseWorks(d.spouseWorks());
            if (d.parts() != null) e.setParts(d.parts());
            if (d.isCadre() != null) e.setCadre(d.isCadre());
            if (d.foreign() != null) e.setForeign(d.foreign());
            if (d.ipmMember() != null) e.setIpmMember(d.ipmMember());
            if (d.ipresNo() != null) e.setIpresNo(blank(d.ipresNo()));
            if (d.cssNo() != null) e.setCssNo(blank(d.cssNo()));
            if (d.paymentMethod() != null) e.setPaymentMethod(blank(d.paymentMethod()));
            if (d.paymentAccount() != null) e.setPaymentAccount(blank(d.paymentAccount()));
            if (d.savingsMonthly() != null) e.setSavingsMonthly(d.savingsMonthly());
            if (d.userId() != null) e.setUserId(d.userId());
        }
        if (full) {
            // fiche relue et enregistrée par la RH : elle sort des fiches à compléter
            e.setToComplete(false);
        }
        e.setUpdatedAt(Instant.now());
        employees.save(e);
        audit.record(creating ? "EMPLOYEE_CREATED" : "EMPLOYEE_UPDATED", "Employee", e.getId(), Map.of("name", e.fullName()));
        syncAccount(e);
        return toResponse(e, full);
    }

    /**
     * Fiche corrigée par le titulaire (ou un responsable des comptes, droit « users:manage ») : le compte relié reprend le
     * prénom, le nom, l'e-mail et le téléphone (écran Équipe, e-mails et WhatsApp envoyés à la personne). Sans ce droit
     * (profil RH seul), le compte n'est pas touché ; le compte du titulaire ne change que par lui-même ou un autre titulaire.
     */
    private void syncAccount(Employee e) {
        if (e.getUserId() == null || !actorMay("users:manage")) {
            return;
        }
        User u = users.findById(e.getUserId()).orElse(null);
        if (u == null) {
            return;
        }
        UUID actor = TenantContext.actorId();
        if (isOwner(u) && !u.getId().equals(actor) && (actor == null || users.findById(actor).filter(EmployeeService::isOwner).isEmpty())) {
            return;
        }
        Map<String, Object> changes = new LinkedHashMap<>();
        String first = blank(e.getFirstName());
        String last = blank(e.getLastName());
        if (first != null && !first.equals(u.getFirstName())) {
            changes.put("firstName", first);
            u.setFirstName(first);
        }
        if (last != null && !last.equals(u.getLastName())) {
            changes.put("lastName", last);
            u.setLastName(last);
        }
        String email = blank(e.getEmail());
        if (email != null && !email.equalsIgnoreCase(String.valueOf(u.getEmail()))) {
            changes.put("email", email);
            u.setEmail(email);
        }
        String phone = blank(e.getPhone());
        if (phone != null && !phone.equals(u.getPhone())) {
            changes.put("phone", phone);
            u.setPhone(phone);
        }
        if (changes.isEmpty()) {
            return;
        }
        users.save(u);
        changes.put("username", u.getUsername());
        audit.record("USER_SYNCED_FROM_STAFF_FILE", "User", u.getId(), changes);
    }

    private static boolean isOwner(User u) {
        return u.getRoles().stream().anyMatch(r -> "TITULAIRE".equals(r.getCode()));
    }

    private static boolean actorMay(String perm) {
        var a = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.getAuthorities().stream().anyMatch(g -> ("PERM_" + perm).equals(g.getAuthority()));
    }

    @Transactional
    public EmployeeResponse exit(UUID id, LocalDate date, String reason) {
        Employee e = load(id);
        e.setStatus(Employee.Status.EXITED);
        e.setExitDate(date == null ? LocalDate.now(DAKAR) : date);
        e.setExitReason(blank(reason));
        e.setUpdatedAt(Instant.now());
        employees.save(e);
        audit.record("EMPLOYEE_EXITED", "Employee", id, Map.of("name", e.fullName(), "date", e.getExitDate().toString()));
        return toResponse(e, true);
    }

    @Transactional
    public EmployeeResponse reinstate(UUID id, String reason) {
        Employee e = load(id);
        e.setStatus(Employee.Status.ACTIVE);
        e.setExitDate(null);
        e.setExitReason(null);
        e.setUpdatedAt(Instant.now());
        employees.save(e);
        audit.record("EMPLOYEE_REINSTATED", "Employee", id, Map.of("name", e.fullName(), "reason", String.valueOf(reason)));
        return toResponse(e, true);
    }

    /** Suppression : la fiche est masquée mais conservée (historique de paie, pointages, planning). */
    @Transactional
    public void delete(UUID id, String reason) {
        Employee e = load(id);
        e.setStatus(Employee.Status.DELETED);
        e.setExitReason(blank(reason));
        e.setUserId(null);
        e.setUpdatedAt(Instant.now());
        employees.save(e);
        audit.record("EMPLOYEE_DELETED", "Employee", id, Map.of("name", e.fullName(), "reason", String.valueOf(reason)));
    }

    /** Nouvelle fiche à partir d'une autre (même poste, contrat, rémunération, planning), sans identité ni compte. */
    @Transactional
    public EmployeeResponse duplicate(UUID id) {
        Employee src = load(id);
        Employee e = new Employee();
        e.setId(UUID.randomUUID());
        e.setFirstName("");
        e.setLastName("Copie de " + src.fullName());
        e.setPosition(src.getPosition());
        e.setDepartment(src.getDepartment());
        e.setCategory(src.getCategory());
        e.setEmpCategory(src.getEmpCategory());
        e.setPharmacist(src.isPharmacist());
        e.setContractType(src.getContractType());
        e.setBaseSalary(src.getBaseSalary());
        e.setSursalaire(src.getSursalaire());
        e.setTransportAllowance(src.getTransportAllowance());
        e.setHousingAllowance(src.getHousingAllowance());
        e.setOtherAllowances(new ArrayList<>(src.getOtherAllowances()));
        e.setMinCategorySalary(src.getMinCategorySalary());
        e.setWorkHoursWeek(src.getWorkHoursWeek());
        e.setPlanningPosts(new ArrayList<>(src.getPlanningPosts()));
        e.setWeekTemplate(new LinkedHashMap<>(src.getWeekTemplate()));
        employees.save(e);
        audit.record("EMPLOYEE_DUPLICATED", "Employee", e.getId(), Map.of("from", src.fullName()));
        return toResponse(e, true);
    }

    @Transactional
    public List<Employee.Document> addDocument(UUID id, DocumentRequest d) {
        Employee e = load(id);
        List<Employee.Document> docs = new ArrayList<>(e.getDocuments());
        docs.add(new Employee.Document(d.name(), d.url(), LocalDate.now(DAKAR).toString(), TenantContext.actorName()));
        e.setDocuments(docs);
        employees.save(e);
        audit.record("EMPLOYEE_DOCUMENT_ADDED", "Employee", id, Map.of("name", String.valueOf(d.name())));
        return docs;
    }

    @Transactional
    public List<Employee.Document> removeDocument(UUID id, int index) {
        Employee e = load(id);
        List<Employee.Document> docs = new ArrayList<>(e.getDocuments());
        if (index < 0 || index >= docs.size()) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
        Employee.Document removed = docs.remove(index);
        e.setDocuments(docs);
        employees.save(e);
        audit.record("EMPLOYEE_DOCUMENT_REMOVED", "Employee", id, Map.of("name", String.valueOf(removed.name())));
        return docs;
    }

    @Transactional
    public Map<String, Object> saveAvailability(UUID id, Map<String, Object> availability) {
        Employee e = load(id);
        e.setAvailability(availability == null ? new LinkedHashMap<>() : new LinkedHashMap<>(availability));
        e.setUpdatedAt(Instant.now());
        employees.save(e);
        audit.record("EMPLOYEE_AVAILABILITY_UPDATED", "Employee", id, Map.of("name", e.fullName()));
        return e.getAvailability();
    }

    /** Fiche du salarié relié au compte connecté (Mon espace). */
    @Transactional(readOnly = true)
    public Employee mine() {
        UUID user = TenantContext.actorId();
        return employees.findByUserId(user).filter(e -> e.getStatus() == Employee.Status.ACTIVE)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Aucune fiche du personnel n'est reliée à votre compte. Demandez au responsable RH."));
    }

    /** Fiches du personnel créées d'office avec les comptes, que la RH n'a pas encore complétées. */
    @Transactional(readOnly = true)
    public long toCompleteCount() {
        return employees.countByStatusAndToCompleteTrue(Employee.Status.ACTIVE);
    }

    /** Personnel en activité. */
    @Transactional(readOnly = true)
    public List<Employee> active() {
        return employees.findByStatusOrderByLastNameAscFirstNameAsc(Employee.Status.ACTIVE);
    }

    /** Toutes les fiches (sorties comprises), par identifiant. */
    @Transactional(readOnly = true)
    public Map<UUID, Employee> byId() {
        Map<UUID, Employee> m = new java.util.HashMap<>();
        employees.findAll().forEach(e -> m.put(e.getId(), e));
        return m;
    }

    /** Fiche du compte connecté, ou rien (Mon espace d'un compte non relié). */
    @Transactional(readOnly = true)
    public java.util.Optional<Employee> mineOptional() {
        return employees.findByUserId(TenantContext.actorId()).filter(e -> e.getStatus() == Employee.Status.ACTIVE);
    }

    public Employee load(UUID id) {
        return employees.findById(id).filter(e -> e.getStatus() != Employee.Status.DELETED)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Salarié introuvable."));
    }

    EmployeeResponse toResponse(Employee e, boolean full) {
        LocalDate today = LocalDate.now(DAKAR);
        LocalDate soon = today.plusDays(15);
        String ending = e.getContractEnd() != null && !e.getContractEnd().isBefore(today) && !e.getContractEnd().isAfter(soon)
                ? "Fin de contrat " + e.getContractEnd()
                : e.getTrialEnd() != null && !e.getTrialEnd().isBefore(today) && !e.getTrialEnd().isAfter(soon) ? "Fin d'essai " + e.getTrialEnd() : "";
        String username = e.getUserId() == null ? null : users.findById(e.getUserId()).map(User::getUsername).orElse(null);
        EmployeeData d = new EmployeeData(e.getMatricule(), e.getFirstName(), e.getLastName(), e.getGender(), e.getBirthDate(),
                e.getBirthPlace(), e.getNationality(), e.getIdNumber(), e.getPhone(), e.getEmail(), e.getAddress(),
                e.getEmergencyContact(), e.getPosition(), e.getDepartment(), e.getCategory(), e.getEmpCategory(), e.getQualification(),
                e.getOrdreNo(), e.isPharmacist(), e.getHireDate(), e.getTrialEnd(), e.getContractType(), e.getContractEnd(),
                full ? e.getBaseSalary() : null, full ? e.getSursalaire() : null, full ? e.getTransportAllowance() : null,
                full ? e.getHousingAllowance() : null, full ? e.getOtherAllowances() : null, full ? e.getMinCategorySalary() : null,
                full ? e.getMaritalStatus() : null, full ? e.getChildren() : null, full ? e.isSpouseWorks() : null,
                full ? e.getParts() : null, full ? e.isCadre() : null, full ? e.isForeign() : null, full ? e.isIpmMember() : null,
                full ? e.getIpresNo() : null, full ? e.getCssNo() : null, full ? e.getPaymentMethod() : null,
                full ? e.getPaymentAccount() : null, full ? e.getSavingsMonthly() : null, e.getWorkHoursWeek(),
                e.getPlanningPosts(), e.getWeekTemplate(), e.getUserId(), e.isNotifyEmail(), e.isNotifyWhatsapp(), e.getNotes());
        return new EmployeeResponse(e.getId(), e.getStatus().name(), e.getExitDate(), e.getExitReason(), username, ending,
                e.getAvailability(), e.getDocuments(), d, e.getCreatedAt(), e.isToComplete());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
