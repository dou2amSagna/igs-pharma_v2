package com.igspharma.pos.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface DispensingTicketRepository extends JpaRepository<DispensingTicket, UUID> {
    List<DispensingTicket> findTop300ByOrderByCreatedAtDesc();

    List<DispensingTicket> findTop300ByStatusInOrderByCreatedAtDesc(Collection<DispensingTicket.Status> statuses);

    List<DispensingTicket> findBySaleId(UUID saleId);
}
