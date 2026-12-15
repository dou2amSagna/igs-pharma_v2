package com.igspharma.pos.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface AccountMovementRepository extends JpaRepository<AccountMovement, UUID> {
    List<AccountMovement> findByAccountTypeAndAccountIdOrderByCreatedAt(PosEnums.AccountType type, UUID accountId);

    List<AccountMovement> findBySessionId(UUID sessionId);

    List<AccountMovement> findByAccountTypeOrderByCreatedAt(PosEnums.AccountType type);

    List<AccountMovement> findBySaleId(UUID saleId);

    @Query("""
            select coalesce(sum(case when m.type = com.igspharma.pos.domain.PosEnums.AccountMovementType.CHARGE then m.amount
                                     when m.type = com.igspharma.pos.domain.PosEnums.AccountMovementType.ADJUSTMENT then m.amount
                                     else -m.amount end), 0)
            from AccountMovement m where m.accountType = :type and m.accountId = :accountId
            """)
    long balance(@Param("type") PosEnums.AccountType type, @Param("accountId") UUID accountId);
}
