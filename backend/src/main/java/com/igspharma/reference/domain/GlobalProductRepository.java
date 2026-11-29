package com.igspharma.reference.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface GlobalProductRepository extends JpaRepository<GlobalProduct, UUID> {

    @Query(value = """
            select p from GlobalProduct p
            where (:q is null or lower(p.designation) like lower(concat('%', cast(:q as string), '%'))
                   or lower(coalesce(p.dci, '')) like lower(concat('%', cast(:q as string), '%'))
                   or exists (select 1 from GlobalProductCode c where c.globalProduct = p and c.code = :q))
              and (:categoryId is null or p.categoryId = :categoryId)
              and (:status is null or p.status = :status)
            """)
    Page<GlobalProduct> search(@Param("q") String q, @Param("categoryId") UUID categoryId,
                               @Param("status") GlobalProduct.Status status, Pageable pageable);

    @Query("select distinct p from GlobalProduct p join p.codes c where c.code = :code")
    List<GlobalProduct> findByCode(@Param("code") String code);

    List<GlobalProduct> findByCategoryIdIn(List<UUID> categoryIds);

    List<GlobalProduct> findByStatus(GlobalProduct.Status status);

    @Query("select p from GlobalProduct p where lower(p.designation) = lower(:designation) order by p.createdAt")
    List<GlobalProduct> findByDesignation(@Param("designation") String designation);
}
