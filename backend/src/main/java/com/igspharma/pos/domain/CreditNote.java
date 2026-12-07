package com.igspharma.pos.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Avoir (retour client). */
@Getter
@Setter
@Entity
@Table(name = "credit_notes")
public class CreditNote extends TenantScoped {
    public record Line(UUID saleLineId, UUID productId, String label, String mode, int quantity, long amount) {
    }

    /** Part du remboursement passée par un mode (CASH, WAVE, ORANGE_MONEY… ou CUSTOMER_CREDIT). */
    public record Refund(String method, long amount) {
    }

    /** Mode d'un avoir remboursé par plusieurs modes (le détail est dans {@link #refundSplit}). */
    public static final String MIXED = "MIXED";

    /**
     * SQL : détail du remboursement d'un avoir {@code cn}, avec repli sur le mode unique pour un avoir enregistré
     * sans détail (jsonb : [{"method", "amount"}]).
     */
    public static final String SPLIT_SQL = """
            (case when jsonb_array_length(cn.refund_split) = 0
                  then jsonb_build_array(jsonb_build_object('method', cn.refund_method, 'amount', cn.total))
                  else cn.refund_split end)""";

    @Id
    private UUID id;
    @Column(nullable = false)
    private String number;
    @Column(nullable = false)
    private UUID saleId;
    private UUID sessionId;
    @Column(nullable = false)
    private String reason;
    @Column(nullable = false)
    private long total;
    @Column(nullable = false)
    private String refundMethod;
    @Column(nullable = false)
    private boolean restocked;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<Line> lines = new ArrayList<>();
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<Refund> refundSplit = new ArrayList<>();
    private String createdBy;
    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    /** Détail du remboursement par mode (un avoir ancien sans détail : tout sur son mode). */
    public List<Refund> refunds() {
        return refundSplit == null || refundSplit.isEmpty() ? List.of(new Refund(refundMethod, total)) : refundSplit;
    }

    /** Montant remboursé par un mode donné. */
    public long refundedBy(String method) {
        return refunds().stream().filter(r -> method.equals(r.method())).mapToLong(Refund::amount).sum();
    }
}
