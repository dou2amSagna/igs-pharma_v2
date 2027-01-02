package com.igspharma.pos;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.pos.domain.Counter;
import com.igspharma.pos.domain.CounterRepository;
import com.igspharma.pos.domain.DispensingTicket;
import com.igspharma.pos.domain.DispensingTicketRepository;
import com.igspharma.pos.domain.PosEnums.SaleStatus;
import com.igspharma.pos.domain.Sale;
import com.igspharma.pos.domain.SaleLine;
import com.igspharma.pos.domain.SaleLineRepository;
import com.igspharma.pos.domain.SaleRepository;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Comptoirs et file de dispensation. Le pharmacien met un panier en attente sur un comptoir (vente HELD) et peut
 * envoyer un ticket de préparation ; le caissier encaisse le panier. Un comptoir dont le panier n'est plus en
 * attente (encaissé ou annulé) redevient libre à la lecture suivante.
 */
@Service
@RequiredArgsConstructor
public class CounterService {

    public record CounterRequest(@NotBlank @Size(max = 30) String number, @Size(max = 60) String area,
                                 @Min(1) Integer capacity, @Size(max = 300) String notes, Boolean active) {
    }

    public record OpenSale(UUID id, String number, String customerName, long total, int lines, Instant createdAt,
                           String cashierName) {
    }

    public record CounterResponse(UUID id, String number, String area, int capacity, Counter.Status status,
                                  UUID currentSaleId, String notes, boolean active, OpenSale openSale) {
    }

    public record StatusRequest(@NotNull Counter.Status status) {
    }

    /** Panier mis (ou transféré) sur ce comptoir ; saleId null : libérer le comptoir. */
    public record AssignRequest(UUID saleId) {
    }

    public record TicketLineRequest(@NotBlank @Size(max = 250) String name, @Size(max = 40) String quantity,
                                    @Size(max = 200) String notes, boolean rx) {
    }

    /** Ticket : lignes fournies, ou reprises de la vente (saleId). */
    public record TicketRequest(UUID saleId, @Size(max = 30) String counterNumber, List<TicketLineRequest> lines,
                                @Size(max = 500) String notes) {
    }

    public record TicketStatusRequest(@NotNull DispensingTicket.Status status) {
    }

    public record TicketResponse(UUID id, String number, UUID saleId, String saleNumber, String counterNumber,
                                 List<DispensingTicket.Line> lines, DispensingTicket.Status status, String notes,
                                 Instant createdAt, String createdBy, Instant updatedAt, String updatedBy) {
        static TicketResponse of(DispensingTicket t) {
            return new TicketResponse(t.getId(), t.getNumber(), t.getSaleId(), t.getSaleNumber(), t.getCounterNumber(),
                    t.getLines(), t.getStatus(), t.getNotes(), t.getCreatedAt(), t.getCreatedBy(), t.getUpdatedAt(),
                    t.getUpdatedBy());
        }
    }

    private static final EnumSet<DispensingTicket.Status> ACTIVE =
            EnumSet.of(DispensingTicket.Status.PENDING, DispensingTicket.Status.PREPARING, DispensingTicket.Status.READY);

    private final CounterRepository counters;
    private final DispensingTicketRepository tickets;
    private final SaleRepository sales;
    private final SaleLineRepository saleLines;
    private final DocumentNumberService numbers;
    private final AuditService audit;

    // ------------------------------------------------------------------ comptoirs

    @Transactional
    public List<CounterResponse> board() {
        return counters.findByActiveTrueOrderByAreaAscNumberAsc().stream().map(this::refreshAndMap).toList();
    }

    @Transactional
    public CounterResponse save(UUID id, CounterRequest req) {
        String number = req.number().trim();
        Counter same = counters.findByNumberIgnoreCase(number).filter(c -> !c.getId().equals(id)).orElse(null);
        // comptoir supprimé (désactivé) puis recréé sous le même nom : il est remis en service
        boolean revived = id == null && same != null && !same.isActive();
        if (same != null && !revived) {
            throw new ApiException(ErrorCode.CONFLICT, "Le comptoir « " + number + " » existe déjà.");
        }
        Counter c = revived ? same : id == null ? new Counter() : load(id);
        if (revived) {
            c.setActive(true);
        } else if (id == null) {
            c.setId(UUID.randomUUID());
        }
        c.setNumber(number);
        c.setArea(blank(req.area()));
        c.setCapacity(req.capacity() == null ? 1 : req.capacity());
        c.setNotes(blank(req.notes()));
        if (req.active() != null) {
            if (!req.active() && openSale(c) != null) {
                throw new ApiException(ErrorCode.CONFLICT, "Ce comptoir a un panier en attente : encaissez-le ou transférez-le d'abord.");
            }
            c.setActive(req.active());
        }
        counters.save(c);
        audit.record(id == null ? "COUNTER_CREATED" : "COUNTER_UPDATED", "Counter", c.getId(), Map.of("number", number));
        return refreshAndMap(c);
    }

    @Transactional
    public CounterResponse setStatus(UUID id, Counter.Status status) {
        Counter c = load(id);
        if (status == Counter.Status.AVAILABLE && openSale(c) != null) {
            throw new ApiException(ErrorCode.CONFLICT, "Ce comptoir a un panier en attente : encaissez-le ou transférez-le d'abord.");
        }
        c.setStatus(status);
        if (status == Counter.Status.AVAILABLE) {
            c.setCurrentSaleId(null);
        }
        counters.save(c);
        audit.record("COUNTER_STATUS", "Counter", c.getId(), Map.of("number", c.getNumber(), "status", status.name()));
        return refreshAndMap(c);
    }

    /** Met un panier en attente sur ce comptoir (transfert : il quitte son ancien comptoir). */
    @Transactional
    public CounterResponse assign(UUID id, UUID saleId) {
        Counter c = load(id);
        if (saleId == null) {
            return setStatus(id, Counter.Status.AVAILABLE);
        }
        Sale s = sales.findById(saleId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (s.getStatus() != SaleStatus.HELD) {
            throw new ApiException(ErrorCode.SALE_STATE, "Seul un panier en attente se place sur un comptoir.");
        }
        Sale other = openSale(c);
        if (other != null && !other.getId().equals(saleId)) {
            throw new ApiException(ErrorCode.CONFLICT, "Le comptoir « " + c.getNumber() + " » est occupé par un autre panier.");
        }
        for (Counter previous : counters.findByCurrentSaleId(saleId)) {
            if (!previous.getId().equals(id)) {
                previous.setCurrentSaleId(null);
                previous.setStatus(Counter.Status.AVAILABLE);
                counters.save(previous);
            }
        }
        c.setCurrentSaleId(saleId);
        c.setStatus(Counter.Status.OCCUPIED);
        counters.save(c);
        for (DispensingTicket t : tickets.findBySaleId(saleId)) {
            if (ACTIVE.contains(t.getStatus())) {
                t.setCounterNumber(c.getNumber());
                tickets.save(t);
            }
        }
        audit.record("COUNTER_ASSIGNED", "Counter", c.getId(), Map.of("number", c.getNumber(), "sale", String.valueOf(s.getId())));
        return refreshAndMap(c);
    }

    // ------------------------------------------------------------ file de dispensation

    @Transactional(readOnly = true)
    public List<TicketResponse> tickets(boolean activeOnly) {
        return (activeOnly ? tickets.findTop300ByStatusInOrderByCreatedAtDesc(ACTIVE) : tickets.findTop300ByOrderByCreatedAtDesc())
                .stream().map(TicketResponse::of).toList();
    }

    @Transactional
    public TicketResponse createTicket(TicketRequest req) {
        DispensingTicket t = new DispensingTicket();
        t.setId(UUID.randomUUID());
        t.setNumber(numbers.next(DocumentNumberService.DocType.DSP));
        t.setCounterNumber(blank(req.counterNumber()));
        t.setNotes(blank(req.notes()));
        t.setCreatedBy(TenantContext.actorName());
        if (req.saleId() != null) {
            Sale s = sales.findById(req.saleId()).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
            t.setSaleId(s.getId());
            t.setSaleNumber(s.getNumber() == null ? "Panier " + s.getId().toString().substring(0, 8).toUpperCase() : s.getNumber());
            if (t.getCounterNumber() == null) {
                counters.findByCurrentSaleId(s.getId()).stream().findFirst().ifPresent(c -> t.setCounterNumber(c.getNumber()));
            }
        }
        if (req.lines() != null && !req.lines().isEmpty()) {
            req.lines().forEach(l -> t.getLines().add(new DispensingTicket.Line(l.name(), blank(l.quantity()), blank(l.notes()), l.rx())));
        } else if (req.saleId() != null) {
            for (SaleLine l : saleLines.findBySaleIdOrderByLineNo(req.saleId())) {
                t.getLines().add(new DispensingTicket.Line(l.getLabel(), l.getQuantity() + ("UNIT".equals(l.getMode()) ? " (détail)" : ""),
                        null, l.isRxRequired()));
            }
        }
        if (t.getLines().isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Ticket vide : aucune ligne à préparer.");
        }
        tickets.save(t);
        audit.record("DISPENSING_TICKET_CREATED", "DispensingTicket", t.getId(), Map.of("number", t.getNumber()));
        return TicketResponse.of(t);
    }

    @Transactional
    public TicketResponse setTicketStatus(UUID id, DispensingTicket.Status status) {
        DispensingTicket t = tickets.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        t.setStatus(status);
        t.setUpdatedAt(Instant.now());
        t.setUpdatedBy(TenantContext.actorName());
        tickets.save(t);
        audit.record("DISPENSING_TICKET_" + status.name(), "DispensingTicket", t.getId(), Map.of("number", t.getNumber()));
        return TicketResponse.of(t);
    }

    // ------------------------------------------------------------------ outils

    /** Panier en attente porté par le comptoir (null s'il a été encaissé ou annulé). */
    private Sale openSale(Counter c) {
        if (c.getCurrentSaleId() == null) {
            return null;
        }
        return sales.findById(c.getCurrentSaleId()).filter(s -> s.getStatus() == SaleStatus.HELD).orElse(null);
    }

    private CounterResponse refreshAndMap(Counter c) {
        Sale s = openSale(c);
        if (s == null && (c.getCurrentSaleId() != null || c.getStatus() == Counter.Status.OCCUPIED)) {
            c.setCurrentSaleId(null);
            c.setStatus(Counter.Status.AVAILABLE);
            counters.save(c);
        }
        OpenSale open = s == null ? null : new OpenSale(s.getId(), s.getNumber(), s.getCustomerName(), s.getTotal(),
                saleLines.findBySaleIdOrderByLineNo(s.getId()).size(), s.getCreatedAt(), s.getCashierName());
        return new CounterResponse(c.getId(), c.getNumber(), c.getArea(), c.getCapacity(), c.getStatus(), c.getCurrentSaleId(),
                c.getNotes(), c.isActive(), open);
    }

    private Counter load(UUID id) {
        return counters.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
