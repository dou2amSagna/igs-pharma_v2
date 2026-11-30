package com.igspharma.regulatory;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.catalog.domain.Product;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.pos.DocumentNumberService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.domain.Sale;
import com.igspharma.pos.domain.SaleLine;
import com.igspharma.regulatory.domain.Prescriber;
import com.igspharma.regulatory.domain.PrescriberRepository;
import com.igspharma.regulatory.domain.RxRegisterEntry;
import com.igspharma.regulatory.domain.RxRegisterRepository;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Ordonnancier : chaque médicament sur liste (liste I = tableau A, liste II = tableau C, stupéfiants = tableau B)
 * délivré est inscrit au registre, avec un numéro d'inscription par délivrance (ORD-AAAA-NNNNNN).
 * Le registre est en lecture seule ; une vente annulée y est marquée.
 */
@Service
@RequiredArgsConstructor
public class RxRegisterService {

    /** Tableaux soumis à l'ordonnancier. */
    public static final Set<DrugSchedule> LISTED = Set.of(DrugSchedule.A, DrugSchedule.B, DrugSchedule.C);
    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");

    public record EntryResponse(UUID id, String registerNumber, Instant dispensedAt, UUID saleId, String saleNumber,
                                String patientName, String patientAddress, UUID prescriberId, String prescriberName,
                                String prescriberSpecialty, LocalDate rxDate, String rxReference, UUID productId,
                                String productName, String drugSchedule, String mode, int quantity, String lotNumbers,
                                String dispensedBy, boolean voided, Instant voidedAt, String voidReason) {
        static EntryResponse of(RxRegisterEntry e) {
            return new EntryResponse(e.getId(), e.getRegisterNumber(), e.getDispensedAt(), e.getSaleId(), e.getSaleNumber(),
                    e.getPatientName(), e.getPatientAddress(), e.getPrescriberId(), e.getPrescriberName(),
                    e.getPrescriberSpecialty(), e.getRxDate(), e.getRxReference(), e.getProductId(), e.getProductName(),
                    e.getDrugSchedule(), e.getMode(), e.getQuantity(), e.getLotNumbers(), e.getDispensedBy(), e.isVoided(),
                    e.getVoidedAt(), e.getVoidReason());
        }
    }

    public record PrescriberRequest(@NotBlank @Size(max = 160) String name, @Size(max = 100) String specialty,
                                    @Size(max = 40) String orderNumber, @Size(max = 40) String phone,
                                    @Size(max = 160) String facility, Boolean active) {
    }

    public record PrescriberResponse(UUID id, String name, String specialty, String orderNumber, String phone,
                                     String facility, boolean active, Instant createdAt) {
        static PrescriberResponse of(Prescriber p) {
            return new PrescriberResponse(p.getId(), p.getName(), p.getSpecialty(), p.getOrderNumber(), p.getPhone(),
                    p.getFacility(), p.isActive(), p.getCreatedAt());
        }
    }

    private final RxRegisterRepository entries;
    private final PrescriberRepository prescribers;
    private final DocumentNumberService numbers;
    private final AuditService audit;

    /**
     * Contrôle avant la vente : pour un stupéfiant, le patient et le prescripteur sont obligatoires
     * (pour les listes I et II, l'inscription est faite avec ce qui est connu).
     */
    public void check(List<SaleLine> lines, Map<UUID, Product> products, SaleDtos.PrescriptionRequest rx,
                      String customerName) {
        boolean narcotic = lines.stream().map(l -> l.getProductId() == null ? null : products.get(l.getProductId()))
                .anyMatch(p -> p != null && p.getDrugSchedule() == DrugSchedule.B);
        if (!narcotic) {
            return;
        }
        String patient = patientOf(rx, customerName);
        String prescriber = rx == null ? null : blankToNull(rx.prescriber());
        if (patient == null || (prescriber == null && (rx == null || rx.prescriberId() == null))) {
            throw new ApiException(ErrorCode.RX_REGISTER_INCOMPLETE);
        }
    }

    /** Inscription des médicaments sur liste d'une vente terminée (même transaction que la vente). */
    @Transactional
    public String record(Sale sale, List<SaleLine> lines, Map<UUID, Product> products, SaleDtos.PrescriptionRequest rx,
                         String dispensedBy) {
        List<SaleLine> listed = lines.stream()
                .filter(l -> l.getProductId() != null && products.get(l.getProductId()) != null
                        && LISTED.contains(products.get(l.getProductId()).getDrugSchedule()))
                .toList();
        if (listed.isEmpty()) {
            return null;
        }
        String regNo = numbers.next(DocumentNumberService.DocType.ORD);
        Prescriber prescriber = rx == null || rx.prescriberId() == null ? null
                : prescribers.findById(rx.prescriberId()).orElse(null);
        String patient = patientOf(rx, sale.getCustomerName());
        Instant at = sale.getCompletedAt() == null ? Instant.now() : sale.getCompletedAt();
        for (SaleLine l : listed) {
            Product p = products.get(l.getProductId());
            RxRegisterEntry e = new RxRegisterEntry();
            e.setId(UUID.randomUUID());
            e.setRegisterNumber(regNo);
            e.setSaleId(sale.getId());
            e.setSaleNumber(sale.getNumber());
            e.setSaleLineId(l.getId());
            e.setDispensedAt(at);
            e.setPatientName(patient == null ? "Non renseigné" : patient);
            e.setPatientAddress(rx == null ? null : blankToNull(rx.patientAddress()));
            e.setPrescriberId(prescriber == null ? null : prescriber.getId());
            e.setPrescriberName(prescriber != null ? prescriber.getName() : rx == null ? null : blankToNull(rx.prescriber()));
            e.setPrescriberSpecialty(prescriber != null ? prescriber.getSpecialty()
                    : rx == null ? null : blankToNull(rx.prescriberSpecialty()));
            e.setRxDate(rx == null ? null : rx.rxDate());
            e.setRxReference(rx == null ? null : blankToNull(rx.number()));
            e.setProductId(p.getId());
            e.setProductName(l.getLabel());
            e.setDrugSchedule(p.getDrugSchedule().name());
            e.setMode(l.getMode());
            e.setQuantity(l.getQuantity());
            String lots = l.getAllocations() == null ? null : l.getAllocations().stream()
                    .map(SaleLine.Allocation::lotNumber).filter(x -> x != null && !x.isBlank()).distinct()
                    .collect(Collectors.joining(", "));
            e.setLotNumbers(lots == null || lots.isBlank() ? null : lots);
            e.setDispensedBy(dispensedBy);
            entries.save(e);
        }
        audit.record("RX_REGISTER_RECORDED", "Sale", sale.getId(), Map.of("registerNumber", regNo,
                "saleNumber", sale.getNumber(), "lines", listed.size()));
        return regNo;
    }

    /** Vente annulée : ses inscriptions restent au registre, marquées annulées. */
    @Transactional
    public void markVoided(UUID saleId, String reason) {
        List<RxRegisterEntry> list = entries.findBySaleId(saleId);
        Instant now = Instant.now();
        for (RxRegisterEntry e : list) {
            e.setVoided(true);
            e.setVoidedAt(now);
            e.setVoidReason(reason);
        }
        entries.saveAll(list);
    }

    @Transactional(readOnly = true)
    public PageResponse<EntryResponse> search(LocalDate from, LocalDate to, String schedule, String q, int page, int size) {
        Instant f = from == null ? null : from.atStartOfDay(DAKAR).toInstant();
        Instant t = to == null ? null : to.plusDays(1).atStartOfDay(DAKAR).toInstant();
        Pageable p = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 500));
        return PageResponse.of(entries.search(f, t, blankToNull(schedule), blankToNull(q), p), EntryResponse::of);
    }

    // ------------------------------------------------------------------ prescripteurs

    @Transactional(readOnly = true)
    public List<PrescriberResponse> listPrescribers() {
        return prescribers.findAllByOrderByNameAsc().stream().map(PrescriberResponse::of).toList();
    }

    @Transactional
    public PrescriberResponse savePrescriber(UUID id, PrescriberRequest req, String by) {
        Prescriber p = id == null ? new Prescriber()
                : prescribers.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (id == null) {
            p.setId(UUID.randomUUID());
            p.setCreatedBy(by);
        }
        p.setName(req.name().trim());
        p.setSpecialty(blankToNull(req.specialty()));
        p.setOrderNumber(blankToNull(req.orderNumber()));
        p.setPhone(blankToNull(req.phone()));
        p.setFacility(blankToNull(req.facility()));
        if (req.active() != null) {
            p.setActive(req.active());
        }
        prescribers.save(p);
        audit.record(id == null ? "PRESCRIBER_CREATED" : "PRESCRIBER_UPDATED", "Prescriber", p.getId(),
                Map.of("name", p.getName()));
        return PrescriberResponse.of(p);
    }

    private static String patientOf(SaleDtos.PrescriptionRequest rx, String customerName) {
        String p = rx == null ? null : blankToNull(rx.patientName());
        if (p == null && customerName != null && !customerName.isBlank() && !"Client de passage".equalsIgnoreCase(customerName)) {
            p = customerName.trim();
        }
        return p;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
