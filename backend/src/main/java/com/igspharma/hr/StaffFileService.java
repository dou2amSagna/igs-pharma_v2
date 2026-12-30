package com.igspharma.hr;

import com.igspharma.audit.AuditService;
import com.igspharma.hr.domain.Employee;
import com.igspharma.hr.domain.EmployeeRepository;
import com.igspharma.iam.Role;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.notification.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Fiche du personnel créée d'office avec chaque compte d'une pharmacie, pour que Mon espace et le pointage marchent dès
 * la première connexion. Les comptes de l'équipe IGS (test.igs) n'en ont jamais.
 * <p>Valeurs par défaut selon le profil :</p>
 * <ul>
 *   <li>titulaire : CDI, docteur en pharmacie ;</li>
 *   <li>pharmacien assistant : CDI ;</li>
 *   <li>caissier : CDD ;</li>
 *   <li>tous les autres profils : contrat de prestation.</li>
 * </ul>
 * <p>La fiche est marquée « à compléter » (identité, contrat, salaire) et les titulaires sont prévenus. Une fiche existante
 * sans compte, au même téléphone, e-mail ou nom, est reliée au compte au lieu d'être doublée. La même règle a servi à la
 * reprise des comptes existants (migration V68).</p>
 */
@Service
@RequiredArgsConstructor
public class StaffFileService {

    /** Poste, contrat et mention « docteur en pharmacie » proposés pour un profil. */
    public record Defaults(String position, String contractType, boolean pharmacist, String qualification) {
    }

    static final String DOCTOR = "Docteur en pharmacie";

    private final EmployeeRepository employees;
    private final UserRepository users;
    private final NotificationService notifications;
    private final AuditService audit;

    /** Compte de l'équipe IGS (première connexion d'une pharmacie) : jamais de fiche du personnel. */
    public static boolean isIgsAccount(String username) {
        return username != null && username.trim().toLowerCase(Locale.ROOT).startsWith("test.igs");
    }

    /** Valeurs par défaut de la fiche selon les profils du compte (le plus haut l'emporte) et son intitulé de poste. */
    public static Defaults defaults(Collection<Role> roles, String jobTitle) {
        Set<String> codes = roles.stream().flatMap(r -> java.util.stream.Stream.of(r.getCode(), r.getTemplateCode()))
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Defaults d;
        if (codes.contains("TITULAIRE")) {
            d = new Defaults("Pharmacien titulaire", "CDI", true, DOCTOR);
        } else if (codes.contains("ASSISTANT")) {
            d = new Defaults("Pharmacien assistant", "CDI", false, null);
        } else if (codes.contains("CAISSIER")) {
            d = new Defaults("Caissier", "CDD", false, null);
        } else {
            String name = roles.stream().map(Role::getName).filter(n -> n != null && !n.isBlank()).sorted().findFirst().orElse("Personnel");
            d = new Defaults(name, PayrollEngine.PRESTATION, false, null);
        }
        return jobTitle == null || jobTitle.isBlank() ? d : new Defaults(jobTitle.trim(), d.contractType(), d.pharmacist(), d.qualification());
    }

    /**
     * Fiche du compte : rien si le compte en a déjà une (ou si c'est un compte IGS), sinon la fiche existante sans compte
     * qui lui correspond, sinon une nouvelle fiche à compléter.
     */
    @Transactional
    public Optional<Employee> ensureFor(User u) {
        if (isIgsAccount(u.getUsername()) || u.getStatus() != User.Status.ACTIVE || employees.findByUserId(u.getId()).isPresent()) {
            return Optional.empty();
        }
        Employee match = match(u);
        if (match != null) {
            match.setUserId(u.getId());
            match.setUpdatedAt(Instant.now());
            employees.save(match);
            audit.record("EMPLOYEE_LINKED", "Employee", match.getId(), Map.of("name", match.fullName(), "username", u.getUsername()));
            return Optional.of(match);
        }
        Defaults d = defaults(u.getRoles(), u.getJobTitle());
        Employee e = new Employee();
        e.setId(java.util.UUID.randomUUID());
        String first = clean(u.getFirstName());
        String last = clean(u.getLastName());
        e.setFirstName(first == null ? "" : first);
        e.setLastName(last == null ? (first == null ? u.getUsername() : "") : last);
        e.setPhone(clean(u.getPhone() != null ? u.getPhone() : u.getWhatsapp()));
        e.setEmail(clean(u.getEmail()));
        String mat = clean(u.getMatricule());
        e.setMatricule(mat == null || mat.length() <= 30 ? mat : mat.substring(0, 30));
        e.setPosition(d.position());
        e.setContractType(d.contractType());
        e.setPharmacist(d.pharmacist());
        e.setQualification(d.qualification());
        e.setEmpCategory("Employé");
        e.setUserId(u.getId());
        e.setToComplete(true);
        employees.save(e);
        audit.record("EMPLOYEE_AUTO_CREATED", "Employee", e.getId(), Map.of("name", e.fullName(), "username", u.getUsername(),
                "contract", d.contractType()));
        remindOwners(e, u);
        return Optional.of(e);
    }

    /** Fiche en activité sans compte qui correspond sans ambiguïté au compte (téléphone, e-mail, puis nom). */
    private Employee match(User u) {
        List<Employee> free = employees.findByStatusOrderByLastNameAscFirstNameAsc(Employee.Status.ACTIVE).stream()
                .filter(e -> e.getUserId() == null).toList();
        String phone = phone(u.getPhone() != null ? u.getPhone() : u.getWhatsapp());
        String email = u.getEmail() == null ? null : u.getEmail().trim().toLowerCase(Locale.ROOT);
        String name = name(u.getFirstName() + " " + u.getLastName());
        for (var test : List.<java.util.function.Predicate<Employee>>of(
                e -> phone != null && phone.equals(phone(e.getPhone())),
                e -> email != null && !email.isEmpty() && e.getEmail() != null && email.equals(e.getEmail().trim().toLowerCase(Locale.ROOT)),
                e -> name != null && name.equals(name(e.getFirstName() + " " + e.getLastName())))) {
            List<Employee> hits = free.stream().filter(test).toList();
            if (hits.size() == 1) {
                return hits.get(0);
            }
            if (hits.size() > 1) {
                return null; // plusieurs fiches possibles : on n'en choisit aucune, la RH reliera elle-même
            }
        }
        return null;
    }

    /**
     * Coordonnées du compte corrigées (Administration › Équipe ou console IGS) : la fiche du personnel reliée reprend le
     * prénom, le nom, l'e-mail et le téléphone, pour que Mon espace, les contrats et les bulletins suivent. Une fiche
     * sans compte n'est pas touchée.
     *
     * @return true si la fiche a changé
     */
    @Transactional
    public boolean syncFromAccount(User u) {
        Employee e = employees.findByUserId(u.getId()).orElse(null);
        if (e == null || e.getStatus() == Employee.Status.DELETED) {
            return false;
        }
        Map<String, Object> changes = new LinkedHashMap<>();
        String first = clean(u.getFirstName());
        String last = clean(u.getLastName());
        String phone = clean(u.getPhone() != null ? u.getPhone() : u.getWhatsapp());
        String email = clean(u.getEmail());
        if (first != null && !first.equals(e.getFirstName())) {
            changes.put("firstName", first);
            e.setFirstName(first);
        }
        if (last != null && !last.equals(e.getLastName())) {
            changes.put("lastName", last);
            e.setLastName(last);
        }
        if (!Objects.equals(email, clean(e.getEmail()))) {
            changes.put("email", String.valueOf(email));
            e.setEmail(email);
        }
        if (phone != null && !phone.equals(e.getPhone())) {
            changes.put("phone", phone);
            e.setPhone(phone);
        }
        if (changes.isEmpty()) {
            return false;
        }
        e.setUpdatedAt(Instant.now());
        employees.save(e);
        changes.put("username", u.getUsername());
        audit.record("EMPLOYEE_SYNCED_FROM_ACCOUNT", "Employee", e.getId(), changes);
        return true;
    }

    /** Rappel aux titulaires (hors comptes IGS) : une fiche créée d'office est à compléter dans RH › Employés. */
    private void remindOwners(Employee e, User created) {
        String body = "Le compte « " + created.getUsername() + " » a sa fiche du personnel (" + e.getPosition() + ", "
                + e.getContractType() + " par défaut). Complétez-la dans RH › Employés : identité, date d'entrée, contrat, salaire.";
        Map<java.util.UUID, User> owners = new LinkedHashMap<>();
        for (User u : users.findAll()) {
            if (u.getStatus() == User.Status.ACTIVE && !isIgsAccount(u.getUsername())
                    && u.getRoles().stream().anyMatch(r -> "TITULAIRE".equals(r.getCode()))) {
                owners.put(u.getId(), u);
            }
        }
        for (User o : owners.values()) {
            notifications.notifyUser(o.getId(), "EMPLOYEE_TO_COMPLETE", "Fiche du personnel à compléter : " + e.fullName(), body,
                    "/hr?tab=emp&todo=1");
        }
    }

    static String phone(String s) {
        if (s == null) {
            return null;
        }
        String digits = s.replaceAll("\\D", "");
        return digits.length() < 7 ? null : digits.substring(Math.max(0, digits.length() - 9));
    }

    static String name(String s) {
        if (s == null) {
            return null;
        }
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ").trim();
        return n.length() < 3 ? null : n;
    }

    private static String clean(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
