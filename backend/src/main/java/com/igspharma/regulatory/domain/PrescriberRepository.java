package com.igspharma.regulatory.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PrescriberRepository extends JpaRepository<Prescriber, UUID> {
    List<Prescriber> findAllByOrderByNameAsc();
}
