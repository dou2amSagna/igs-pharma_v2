package com.igspharma.hr.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface HrSettingsRepository extends JpaRepository<HrSettings, UUID> {
    Optional<HrSettings> findFirstBy();
}
