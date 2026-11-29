package com.igspharma.notification;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface EmailMessageRepository extends JpaRepository<EmailMessage, UUID> {
    List<EmailMessage> findByStatusAndAttemptsLessThanOrderByCreatedAt(EmailMessage.Status status, int maxAttempts,
                                                                        Pageable pageable);
}
