package com.igspharma.pos.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ThirdPartyPayerRepository extends JpaRepository<ThirdPartyPayer, UUID> {
    List<ThirdPartyPayer> findAllByOrderByName();
}
