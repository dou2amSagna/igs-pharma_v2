package com.igspharma.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** Email en file d'envoi (envoi asynchrone avec nouvelles tentatives). */
@Getter
@Setter
@Entity
@Table(name = "email_outbox")
public class EmailMessage {

    public enum Status { PENDING, SENT, FAILED }

    @Id
    private UUID id;
    private UUID tenantId;
    private String messageType;
    @Column(nullable = false)
    private String toAddress;
    @Column(nullable = false)
    private String subject;
    @Column(nullable = false)
    private String bodyHtml;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING;
    @Column(nullable = false)
    private int attempts;
    private String lastError;
    @Column(nullable = false)
    private Instant createdAt;
    private Instant sentAt;
    /** Nom affiché de l'expéditeur (« Pharmacie X via IGS Pharma ») ; null : celui de MAIL_FROM. */
    private String fromName;
    /** Adresse de réponse (celle de la pharmacie) ; null : MAIL_REPLY_TO. */
    private String replyTo;
    /** Document transmis (Sale, PayerInvoice, Payer...) et auteur de l'envoi, pour l'historique. */
    private String refType;
    private String refId;
    private String sentBy;
}
