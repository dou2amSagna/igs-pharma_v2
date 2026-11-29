package com.igspharma.platform.currency;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.util.UUID;

/** Billet ou pièce d'une devise, utilisé pour le comptage de caisse. */
@Getter
@Setter
@Entity
@Table(name = "currency_denominations")
public class CurrencyDenomination {

    public enum Kind { BANKNOTE, COIN }

    @Id
    @GeneratedValue
    @UuidGenerator
    private UUID id;
    @Column(nullable = false)
    private String currencyCode;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind;
    @Column(nullable = false)
    private long value;
    @Column(nullable = false)
    private String label;
    @Column(nullable = false)
    private int sortOrder;
    @Column(nullable = false)
    private boolean inCirculation = true;
}
