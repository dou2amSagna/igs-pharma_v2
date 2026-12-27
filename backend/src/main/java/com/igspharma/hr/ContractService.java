package com.igspharma.hr;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.hr.domain.Employee;
import com.igspharma.hr.domain.EmployeeContract;
import com.igspharma.hr.domain.EmployeeContractRepository;
import com.igspharma.hr.domain.EmployeeRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.DocumentNumberService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Contrats de travail (Sénégal) : rédaction, contrôles et suivi d'après la loi n° 2026-18 du 3 septembre 2026 portant
 * Code du travail. Durées d'essai et préavis par défaut : Convention collective nationale interprofessionnelle
 * (propositions modifiables). Erreurs bloquantes, avertissements, formalités à accomplir.
 */
@Service
@RequiredArgsConstructor
public class ContractService {

    public static final List<String> TYPES = List.of("CDI", "CDD", "Stage", "Journalier / temporaire", "Contrat de prestation");
    public static final List<String> CATEGORIES = List.of("Ouvrier", "Employé", "Agent de maîtrise", "Cadre");
    public static final List<String> CDD_MOTIVES = List.of("Remplacement d'un travailleur absent", "Surcroît temporaire d'activité",
            "Travail saisonnier", "Travail occasionnel", "Exécution d'un ouvrage ou d'une tâche déterminés",
            "Attente de l'entrée en service d'un travailleur recruté en CDI", "Autre motif précis");
    public static final Map<String, Map<String, Object>> TRIAL = Map.of(
            "Ouvrier", Map.of("value", 8, "unit", "jours"), "Employé", Map.of("value", 1, "unit", "mois"),
            "Agent de maîtrise", Map.of("value", 2, "unit", "mois"), "Cadre", Map.of("value", 3, "unit", "mois"));
    public static final Map<String, String> NOTICE = Map.of("Ouvrier", "8 jours", "Employé", "1 mois", "Agent de maîtrise", "2 mois", "Cadre", "3 mois");
    public static final List<Map<String, String>> CLAUSES = List.of(
            Map.of("key", "secret", "label", "Secret professionnel et confidentialité (données des patients, ordonnances, prix)"),
            Map.of("key", "pharma", "label", "Respect de la réglementation pharmaceutique et des consignes du pharmacien titulaire"),
            Map.of("key", "caisse", "label", "Responsabilité de la caisse et des stocks confiés (écarts justifiés)"),
            Map.of("key", "gardes", "label", "Participation aux gardes et permanences selon le planning"),
            Map.of("key", "mobilite", "label", "Affectation possible dans un autre établissement de la pharmacie"),
            Map.of("key", "exclusivite", "label", "Exclusivité : pas d'autre activité concurrente pendant le contrat"));
    public static final String LEGAL = "loi n° 2026-18 du 3 septembre 2026 portant Code du travail";
    private static final Map<String, List<String>> ALLOWED = Map.of("Signé", List.of("Brouillon"), "Déposé", List.of("Signé"),
            "Visé", List.of("Signé", "Déposé"), "Terminé", List.of("Signé", "Déposé", "Visé"), "Annulé", List.of("Brouillon", "Signé"));

    public record Check(Map<String, Object> contract, List<String> errors, List<String> warnings, List<String> steps) {
    }

    public record SaveResult(UUID contractId, List<String> errors, List<String> warnings, List<String> steps) {
    }

    private final EmployeeContractRepository contracts;
    private final EmployeeRepository employeeRepo;
    private final EmployeeService employees;
    private final TenantRepository tenants;
    private final DocumentNumberService numbers;
    private final AuditService audit;
    private final HrNotifier notifier;

    public Map<String, Object> options() {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("types", TYPES);
        o.put("categories", CATEGORIES);
        o.put("motives", CDD_MOTIVES);
        o.put("trial", TRIAL);
        o.put("notice", NOTICE);
        o.put("clauses", CLAUSES);
        o.put("legal", LEGAL);
        return o;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> of(UUID employeeId) {
        return contracts.findByEmployeeIdOrderByStartDateAscCreatedAtAsc(employeeId).stream().map(ContractService::row).toList();
    }

    /** Contrôle sans enregistrer ; {@code employee} (fiche en cours de saisie) quand il n'y a pas encore d'EmployeeID. */
    @Transactional(readOnly = true)
    public Check check(Map<String, Object> d, Map<String, Object> employee) {
        String eid = s(d.get("EmployeeID"));
        Map<String, Object> e = eid.isEmpty() ? employee : empMap(employees.load(UUID.fromString(eid)));
        Map<String, Object> c = normalize(d, e);
        List<Map<String, Object>> others = eid.isEmpty() ? List.of() : of(UUID.fromString(eid));
        return checkContract(c, e, others);
    }

    /** Enregistre un brouillon ; la fiche suit (type, dates, poste, catégorie, heures, salaire). */
    @Transactional
    public SaveResult save(Map<String, Object> d, boolean withPay) {
        Employee emp = employees.load(UUID.fromString(s(d.get("EmployeeID"))));
        Map<String, Object> e = empMap(emp);
        Map<String, Object> c = normalize(d, e);
        String cid = s(c.get("ContractID"));
        EmployeeContract ex = cid.isEmpty() ? null : contracts.findById(UUID.fromString(cid)).orElse(null);
        if (ex != null && !"Brouillon".equals(ex.getStatus())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Un contrat signé ne se modifie plus : faites un avenant");
        }
        Check r = checkContract(c, e, of(emp.getId()));
        if (!r.errors().isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, String.join(" ", r.errors()));
        }
        EmployeeContract k = ex == null ? new EmployeeContract() : ex;
        if (ex == null) {
            k.setId(UUID.randomUUID());
            k.setNumber(numbers.next(DocumentNumberService.DocType.CT));
            k.setEmployeeId(emp.getId());
            k.setCreatedBy(TenantContext.actorName());
        }
        k.setKind(s(c.get("Kind")));
        k.setParentId(s(c.get("ParentID")).isEmpty() ? null : UUID.fromString(s(c.get("ParentID"))));
        k.setType(s(c.get("Type")));
        k.setStartDate(LocalDate.parse(s(c.get("StartDate"))));
        k.setEndDate(s(c.get("EndDate")).isEmpty() ? null : LocalDate.parse(s(c.get("EndDate"))));
        c.remove("ContractID");
        k.setData(c);
        k.setUpdatedAt(Instant.now());
        contracts.save(k);
        sync(emp, c, withPay);
        audit.record(ex == null ? "CONTRACT_CREATED" : "CONTRACT_UPDATED", "EmployeeContract", k.getId(),
                Map.of("type", k.getType(), "employee", emp.fullName()));
        return new SaveResult(k.getId(), r.errors(), r.warnings(), r.steps());
    }

    @Transactional
    public Map<String, Object> setStatus(UUID id, String status, LocalDate date, String ref, String reason) {
        EmployeeContract c = contracts.findById(id).orElseThrow(() -> ApiException.notFound("Contrat"));
        LocalDate d = date == null ? LocalDate.now(ZoneId.of("Africa/Dakar")) : date;
        if (!ALLOWED.containsKey(status)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Statut invalide");
        }
        if (!ALLOWED.get(status).contains(c.getStatus())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Un contrat « " + c.getStatus() + " » ne peut pas passer à « " + status + " »");
        }
        Map<String, Object> data = new LinkedHashMap<>(c.getData());
        switch (status) {
            case "Signé" -> data.put("SignedDate", d.toString());
            case "Déposé" -> {
                data.put("DepositDate", d.toString());
                data.put("DepositRef", s(ref));
            }
            case "Visé" -> {
                data.put("VisaDate", d.toString());
                if (!s(ref).isEmpty()) {
                    data.put("DepositRef", s(ref));
                }
            }
            case "Terminé" -> {
                data.put("EndedDate", d.toString());
                data.put("EndReason", s(reason));
            }
            default -> {
                if (s(reason).isEmpty()) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Le motif est obligatoire");
                }
                data.put("EndReason", s(reason));
            }
        }
        c.setStatus(status);
        c.setData(data);
        c.setUpdatedAt(Instant.now());
        contracts.save(c);
        audit.record("CONTRACT_STATUS", "EmployeeContract", c.getId(), Map.of("status", status, "date", d.toString()));
        notifyStatus(c, status, d, reason);
        Map<String, Object> out = new LinkedHashMap<>();
        if ("Déposé".equals(status) && c.getStartDate().isBefore(d) && List.of("CDD", "Stage").contains(c.getType())) {
            out.put("warning", "Déposé après le début d'exécution : le dépôt doit précéder l'exécution (art. 99 et 183).");
        }
        return out;
    }

    /**
     * Le salarié est prévenu (e-mail, notification, WhatsApp selon ses préférences) quand son contrat est signé, visé,
     * terminé ou annulé. Les brouillons et le dépôt restent internes.
     */
    private void notifyStatus(EmployeeContract c, String status, LocalDate d, String reason) {
        if (!List.of("Signé", "Visé", "Terminé", "Annulé").contains(status)) {
            return;
        }
        Employee e = employees.load(c.getEmployeeId());
        java.time.format.DateTimeFormatter fr = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");
        String what = ("avenant".equals(c.getKind()) || "prolongation".equals(c.getKind()) ? "Votre avenant" : "Votre contrat")
                + " " + c.getType() + " n° " + c.getNumber();
        String intro = switch (status) {
            case "Signé" -> what + " est signé.";
            case "Visé" -> what + " a été visé par l'Inspection du travail.";
            case "Terminé" -> what + " prend fin le " + fr.format(d) + ".";
            default -> what + " a été annulé.";
        };
        List<List<String>> table = new java.util.ArrayList<>();
        table.add(List.of("Contrat", c.getType() + " · " + c.getNumber()));
        table.add(List.of("Début", fr.format(c.getStartDate())));
        if (c.getEndDate() != null) {
            table.add(List.of("Fin prévue", fr.format(c.getEndDate())));
        }
        table.add(List.of("Statut", status));
        String why = reason == null || reason.isBlank() ? null : reason.trim();
        notifier.notify(e, new HrNotifier.Message("CONTRACT_" + switch (status) {
            case "Signé" -> "SIGNED";
            case "Visé" -> "VISA";
            case "Terminé" -> "ENDED";
            default -> "CANCELLED";
        }, "Contrat : " + status.toLowerCase(java.util.Locale.FRENCH), intro, List.of(), table, why,
                intro + (why == null ? "" : "\nMotif : " + why), "/me", "Ouvrir Mon espace")
                .wa(com.igspharma.whatsapp.WaTemplates.CONTRACT, HrNotifier.FIRST_NAME,
                        ("avenant".equals(c.getKind()) || "prolongation".equals(c.getKind()) ? "(avenant) " : "") + c.getType() + " n° " + c.getNumber(),
                        HrNotifier.PHARMACY, switch (status) {
                            case "Signé" -> "le contrat est signé";
                            case "Visé" -> "le contrat a été visé par l'Inspection du travail";
                            case "Terminé" -> "le contrat prend fin le " + fr.format(d);
                            default -> "le contrat a été annulé";
                        }, why == null ? "aucune" : why));
    }

    /** Renouvellement (nouveau CDD) ou prolongation (avenant) d'un CDD signé. */
    @Transactional
    public SaveResult extend(UUID id, String kind, LocalDate endDate, LocalDate startDate, String reason) {
        EmployeeContract p = contracts.findById(id).orElseThrow(() -> ApiException.notFound("Contrat"));
        if (!"CDD".equals(p.getType())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Seul un CDD se renouvelle ou se prolonge");
        }
        if ("Brouillon".equals(p.getStatus())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Faites d'abord signer le contrat initial");
        }
        String k = "prolongation".equals(kind) ? "prolongation" : "renewal";
        LocalDate start = "prolongation".equals(k) || startDate == null ? p.getEndDate().plusDays(1) : startDate;
        Map<String, Object> d = new LinkedHashMap<>(p.getData());
        for (String x : List.of("SignedDate", "DepositDate", "DepositRef", "VisaDate", "EndedDate", "EndReason")) {
            d.remove(x);
        }
        d.put("EmployeeID", p.getEmployeeId().toString());
        d.put("Kind", k);
        d.put("ParentID", p.getId().toString());
        d.put("StartDate", start.toString());
        d.put("EndDate", endDate == null ? "" : endDate.toString());
        d.put("TrialValue", 0);
        if ("prolongation".equals(k)) {
            d.put("MotiveDetail", s(reason));
        }
        return save(d, true);
    }

    /** Tout pour imprimer un contrat ou un avenant (avec ses contrôles). */
    @Transactional(readOnly = true)
    public Map<String, Object> document(UUID id) {
        EmployeeContract c = contracts.findById(id).orElseThrow(() -> ApiException.notFound("Contrat"));
        Employee e = employees.load(c.getEmployeeId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("contract", row(c));
        out.put("parent", c.getParentId() == null ? null : contracts.findById(c.getParentId()).map(ContractService::row).orElse(null));
        out.put("employee", empMap(e));
        out.put("employer", employer());
        out.put("clauses", CLAUSES);
        out.put("legal", LEGAL);
        Check chk = checkContract(row(c), empMap(e), of(e.getId()));
        out.put("checks", Map.of("errors", chk.errors(), "warnings", chk.warnings(), "steps", chk.steps()));
        return out;
    }

    /** Certificat de travail : fiche, contrats (sauf annulés), employeur. */
    @Transactional(readOnly = true)
    public Map<String, Object> certificate(UUID employeeId) {
        Employee e = employees.load(employeeId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("employee", empMap(e));
        out.put("contracts", of(e.getId()).stream().filter(c -> !"Annulé".equals(c.get("Status"))).toList());
        out.put("employer", employer());
        return out;
    }

    // ------------------------------------------------------------------ règles

    static Check checkContract(Map<String, Object> c, Map<String, Object> e, List<Map<String, Object>> others) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> steps = new ArrayList<>();
        String t = s(c.get("Type"));
        LocalDate start = date(c.get("StartDate"));
        LocalDate end = date(c.get("EndDate"));
        if (!TYPES.contains(t)) {
            errors.add("Type de contrat invalide.");
        }
        if (start == null) {
            errors.add("Date de début obligatoire.");
        }
        boolean work = !"Contrat de prestation".equals(t);
        if (work && s(c.get("Position")).isEmpty()) {
            errors.add("L'emploi occupé (poste) est obligatoire.");
        }
        if (work && n(c.get("HoursWeek")) > 40) {
            errors.add("La durée légale du travail est de 40 heures par semaine au plus (art. 241) ; au-delà, ce sont des heures supplémentaires majorées (art. 244).");
        }
        if (work && !(n(c.get("BaseSalary")) > 0) && !"Stage".equals(t)) {
            errors.add("Le salaire de base est obligatoire.");
        }
        if (e != null && n(e.get("MinCategorySalary")) > 0 && n(c.get("BaseSalary")) < n(e.get("MinCategorySalary"))) {
            warnings.add("Salaire de base inférieur au minimum de la catégorie (" + Math.round(n(e.get("MinCategorySalary")))
                    + " FCFA) : il ne peut pas être inférieur au minimum conventionnel.");
        }
        double trialValue = n(c.get("TrialValue"));
        String unit = s(c.get("TrialUnit"));
        if (trialValue > 0) {
            double months = ("jours".equals(unit) ? trialValue / 30 : trialValue) * ("NO".equals(s(c.get("TrialRenewable"))) ? 1 : 2);
            if (months > 6.0001) {
                errors.add("L'engagement à l'essai ne peut dépasser six mois, renouvellement compris (art. 94).");
            }
            Map<String, Object> def = TRIAL.get(s(c.get("EmpCategory")));
            if (def != null) {
                double days = "mois".equals(unit) ? trialValue * 30 : trialValue;
                double defDays = "mois".equals(def.get("unit")) ? n(def.get("value")) * 30 : n(def.get("value"));
                if (days > defDays) {
                    warnings.add("Essai plus long que la durée habituelle pour un " + s(c.get("EmpCategory")).toLowerCase() + " ("
                            + def.get("value") + " " + def.get("unit") + ", Convention collective nationale interprofessionnelle) : vérifiez votre convention.");
                }
            }
            if ("CDD".equals(t) && start != null && end != null && months(start, end) < 3 && trialValue > ("jours".equals(unit) ? 15 : 0.5)) {
                warnings.add("Essai long pour un CDD court : prévoyez un essai proportionné à la durée du contrat.");
            }
            steps.add("La période d'essai doit figurer par écrit dans le contrat ; à défaut, l'engagement est définitif.");
        }
        if ("CDD".equals(t)) {
            if (end == null) {
                errors.add("Un CDD doit avoir une date de fin (ou préciser l'ouvrage à réaliser).");
            } else if (start != null) {
                if (end.isBefore(start)) {
                    errors.add("La date de fin précède la date de début.");
                }
                if (months(start, end) > 24.05) {
                    errors.add("Un CDD ne peut dépasser deux ans (art. 100).");
                }
            }
            String motive = s(c.get("Motive"));
            if (motive.isEmpty()) {
                errors.add("Le motif du CDD est obligatoire : il ne peut pourvoir durablement un emploi lié à l'activité normale et permanente de la pharmacie (art. 97).");
            }
            if ("Remplacement d'un travailleur absent".equals(motive) && s(c.get("ReplacedPerson")).isEmpty()) {
                warnings.add("Indiquez le nom du travailleur remplacé.");
            }
            if ("Autre motif précis".equals(motive) && s(c.get("MotiveDetail")).isEmpty()) {
                errors.add("Précisez le motif du CDD.");
            }
            String cid = s(c.get("ContractID"));
            double total = start != null && end != null ? Math.max(0, months(start, end)) : 0;
            for (Map<String, Object> x : others) {
                if ("CDD".equals(x.get("Type")) && !"Annulé".equals(x.get("Status")) && !cid.equals(s(x.get("ContractID")))) {
                    LocalDate a = date(x.get("StartDate"));
                    LocalDate b = date(x.get("EndDate"));
                    total += a != null && b != null ? Math.max(0, months(a, b)) : 0;
                }
            }
            if (total > 48.1) {
                errors.add("Cumul des CDD avec la pharmacie : " + Math.round(total) + " mois. Le maximum est de quatre ans, renouvellements et prolongations compris (art. 100) ; au-delà, le contrat devient un CDI.");
            }
            String kind = s(c.get("Kind"));
            if ("renewal".equals(kind) || "prolongation".equals(kind)) {
                String pid = s(c.get("ParentID"));
                Map<String, Object> parent = others.stream().filter(x -> pid.equals(s(x.get("ContractID")))).findFirst().orElse(null);
                if (parent != null && others.stream().anyMatch(x -> pid.equals(s(x.get("ParentID"))) && !cid.equals(s(x.get("ContractID")))
                        && List.of("renewal", "prolongation").contains(s(x.get("Kind"))) && !"Annulé".equals(x.get("Status")))) {
                    errors.add("Ce CDD a déjà été renouvelé ou prolongé : un seul renouvellement ou une seule prolongation est permis (art. 100).");
                }
                if (parent != null && !s(parent.get("ParentID")).isEmpty()) {
                    errors.add("Ce contrat est déjà un renouvellement ou une prolongation : il ne peut l'être une seconde fois (art. 100).");
                }
                if ("prolongation".equals(kind) && parent != null) {
                    LocalDate ps = date(parent.get("StartDate"));
                    LocalDate pe = date(parent.get("EndDate"));
                    if (ps != null && pe != null && end != null && months(pe, end) > months(ps, pe) + 0.05) {
                        errors.add("La prolongation ne peut dépasser la durée initialement prévue (art. 102).");
                    }
                }
                if ("prolongation".equals(kind) && s(c.get("MotiveDetail")).isEmpty()) {
                    errors.add("La prolongation doit être justifiée par un motif objectif (art. 102).");
                }
            }
            steps.add("CDD : contrat écrit, déposé à l'inspection du travail avant tout début d'exécution ; à défaut, il est réputé à durée indéterminée (art. 99).");
            if ("renewal".equals(kind)) {
                steps.add("Renouvellement : accord écrit à l'échéance, constaté par écrit et déposé à l'inspection du travail avant exécution (art. 103).");
            }
            if ("prolongation".equals(kind)) {
                steps.add("Prolongation : avenant déposé à l'inspection du travail avant exécution (art. 102).");
            }
        }
        if ("Stage".equals(t)) {
            steps.add("Contrat de stage : écrit et déposé à l'inspection du travail ; à défaut, il vaut contrat à durée indéterminée (art. 183). Il concerne un diplômé sans expérience en rapport avec sa formation.");
            if (end == null) {
                warnings.add("Indiquez la date de fin du stage.");
            }
        }
        if ("Journalier / temporaire".equals(t)) {
            warnings.add("Travail journalier ou temporaire : réservé aux tâches occasionnelles ; un emploi permanent occupé durablement doit faire l'objet d'un CDD motivé ou d'un CDI.");
        }
        if (!work) {
            warnings.add("Contrat de prestation : ce n'est pas un contrat de travail. Pas d'horaires imposés ni de lien de subordination ; sinon le juge peut le requalifier en contrat de travail.");
            steps.add("Retenue BRS sur chaque paiement, à déclarer à la DGID.");
        }
        boolean foreign = e != null && ("YES".equals(s(e.get("Foreign"))) || (!s(e.get("Nationality")).isEmpty()
                && !s(e.get("Nationality")).toLowerCase().matches(".*s[ée]n[ée]galais.*")));
        if (foreign && work) {
            steps.add("Travailleur étranger : contrat écrit et visé par le Directeur général du Travail avant l'embauche ; sans réponse sous sept jours francs, le visa est réputé accordé (art. 105).");
        }
        LocalDate birth = e == null ? null : date(e.get("BirthDate"));
        if (birth != null && work) {
            long age = ChronoUnit.YEARS.between(birth, start == null ? LocalDate.now() : start);
            if (age < 18) {
                steps.add("Jeune travailleur (moins de 18 ans) : signature du représentant légal et visa de l'inspecteur du travail avant exécution, sous peine de nullité (art. 106).");
            }
            if (age < 15) {
                errors.add("Un enfant de moins de quinze ans ne peut pas être employé, même comme apprenti, sauf dérogation prévue par les textes.");
            }
        }
        if (work && e != null && s(e.get("IdNumber")).isEmpty()) {
            warnings.add("N° de pièce d'identité manquant sur la fiche : il figure dans le contrat.");
        }
        if (work) {
            steps.add("Après l'embauche : déclaration à l'IPRES et à la CSS, affiliation à l'IPM de la pharmacie.");
        }
        steps.add("Deux exemplaires originaux signés (« Lu et approuvé »), un pour chaque partie.");
        return new Check(c, errors, warnings, steps);
    }

    Map<String, Object> normalize(Map<String, Object> d, Map<String, Object> e) {
        String cat = CATEGORIES.contains(s(d.get("EmpCategory"))) ? s(d.get("EmpCategory"))
                : e != null && CATEGORIES.contains(s(e.get("EmpCategory"))) ? s(e.get("EmpCategory")) : "Employé";
        Map<String, Object> td = TRIAL.get(cat);
        String type = s(d.get("Type")).isEmpty() ? "CDI" : s(d.get("Type"));
        String kind = List.of("initial", "renewal", "prolongation", "amendment").contains(s(d.get("Kind"))) ? s(d.get("Kind")) : "initial";
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("ContractID", s(d.get("ContractID")));
        c.put("EmployeeID", s(d.get("EmployeeID")));
        c.put("Kind", kind);
        c.put("ParentID", s(d.get("ParentID")));
        c.put("Type", type);
        c.put("StartDate", s(d.get("StartDate")));
        c.put("EndDate", "CDI".equals(type) ? "" : s(d.get("EndDate")));
        c.put("Motive", "CDD".equals(type) ? s(d.get("Motive")) : "");
        c.put("MotiveDetail", s(d.get("MotiveDetail")));
        c.put("ReplacedPerson", s(d.get("ReplacedPerson")));
        c.put("Position", !s(d.get("Position")).isEmpty() ? s(d.get("Position")) : e == null ? "" : s(e.get("Position")));
        c.put("EmpCategory", cat);
        c.put("Classification", s(d.get("Classification")));
        c.put("Convention", s(d.get("Convention")).isEmpty() ? "Convention collective nationale interprofessionnelle" : s(d.get("Convention")));
        Object tv = d.get("TrialValue");
        c.put("TrialValue", tv == null || "".equals(tv) ? (!"initial".equals(kind) ? 0 : td.get("value")) : n(tv));
        String tu = s(d.get("TrialUnit"));
        c.put("TrialUnit", "jours".equals(tu) || "mois".equals(tu) ? tu : td.get("unit"));
        c.put("TrialRenewable", "NO".equals(s(d.get("TrialRenewable"))) ? "NO" : "YES");
        c.put("WorkPlace", !s(d.get("WorkPlace")).isEmpty() ? s(d.get("WorkPlace")) : s(employer().get("address")));
        Object hw = d.get("HoursWeek");
        c.put("HoursWeek", hw == null || "".equals(hw) ? (e != null && n(e.get("WorkHoursWeek")) > 0 ? n(e.get("WorkHoursWeek")) : 40) : n(hw));
        c.put("ScheduleText", s(d.get("ScheduleText")));
        c.put("Guards", "NO".equals(s(d.get("Guards"))) ? "NO" : "YES");
        for (String k : List.of("BaseSalary", "Sursalaire", "TransportAllowance", "HousingAllowance")) {
            c.put(k, Math.round(n(d.containsKey(k) ? d.get(k) : e == null ? 0 : e.get(k))));
        }
        c.put("OtherPay", s(d.get("OtherPay")));
        c.put("PaymentMethod", !s(d.get("PaymentMethod")).isEmpty() ? s(d.get("PaymentMethod")) : e != null && !s(e.get("PaymentMethod")).isEmpty() ? s(e.get("PaymentMethod")) : "Virement");
        List<String> clauses = new ArrayList<>();
        if (d.get("Clauses") instanceof List<?> l) {
            l.forEach(x -> {
                if (CLAUSES.stream().anyMatch(cl -> cl.get("key").equals(String.valueOf(x)))) {
                    clauses.add(String.valueOf(x));
                }
            });
        }
        c.put("Clauses", clauses);
        String extra = s(d.get("ExtraClauses"));
        c.put("ExtraClauses", extra.length() > 4000 ? extra.substring(0, 4000) : extra);
        c.put("NoticeText", s(d.get("NoticeText")).isEmpty() ? NOTICE.get(cat) : s(d.get("NoticeText")));
        c.put("Notes", s(d.get("Notes")));
        if ("Contrat de prestation".equals(type)) {
            c.put("TrialValue", 0);
            c.put("HoursWeek", 0);
        }
        LocalDate st = date(c.get("StartDate"));
        double v = n(c.get("TrialValue"));
        c.put("TrialEnd", v > 0 && st != null ? ("jours".equals(c.get("TrialUnit")) ? st.plusDays(Math.round(v) - 1)
                : st.plusMonths((long) Math.floor(v)).minusDays(1)).toString() : "");
        return c;
    }

    private void sync(Employee e, Map<String, Object> c, boolean withPay) {
        e.setContractType(s(c.get("Type")));
        e.setContractEnd(date(c.get("EndDate")));
        e.setPosition(s(c.get("Position")));
        e.setEmpCategory("Ouvrier".equals(c.get("EmpCategory")) ? "Employé" : s(c.get("EmpCategory")));
        if ("initial".equals(c.get("Kind"))) {
            LocalDate st = date(c.get("StartDate"));
            if (e.getHireDate() == null || st != null && st.isBefore(e.getHireDate()) || of(e.getId()).size() <= 1) {
                e.setHireDate(st);
            }
            e.setTrialEnd(date(c.get("TrialEnd")));
        }
        if (n(c.get("HoursWeek")) > 0) {
            e.setWorkHoursWeek(BigDecimal.valueOf(n(c.get("HoursWeek"))));
        }
        if (withPay) {
            e.setBaseSalary(Math.round(n(c.get("BaseSalary"))));
            e.setSursalaire(Math.round(n(c.get("Sursalaire"))));
            e.setTransportAllowance(Math.round(n(c.get("TransportAllowance"))));
            e.setHousingAllowance(Math.round(n(c.get("HousingAllowance"))));
        }
        e.setUpdatedAt(Instant.now());
        employeeRepo.save(e);
    }

    private Map<String, Object> employer() {
        Tenant t = tenants.findById(TenantContext.requireTenantId()).orElse(null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", t == null ? "" : t.getLegalName() != null && !t.getLegalName().isBlank() ? t.getLegalName() : t.getName());
        m.put("address", t == null ? "" : s(t.getAddress()));
        m.put("phone", t == null ? "" : s(t.getPhone()));
        m.put("ninea", t == null ? "" : s(t.getNinea()));
        m.put("rccm", t == null ? "" : s(t.getRcNumber()));
        m.put("owner", "");
        m.put("city", t == null || s(t.getCity()).isEmpty() ? "Dakar" : t.getCity());
        return m;
    }

    static Map<String, Object> empMap(Employee e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("EmployeeID", e.getId().toString());
        m.put("Matricule", e.getMatricule());
        m.put("FirstName", e.getFirstName());
        m.put("LastName", e.getLastName());
        m.put("Gender", e.getGender());
        m.put("BirthDate", e.getBirthDate() == null ? "" : e.getBirthDate().toString());
        m.put("BirthPlace", e.getBirthPlace());
        m.put("Nationality", e.getNationality());
        m.put("Foreign", e.isForeign() ? "YES" : "NO");
        m.put("IdNumber", e.getIdNumber());
        m.put("Address", e.getAddress());
        m.put("Phone", e.getPhone());
        m.put("Position", e.getPosition());
        m.put("EmpCategory", e.getEmpCategory());
        m.put("Qualification", e.getQualification());
        m.put("ContractType", e.getContractType());
        m.put("HireDate", e.getHireDate() == null ? "" : e.getHireDate().toString());
        m.put("ExitDate", e.getExitDate() == null ? "" : e.getExitDate().toString());
        m.put("ExitReason", e.getExitReason());
        m.put("WorkHoursWeek", e.getWorkHoursWeek());
        m.put("BaseSalary", e.getBaseSalary());
        m.put("Sursalaire", e.getSursalaire());
        m.put("TransportAllowance", e.getTransportAllowance());
        m.put("HousingAllowance", e.getHousingAllowance());
        m.put("MinCategorySalary", e.getMinCategorySalary());
        m.put("PaymentMethod", e.getPaymentMethod());
        m.put("IpresNo", e.getIpresNo());
        m.put("CssNo", e.getCssNo());
        return m;
    }

    private static Map<String, Object> row(EmployeeContract c) {
        Map<String, Object> m = new LinkedHashMap<>(c.getData());
        m.put("ContractID", c.getId().toString());
        m.put("Number", c.getNumber());
        m.put("EmployeeID", c.getEmployeeId().toString());
        m.put("Kind", c.getKind());
        m.put("ParentID", c.getParentId() == null ? "" : c.getParentId().toString());
        m.put("Type", c.getType());
        m.put("StartDate", c.getStartDate().toString());
        m.put("EndDate", c.getEndDate() == null ? "" : c.getEndDate().toString());
        m.put("Status", c.getStatus());
        m.put("CreatedAt", c.getCreatedAt().toString());
        return m;
    }

    private static double months(LocalDate a, LocalDate b) {
        return ChronoUnit.DAYS.between(a, b) / 30.4375;
    }

    private static LocalDate date(Object o) {
        String v = s(o);
        try {
            return v.isEmpty() ? null : LocalDate.parse(v.length() > 10 ? v.substring(0, 10) : v);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static double n(Object v) {
        return PayrollEngine.n(v);
    }

    private static String s(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }
}
