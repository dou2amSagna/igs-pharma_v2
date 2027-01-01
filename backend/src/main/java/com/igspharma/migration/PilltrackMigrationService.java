package com.igspharma.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogDtos.ProductRequest;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.catalog.domain.CatalogEnums.Location;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.ProductStatus;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductBarcode;
import com.igspharma.catalog.domain.ProductBarcodeRepository;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.pos.AccountService;
import com.igspharma.pos.domain.PosEnums.AccountMovementType;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.PosEnums.CustomerKind;
import com.igspharma.purchasing.SupplierService;
import com.igspharma.purchasing.domain.Supplier;
import com.igspharma.purchasing.domain.SupplierRepository;
import com.igspharma.stock.StockService;
import com.igspharma.stock.domain.Batch;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.igspharma.migration.PilltrackArchive.date;
import static com.igspharma.migration.PilltrackArchive.decimal;
import static com.igspharma.migration.PilltrackArchive.integer;
import static com.igspharma.migration.PilltrackArchive.key;
import static com.igspharma.migration.PilltrackArchive.money;
import static com.igspharma.migration.PilltrackArchive.yes;

/**
 * Reprise d'une pharmacie PillTrack à partir de son archive d'export (ZIP de CSV). Référence de chaque
 * ligne d'origine dans {@code legacy_ref} (« pilltrack:… ») : l'import est <b>rejouable</b> ; relancé avec
 * l'export du soir de la bascule, il ajoute ce qui manque (ventes, factures, sessions…) sans doublon, et
 * l'option {@code refreshStock} aligne le stock sur le nouvel export.
 * <ul>
 *   <li>vivant : rayons, articles (prix, seuils, détail, codes-barres, lien au référentiel), stock lot par lot
 *       (inventaire d'ouverture), fournisseurs, dettes fournisseurs, clients et soldes, prescripteurs ;</li>
 *   <li>historique : ventes et lignes (sans sortie de stock), paiements, avoirs, sessions de caisse,
 *       dépenses hors achats ;</li>
 *   <li>archive ({@code legacy_records}) : journal, mouvements de stock, commandes, inventaires, comptes
 *       clients, ordonnancier, et tout fichier sans équivalent natif.</li>
 * </ul>
 * Corrections : coût des ventes au détail calculé sur le prix de la boîte (cas du B/1000) ramené à l'unité ;
 * dépenses « Achats » écartées (doublon des factures fournisseurs). Les identifiants internes exportés à la
 * place de valeurs (dosage, catégorie, forme) ne sont pas repris.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PilltrackMigrationService {

    public static final String SOURCE = "pilltrack";
    static final String REF = "pilltrack:";
    /** Référence des soldes clients repris ; l'ancienne (nom du logiciel concurrent) reste reconnue pour ne rien reprendre deux fois. */
    static final String BALANCE_REF = "REPRISE-SOLDE";
    static final String LEGACY_BALANCE_REF = "REPRISE-PILLTRACK";
    /** Logiciel d'origine dans les textes que voit la pharmacie : jamais le nom d'un concurrent. */
    static final String OLD_SOFTWARE = "l'ancien logiciel";
    static final int MAX_ANOMALIES = 300;
    static final int FLUSH_EVERY = 100;
    private static final Pattern VOID = Pattern.compile("(?i)annul[ée]e le (\\d{2}/\\d{2}/\\d{4} \\d{2}:\\d{2})\\s*:?\\s*(.*)");
    private static final Pattern NUMERIC = Pattern.compile("\\d+");

    /** Fichiers gardés tels quels dans l'archive d'origine (consultation, export complet), y compris ceux repris en données IGS. */
    static final List<String> ARCHIVED = List.of("mouvements-stock.csv", "journal.csv", "commandes.csv", "commandes-lignes.csv",
            "inventaires.csv", "inventaires-comptages.csv", "comptes-clients.csv", "commandes-clients.csv", "ordonnancier.csv",
            "paiements-fournisseurs.csv", "caisses-mouvements.csv", "caisses-reprises.csv", "tresorerie-comptes.csv",
            "tresorerie-mouvements.csv", "credit-remboursements.csv", "charges-recurrentes.csv", "tiers-payant-organismes.csv",
            "tiers-payant-bordereaux.csv", "registre-du-personnel.csv", "conges-absences.csv", "pointages.csv", "livre-de-paie.csv",
            "personnel.csv");

    /**
     * @param apply          false : contrôle à blanc (tout est annulé, seul le rapport est renvoyé)
     * @param allProducts    reprendre aussi les fiches « Jamais reçu » sans aucun mouvement (sinon comptées seulement)
     * @param refreshStock   bascule : aligner les lots repris sur le stock du nouvel export
     * @param mobileMoney    moyen d'IGS pour « Mobile Money » de PillTrack : WAVE ou ORANGE_MONEY
     */
    public record Options(boolean apply, boolean allProducts, boolean refreshStock, String mobileMoney,
                          Map<String, Integer> unitFixes, String source) {
        public Options {
            mobileMoney = "ORANGE_MONEY".equalsIgnoreCase(mobileMoney) ? "ORANGE_MONEY" : "WAVE";
            // logiciel d'origine de l'archive au format PillTrack (Meditect est converti dans ce format avant la reprise)
            source = "MEDITECT".equalsIgnoreCase(source) ? "MEDITECT" : "PILLTRACK";
            Map<String, Integer> fixes = new HashMap<>();
            (unitFixes == null ? Map.<String, Integer>of() : unitFixes).forEach((k, v) -> {
                if (k != null && v != null && v >= 2) {
                    fixes.put(k.trim().toUpperCase(Locale.ROOT), v);
                }
            });
            unitFixes = Map.copyOf(fixes);
        }

        public Options(boolean apply, boolean allProducts, boolean refreshStock, String mobileMoney) {
            this(apply, allProducts, refreshStock, mobileMoney, Map.of());
        }

        public Options(boolean apply, boolean allProducts, boolean refreshStock, String mobileMoney,
                       Map<String, Integer> unitFixes) {
            this(apply, allProducts, refreshStock, mobileMoney, unitFixes, "PILLTRACK");
        }

        /** Préfixe des numéros repris (ventes, caisses, commandes…) : PT pour PillTrack, MD pour Meditect. */
        public String tag() {
            return "MEDITECT".equals(source) ? "MD" : "PT";
        }

        /** Nom du logiciel d'origine dans les notes et le rapport. */
        public String label() {
            return "MEDITECT".equals(source) ? "Meditect" : "PillTrack";
        }

        /**
         * Corrections « boîte vendue à l'unité » : {@code CODE:N[,CODE:N]} (ex. {@code PARACE9:100} : la boîte de
         * PARACE9 contient 100 unités vendues au prix public PillTrack).
         */
        public static Map<String, Integer> parseUnitFixes(String spec) {
            Map<String, Integer> out = new HashMap<>();
            if (spec == null || spec.isBlank()) {
                return out;
            }
            for (String part : spec.split("[,;\\s]+")) {
                String[] kv = part.split("[:=]");
                if (kv.length == 2 && kv[1].trim().matches("\\d{1,5}")) {
                    out.put(kv[0].trim().toUpperCase(Locale.ROOT), Integer.parseInt(kv[1].trim()));
                } else if (!part.isBlank()) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "unitFixes : « " + part + " » attendu CODE:N");
                }
            }
            return out;
        }
    }

    /** Contrôles chiffrés : valeur attendue (export PillTrack) et valeur reprise. */
    public record Check(String label, long expected, long imported) {
    }

    public record Report(boolean applied, long durationMs, String exportedAt, Map<String, Integer> source,
                         Map<String, Long> result, List<Check> checks, List<Map<String, String>> usersToCreate,
                         int anomalyCount, List<String> anomalies) {
    }

    private final ProductRepository products;
    private final ProductBarcodeRepository barcodes;
    private final CatalogService catalog;
    private final StockService stock;
    private final SupplierService supplierService;
    private final SupplierRepository suppliers;
    private final AccountService accounts;
    private final TenantRepository tenants;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager txManager;
    private final jakarta.persistence.EntityManager em;
    private final ObjectMapper mapper;

    /** Contexte d'une exécution. */
    private final class Run {
        final PilltrackArchive in;
        final Options opt;
        final ZoneId zone;
        final UUID tenantId = TenantContext.requireTenantId();
        final String actor = TenantContext.actorName();
        /** Préfixe des numéros repris et nom du logiciel d'origine (PillTrack ou Meditect). */
        final String tag;
        final String src;
        final Map<String, Long> result = new LinkedHashMap<>();
        final List<String> anomalies = new ArrayList<>();
        final Map<String, Long> silent = new LinkedHashMap<>();
        final Map<String, Product> productByKey = new HashMap<>();
        final Map<String, Product> productByCode = new HashMap<>();
        /** Articles corrigés « boîte vendue à l'unité » : unités par boîte. */
        final Map<UUID, Integer> unitFixed = new HashMap<>();
        final Map<String, UUID> supplierByKey = new HashMap<>();
        final Map<String, UUID> shelfByKey = new HashMap<>();
        final Map<String, UUID> saleByNumber = new HashMap<>();
        final Set<String> voidedSales = new HashSet<>();
        int anomalyCount;

        Run(PilltrackArchive in, Options opt, ZoneId zone) {
            this.in = in;
            this.opt = opt;
            this.zone = zone;
            this.tag = opt.tag();
            this.src = opt.label();
        }

        void count(String k, long n) {
            result.merge(k, n, Long::sum);
        }

        void anomaly(String m) {
            anomalyCount++;
            if (anomalies.size() < MAX_ANOMALIES) {
                anomalies.add(m);
            }
        }

        /** Anomalie répétitive : comptée, détaillée une seule fois dans le rapport. */
        void grouped(String m) {
            silent.merge(m, 1L, Long::sum);
        }
    }

    public Report run(byte[] zip, Options opt) {
        long start = System.currentTimeMillis();
        PilltrackArchive in = PilltrackArchive.parse(zip);
        String tz = tenants.findById(TenantContext.requireTenantId()).map(t -> t.getTimezone()).orElse(null);
        Run run = new Run(in, opt, ZoneId.of(tz == null ? "Africa/Dakar" : tz));
        List<Check> checks = new ArrayList<>();
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.setTimeout(1800);
        tx.executeWithoutResult(status -> {
            shelves(run);
            suppliers(run);
            products(run);
            stockLots(run);
            customers(run);
            prescribers(run);
            supplierInvoices(run);
            supplierPayments(run);
            purchaseOrders(run);
            inventories(run);
            sales(run);
            creditNotes(run);
            rxRegister(run);
            customerOrders(run);
            customerAccountHistory(run);
            cashSessions(run);
            expenses(run);
            archive(run);
            em.flush();
            checks.addAll(checks(run));
            if (opt.apply()) {
                audit.record("PILLTRACK_MIGRATION", "Tenant", run.tenantId, Map.of("result", run.result,
                        "anomalies", run.anomalyCount + run.silent.size(), "exportedAt", String.valueOf(in.exportedAt())));
            } else {
                status.setRollbackOnly();
            }
        });
        run.silent.forEach((m, n) -> run.anomaly(m + " (" + n + " ligne" + (n > 1 ? "s" : "") + ")"));
        return new Report(opt.apply(), System.currentTimeMillis() - start, in.exportedAt(), in.counts(), run.result, checks,
                users(in), run.anomalyCount, run.anomalies);
    }

    // ------------------------------------------------------------------ rayons et fournisseurs

    private void shelves(Run run) {
        for (var s : catalog.listShelves()) {
            run.shelfByKey.put(key(s.name()), s.id());
            run.shelfByKey.put(key(s.code()), s.id());
        }
        for (Map<String, String> r : run.in.rows("rayons.csv")) {
            String name = r.get("Rayon");
            if (name == null || run.shelfByKey.containsKey(key(name))) {
                continue;
            }
            String code = cut(key(name).replace(' ', '-'), 30);
            boolean store = Optional.ofNullable(r.get("Type")).map(t -> key(t).contains("RESERVE")).orElse(false);
            UUID id = catalog.saveShelf(null, new CatalogDtos.ShelfRequest(code.isEmpty() ? "RAYON" : code, cut(name, 100),
                    store ? Location.STOREROOM : Location.SALES_FLOOR, true)).id();
            run.shelfByKey.put(key(name), id);
            run.count("rayonsCrees", 1);
        }
    }

    private void suppliers(Run run) {
        supplierService.ensureFromReference();
        List<Supplier> existing = new ArrayList<>(suppliers.findAllByOrderByName());
        for (Map<String, String> f : run.in.rows("fournisseurs.csv")) {
            String name = f.get("Nom");
            if (name == null) {
                continue;
            }
            String k = key(name);
            Supplier s = existing.stream().filter(x -> key(x.getName()).equals(k) || key(x.getCode()).equals(k)
                    || key(x.getName()).startsWith(k + " ") || k.startsWith(key(x.getName()) + " ")).findFirst().orElse(null);
            if (s == null) {
                s = new Supplier();
                String code = cut(k.replace(' ', '-'), 24);
                s.setCode(existing.stream().anyMatch(x -> x.getCode().equalsIgnoreCase(code)) ? cut(code, 20) + "-PT" : code);
                s.setName(cut(name, 150));
                run.count("fournisseursCrees", 1);
                existing.add(s);
            } else {
                run.count("fournisseursExistants", 1);
            }
            if (s.getPhone() == null) {
                s.setPhone(cut(f.get("Téléphone"), 40));
            }
            if (s.getEmail() == null && f.get("E-mail") != null && f.get("E-mail").contains("@")) {
                s.setEmail(cut(f.get("E-mail"), 160));
            }
            int terms = integer(f.get("Délai de paiement (jours)"));
            if (terms > 0) {
                s.setPaymentTermsDays(terms);
            }
            if (f.get("Contact") != null && s.getNotes() == null) {
                s.setNotes(cut("Contact : " + f.get("Contact"), 1000));
            }
            s.setActive(!"non".equalsIgnoreCase(f.get("Actif")));
            suppliers.save(s);
            run.supplierByKey.put(k, s.getId());
        }
        em.flush();
        run.supplierByKey.forEach((k, id) -> jdbc.update("update suppliers set legacy_ref = ? where id = ? and legacy_ref is null",
                cut(REF + k, 80), id));
    }

    private UUID supplierId(Run run, String name) {
        if (name == null) {
            return null;
        }
        UUID id = run.supplierByKey.get(key(name));
        if (id == null) {
            List<UUID> ids = jdbc.queryForList("select id from suppliers where upper(name) = ? or upper(code) = ? limit 1", UUID.class,
                    key(name), key(name));
            id = ids.isEmpty() ? null : ids.get(0);
            if (id != null) {
                run.supplierByKey.put(key(name), id);
            }
        }
        return id;
    }

    // ------------------------------------------------------------------ articles

    static String productKey(String name, String dosage) {
        return key(name) + "|" + (dosage == null ? "" : dosage.trim());
    }

    private void products(Run run) {
        Set<String> used = new HashSet<>();
        for (String f : List.of("stock.csv", "dispensations-lignes.csv", "commandes-lignes.csv", "inventaires-comptages.csv",
                "mouvements-stock.csv")) {
            run.in.rows(f).forEach(r -> {
                used.add(productKey(r.get("Médicament"), r.get("Dosage")));
                if (r.get("Code") != null) {
                    used.add("code:" + r.get("Code").toUpperCase(Locale.ROOT));
                }
            });
        }
        Map<String, UUID> byLegacy = new HashMap<>();
        Map<String, UUID> byCode = new HashMap<>();
        Map<String, UUID> byName = new HashMap<>();
        jdbc.query("select id, legacy_ref, internal_code, upper(name) from products", rs -> {
            UUID id = rs.getObject(1, UUID.class);
            if (rs.getString(2) != null) {
                byLegacy.put(rs.getString(2), id);
            }
            if (rs.getString(3) != null) {
                byCode.put(rs.getString(3).toUpperCase(Locale.ROOT), id);
            }
            byName.putIfAbsent(rs.getString(4), id);
        });
        Map<String, UUID> barcodeOwner = new HashMap<>();
        jdbc.query("select code, product_id from product_barcodes", rs -> {
            barcodeOwner.put(rs.getString(1), rs.getObject(2, UUID.class));
        });
        Map<String, UUID> globalByCode = new HashMap<>();
        jdbc.query("select code, global_product_id from global_product_codes where code_type <> 'INTERNAL'", rs -> {
            globalByCode.putIfAbsent(rs.getString(1), rs.getObject(2, UUID.class));
        });
        Map<String, UUID> globalByName = new HashMap<>();
        jdbc.query("select upper(designation), id from global_products where status = 'ACTIVE'", rs -> {
            globalByName.putIfAbsent(key(rs.getString(1)), rs.getObject(2, UUID.class));
        });
        Map<UUID, UUID> linkedGlobal = new HashMap<>();
        jdbc.query("select global_product_id, id from products where global_product_id is not null", rs -> {
            linkedGlobal.put(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class));
        });
        Set<String> seenCodes = new HashSet<>();
        int n = 0;
        for (Map<String, String> r : run.in.rows("catalogue.csv")) {
            String name = r.get("Médicament");
            if (name == null) {
                continue;
            }
            String pkey = productKey(name, r.get("Dosage"));
            boolean neverReceived = "jamais reçu".equalsIgnoreCase(Optional.ofNullable(r.get("Statut")).orElse(""));
            boolean usedCode = r.get("Code") != null && used.contains("code:" + r.get("Code").toUpperCase(Locale.ROOT));
            if (!used.contains(pkey) && !usedCode && neverReceived && !run.opt.allProducts()) {
                run.count("articlesJamaisRecusNonRepris", 1);
                continue;
            }
            if (++n % FLUSH_EVERY == 0) {
                em.flush();
                em.clear();
            }
            String code = cut(r.get("Code"), 40);
            String legacy = productLegacyRef(code, pkey);
            UUID existingId = Optional.ofNullable(byLegacy.get(legacy))
                    .or(() -> Optional.ofNullable(code == null ? null : byCode.get(code.toUpperCase(Locale.ROOT)))
                            .filter(id -> !byLegacy.containsValue(id)))
                    .or(() -> Optional.ofNullable(byName.get(name.trim().toUpperCase(Locale.ROOT))).filter(id -> !byLegacy.containsValue(id)))
                    .orElse(null);
            Product p = existingId == null ? null : products.findById(existingId).orElse(null);
            boolean creation = p == null;
            if (creation) {
                p = new Product();
            } else if (p.getLegacyRef() != null && p.getUpdatedBy() != null && !p.getUpdatedBy().equals(run.actor)) {
                // rejeu : fiche déjà reprise puis modifiée dans IGS (prix, unités par boîte…) : la pharmacie a la main
                run.productByKey.put(pkey, p);
                if (code != null) {
                    run.productByCode.put(code.toUpperCase(Locale.ROOT), p);
                    Integer kept = run.opt.unitFixes().get(code.toUpperCase(Locale.ROOT));
                    if (kept != null) {
                        run.unitFixed.put(p.getId(), kept);
                    }
                }
                run.count("articlesModifiesDansIgsConserves", 1);
                continue;
            }
            String dosage = r.get("Dosage");
            if (dosage != null && NUMERIC.matcher(dosage).matches()) {
                run.grouped("Dosage " + run.src + " exporté sous forme de code numérique : non repris (à compléter depuis le référentiel)");
                dosage = null;
            }
            if (r.get("Catégorie") != null && NUMERIC.matcher(r.get("Catégorie")).matches()) {
                run.grouped("Catégorie " + run.src + " exportée sous forme de code numérique : non reprise");
            }
            // décision du titulaire (06/12/2026) : les taux de TVA de PillTrack sont conservés tels quels
            BigDecimal vat = Optional.ofNullable(decimal(r.get("TVA %"))).orElse(BigDecimal.ZERO);
            if (vat.signum() < 0 || vat.compareTo(BigDecimal.valueOf(100)) > 0) {
                run.anomaly("Taux de TVA " + run.src + " invalide (" + vat + " %) remplacé par 0 % : « " + name + " »");
                vat = BigDecimal.ZERO;
            } else if (vat.signum() != 0 && vat.compareTo(BigDecimal.valueOf(18)) != 0) {
                run.grouped("Taux de TVA " + run.src + " de " + vat.stripTrailingZeros().toPlainString() + " % conservé tel quel");
            }
            long purchase = Math.max(0, money(r.get("Prix d’achat")));
            long sale = Math.max(0, money(r.get("Prix public")));
            int upb = integer(r.get("Unités par boîte"));
            long unitPrice = money(r.get("Prix à l’unité"));
            Integer fix = code == null ? null : run.opt.unitFixes().get(code.toUpperCase(Locale.ROOT));
            String unitSetup = null;
            if (fix != null) {
                // boîte achetée entière mais vendue à l'unité au « prix public » PillTrack : détail activé
                upb = fix;
                unitPrice = sale;
                sale = sale * fix;
                run.count("articlesCorrigesBoiteUnite", 1);
            } else if (sale == 0) {
                run.anomaly("Prix public absent : « " + name + " »");
            } else if (purchase >= 5 * sale) {
                // stock repris en boîtes ; l'article est bloqué à la vente tant que le conditionnement n'est pas réglé
                unitSetup = "Prix d'achat de la boîte " + purchase + " pour un prix public de " + sale
                        + " : vérifier le nombre d'unités par boîte (et le prix à l'unité) avant de le vendre";
                run.anomaly("Conditionnement à configurer avant la vente : « " + name + " » (code " + code + ", achat " + purchase
                        + ", prix public " + sale + ") ; stock repris en boîtes");
                run.count("articlesAConfigurerAvantVente", 1);
            } else if (purchase > sale) {
                run.anomaly("Prix d'achat " + purchase + " > prix public " + sale + " : « " + name + " »");
            }
            boolean retail = upb >= 2 && unitPrice > 0;
            int min = Math.max(0, integer(r.get("Seuil minimum")));
            int max = Math.max(0, integer(r.get("Stock maximum")));
            if (max == 0 && min > 0) {
                // PillTrack laisse souvent le stock maximum vide ; IGS exige max ≥ min (décision : 5 × le minimum)
                run.grouped("Stock maximum absent dans " + run.src + " : fixé à 5 fois le seuil minimum");
                max = min * 5;
            } else if (min > max) {
                int t = min;
                min = max;
                max = t;
            }
            Set<String> codes = new LinkedHashSet<>();
            if (r.get("Codes-barres") != null) {
                for (String c : r.get("Codes-barres").split("[,;|\\s]+")) {
                    String d = c.replaceAll("\\D", "");
                    if (d.length() >= 7) {
                        codes.add(d);
                    }
                }
            }
            String internal = code;
            if (internal != null && !seenCodes.add(internal.toUpperCase(Locale.ROOT))) {
                run.anomaly("Code « " + internal + " » en double dans le catalogue " + run.src + " : non repris sur « " + name + " »");
                internal = null;
            }
            UUID ownerOfCode = internal == null ? null : byCode.get(internal.toUpperCase(Locale.ROOT));
            if (ownerOfCode != null && (p.getId() == null || !ownerOfCode.equals(p.getId()))) {
                internal = null;
            }
            Product self = p;
            java.util.function.Predicate<UUID> free = x -> x != null
                    && (!linkedGlobal.containsKey(x) || (self.getId() != null && linkedGlobal.get(x).equals(self.getId())));
            UUID gid = codes.stream().map(globalByCode::get).filter(free).findFirst()
                    .or(() -> Optional.ofNullable(globalByName.get(key(name))).filter(free))
                    .orElse(creation ? null : p.getGlobalProductId());
            ProductRequest req = new ProductRequest(cut(name.trim(), 250), internal, cut(r.get("DCI"), 250),
                    cut(dosage, 100), creation ? null : p.getForm(), creation ? null : p.getPackaging(),
                    creation ? null : p.getLaboratory(), creation ? null : p.getCategoryId(),
                    Optional.ofNullable(r.get("Rayon")).map(x -> run.shelfByKey.get(key(x))).orElse(creation ? null : p.getShelfId()),
                    schedule(r.get("Liste")), null, false, null, vat, purchase, sale, retail, retail ? upb : 1,
                    retail ? cut(Optional.ofNullable(r.get("Unité au détail")).orElse("unité").toLowerCase(Locale.ROOT), 40) : null,
                    retail ? unitPrice : null, min, max, true, null, null, gid, null);
            try {
                catalog.apply(p, req, creation);
            } catch (ApiException e) {
                run.anomaly("Article non repris « " + name + " » : " + e.getMessage());
                run.count("articlesIgnores", 1);
                continue;
            }
            p.setLegacyRef(legacy);
            if (!yes(Optional.ofNullable(r.get("Actif")).orElse("oui"))) {
                p.setStatus(ProductStatus.INACTIVE);
            }
            if (unitSetup != null && (creation || p.isUnitSetupRequired())) {
                p.setUnitSetupRequired(true); // un article déjà revu par la pharmacie (rejeu) n'est pas rebloqué
                p.setUnitSetupNote(cut(unitSetup, 300));
            } else if (fix != null) {
                p.setUnitSetupRequired(false);
                p.setUnitSetupNote(null);
            }
            products.save(p);
            byLegacy.put(legacy, p.getId());
            if (internal != null) {
                byCode.put(internal.toUpperCase(Locale.ROOT), p.getId());
            }
            if (p.getGlobalProductId() != null) {
                linkedGlobal.put(p.getGlobalProductId(), p.getId());
                run.count("articlesLiesAuReferentiel", 1);
            }
            run.count(creation ? "articlesCrees" : "articlesMisAJour", 1);
            for (String c : codes) {
                if (barcodeOwner.containsKey(c)) {
                    if (!barcodeOwner.get(c).equals(p.getId())) {
                        run.anomaly("Code-barres " + c + " déjà attribué à un autre article : non repris sur « " + name + " »");
                    }
                    continue;
                }
                ProductBarcode b = new ProductBarcode();
                b.setProductId(p.getId());
                b.setCodeType(c.length() == 7 ? CodeType.CIP : CodeType.EAN);
                b.setCode(c);
                barcodes.save(b);
                barcodeOwner.put(c, p.getId());
                run.count("codesBarres", 1);
            }
            if (creation) {
                catalog.recordPrice(p);
            }
            catalog.updateCompleteness(p);
            run.productByKey.put(pkey, p);
            if (code != null) {
                run.productByCode.put(code.toUpperCase(Locale.ROOT), p);
            }
            if (fix != null) {
                run.unitFixed.put(p.getId(), fix);
            }
        }
        em.flush();
    }

    /**
     * Référence d'origine d'un article (products.legacy_ref : 60 caractères). Un libellé trop long (archive sans code
     * article, comme Meditect) est remplacé par son empreinte, stable d'un export à l'autre.
     */
    static String productLegacyRef(String code, String pkey) {
        String ref = REF + (code != null ? "code:" + code : pkey);
        return ref.length() <= 60 ? ref : REF + "h:" + hash(Map.of("article", ref));
    }

    private static DrugSchedule schedule(String liste) {
        String k = key(liste);
        return switch (k) {
            case "LISTE I", "LISTE 1", "A" -> DrugSchedule.A;
            case "LISTE II", "LISTE 2", "B" -> DrugSchedule.B;
            // B = stupéfiants dans toute l'application (registre compris) ; ST veut dire « sans tableau »
            case "STUPEFIANT", "STUPEFIANTS" -> DrugSchedule.B;
            default -> DrugSchedule.NONE;
        };
    }

    /** Article repris pour une ligne (nom + dosage d'origine), rechargé après un vidage du contexte JPA. */
    private Product product(Run run, String name, String dosage) {
        return product(run, null, name, dosage);
    }

    /** Par le code d'abord (PillTrack a souvent plusieurs fiches de même nom : OMEPRA20107, -2, -3…), puis nom + dosage. */
    private Product product(Run run, String code, String name, String dosage) {
        Product p = code == null ? null : run.productByCode.get(code.toUpperCase(Locale.ROOT));
        if (p == null) {
            p = run.productByKey.get(productKey(name, dosage));
        }
        if (p == null) {
            return null;
        }
        return em.contains(p) ? p : products.findById(p.getId()).orElse(null);
    }

    // ------------------------------------------------------------------ stock

    /** Quantités voulues d'un lot (par lot et péremption). */
    private record LotTarget(String lot, LocalDate expiry, long boxes, long units, long cost) {
        LotTarget plus(LotTarget o) {
            return new LotTarget(lot, expiry, boxes + o.boxes, units + o.units, Math.max(cost, o.cost));
        }
    }

    /**
     * Lot PillTrack : son numéro s'il existe, sinon « PT-date de réception » ; deux réceptions de même péremption à des coûts
     * différents restent deux lots (sinon le dernier coût s'appliquerait à toutes les boîtes).
     */
    private static String lotName(Map<String, String> r, String tag) {
        if (r.get("Lot") != null) {
            return cut(r.get("Lot"), 60);
        }
        LocalDate received = date(r.get("Reçu le"));
        return received == null ? null : tag + "-" + received.format(java.time.format.DateTimeFormatter.ofPattern("ddMMyyyy"));
    }

    private void stockLots(Run run) {
        Set<UUID> withStock = new HashSet<>(jdbc.queryForList("select distinct product_id from batches", UUID.class));
        Map<UUID, Map<String, LotTarget>> target = new LinkedHashMap<>();
        for (Map<String, String> r : run.in.rows("stock.csv")) {
            Product p = product(run, r.get("Code"), r.get("Médicament"), r.get("Dosage"));
            if (p == null) {
                run.anomaly("Lot d'un article absent du catalogue repris : « " + r.get("Médicament") + " »");
                continue;
            }
            int boxes = Math.max(0, integer(r.get("Boîtes")));
            int units = Math.max(0, integer(r.get("Vrac (unités)")));
            long cost = Math.max(0, money(r.get("Coût unitaire")));
            long value = money(r.get("Valeur (achat)"));
            long computed = boxes * cost + (p.effectiveUnitsPerBox() > 1 ? Math.round((double) units * cost / p.effectiveUnitsPerBox()) : 0);
            if (Math.abs(computed - value) > Math.max(2, value / 100)) {
                run.anomaly("Valeur du lot incohérente (" + value + " exportée, " + computed + " recalculée) : « " + p.getName()
                        + " » — vérifier le coût boîte / unité");
            }
            LocalDate expiry = date(r.get("Péremption"));
            if (expiry != null && expiry.isBefore(LocalDate.now(run.zone))) {
                run.grouped("Lot repris déjà périmé (à sortir du stock)");
            }
            String lot = lotName(r, run.tag);
            target.computeIfAbsent(p.getId(), k -> new LinkedHashMap<>()).merge(lot + "|" + expiry,
                    new LotTarget(lot, expiry, boxes, units, cost), LotTarget::plus);
            if (withStock.contains(p.getId())) {
                if (!run.opt.refreshStock()) {
                    run.count("lotsDejaRepris", 1);
                }
                continue;
            }
            if (boxes + units > 0) {
                Batch b = stock.receiveInternal(p, lot, expiry, boxes, units, cost > 0 ? cost : null, null,
                        MovementType.OPENING, "Reprise de " + OLD_SOFTWARE, "MIGRATION", SOURCE);
                LocalDate received = date(r.get("Reçu le"));
                if (received != null) {
                    b.setReceivedAt(received.atStartOfDay(run.zone).toInstant());
                }
                run.count("lotsOuverture", 1);
            }
        }
        em.flush();
        if (run.opt.refreshStock()) {
            refreshStock(run, target, withStock);
        }
    }

    /** Bascule : chaque lot d'un article repris prend la quantité du nouvel export (écart tracé en mouvement). */
    private void refreshStock(Run run, Map<UUID, Map<String, LotTarget>> target, Set<UUID> previouslyStocked) {
        Set<UUID> imported = new LinkedHashSet<>();
        run.productByKey.values().forEach(p -> imported.add(p.getId()));
        run.productByCode.values().forEach(p -> imported.add(p.getId()));
        for (UUID productId : imported) {
            if (!previouslyStocked.contains(productId)) {
                continue; // stock créé par cette exécution : déjà juste
            }
            Map<String, LotTarget> want = target.getOrDefault(productId, Map.of());
            List<Map<String, Object>> lots = jdbc.queryForList(
                    "select id, lot_number, expiry_date, sealed_boxes, loose_units from batches where product_id = ?", productId);
            Set<String> done = new HashSet<>();
            for (Map<String, Object> b : lots) {
                LocalDate exp = b.get("expiry_date") == null ? null : ((Date) b.get("expiry_date")).toLocalDate();
                String k = b.get("lot_number") + "|" + exp;
                LotTarget w = done.add(k) ? want.get(k) : null;
                long tb = w == null ? 0 : w.boxes();
                long tu = w == null ? 0 : w.units();
                int db = (int) tb - ((Number) b.get("sealed_boxes")).intValue();
                int du = (int) tu - ((Number) b.get("loose_units")).intValue();
                if (db != 0 || du != 0) {
                    jdbc.update("update batches set sealed_boxes = ?, loose_units = ?, updated_at = now() where id = ?", tb, tu, b.get("id"));
                    movement(run, productId, (UUID) b.get("id"), db, du, "Alignement sur l'export de " + OLD_SOFTWARE + " (bascule)");
                    run.count("lotsAlignes", 1);
                }
            }
            for (Map.Entry<String, LotTarget> e : want.entrySet()) {
                LotTarget w = e.getValue();
                if (!done.contains(e.getKey()) && w.boxes() + w.units() > 0) {
                    Product p = products.findById(productId).orElseThrow();
                    stock.receiveInternal(p, w.lot(), w.expiry(), (int) w.boxes(), (int) w.units(), w.cost() > 0 ? w.cost() : null, null,
                            MovementType.INVENTORY, "Alignement sur l'export de " + OLD_SOFTWARE + " (bascule)", "MIGRATION", SOURCE);
                    run.count("lotsAjoutesALaBascule", 1);
                }
            }
        }
    }

    private void movement(Run run, UUID productId, UUID batchId, int boxes, int units, String comment) {
        jdbc.update("""
                insert into stock_movements (tenant_id, product_id, batch_id, movement_type, boxes_delta, units_delta, reason,
                                             comment, reference_type, reference_id, user_name, created_at)
                values (?, ?, ?, 'INVENTORY', ?, ?, 'REPRISE', ?, 'MIGRATION', ?, ?, now())
                """, run.tenantId, productId, batchId, boxes, units, comment, SOURCE, run.actor);
    }

    // ------------------------------------------------------------------ clients, prescripteurs

    private void customers(Run run) {
        for (Map<String, String> c : run.in.rows("patients.csv")) {
            String name = c.get("Nom");
            if (name == null) {
                continue;
            }
            String legacy = cut(REF + "patient:" + key(name) + "|" + Optional.ofNullable(c.get("Téléphone")).orElse(""), 80);
            List<UUID> found = jdbc.queryForList("select id from customers where legacy_ref = ?", UUID.class, legacy);
            if (found.isEmpty()) {
                // client repris sans sa référence d'origine (avant correctif) : retrouvé par nom et téléphone, référence complétée
                found = jdbc.queryForList("""
                        select id from customers where legacy_ref is null and upper(name) = upper(?) and coalesce(phone, '') = ?
                        order by created_at limit 1
                        """, UUID.class, cut(name, 160), Optional.ofNullable(cut(c.get("Téléphone"), 40)).orElse(""));
                found.forEach(x -> jdbc.update("update customers set legacy_ref = ? where id = ?", legacy, x));
            }
            UUID id;
            if (found.isEmpty()) {
                String notes = join("Repris de " + OLD_SOFTWARE, c.get("Note"),
                        c.get("Organisme") == null ? null : "Organisme : " + c.get("Organisme") + Optional.ofNullable(c.get("N° d’adhérent"))
                                .map(x -> " (n° " + x + ")").orElse(""),
                        yes(c.get("Membre du personnel")) ? "Membre du personnel" : null);
                id = accounts.saveCustomer(null, new AccountService.CustomerRequest(cut(name, 160), null, cut(c.get("Téléphone"), 40),
                        null, null, cut(c.get("Adresse"), 300), CustomerKind.INDIVIDUAL, Math.max(0, money(c.get("Plafond de crédit"))),
                        true, cut(notes, 1000)), true).id();
                em.flush(); // écrit le client avant de lui poser sa référence d'origine en SQL
                jdbc.update("update customers set legacy_ref = ? where id = ?", legacy, id);
                run.count("clientsCrees", 1);
                if (c.get("Organisme") != null) {
                    run.anomaly("Tiers payant de « " + name + " » (" + c.get("Organisme") + ") à rattacher à la main : noté sur la fiche");
                }
            } else {
                id = found.get(0);
                run.count("clientsExistants", 1);
            }
            Long already = jdbc.queryForObject("select count(*) from account_movements where account_id = ? and reference in (?, ?)",
                    Long.class, id, BALANCE_REF, LEGACY_BALANCE_REF);
            if (already != null && already > 0) {
                continue;
            }
            long owes = money(c.get("Doit"));
            long credit = money(c.get("Avoir (gardé pour lui)"));
            if (owes > 0) {
                accounts.movement(AccountType.CUSTOMER, id, AccountMovementType.CHARGE, owes, null, BALANCE_REF, null, null,
                        "Dette reprise de " + OLD_SOFTWARE);
                run.count("dettesClients", owes);
            }
            if (credit > 0) {
                accounts.movement(AccountType.CUSTOMER, id, AccountMovementType.CREDIT, credit, null, BALANCE_REF, null, null,
                        "Avoir repris de " + OLD_SOFTWARE);
                run.count("avoirsClients", credit);
            }
        }
    }

    private void prescribers(Run run) {
        for (Map<String, String> r : run.in.rows("prescripteurs.csv")) {
            if (r.get("Nom") == null) {
                continue;
            }
            int n = jdbc.update("""
                    insert into prescribers (id, tenant_id, name, specialty, order_number, phone, active, created_at, created_by, legacy_ref)
                    values (?, ?, ?, ?, ?, ?, true, now(), ?, ?)
                    on conflict (tenant_id, legacy_ref) where legacy_ref is not null do nothing
                    """, UUID.randomUUID(), run.tenantId, cut(r.get("Nom"), 160), cut(r.get("Détail"), 100), cut(r.get("N° d’ordre"), 40),
                    cut(r.get("Téléphone"), 40), run.actor, cut(REF + "prescripteur:" + key(r.get("Nom")), 80));
            run.count(n > 0 ? "prescripteursCrees" : "prescripteursExistants", 1);
        }
    }

    // ------------------------------------------------------------------ factures fournisseurs

    private void supplierInvoices(Run run) {
        for (Map<String, String> r : run.in.rows("factures-fournisseurs.csv")) {
            UUID supplier = supplierId(run, r.get("Fournisseur"));
            if (supplier == null) {
                run.anomaly("Facture fournisseur non reprise (fournisseur inconnu) : " + r.get("Fournisseur") + " " + r.get("Référence"));
                continue;
            }
            String ref = r.get("Référence");
            if (ref == null) {
                ref = "SANS-REF-" + Optional.ofNullable(r.get("Émise le")).orElse("").replace("/", "") + "-" + money(r.get("Montant"));
                run.grouped("Facture fournisseur sans référence dans " + run.src + " : reprise avec la référence « SANS-REF-date-montant »");
            }
            // clé stable : fournisseur + référence + date + montant (PillTrack accepte deux factures de même référence)
            String legacy = cut(REF + "facture:" + key(r.get("Fournisseur")) + "|" + ref + "|" + r.get("Émise le") + "|"
                    + money(r.get("Montant")), 80);
            Long exists = jdbc.queryForObject("select count(*) from supplier_invoices where legacy_ref = ?", Long.class, legacy);
            if (exists != null && exists > 0) {
                run.count("facturesFournisseursExistantes", 1);
                continue;
            }
            String number = cut(ref, 60);
            for (int i = 2; Optional.ofNullable(jdbc.queryForObject("""
                    select count(*) from supplier_invoices where supplier_id = ? and supplier_invoice_number = ? and status <> 'CANCELLED'
                    """, Long.class, supplier, number)).orElse(0L) > 0; i++) {
                number = cut(ref, 55) + "-" + i;
                if (i == 2) {
                    run.anomaly("Référence de facture « " + ref + " » en double chez " + r.get("Fournisseur") + " : reprise sous « " + number + " »");
                }
            }
            ref = number;
            long total = money(r.get("Montant"));
            long vat = money(r.get("dont TVA"));
            long paid = Math.min(total, Math.max(0, money(r.get("Payé"))));
            LocalDate issued = Optional.ofNullable(date(r.get("Émise le"))).orElse(LocalDate.now(run.zone));
            jdbc.update("""
                    insert into supplier_invoices (id, tenant_id, number, supplier_id, supplier_invoice_number, invoice_date, due_date,
                                                   total_ht, total_vat, total_ttc, paid_amount, status, notes, created_at, created_by, legacy_ref)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), ?, ?)
                    """, UUID.randomUUID(), run.tenantId, cut(run.tag + "-" + ref, 30), supplier, cut(ref, 60), Date.valueOf(issued),
                    Optional.ofNullable(date(r.get("Échéance"))).map(Date::valueOf).orElse(null), total - vat, vat, total, paid,
                    paid >= total ? "PAID" : paid > 0 ? "PARTIAL" : "UNPAID", cut(join("Reprise de " + OLD_SOFTWARE, r.get("Note")), 1000),
                    run.actor, legacy);
            run.count("facturesFournisseurs", 1);
            run.count("resteAPayerFournisseurs", total - paid);
        }
    }

    // ------------------------------------------------------------------ ventes (historique)

    private String method(Run run, String label) {
        String k = key(label);
        if (k.contains("ESPECE")) {
            return "CASH";
        }
        if (k.contains("WAVE")) {
            return "WAVE";
        }
        if (k.contains("ORANGE")) {
            return "ORANGE_MONEY";
        }
        if (k.contains("FREE")) {
            return "FREE_MONEY";
        }
        if (k.contains("MOBILE")) {
            return run.opt.mobileMoney();
        }
        if (k.contains("CARTE")) {
            return "CARD";
        }
        if (k.contains("CHEQUE")) {
            return "CHEQUE";
        }
        if (k.contains("VIREMENT")) {
            return "TRANSFER";
        }
        if (k.contains("CREDIT")) {
            return "CREDIT";
        }
        return null;
    }

    private void sales(Run run) {
        jdbc.query("select legacy_ref, id from sales where legacy_ref like 'pilltrack:%'", rs -> {
            run.saleByNumber.put(rs.getString(1).substring(REF.length()), rs.getObject(2, UUID.class));
        });
        Map<String, List<Map<String, String>>> lines = group(run.in.rows("dispensations-lignes.csv"), "Dispensation");
        Map<String, List<Map<String, String>>> pays = group(run.in.rows("dispensations-paiements.csv"), "Dispensation");
        Map<String, UUID> customerByName = new HashMap<>();
        jdbc.query("select upper(name), id from customers", rs -> {
            customerByName.putIfAbsent(key(rs.getString(1)), rs.getObject(2, UUID.class));
        });
        long caNet = 0;
        List<Object[]> lineRows = new ArrayList<>();
        List<Object[]> payRows = new ArrayList<>();
        for (Map<String, String> d : run.in.rows("dispensations.csv")) {
            String number = d.get("Numéro");
            if (number == null) {
                continue;
            }
            Matcher vm = VOID.matcher(Optional.ofNullable(d.get("Annulée")).orElse(""));
            boolean voided = d.get("Annulée") != null && !"non".equalsIgnoreCase(d.get("Annulée"));
            if (voided) {
                run.voidedSales.add(number);
            }
            if (run.saleByNumber.containsKey(number)) {
                run.count("ventesDejaReprises", 1);
                continue;
            }
            Instant at = Optional.ofNullable(PilltrackArchive.instant(d.get("Date"), run.zone)).orElse(Instant.now());
            long total = money(d.get("Total TTC"));
            long discount = Math.max(0, money(d.get("Remise")));
            long payer = Math.max(0, money(d.get("Part de l’organisme")));
            long credit = Math.max(0, money(d.get("À crédit")));
            UUID saleId = UUID.randomUUID();
            long cost = 0;
            int lineNo = 0;
            for (Map<String, String> l : lines.getOrDefault(number, List.of())) {
                int qty = integer(l.get("Quantité"));
                if (qty <= 0) {
                    continue;
                }
                Product p = product(run, l.get("Médicament"), l.get("Dosage"));
                // article corrigé « boîte vendue à l'unité » : PillTrack notait « boîte » une unité
                boolean unit = !key(l.get("Dispensé à")).startsWith("BOITE") || (p != null && run.unitFixed.containsKey(p.getId()));
                long lineTotal = money(l.get("Total TTC"));
                long lineCost = Math.max(0, money(l.get("Coût d’achat")));
                int upb = p == null ? 1 : Math.max(1, p.getUnitsPerBox());
                if (unit && lineCost > lineTotal && lineTotal > 0) {
                    // coût de la boîte appliqué à chaque unité (B/1000) : ramené au coût d'une unité
                    long fixed = p != null && upb > 1 ? Math.round((double) lineCost / upb) : lineCost;
                    if (fixed != lineCost) {
                        run.anomaly("Coût corrigé (boîte → unité) : vente " + number + ", « " + l.get("Médicament") + " » "
                                + lineCost + " → " + fixed);
                        run.count("coutsCorriges", lineCost - fixed);
                        lineCost = fixed;
                    }
                }
                if (lineTotal > 0 && lineCost > 3 * lineTotal) {
                    run.anomaly("Coût anormal non corrigé : vente " + number + ", « " + l.get("Médicament") + " » coût " + lineCost
                            + " pour " + lineTotal);
                }
                cost += lineCost;
                String dosage = l.get("Dosage");
                String label = cut(l.get("Médicament") + (dosage != null && !NUMERIC.matcher(dosage).matches() ? " " + dosage : ""), 250);
                BigDecimal vat = Optional.ofNullable(decimal(l.get("TVA %"))).orElse(BigDecimal.ZERO);
                lineRows.add(new Object[]{UUID.randomUUID(), run.tenantId, saleId, ++lineNo, p == null ? null : p.getId(), label,
                        unit ? "UNIT" : "BOX", qty, money(l.get("Prix unitaire")), Math.max(0, money(l.get("Remise"))), lineTotal,
                        vat, Math.round((double) lineCost / qty)});
                if (p == null) {
                    run.grouped("Ligne de vente d'un article non repris (gardée avec son libellé, sans lien au catalogue)");
                }
            }
            String reason = d.get("Motif de la remise");
            jdbc.update("""
                    insert into sales (id, tenant_id, number, kind, status, cashier_name, customer_id, customer_name, subtotal, discount_total,
                                       total, payer_amount, patient_amount, paid_amount, cost_total, notes, void_reason, voided_by, voided_at,
                                       completed_at, created_at, created_by, legacy_ref)
                    values (?, ?, ?, 'SALE', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, saleId, run.tenantId, cut(run.tag + "-" + number, 30), voided ? "VOIDED" : "COMPLETED", cut(d.get("Encaissée par"), 160),
                    d.get("Client") == null ? null : customerByName.get(key(d.get("Client"))), cut(d.get("Client"), 160), total + discount,
                    discount, total, payer, total - payer, Math.max(0, total - credit), cost,
                    cut(join("Reprise de " + OLD_SOFTWARE, reason == null ? null : "Motif de remise : " + reason,
                            d.get("Organisme") == null ? null : "Organisme : " + d.get("Organisme")), 1000),
                    voided ? cut(vm.matches() ? vm.group(2) : d.get("Annulée"), 300) : null, voided ? "Ancien logiciel" : null,
                    voided && vm.matches() ? Timestamp.from(PilltrackArchive.instant(vm.group(1), run.zone)) : null,
                    Timestamp.from(at), Timestamp.from(at), cut(d.get("Préparée par"), 160), cut(REF + number, 80));
            run.saleByNumber.put(number, saleId);
            run.count(voided ? "ventesAnnulees" : "ventes", 1);
            if (!voided) {
                caNet += total;
            }
            long paidRows = 0;
            for (Map<String, String> pm : pays.getOrDefault(number, List.of())) {
                long amount = money(pm.get("Montant"));
                String m = method(run, pm.get("Moyen"));
                if (amount <= 0 || m == null) {
                    continue;
                }
                payRows.add(new Object[]{UUID.randomUUID(), run.tenantId, saleId, m, amount, cut(pm.get("Référence"), 100),
                        Timestamp.from(Optional.ofNullable(PilltrackArchive.instant(pm.get("Date"), run.zone)).orElse(at))});
                paidRows += amount;
            }
            String single = method(run, d.get("Paiement"));
            if (paidRows == 0 && single != null && total - credit > 0) {
                payRows.add(new Object[]{UUID.randomUUID(), run.tenantId, saleId, single, total - credit, null, Timestamp.from(at)});
            }
            if (credit > 0) {
                payRows.add(new Object[]{UUID.randomUUID(), run.tenantId, saleId, "CREDIT", credit, null, Timestamp.from(at)});
            }
            if (payer > 0) {
                payRows.add(new Object[]{UUID.randomUUID(), run.tenantId, saleId, "THIRD_PARTY", payer, null, Timestamp.from(at)});
            }
        }
        jdbc.batchUpdate("""
                insert into sale_lines (id, tenant_id, sale_id, line_no, product_id, label, mode, quantity, unit_price, discount_amount,
                                        line_total, vat_rate, unit_cost)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, lineRows);
        jdbc.batchUpdate("insert into sale_payments (id, tenant_id, sale_id, method, amount, reference, created_at) values (?, ?, ?, ?, ?, ?, ?)",
                payRows);
        run.count("lignesDeVente", lineRows.size());
        run.count("caTtcVentesReprises", caNet);
    }

    private void creditNotes(Run run) {
        for (Map<String, String> a : run.in.rows("avoirs.csv")) {
            String number = a.get("Numéro");
            String sale = a.get("Dispensation");
            if (number == null) {
                continue;
            }
            if (sale != null && run.voidedSales.contains(sale)) {
                // l'avoir d'une vente annulée en est le remboursement : la vente annulée suffit (pas de double déduction)
                run.count("avoirsDeVentesAnnulees", 1);
                continue;
            }
            UUID saleId = sale == null ? null : run.saleByNumber.get(sale);
            if (saleId == null) {
                run.anomaly("Avoir " + number + " : vente d'origine " + sale + " introuvable (gardé dans l'archive)");
                continue;
            }
            long cost = money(a.get("Coût remis en stock"));
            int n = jdbc.update("""
                    insert into credit_notes (id, tenant_id, number, sale_id, reason, total, refund_method, restocked, lines, created_by,
                                              created_at, legacy_ref, refund_split)
                    values (?, ?, ?, ?, ?, ?, ?, ?, '[]'::jsonb, ?, ?, ?, '[]'::jsonb)
                    on conflict (tenant_id, legacy_ref) where legacy_ref is not null do nothing
                    """, UUID.randomUUID(), run.tenantId, cut(run.tag + "-" + number, 30), saleId, cut(Optional.ofNullable(a.get("Motif")).orElse("Retour"), 300),
                    Math.max(0, money(a.get("Total TTC"))), Optional.ofNullable(method(run, a.get("Remboursé par"))).orElse("CASH"), cost > 0,
                    cut(a.get("Par"), 160), Timestamp.from(Optional.ofNullable(PilltrackArchive.instant(a.get("Date"), run.zone)).orElse(Instant.now())),
                    cut(REF + number, 80));
            if (n > 0) {
                run.count("avoirs", 1);
                run.count("montantAvoirs", money(a.get("Total TTC")));
            }
        }
    }

    // ------------------------------------------------------------------ caisses, dépenses

    private void cashSessions(Run run) {
        Map<String, UUID> userByName = new HashMap<>();
        jdbc.query("select id, upper(trim(coalesce(first_name, '') || ' ' || coalesce(last_name, ''))), upper(username) from users", rs -> {
            userByName.putIfAbsent(key(rs.getString(2)), rs.getObject(1, UUID.class));
            userByName.putIfAbsent(key(rs.getString(3)), rs.getObject(1, UUID.class));
        });
        List<UUID> owners = jdbc.queryForList("""
                select u.id from users u join user_roles ur on ur.user_id = u.id join roles r on r.id = ur.role_id
                where r.code = 'TITULAIRE' order by u.created_at limit 1
                """, UUID.class);
        UUID fallback = owners.isEmpty() ? null : owners.get(0);
        for (Map<String, String> c : run.in.rows("caisses.csv")) {
            String number = c.get("Numéro");
            if (number == null) {
                continue;
            }
            String cashier = Optional.ofNullable(c.get("Caissier")).orElse("Caisse");
            UUID cashierId = Optional.ofNullable(userByName.get(key(cashier))).orElse(fallback);
            if (cashierId == null) {
                run.anomaly("Session " + number + " non reprise : aucun utilisateur titulaire dans la pharmacie");
                continue;
            }
            Instant opened = Optional.ofNullable(PilltrackArchive.instant(c.get("Ouverte le"), run.zone)).orElse(Instant.now());
            Instant closed = PilltrackArchive.instant(c.get("Clôturée le"), run.zone);
            long expected = money(c.get("Espèces attendues"));
            long counted = money(c.get("Espèces comptées"));
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("source", SOURCE);
            summary.put("cash", Map.of("expected", expected, "counted", counted));
            summary.put("wave", Map.of("expected", money(c.get("Wave attendu")), "counted", money(c.get("Wave compté"))));
            summary.put("orangeMoney", Map.of("expected", money(c.get("Orange Money attendu")), "counted", money(c.get("Orange Money compté"))));
            summary.put("card", Map.of("expected", money(c.get("Carte attendue")), "counted", money(c.get("Carte comptée"))));
            summary.put("totalDifference", money(c.get("Écart total")));
            summary.put("expectedCash", expected);
            summary.put("countedCash", counted);
            summary.put("difference", counted - expected);
            Optional.ofNullable(c.get("Reporté attendu à l’ouverture")).ifPresent(v -> summary.put("openingCarry", money(v)));
            Optional.ofNullable(c.get("Écart à l’ouverture")).ifPresent(v -> summary.put("openingGap", money(v)));
            if (closed == null) {
                run.anomaly("Session " + number + " encore ouverte dans " + run.src + " : reprise comme clôturée");
            }
            String reviewer = c.get("Revue par");
            int n = jdbc.update("""
                    insert into cash_sessions (id, tenant_id, number, cashier_id, cashier_name, status, opened_at, closed_at, validated_at,
                                               validated_by, opening_float, expected_cash, counted_cash, cash_difference, difference_reason,
                                               notes, summary, created_at, created_by, legacy_ref)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?, ?)
                    on conflict (tenant_id, legacy_ref) where legacy_ref is not null do nothing
                    """, UUID.randomUUID(), run.tenantId, cut(run.tag + "-" + number, 30), cashierId, cut(cashier, 160),
                    reviewer == null ? "CLOSED" : "VALIDATED", Timestamp.from(opened), Timestamp.from(closed == null ? opened : closed),
                    reviewer == null ? null : Timestamp.from(closed == null ? opened : closed), cut(reviewer, 160),
                    money(c.get("Fond de caisse")), expected, counted, counted - expected, cut(c.get("Note"), 500),
                    cut(join("Reprise de " + OLD_SOFTWARE, c.get("Commentaire")), 1000), json(summary), Timestamp.from(opened), run.actor,
                    cut(REF + number, 80));
            run.count(n > 0 ? "sessionsDeCaisse" : "sessionsDejaReprises", 1);
        }
    }

    private void expenses(Run run) {
        int seq = 0;
        for (Map<String, String> e : run.in.rows("depenses-recettes.csv")) {
            seq++;
            String category = Optional.ofNullable(e.get("Catégorie")).orElse("Autre");
            boolean expense = key(e.get("Sens")).startsWith("DEPENSE");
            if (!expense || key(category).equals("ACHATS")) {
                continue; // achats = doublon des factures fournisseurs ; recettes : gardées dans l'archive
            }
            long amount = money(e.get("Montant"));
            if (amount <= 0) {
                continue;
            }
            UUID cat = expenseCategory(run, category);
            String legacy = cut(REF + "depense:" + hash(e), 80);
            boolean cancelled = e.get("Annulée (motif)") != null;
            int n = jdbc.update("""
                    insert into expenses (id, tenant_id, number, expense_date, category_id, label, amount, vat_amount, payment_method, paid_from,
                                          reference, status, cancel_reason, created_at, created_by, legacy_ref)
                    values (?, ?, ?, ?, ?, ?, ?, ?, 'CASH', 'OTHER', ?, ?, ?, now(), ?, ?)
                    on conflict (tenant_id, legacy_ref) where legacy_ref is not null do nothing
                    """, UUID.randomUUID(), run.tenantId, cut(run.tag + "-DP-" + hash(e).substring(0, 12), 30),
                    Date.valueOf(Optional.ofNullable(date(e.get("Date"))).orElse(LocalDate.now(run.zone))), cat,
                    cut(Optional.ofNullable(e.get("Libellé")).orElse(category), 300), amount, Math.max(0, money(e.get("dont TVA"))),
                    cut(e.get("Référence"), 60), cancelled ? "CANCELLED" : "RECORDED", cut(e.get("Annulée (motif)"), 300), run.actor, legacy);
            run.count(n > 0 ? "depenses" : "depensesDejaReprises", 1);
        }
        long purchases = run.in.rows("depenses-recettes.csv").stream().filter(e -> key(e.get("Catégorie")).equals("ACHATS")).count();
        if (purchases > 0) {
            run.count("depensesAchatsEcartees", purchases);
        }
    }

    private UUID expenseCategory(Run run, String label) {
        List<UUID> ids = jdbc.queryForList("select id from expense_categories where upper(label) = ? or upper(code) = ? limit 1", UUID.class,
                label.trim().toUpperCase(Locale.ROOT), cut(key(label).replace(' ', '_'), 30));
        if (!ids.isEmpty()) {
            return ids.get(0);
        }
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into expense_categories (id, tenant_id, code, label, kind, active, sort_order, created_at, created_by)
                values (?, ?, ?, ?, 'OPERATING', true, 900, now(), ?)
                """, id, run.tenantId, cut(key(label).replace(' ', '_'), 30), cut(label, 100), run.actor);
        run.count("categoriesDeDepensesCreees", 1);
        return id;
    }

    // ------------------------------------------------------------------ paiements fournisseurs, commandes (BC) et livraisons (BL)

    private static final Set<String> SUPPLIER_METHODS = Set.of("CASH", "CHEQUE", "TRANSFER", "WAVE", "ORANGE_MONEY", "FREE_MONEY");

    private void supplierPayments(Run run) {
        for (Map<String, String> r : run.in.rows("paiements-fournisseurs.csv")) {
            long amount = money(r.get("Montant"));
            UUID supplier = supplierId(run, r.get("Fournisseur"));
            if (amount <= 0 || supplier == null) {
                continue;
            }
            if (yes(Optional.ofNullable(r.get("Annulé")).orElse("non"))) {
                run.count("paiementsFournisseursAnnulesNonRepris", 1);
                continue;
            }
            // le « Payé » de la facture reprise inclut déjà ce règlement : la ligne le trace sans le recompter
            LocalDate paidOn = Optional.ofNullable(date(r.get("Date"))).orElse(LocalDate.now(run.zone));
            List<UUID> invoice = r.get("Facture") == null
                    // facture sans référence dans PillTrack : celle du fournisseur, déjà réglée de ce montant, émise avant le paiement
                    ? jdbc.queryForList("""
                            select id from supplier_invoices where supplier_id = ? and status <> 'CANCELLED' and paid_amount >= ?
                              and invoice_date <= ? and legacy_ref like 'pilltrack:%'
                            order by (total_ttc = ?) desc, invoice_date desc limit 1
                            """, UUID.class, supplier, amount, Date.valueOf(paidOn), amount)
                    : jdbc.queryForList("""
                            select id from supplier_invoices where supplier_id = ? and supplier_invoice_number = ? and status <> 'CANCELLED'
                            order by created_at limit 1
                            """, UUID.class, supplier, cut(r.get("Facture"), 60));
            String m = Optional.ofNullable(method(run, r.get("Moyen"))).filter(SUPPLIER_METHODS::contains).orElse("CASH");
            int n = jdbc.update("""
                    insert into supplier_payments (id, tenant_id, supplier_id, invoice_id, payment_date, amount, method, reference,
                                                   created_at, created_by, legacy_ref)
                    values (?, ?, ?, ?, ?, ?, ?, ?, now(), ?, ?)
                    on conflict (tenant_id, legacy_ref) where legacy_ref is not null do nothing
                    """, UUID.randomUUID(), run.tenantId, supplier, invoice.isEmpty() ? null : invoice.get(0),
                    Date.valueOf(paidOn), amount, m,
                    cut(join(r.get("Référence du paiement"), r.get("Note")), 60), cut(Optional.ofNullable(r.get("Par")).orElse(run.actor), 160),
                    cut(REF + "paiement:" + hash(r), 80));
            run.count(n > 0 ? "paiementsFournisseurs" : "paiementsFournisseursDejaRepris", 1);
            if (n > 0 && invoice.isEmpty()) {
                run.anomaly("Paiement fournisseur du " + r.get("Date") + " (" + amount + ") : facture "
                        + Optional.ofNullable(r.get("Facture")).map(f -> "« " + f + " » ").orElse("") + "introuvable, repris sans rattachement");
            }
        }
    }

    private static String orderStatus(String s) {
        String k = key(s);
        if (k.startsWith("RECU")) {
            return "RECEIVED";
        }
        if (k.startsWith("ANNUL")) {
            return "CANCELLED";
        }
        if (k.contains("PARTI")) {
            return "PARTIAL";
        }
        return k.startsWith("BROUILLON") ? "DRAFT" : "SENT";
    }

    /**
     * Bons de commande et, pour ceux reçus, bon de livraison validé (lot et péremption tirés des mouvements de réception).
     * Historique seulement : aucun mouvement de stock, le stock d'ouverture vient de l'état du stock.
     */
    private void purchaseOrders(Run run) {
        Map<String, List<Map<String, String>>> lines = group(run.in.rows("commandes-lignes.csv"), "Commande");
        Map<String, Map<String, String>> receptionOf = new HashMap<>();
        for (Map<String, String> mv : run.in.rows("mouvements-stock.csv")) {
            Product p = mv.get("Commande") == null ? null : product(run, mv.get("Médicament"), mv.get("Dosage"));
            if (p != null) {
                receptionOf.putIfAbsent(mv.get("Commande") + "|" + p.getId(), mv);
            }
        }
        Map<String, UUID> batchOf = new HashMap<>();
        jdbc.query("select id, product_id, lot_number from batches", rs -> {
            batchOf.putIfAbsent(rs.getObject(2, UUID.class) + "|" + rs.getString(3), rs.getObject(1, UUID.class));
        });
        List<Object[]> orderLines = new ArrayList<>();
        List<Object[]> deliveryLines = new ArrayList<>();
        for (Map<String, String> c : run.in.rows("commandes.csv")) {
            String number = c.get("Numéro");
            if (number == null) {
                continue;
            }
            String legacy = cut(REF + "commande:" + number, 80);
            Long exists = jdbc.queryForObject("select count(*) from purchase_orders where legacy_ref = ?", Long.class, legacy);
            if (exists != null && exists > 0) {
                run.count("commandesDejaReprises", 1);
                continue;
            }
            UUID supplier = supplierId(run, c.get("Fournisseur"));
            if (supplier == null) {
                run.anomaly("Commande " + number + " non reprise : fournisseur « " + c.get("Fournisseur") + " » inconnu (gardée dans l'archive)");
                continue;
            }
            String status = orderStatus(c.get("Statut"));
            Instant created = Optional.ofNullable(PilltrackArchive.instant(c.get("Créée le"), run.zone)).orElse(Instant.now());
            // une ligne par article dans IGS : commandé, reçu, coût unitaire
            Map<UUID, long[]> qty = new LinkedHashMap<>();
            Map<UUID, Product> prod = new HashMap<>();
            for (Map<String, String> l : lines.getOrDefault(number, List.of())) {
                Product p = product(run, l.get("Médicament"), l.get("Dosage"));
                int ordered = Math.max(0, integer(l.get("Commandé")));
                int received = Math.max(0, integer(l.get("Reçu")));
                if (p == null) {
                    run.grouped("Ligne de commande d'un article non repris (gardée dans l'archive)");
                    continue;
                }
                if (ordered + received == 0) {
                    continue;
                }
                prod.put(p.getId(), p);
                long cost = Math.max(0, money(l.get("Coût unitaire")));
                qty.merge(p.getId(), new long[]{ordered, received, cost},
                        (a, b) -> new long[]{a[0] + b[0], a[1] + b[1], a[2] > 0 ? a[2] : b[2]});
            }
            UUID orderId = UUID.randomUUID();
            Map<UUID, UUID> lineIdOf = new HashMap<>();
            long total = 0;
            int no = 0;
            for (Map.Entry<UUID, long[]> e : qty.entrySet()) {
                long[] q = e.getValue();
                int quantity = (int) (q[0] > 0 ? q[0] : q[1]);
                UUID lineId = UUID.randomUUID();
                lineIdOf.put(e.getKey(), lineId);
                total += quantity * q[2];
                orderLines.add(new Object[]{lineId, run.tenantId, orderId, ++no, e.getKey(), cut(prod.get(e.getKey()).getName(), 250),
                        quantity, q[2], quantity * q[2], (int) q[1]});
            }
            jdbc.update("""
                    insert into purchase_orders (id, tenant_id, number, supplier_id, status, origin, expected_at, total_ht, total_vat,
                                                 total_ttc, notes, sent_at, sent_by, created_at, created_by, updated_at, legacy_ref)
                    values (?, ?, ?, ?, ?, 'MANUAL', ?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, orderId, run.tenantId, cut(run.tag + "-" + number, 30), supplier, status,
                    Optional.ofNullable(date(c.get("Attendue le"))).map(Date::valueOf).orElse(null), total, total,
                    cut(join("Reprise de " + OLD_SOFTWARE, c.get("Notes"), c.get("Annulation") == null ? null : "Annulation : " + c.get("Annulation")), 1000),
                    "DRAFT".equals(status) ? null : Timestamp.from(created), "DRAFT".equals(status) ? null : run.actor,
                    Timestamp.from(created), run.actor, Timestamp.from(created), legacy);
            run.count("commandesFournisseurs", 1);
            boolean received = qty.values().stream().anyMatch(q -> q[1] > 0);
            if (!received || "CANCELLED".equals(status)) {
                continue;
            }
            UUID deliveryId = UUID.randomUUID();
            LocalDate on = Optional.ofNullable(date(c.get("Reçue le"))).orElse(LocalDate.ofInstant(created, run.zone));
            long delivered = 0;
            int dn = 0;
            for (Map.Entry<UUID, long[]> e : qty.entrySet()) {
                long[] q = e.getValue();
                if (q[1] <= 0) {
                    continue;
                }
                Map<String, String> mv = receptionOf.get(number + "|" + e.getKey());
                String lot = mv == null ? null : mv.get("Lot");
                LocalDate exp = mv == null ? null : date(mv.get("Péremption"));
                deliveryLines.add(new Object[]{UUID.randomUUID(), run.tenantId, deliveryId, ++dn, e.getKey(),
                        cut(prod.get(e.getKey()).getName(), 250), (int) q[1], cut(lot, 60), exp == null ? null : Date.valueOf(exp), q[2],
                        (int) q[0], lineIdOf.get(e.getKey()), lot == null ? null : batchOf.get(e.getKey() + "|" + lot)});
                delivered += q[1] * q[2];
            }
            jdbc.update("""
                    insert into deliveries (id, tenant_id, number, supplier_id, order_id, delivered_on, status, source, total_ht, total_vat,
                                            total_ttc, validated_at, validated_by, notes, created_at, created_by, updated_at, legacy_ref)
                    values (?, ?, ?, ?, ?, ?, 'VALIDATED', 'MANUAL', ?, 0, ?, ?, ?, ?, ?, ?, ?, ?)
                    on conflict (tenant_id, legacy_ref) where legacy_ref is not null do nothing
                    """, deliveryId, run.tenantId, cut(run.tag + "-BL-" + number, 30), supplier, orderId, Date.valueOf(on), delivered, delivered,
                    Timestamp.from(on.atStartOfDay(run.zone).toInstant()), run.actor,
                    "Reprise de " + OLD_SOFTWARE + " : historique de la réception (le stock vient de l'état du stock, aucun mouvement)",
                    Timestamp.from(created), run.actor, Timestamp.from(created), cut(REF + "bl:" + number, 80));
            run.count("livraisonsBL", 1);
        }
        jdbc.batchUpdate("""
                insert into purchase_order_lines (id, tenant_id, order_id, line_no, product_id, label, quantity, unit_price, vat_rate,
                                                  line_total, received_qty)
                values (?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)
                """, orderLines);
        jdbc.batchUpdate("""
                insert into delivery_lines (id, tenant_id, delivery_id, line_no, product_id, raw_label, match_method, quantity, lot_number,
                                            expiry_date, unit_price, vat_rate, ordered_qty, order_line_id, batch_id)
                values (?, ?, ?, ?, ?, ?, 'MANUAL', ?, ?, ?, ?, 0, ?, ?, ?)
                """, deliveryLines);
        run.count("lignesDeCommande", orderLines.size());
        run.count("lignesDeLivraison", deliveryLines.size());
    }

    // ------------------------------------------------------------------ inventaires (historique)

    /**
     * Campagnes d'inventaire et comptages, pour l'historique. Aucune régularisation de stock. Un inventaire « en cours »
     * dans PillTrack est repris comme annulé : le clôturer dans IGS fausserait le stock repris.
     */
    private void inventories(Run run) {
        Map<String, List<Map<String, String>>> byName = group(run.in.rows("inventaires.csv"), "Inventaire");
        Map<String, UUID> campaignOf = new HashMap<>(); // clé d'origine → campagne créée par cette exécution
        Map<String, Instant[]> windowOf = new HashMap<>();
        for (Map<String, String> inv : run.in.rows("inventaires.csv")) {
            String name = inv.get("Inventaire");
            if (name == null) {
                continue;
            }
            String origin = name + "|" + inv.get("Créé le");
            String legacy = cut(REF + "inventaire:" + origin, 80);
            Instant createdAt = Optional.ofNullable(PilltrackArchive.instant(inv.get("Créé le"), run.zone)).orElse(Instant.now());
            Instant started = PilltrackArchive.instant(inv.get("Démarré le"), run.zone);
            Instant closed = PilltrackArchive.instant(inv.get("Validé le"), run.zone);
            windowOf.put(origin, new Instant[]{started == null ? createdAt : started, closed});
            Long exists = jdbc.queryForObject("select count(*) from inventory_campaigns where legacy_ref = ?", Long.class, legacy);
            if (exists != null && exists > 0) {
                run.count("inventairesDejaRepris", 1);
                continue;
            }
            String k = key(inv.get("Statut"));
            boolean done = k.startsWith("VALIDE");
            String note = k.startsWith("EN COURS") ? "En cours dans " + OLD_SOFTWARE + ", non validé : repris comme annulé (historique)" : null;
            UUID id = UUID.randomUUID();
            jdbc.update("""
                    insert into inventory_campaigns (id, tenant_id, name, location, scope, status, planned_for, started_at, closed_at,
                                                     closed_by, notes, created_at, created_by, updated_at, legacy_ref)
                    values (?, ?, ?, 'ALL', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, id, run.tenantId, cut(name, 150), key(inv.get("Périmètre")).startsWith("GLOBAL") ? "FULL" : "PARTIAL",
                    done ? "CLOSED" : "CANCELLED", Date.valueOf(LocalDate.ofInstant(createdAt, run.zone)),
                    started == null ? null : Timestamp.from(started), closed == null ? null : Timestamp.from(closed),
                    done ? cut(inv.get("Validé par"), 160) : null,
                    cut(join("Reprise de " + OLD_SOFTWARE, inv.get("Type"), inv.get("Périmètre"), note), 1000), Timestamp.from(createdAt),
                    cut(Optional.ofNullable(inv.get("Créé par")).orElse(run.actor), 160), Timestamp.from(closed == null ? createdAt : closed), legacy);
            campaignOf.put(origin, id);
            run.count(done ? "inventairesValides" : "inventairesAnnulesOuNonTermines", 1);
        }
        if (campaignOf.isEmpty()) {
            return;
        }
        Map<String, UUID> batchByLot = new HashMap<>();
        Map<String, UUID> batchByExpiry = new HashMap<>();
        jdbc.query("select id, product_id, lot_number, expiry_date from batches", rs -> {
            UUID id = rs.getObject(1, UUID.class);
            batchByLot.putIfAbsent(rs.getObject(2, UUID.class) + "|" + rs.getString(3), id);
            batchByExpiry.putIfAbsent(rs.getObject(2, UUID.class) + "|" + rs.getDate(4), id);
        });
        List<Object[]> rows = new ArrayList<>();
        for (Map<String, String> c : run.in.rows("inventaires-comptages.csv")) {
            String name = c.get("Inventaire");
            Instant at = Optional.ofNullable(PilltrackArchive.instant(c.get("Début"), run.zone))
                    .or(() -> Optional.ofNullable(PilltrackArchive.instant(c.get("Fin"), run.zone))).orElse(null);
            // plusieurs inventaires peuvent porter le même nom : celui dont la période contient le comptage
            String origin = null;
            for (Map<String, String> inv : byName.getOrDefault(name, List.of())) {
                String o = name + "|" + inv.get("Créé le");
                Instant[] w = windowOf.get(o);
                boolean inside = at != null && w != null && !at.isBefore(w[0].minusSeconds(60))
                        && (w[1] == null || !at.isAfter(w[1].plusSeconds(60)));
                if (origin == null || inside) {
                    origin = o;
                }
                if (inside) {
                    break;
                }
            }
            UUID campaign = origin == null ? null : campaignOf.get(origin);
            if (campaign == null) {
                continue; // inventaire déjà repris (rejeu) ou introuvable
            }
            Product p = product(run, c.get("Médicament"), c.get("Dosage"));
            if (p == null) {
                run.grouped("Comptage d'inventaire d'un article non repris (gardé dans l'archive)");
                continue;
            }
            LocalDate exp = date(c.get("Péremption"));
            UUID batch = Optional.ofNullable(c.get("Lot")).map(l -> batchByLot.get(p.getId() + "|" + l))
                    .orElse(exp == null ? null : batchByExpiry.get(p.getId() + "|" + Date.valueOf(exp)));
            rows.add(new Object[]{UUID.randomUUID(), run.tenantId, campaign, p.getId(), batch,
                    c.get("Zone") == null ? null : run.shelfByKey.get(key(c.get("Zone"))),
                    Math.max(0, integer(c.get("Boîtes"))), Math.max(0, integer(c.get("Vrac (unités)"))),
                    UUID.nameUUIDFromBytes((origin + "|" + hash(c)).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    cut(c.get("Compté par"), 160), Timestamp.from(at == null ? Instant.now() : at)});
        }
        jdbc.batchUpdate("""
                insert into inventory_counts (id, tenant_id, campaign_id, product_id, batch_id, shelf_id, counted_boxes, counted_units,
                                              client_uuid, counted_by_name, counted_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (tenant_id, client_uuid) do nothing
                """, rows);
        run.count("comptagesInventaire", rows.size());
    }

    // ------------------------------------------------------------------ ordonnancier, commandes clients

    private void rxRegister(Run run) {
        Map<String, Integer> maxSeq = new HashMap<>();
        for (Map<String, String> r : run.in.rows("ordonnancier.csv")) {
            String regNo = r.get("N° de registre");
            String saleNo = r.get("Dispensation");
            if (regNo == null) {
                continue;
            }
            Matcher m = java.util.regex.Pattern.compile("^ORD-(\\d{4})-(\\d+)$").matcher(regNo);
            if (m.matches()) {
                maxSeq.merge(m.group(1), Integer.parseInt(m.group(2)), Math::max);
            }
            UUID saleId = saleNo == null ? null : run.saleByNumber.get(saleNo);
            if (saleId == null) {
                run.anomaly("Ordonnancier " + regNo + " : vente « " + saleNo + " » introuvable (gardé dans l'archive)");
                continue;
            }
            // l'ordonnance est portée par la vente (fiche de la vente, statistiques, export), article listé ou non
            jdbc.update("""
                    update sales set rx_required = true, prescription_number = coalesce(prescription_number, ?),
                                     prescriber = coalesce(prescriber, ?), customer_name = coalesce(customer_name, ?)
                    where id = ?
                    """, cut(Optional.ofNullable(r.get("Référence")).orElse("Reprise " + regNo), 60), cut(r.get("Prescripteur"), 160),
                    cut(r.get("Patient"), 160), saleId);
            run.count("ordonnancesRattacheesAuxVentes", 1);
            String legacy = cut(REF + "ordonnancier:" + regNo, 80);
            Long exists = jdbc.queryForObject("select count(*) from rx_register_entries where legacy_ref = ?", Long.class, legacy);
            if (exists != null && exists > 0) {
                run.count("ordonnancierDejaRepris", 1);
                continue;
            }
            List<Map<String, Object>> listed = jdbc.queryForList("""
                    select l.id, l.mode, l.quantity, p.id as product_id, p.name, p.drug_schedule, s.number, s.status, s.completed_at,
                           s.customer_name, coalesce(s.created_by, s.cashier_name) as dispensed_by_name
                    from sale_lines l join sales s on s.id = l.sale_id join products p on p.id = l.product_id
                    where l.sale_id = ? and p.drug_schedule in ('A', 'B', 'C') order by l.line_no
                    """, saleId);
            if (listed.isEmpty()) {
                run.grouped("Ordonnancier " + run.src + " sur une vente sans article de liste I/II : ordonnance rattachée à la vente, "
                        + "pas d'inscription au registre des substances vénéneuses");
                continue;
            }
            List<UUID> prescriber = r.get("Prescripteur") == null ? List.of()
                    : jdbc.queryForList("select id from prescribers where upper(name) = upper(?) limit 1", UUID.class, r.get("Prescripteur").trim());
            Instant at = Optional.ofNullable(PilltrackArchive.instant(r.get("Date"), run.zone))
                    .orElse(((Timestamp) listed.get(0).get("completed_at")).toInstant());
            int i = 0;
            for (Map<String, Object> l : listed) {
                jdbc.update("""
                        insert into rx_register_entries (id, tenant_id, register_number, sale_id, sale_number, sale_line_id, dispensed_at,
                                                         patient_name, patient_address, prescriber_id, prescriber_name, rx_date, rx_reference,
                                                         product_id, product_name, drug_schedule, mode, quantity, dispensed_by, voided, created_at,
                                                         legacy_ref)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, UUID.randomUUID(), run.tenantId, cut(regNo, 30), saleId, l.get("number"), l.get("id"), Timestamp.from(at),
                        cut(Optional.ofNullable(r.get("Patient")).or(() -> Optional.ofNullable((String) l.get("customer_name"))).orElse("Non renseigné"), 160),
                        cut(r.get("Adresse"), 300), prescriber.isEmpty() ? null : prescriber.get(0), cut(r.get("Prescripteur"), 160),
                        Optional.ofNullable(date(r.get("Date de l’ordonnance"))).map(Date::valueOf).orElse(null), cut(r.get("Référence"), 60),
                        l.get("product_id"), l.get("name"), l.get("drug_schedule"), l.get("mode"), l.get("quantity"),
                        cut(Optional.ofNullable((String) l.get("dispensed_by_name")).orElse("Ancien logiciel"), 160), "VOIDED".equals(l.get("status")),
                        Timestamp.from(at), i++ == 0 ? legacy : cut(legacy + "#" + i, 80));
            }
            run.count("ordonnancier", 1);
        }
        // les prochains numéros d'IGS continuent ceux de PillTrack (registre légal sans doublon)
        maxSeq.forEach((year, seq) -> jdbc.update("""
                insert into document_sequences (tenant_id, doc_type, year, last_value) values (?, 'ORD', ?, ?)
                on conflict (tenant_id, doc_type, year) do update set last_value = greatest(document_sequences.last_value, excluded.last_value)
                """, run.tenantId, Integer.parseInt(year), seq));
    }

    private static String customerOrderStatus(String s) {
        String k = key(s);
        if (k.startsWith("ANNUL")) {
            return "CANCELLED";
        }
        if (k.startsWith("RETIR") || k.startsWith("LIVR") || k.startsWith("DISPENS")) {
            return "COLLECTED";
        }
        if (k.startsWith("PREVENU") || k.contains("PREVENU")) {
            return "NOTIFIED";
        }
        return k.startsWith("DISPONIBLE") || k.startsWith("RECU") ? "AVAILABLE" : "PENDING";
    }

    private static final Pattern ORDER_ITEM = Pattern.compile("^(.*\\S)\\s+(\\S+)\\s+×\\s*(\\d+)$");

    /**
     * Lignes d'une commande client (même forme que CustomerOrder.Line) depuis le libellé PillTrack
     * « Médicament Dosage × quantité » (plusieurs séparés par « , » ou « ; »). Article reconnu : relié à sa fiche ;
     * sinon une seule ligne libellé, sans article.
     */
    private List<Map<String, Object>> customerOrderLines(Run run, String products, long estimate) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String item : Optional.ofNullable(products).orElse("").split("\\s*[;,]\\s*(?=[^×]*×)")) {
            Matcher m = ORDER_ITEM.matcher(item.trim());
            Product p = m.matches() ? product(run, m.group(1), m.group(2)) : null;
            if (p == null) {
                out.clear();
                break;
            }
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("productId", p.getId());
            line.put("name", p.getName());
            line.put("quantity", Math.max(1, Integer.parseInt(m.group(3))));
            line.put("unitPrice", p.getSalePriceBox());
            out.add(line);
        }
        if (out.isEmpty()) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("productId", null);
            line.put("name", cut(Optional.ofNullable(products).orElse("Commande de " + OLD_SOFTWARE), 250));
            line.put("quantity", 1);
            line.put("unitPrice", estimate);
            out.add(line);
        }
        return out;
    }

    /**
     * Commandes clients et, avec « Type » = Avoir, avoirs clients (produit payé d'avance, remis plus tard). Un avoir
     * donne son article (« Article », « Dosage »), « Quantité », « Prix unitaire » et « Déjà remis » ; la part payée et
     * pas encore remise est créditée au compte du client, pour que la caisse la déduise à la remise, comme un avoir IGS.
     */
    private void customerOrders(Run run) {
        for (Map<String, String> o : run.in.rows("commandes-clients.csv")) {
            String number = o.get("Numéro");
            String client = o.get("Client");
            if (number == null || client == null) {
                continue;
            }
            String legacy = cut(REF + "commande-client:" + number, 80);
            Long exists = jdbc.queryForObject("select count(*) from customer_orders where legacy_ref = ?", Long.class, legacy);
            if (exists != null && exists > 0) {
                run.count("commandesClientsDejaReprises", 1);
                continue;
            }
            List<UUID> found = jdbc.queryForList("select id from customers where upper(name) = upper(?) order by created_at limit 1",
                    UUID.class, client.trim());
            UUID customer;
            if (found.isEmpty()) {
                customer = accounts.saveCustomer(null, new AccountService.CustomerRequest(cut(client.trim(), 160), null, cut(o.get("Téléphone"), 40),
                        null, null, null, CustomerKind.INDIVIDUAL, 0L, true, "Repris de " + OLD_SOFTWARE
                        + (key(o.get("Type")).startsWith("AVOIR") ? " (avoir client)" : " (commande client)")), true).id();
                em.flush(); // client créé par JPA : écrit avant les insertions SQL qui le référencent
                jdbc.update("update customers set legacy_ref = ? where id = ?",
                        cut(REF + "patient:" + key(client) + "|" + Optional.ofNullable(o.get("Téléphone")).orElse(""), 80), customer);
                run.count("clientsCrees", 1);
            } else {
                customer = found.get(0);
            }
            long estimate = Math.max(0, money(o.get("Estimation")));
            String status = customerOrderStatus(o.get("Statut"));
            Instant at = Optional.ofNullable(PilltrackArchive.instant(o.get("Date"), run.zone)).orElse(Instant.now());
            Instant notified = PilltrackArchive.instant(o.get("Client prévenu le"), run.zone);
            boolean avoir = key(o.get("Type")).startsWith("AVOIR");
            long deposit = Math.max(0, money(o.get("Acompte")));
            long owedPaid = 0;
            String lines;
            if (avoir) {
                Product p = o.get("Article") == null ? null : product(run, o.get("Article"), o.get("Dosage"));
                int qty = Math.max(1, integer(o.get("Quantité")));
                int served = Math.min(qty, Math.max(0, integer(o.get("Déjà remis"))));
                long unit = Math.max(0, money(o.get("Prix unitaire")));
                if (p == null) {
                    run.anomaly("Avoir " + number + " : article « " + o.get("Article") + " » introuvable, repris sans lien à la fiche");
                }
                Map<String, Object> line = new LinkedHashMap<>();
                line.put("productId", p == null ? null : p.getId());
                line.put("name", cut(p == null ? Optional.ofNullable(o.get("Article")).orElse("Article") : p.getName(), 250));
                line.put("quantity", qty);
                line.put("unitPrice", unit);
                line.put("served", served);
                lines = json(List.of(line));
                estimate = unit * qty;
                deposit = Math.min(deposit, estimate);
                if (!"CANCELLED".equals(status)) {
                    status = served >= qty ? "COLLECTED" : "PENDING";
                    owedPaid = Math.max(0, deposit - unit * served);
                }
            } else {
                lines = json(customerOrderLines(run, o.get("Produits"), estimate));
            }
            UUID orderId = UUID.randomUUID();
            String notes = join("Reprise de " + OLD_SOFTWARE, o.get("Dispensation") == null ? null : "ticket " + o.get("Dispensation"), o.get("Note"));
            jdbc.update("""
                    insert into customer_orders (id, tenant_id, number, customer_id, customer_name, phone, lines, total, deposit, status,
                                                 sale_id, notified_at, notes, cancel_reason, created_at, created_by, updated_at, legacy_ref, kind)
                    values (?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, orderId, run.tenantId, cut(run.tag + "-" + number, 30), customer, cut(client.trim(), 160), cut(o.get("Téléphone"), 40),
                    lines, estimate, deposit, status,
                    avoir || o.get("Dispensation") == null ? null : run.saleByNumber.get(o.get("Dispensation")),
                    notified == null ? null : Timestamp.from(notified), cut(notes, 1000),
                    "CANCELLED".equals(status) ? cut(Optional.ofNullable(o.get("Annulation")).orElse("Annulée dans " + OLD_SOFTWARE), 300) : null,
                    Timestamp.from(at), run.actor, Timestamp.from(at), legacy, avoir ? "AVOIR" : "ORDER");
            if (owedPaid > 0) {
                // payé dans l'ancien logiciel, pas encore remis : la remise en caisse le déduit de ce crédit
                jdbc.update("""
                        insert into account_movements (id, tenant_id, account_type, account_id, type, amount, reference, comment, user_name, created_at)
                        values (?, ?, 'CUSTOMER', ?, 'CREDIT', ?, ?, ?, ?, ?)
                        """, UUID.randomUUID(), run.tenantId, customer, owedPaid, cut(run.tag + "-" + number, 100),
                        cut("Avoir " + run.tag + "-" + number + " payé d'avance (reprise de " + OLD_SOFTWARE + ")", 300), run.actor, Timestamp.from(at));
                run.count("avoirsClientsCredit", owedPaid);
            }
            run.count(avoir ? "avoirsClientsRepris" : "commandesClients", 1);
        }
    }

    /**
     * Historique des comptes clients (acomptes, rendus, règlements), à sa date. Le solde du client vient déjà de sa fiche
     * PillTrack : si l'historique ne s'annule pas, une écriture de neutralisation garde ce solde exact.
     */
    private void customerAccountHistory(Run run) {
        Map<UUID, Long> net = new LinkedHashMap<>();
        for (Map<String, String> r : run.in.rows("comptes-clients.csv")) {
            long amount = money(r.get("Montant"));
            if (r.get("Client") == null || amount == 0) {
                continue;
            }
            List<UUID> found = jdbc.queryForList("select id from customers where upper(name) = upper(?) order by created_at limit 1",
                    UUID.class, r.get("Client").trim());
            if (found.isEmpty()) {
                run.grouped("Mouvement de compte d'un client non repris (gardé dans l'archive)");
                continue;
            }
            String ref = cut(REF + "compte:" + hash(r), 100);
            Long exists = jdbc.queryForObject("select count(*) from account_movements where reference = ?", Long.class, ref);
            if (exists != null && exists > 0) {
                run.count("mouvementsComptesClientsDejaRepris", 1);
                continue;
            }
            // versé par le client : il dispose d'un avoir ; rendu ou consommé : l'avoir diminue
            String type = amount > 0 ? "CREDIT" : "ADJUSTMENT";
            Instant at = Optional.ofNullable(PilltrackArchive.instant(r.get("Date"), run.zone)).orElse(Instant.now());
            jdbc.update("""
                    insert into account_movements (id, tenant_id, account_type, account_id, type, amount, method, reference, comment,
                                                   user_name, created_at)
                    values (?, ?, 'CUSTOMER', ?, ?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), run.tenantId, found.get(0), type, Math.abs(amount), method(run, r.get("Moyen")), ref,
                    cut(join("Ancien logiciel : " + r.get("Mouvement"), r.get("Dispensation, avoir ou commande"), r.get("Note")), 300),
                    cut(Optional.ofNullable(r.get("Par")).orElse(run.actor), 160), Timestamp.from(at));
            net.merge(found.get(0), amount > 0 ? -Math.abs(amount) : Math.abs(amount), Long::sum);
            run.count("mouvementsComptesClients", 1);
        }
        net.forEach((customer, signed) -> {
            if (signed == 0) {
                return;
            }
            jdbc.update("""
                    insert into account_movements (id, tenant_id, account_type, account_id, type, amount, reference, comment, user_name)
                    values (?, ?, 'CUSTOMER', ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), run.tenantId, customer, signed < 0 ? "ADJUSTMENT" : "CREDIT", Math.abs(signed),
                    cut(REF + "compte:neutralisation:" + UUID.randomUUID(), 100),
                    "Neutralise l'historique repris : le solde vient de la fiche de " + OLD_SOFTWARE, run.actor);
            run.count("neutralisationsComptesClients", 1);
        });
    }

    // ------------------------------------------------------------------ archive d'origine

    private void archive(Run run) {
        List<String> files = new ArrayList<>(ARCHIVED);
        files.add("avoirs.csv");
        files.add("depenses-recettes.csv");
        for (String f : files) {
            String kind = f.replace(".csv", "");
            List<Object[]> rows = new ArrayList<>();
            for (Map<String, String> r : run.in.rows(f)) {
                Instant at = null;
                for (String col : List.of("Date", "Jour", "Créée le", "Créé le", "Début", "Émise le", "Du", "Depuis le", "Mois")) {
                    if (r.get(col) != null && (at = PilltrackArchive.instant(r.get(col), run.zone)) != null) {
                        break;
                    }
                }
                String actor = Optional.ofNullable(r.get("Par")).or(() -> Optional.ofNullable(r.get("Compté par")))
                        .or(() -> Optional.ofNullable(r.get("Créé par"))).orElse(null);
                String summary = r.entrySet().stream().filter(e -> e.getValue() != null).limit(6)
                        .map(e -> e.getKey() + " : " + e.getValue()).reduce((x, y) -> x + " · " + y).orElse("");
                rows.add(new Object[]{UUID.randomUUID(), run.tenantId, SOURCE, kind, hash(r), at == null ? null : Timestamp.from(at),
                        cut(actor, 160), cut(summary, 500), json(new java.util.TreeMap<>(r)), run.actor});
            }
            if (rows.isEmpty()) {
                continue;
            }
            int[] done = jdbc.batchUpdate("""
                    insert into legacy_records (id, tenant_id, source, kind, legacy_ref, occurred_at, actor, summary, data, imported_by)
                    values (?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?)
                    on conflict (tenant_id, source, kind, legacy_ref) where legacy_ref is not null do nothing
                    """, rows);
            long inserted = java.util.Arrays.stream(done).filter(x -> x > 0).count();
            run.count("archive:" + kind, inserted);
        }
    }

    // ------------------------------------------------------------------ contrôles et rapport

    private List<Check> checks(Run run) {
        List<Check> out = new ArrayList<>();
        long stockValue = run.in.rows("stock.csv").stream().mapToLong(r -> money(r.get("Valeur (achat)"))).sum();
        long boxes = run.in.rows("stock.csv").stream().mapToLong(r -> Math.max(0, integer(r.get("Boîtes")))).sum();
        Map<String, Object> imported = jdbc.queryForMap("""
                select coalesce(sum(b.sealed_boxes * case when b.purchase_price_box > 0 then b.purchase_price_box else p.purchase_price_box end
                         + round(b.loose_units::numeric * case when b.purchase_price_box > 0 then b.purchase_price_box else p.purchase_price_box end
                                 / case when p.retail_enabled then greatest(p.units_per_box, 1) else 1 end)), 0) as value,
                       coalesce(sum(b.sealed_boxes), 0) as boxes
                from batches b join products p on p.id = b.product_id where p.legacy_ref like 'pilltrack:%'
                """);
        out.add(new Check("Valeur du stock au prix d'achat", stockValue, ((Number) imported.get("value")).longValue()));
        if (stockValue != ((Number) imported.get("value")).longValue()) {
            // détail de l'écart : articles dont la valeur reprise diffère de la valeur exportée
            Map<UUID, Long> exported = new HashMap<>();
            for (Map<String, String> r : run.in.rows("stock.csv")) {
                Product p = product(run, r.get("Code"), r.get("Médicament"), r.get("Dosage"));
                if (p != null) {
                    exported.merge(p.getId(), money(r.get("Valeur (achat)")), Long::sum);
                }
            }
            jdbc.query("""
                    select p.id, p.name, p.units_per_box, p.retail_enabled,
                           sum(b.sealed_boxes * case when b.purchase_price_box > 0 then b.purchase_price_box else p.purchase_price_box end
                               + round(b.loose_units::numeric * case when b.purchase_price_box > 0 then b.purchase_price_box else p.purchase_price_box end
                                       / case when p.retail_enabled then greatest(p.units_per_box, 1) else 1 end)) as v,
                           sum(b.sealed_boxes) as boxes, sum(b.loose_units) as units
                    from batches b join products p on p.id = b.product_id where p.legacy_ref like 'pilltrack:%'
                    group by p.id, p.name, p.units_per_box, p.retail_enabled
                    """, rs -> {
                long v = rs.getLong("v");
                long e = exported.getOrDefault(rs.getObject("id", UUID.class), 0L);
                if (Math.abs(v - e) > 1) {
                    run.anomaly("Écart de valeur de stock sur « " + rs.getString("name") + " » : " + e + " exporté, " + v + " repris ("
                            + rs.getLong("boxes") + " boîte(s) + " + rs.getLong("units") + " unité(s), "
                            + (rs.getBoolean("retail_enabled") ? rs.getInt("units_per_box") + " unités par boîte" : "détail non activé") + ")");
                }
            });
        }
        out.add(new Check("Boîtes en stock", boxes, ((Number) imported.get("boxes")).longValue()));
        long caSource = 0;
        Map<String, Long> totals = new HashMap<>();
        for (Map<String, String> d : run.in.rows("dispensations.csv")) {
            if (d.get("Annulée") == null) {
                caSource += money(d.get("Total TTC"));
                totals.put(d.get("Numéro"), money(d.get("Total TTC")));
            }
        }
        for (Map<String, String> a : run.in.rows("avoirs.csv")) {
            if (a.get("Dispensation") != null && totals.containsKey(a.get("Dispensation"))) {
                caSource -= money(a.get("Total TTC"));
            }
        }
        Long caImported = jdbc.queryForObject("""
                select coalesce((select sum(total) from sales where legacy_ref like 'pilltrack:%' and status = 'COMPLETED'), 0)
                     - coalesce((select sum(total) from credit_notes where legacy_ref like 'pilltrack:%'), 0)
                """, Long.class);
        out.add(new Check("CA net (ventes non annulées moins avoirs)", caSource, caImported == null ? 0 : caImported));
        long debt = run.in.rows("factures-fournisseurs.csv").stream().mapToLong(r -> money(r.get("Reste"))).sum();
        Long debtImported = jdbc.queryForObject("""
                select coalesce(sum(total_ttc - paid_amount), 0) from supplier_invoices where legacy_ref like 'pilltrack:%' and status <> 'CANCELLED'
                """, Long.class);
        out.add(new Check("Dettes fournisseurs (reste à payer)", debt, debtImported == null ? 0 : debtImported));
        Long sessions = jdbc.queryForObject("select count(*) from cash_sessions where legacy_ref like 'pilltrack:%'", Long.class);
        out.add(new Check("Sessions de caisse", run.in.rows("caisses.csv").size(), sessions == null ? 0 : sessions));
        Long sales = jdbc.queryForObject("select count(*) from sales where legacy_ref like 'pilltrack:%'", Long.class);
        out.add(new Check("Ventes (dispensations)", run.in.rows("dispensations.csv").size(), sales == null ? 0 : sales));
        return out;
    }

    private static List<Map<String, String>> users(PilltrackArchive in) {
        List<Map<String, String>> out = new ArrayList<>();
        for (Map<String, String> u : in.rows("personnel.csv")) {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("nom", u.get("Nom"));
            m.put("email", u.get("E-mail"));
            m.put("rolePillTrack", u.get("Rôle"));
            String role = key(u.get("Rôle"));
            m.put("profilIgs", role.contains("PROPRIETAIRE") || role.contains("OWNER") || role.contains("TITULAIRE") ? "TITULAIRE"
                    : role.contains("PHARMACIEN") || role.contains("ASSISTANT") ? "ASSISTANT"
                    : role.contains("COMPTABLE") ? "COMPTABLE" : "CAISSIER");
            out.add(m);
        }
        return out;
    }

    // ------------------------------------------------------------------ outils

    private static Map<String, List<Map<String, String>>> group(List<Map<String, String>> rows, String col) {
        Map<String, List<Map<String, String>>> out = new HashMap<>();
        rows.forEach(r -> {
            if (r.get(col) != null) {
                out.computeIfAbsent(r.get(col), k -> new ArrayList<>()).add(r);
            }
        });
        return out;
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Empreinte stable d'une ligne (mêmes valeurs = même empreinte d'un export à l'autre). */
    static String hash(Map<String, String> row) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            new java.util.TreeMap<>(row).forEach((k, v) -> md.update((k + "=" + (v == null ? "" : v) + "\u0001").getBytes(StandardCharsets.UTF_8)));
            return HexFormat.of().formatHex(md.digest()).substring(0, 32);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String cut(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        if (t.isEmpty()) {
            return null;
        }
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String join(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p != null && !p.isBlank()) {
                if (!sb.isEmpty()) {
                    sb.append(" · ");
                }
                sb.append(p.trim());
            }
        }
        return sb.isEmpty() ? null : sb.toString();
    }
}
