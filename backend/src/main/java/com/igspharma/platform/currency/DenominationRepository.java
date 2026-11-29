package com.igspharma.platform.currency;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface DenominationRepository extends JpaRepository<CurrencyDenomination, UUID> {
    List<CurrencyDenomination> findByCurrencyCodeOrderBySortOrder(String currencyCode);

    boolean existsByCurrencyCodeAndKindAndValue(String currencyCode, CurrencyDenomination.Kind kind, long value);
}
