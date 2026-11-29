package com.igspharma.notification;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** Notification dans l'application (cloche). */
@Getter
@Setter
@Entity
@Table(name = "notifications")
public class Notification extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID userId;
    private String messageType;
    @Column(nullable = false)
    private String priority = "NORMAL";
    @Column(nullable = false)
    private String title;
    private String body;
    private String link;
    private Instant readAt;
    @Column(nullable = false)
    private Instant createdAt;
}
