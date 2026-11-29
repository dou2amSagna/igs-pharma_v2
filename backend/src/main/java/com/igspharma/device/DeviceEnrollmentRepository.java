package com.igspharma.device;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface DeviceEnrollmentRepository extends JpaRepository<DeviceEnrollment, UUID> {
    Optional<DeviceEnrollment> findByTokenHash(String tokenHash);
}
