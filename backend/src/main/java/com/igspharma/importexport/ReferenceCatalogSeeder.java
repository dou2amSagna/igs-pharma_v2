package com.igspharma.importexport;

import com.igspharma.audit.AuditService;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.reference.domain.ReferenceValue;
import com.igspharma.reference.domain.ReferenceValueRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Charge une seule fois le catalogue de base (export IGS v1 converti par
 * {@code scripts/v1/convert-igs-v1-catalog.mjs}) dans le référentiel global. Les fiches existantes
 * (même code-barres ou même désignation) sont mises à jour, jamais dupliquées. Un marqueur dans
 * {@code reference_values} (liste SEED) évite de recharger à chaque démarrage.
 */
@Slf4j
@Component
@Order(2)
public class ReferenceCatalogSeeder implements ApplicationRunner {

    static final String RESOURCE = "reference/igs-v1/catalogue-base.csv";
    static final String MARKER_LIST = "SEED";
    /** Version du catalogue livré : la changer recharge le catalogue (mise à jour sans doublon). */
    static final String MARKER_CODE = "IGS_V1_CATALOG_V2";
    private static final int CHUNK = 500;

    private final ImportProcessor processor;
    private final ReferenceValueRepository referenceValues;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final boolean enabled;

    public ReferenceCatalogSeeder(ImportProcessor processor, ReferenceValueRepository referenceValues, AuditService audit,
                                  PlatformTransactionManager txManager,
                                  @Value("${igs.reference.seed-catalog:true}") boolean enabled) {
        this.processor = processor;
        this.referenceValues = referenceValues;
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            return;
        }
        TenantContext.run(TenantContext.system(null, null).withBypass(), this::seed);
    }

    /** @return nombre de fiches créées ou mises à jour, -1 si déjà chargé */
    int seed() {
        if (Boolean.TRUE.equals(tx.execute(s -> referenceValues.existsByListTypeAndCode(MARKER_LIST, MARKER_CODE)))) {
            return -1;
        }
        List<Map<String, String>> rows;
        try (InputStream in = new ClassPathResource(RESOURCE).getInputStream()) {
            rows = Tabular.read(in.readAllBytes(), "catalogue-base.csv");
        } catch (IOException e) {
            log.warn("Catalogue de base introuvable ({}) : chargement ignoré", RESOURCE);
            return 0;
        }
        long start = System.currentTimeMillis();
        int inserted = 0;
        int updated = 0;
        int skipped = 0;
        // Par lots : un seul gros lot ralentirait Hibernate (contexte de persistance de plusieurs milliers d'entités)
        for (int from = 0; from < rows.size(); from += CHUNK) {
            List<Map<String, String>> chunk = rows.subList(from, Math.min(rows.size(), from + CHUNK));
            ImportProcessor.Stats stats = tx.execute(s -> processor.process(ImportJob.Type.GLOBAL_PRODUCTS, chunk, "SEED"));
            inserted += stats.inserted();
            updated += stats.updated();
            skipped += stats.skipped();
            stats.errors().stream().limit(5).forEach(e -> log.warn("Catalogue de base, ligne ignorée : {}", e));
        }
        int ins = inserted;
        int upd = updated;
        int skp = skipped;
        tx.executeWithoutResult(s -> {
            ReferenceValue marker = new ReferenceValue();
            marker.setListType(MARKER_LIST);
            marker.setCode(MARKER_CODE);
            marker.setLabel("Catalogue de base IGS v1 chargé le " + LocalDate.now() + " (" + (ins + upd) + " fiches)");
            marker.setActive(false);
            referenceValues.save(marker);
            audit.record(null, "REFERENCE_CATALOG_SEEDED", "GlobalProduct", null,
                    Map.of("inserted", ins, "updated", upd, "skipped", skp));
        });
        log.info("Catalogue de base chargé : {} créées, {} mises à jour, {} ignorées en {} s", ins, upd, skp,
                (System.currentTimeMillis() - start) / 1000);
        return ins + upd;
    }
}
