package com.igspharma.pos;

import com.igspharma.common.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Year;

/**
 * Numérotation continue des documents par pharmacie, type et année (ex. V-2026-000123).
 * L'incrément est atomique (INSERT … ON CONFLICT … RETURNING) et fait partie de la transaction.
 */
@Service
@RequiredArgsConstructor
public class DocumentNumberService {

    /** Préfixes : V vente, HV hors visa, PF proforma, AV avoir, SH session de caisse, ORD ordonnancier… */
    public enum DocType { V, HV, PF, AV, SH, BC, BL, RF, DP, FF, FT, ORD, CC, DSP, CG, AVS, CT, BUL, EC, CTL, FAC, CR, BAV, PR, RG }

    private final JdbcTemplate jdbc;

    public String next(DocType type) {
        int year = Year.now().getValue();
        Long value = jdbc.queryForObject("""
                insert into document_sequences (tenant_id, doc_type, year, last_value) values (?, ?, ?, 1)
                on conflict (tenant_id, doc_type, year)
                do update set last_value = document_sequences.last_value + 1
                returning last_value
                """, Long.class, TenantContext.requireTenantId(), type.name(), year);
        int width = type == DocType.SH ? 5 : 6;
        return type.name() + "-" + year + "-" + String.format("%0" + width + "d", value);
    }
}
