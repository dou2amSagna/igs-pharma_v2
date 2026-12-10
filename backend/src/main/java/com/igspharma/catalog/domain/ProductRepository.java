package com.igspharma.catalog.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Filtré par la RLS sur la pharmacie courante. */
public interface ProductRepository extends JpaRepository<Product, UUID> {

    @Query("""
            select p from Product p
            where (:q is null or lower(p.name) like lower(concat('%', cast(:q as string), '%'))
                   or lower(coalesce(p.dci, '')) like lower(concat('%', cast(:q as string), '%'))
                   or lower(coalesce(p.internalCode, '')) = lower(cast(:q as string))
                   or exists (select 1 from ProductBarcode b where b.productId = p.id and b.code = :q)
                   or (:searchKeys is not null
                       and function('igs_attrs_search', p.attributes, cast(:searchKeys as string), cast(:q as string)) = true))
              and (:categoryId is null or p.categoryId = :categoryId)
              and (:shelfId is null or p.shelfId = :shelfId)
              and (:status is null or p.status = :status)
              and (:attrFilter is null or function('igs_attrs_match', p.attributes, cast(:attrFilter as string)) = true)
            """)
    Page<Product> search(@Param("q") String q, @Param("categoryId") UUID categoryId, @Param("shelfId") UUID shelfId,
                         @Param("status") CatalogEnums.ProductStatus status, @Param("attrFilter") String attrFilter,
                         @Param("searchKeys") String searchKeys, Pageable pageable);

    @Query("select p from Product p where exists (select 1 from ProductBarcode b where b.productId = p.id and b.code = :code)")
    Optional<Product> findByBarcode(@Param("code") String code);

    Optional<Product> findByInternalCodeIgnoreCase(String internalCode);

    Optional<Product> findByGlobalProductId(UUID globalProductId);

    Optional<Product> findFirstByNameIgnoreCase(String name);

    /** Article repris d'un autre logiciel (ex. « v1:123 » pour IGS v1). */
    Optional<Product> findByLegacyRef(String legacyRef);

    Page<Product> findByCompletenessLessThanAndStatus(short completeness, CatalogEnums.ProductStatus status,
                                                      Pageable pageable);

    List<Product> findByStatus(CatalogEnums.ProductStatus status);

    /**
     * Synchronisation des postes : articles modifiés, dont un lot a bougé ou dont la réserve a changé (rangement,
     * réassort du rayon) depuis {@code since}.
     */
    @Query(value = """
            select p.* from products p
            where p.updated_at > :since
               or exists (select 1 from batches b where b.product_id = p.id and b.updated_at > :since)
               or exists (select 1 from product_reserves r where r.product_id = p.id and r.updated_at > :since)
            """, countQuery = """
            select count(*) from products p
            where p.updated_at > :since
               or exists (select 1 from batches b where b.product_id = p.id and b.updated_at > :since)
               or exists (select 1 from product_reserves r where r.product_id = p.id and r.updated_at > :since)
            """, nativeQuery = true)
    Page<Product> changedSince(@Param("since") java.time.Instant since, Pageable pageable);

    boolean existsByGlobalProductId(UUID globalProductId);

    @Query("select p.globalProductId from Product p where p.globalProductId is not null")
    List<UUID> findLinkedGlobalProductIds();
}
