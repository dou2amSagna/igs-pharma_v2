package com.igspharma.pos.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface CustomerOrderRepository extends JpaRepository<CustomerOrder, UUID> {
    List<CustomerOrder> findTop500ByOrderByCreatedAtDesc();

    List<CustomerOrder> findTop500ByStatusInOrderByCreatedAtDesc(Collection<CustomerOrder.Status> statuses);
}
