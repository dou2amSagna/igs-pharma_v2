package com.igspharma.hr;

import com.igspharma.hr.domain.Leave;
import com.igspharma.hr.domain.LeaveRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Absences du personnel (congés, maladie…) vues par le planning et la paie : accordées ou demandées. */
@Service
@RequiredArgsConstructor
public class LeaveCalendar {

    /** Absence : salarié, période, type, accordée (sinon demandée). */
    public record Absence(UUID employeeId, LocalDate from, LocalDate to, String kind, boolean approved) {
    }

    private final LeaveRepository leaves;

    /** Absences accordées ou en attente qui chevauchent la période. */
    @Transactional(readOnly = true)
    public List<Absence> between(LocalDate from, LocalDate to) {
        return leaves.overlapping(List.of(Leave.Status.APPROVED, Leave.Status.PENDING), from, to).stream()
                .map(l -> new Absence(l.getEmployeeId(), l.getDateFrom(), l.getDateTo(), l.getType(),
                        l.getStatus() == Leave.Status.APPROVED))
                .toList();
    }
}
