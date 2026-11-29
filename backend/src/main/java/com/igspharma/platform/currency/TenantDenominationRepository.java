package com.igspharma.platform.currency;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface TenantDenominationRepository extends JpaRepository<TenantDenomination, TenantDenomination.Key> {
    List<TenantDenomination> findByTenantId(UUID tenantId);

    @Query("""
            select d from CurrencyDenomination d, TenantDenomination td
            where td.denominationId = d.id and td.tenantId = :tenantId and td.enabled = true
            order by td.sortOrder, d.sortOrder
            """)
    List<CurrencyDenomination> findEnabledForTenant(@Param("tenantId") UUID tenantId);

    @Modifying
    @Query("delete from TenantDenomination td where td.tenantId = :tenantId")
    void deleteByTenantId(@Param("tenantId") UUID tenantId);
}
