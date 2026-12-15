package com.igspharma.reference;

import com.igspharma.audit.AuditService;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * Codes article des grossistes (« CIP fournisseur ») entre le catalogue de référence et les pharmacies.
 * <ul>
 *     <li>récolte : un code saisi ou appris dans une pharmacie (fiche liée au référentiel, fournisseur lié à un grossiste
 *     du référentiel) entre au référentiel, si toutes les pharmacies qui le connaissent le donnent au même article ;</li>
 *     <li>pré-remplissage : chaque pharmacie reçoit, pour ses fiches liées et ses fournisseurs liés, les codes du
 *     référentiel qu'elle n'a pas encore (un code déjà saisi n'est jamais remplacé).</li>
 * </ul>
 * À appeler en contexte plateforme (contournement RLS) depuis la console.
 */
@Service
@RequiredArgsConstructor
public class SupplierCodeSyncService {

    @Schema(description = "Codes d'un grossiste du référentiel : nombre de codes et d'articles couverts")
    public record SupplierStat(String supplierCode, String supplierName, long codes, long products) {
    }

    @Schema(description = "Résultat de la synchronisation des codes fournisseurs")
    public record SyncResult(int harvested, int prefilled, List<SupplierStat> suppliers) {
    }

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    @Transactional(readOnly = true)
    public List<SupplierStat> stats() {
        return jdbc.query("""
                select gs.code, gs.name, count(c.id), count(distinct c.global_product_id)
                from global_suppliers gs left join global_product_codes c on c.supplier_id = gs.id and c.code_type = 'SUPPLIER'
                group by gs.id, gs.code, gs.name order by count(c.id) desc, gs.name
                """, (rs, i) -> new SupplierStat(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4)));
    }

    @Transactional
    public SyncResult sync(boolean harvest, boolean prefill) {
        int harvested = 0;
        int prefilled = 0;
        if (harvest) {
            harvested = jdbc.update("""
                    insert into global_product_codes (id, global_product_id, code_type, code, supplier_id)
                    select gen_random_uuid(), min(p.global_product_id::text)::uuid, 'SUPPLIER', psc.code, s.global_supplier_id
                    from product_supplier_codes psc
                    join products p on p.id = psc.product_id and p.global_product_id is not null and p.status <> 'MERGED'
                    join suppliers s on s.id = psc.supplier_id and s.global_supplier_id is not null
                    where not exists (select 1 from global_product_codes g where g.code_type = 'SUPPLIER'
                                        and g.supplier_id = s.global_supplier_id and g.code = psc.code)
                    group by s.global_supplier_id, psc.code
                    having count(distinct p.global_product_id) = 1
                    on conflict do nothing
                    """);
        }
        if (prefill) {
            prefilled = jdbc.update("""
                    insert into product_supplier_codes (id, tenant_id, product_id, supplier_id, code, updated_by)
                    select gen_random_uuid(), p.tenant_id, p.id, s.id, x.code, 'Référentiel IGS'
                    from products p
                    join suppliers s on s.tenant_id = p.tenant_id and s.global_supplier_id is not null
                    join lateral (select min(g.code) as code from global_product_codes g
                                  where g.global_product_id = p.global_product_id and g.code_type = 'SUPPLIER'
                                    and g.supplier_id = s.global_supplier_id) x on x.code is not null
                    where p.global_product_id is not null and p.status <> 'MERGED'
                    on conflict do nothing
                    """);
        }
        audit.record("REFERENCE_SUPPLIER_CODES_SYNC", "GlobalSupplier", null,
                Map.of("harvested", harvested, "prefilled", prefilled));
        return new SyncResult(harvested, prefilled, stats());
    }
}
