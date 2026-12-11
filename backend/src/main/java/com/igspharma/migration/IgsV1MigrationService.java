package com.igspharma.migration;

import com.igspharma.audit.AuditService;
import com.igspharma.catalog.CatalogDtos.ProductRequest;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.Category;
import com.igspharma.catalog.domain.CategoryRepository;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductBarcode;
import com.igspharma.catalog.domain.ProductBarcodeRepository;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.pos.AccountService;
import com.igspharma.pos.domain.PosEnums.AccountMovementType;
import com.igspharma.pos.domain.PosEnums.AccountType;
import com.igspharma.pos.domain.PosEnums.CustomerKind;
import com.igspharma.pos.domain.PosEnums.PayerKind;
import com.igspharma.purchasing.SupplierService;
import com.igspharma.purchasing.domain.Supplier;
import com.igspharma.purchasing.domain.SupplierRepository;
import com.igspharma.reference.ProductFamilies;
import com.igspharma.reference.domain.GlobalCategory;
import com.igspharma.reference.domain.GlobalCategoryRepository;
import com.igspharma.reference.domain.GlobalProduct;
import com.igspharma.reference.domain.GlobalProductRepository;
import com.igspharma.stock.StockService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Date;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Reprise d'une pharmacie IGS v1 à partir de son extraction MySQL : rayons (rubriques propres à la
 * pharmacie), fournisseurs, articles (prix, seuils, famille, détail CH, codes-barres, lien avec le
 * référentiel), stock d'ouverture, clients et soldes des bons, tiers payants et adhérents, historique
 * mensuel des ventes. Tout se fait dans une seule transaction : en contrôle à blanc elle est annulée et
 * seul le rapport est renvoyé. Rejouable : les articles sont retrouvés par leur identifiant v1
 * ({@code legacy_ref}), le stock et les soldes ne sont repris qu'une fois.
 * <p>Ne sont pas repris : mots de passe (MD5), ventes détaillées, modifications a posteriori.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IgsV1MigrationService {

    public static final List<String> TABLES = List.of("article", "stock", "codebarre", "fournisseur", "rubrique",
            "client", "pret", "versement", "vente", "lignevente", "compagnie", "adherant", "lignebl", "users",
            "ressourcehumaine", "fonction", "site", "parametrage");

    static final String LOT = "V1-REPRISE";
    static final String BALANCE_REF = "REPRISE-V1";
    static final int MAX_ANOMALIES = 300;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern COMPANY = Pattern.compile("\\b(DEPOT|ICP|POSTE|CENTRE|CLINIQUE|CABINET|HOPITAL|DISPENSAIRE|"
            + "ASSOCIATION|SOCIETE|STE|SARL|SA|GIE|ONG|DR)\\b");
    private static final Map<String, String> WHOLESALERS = Map.of("SOD", "SODIPHARM", "UBI", "UBIPHARM", "LBX", "LABOREX",
            "DUO", "DUOPHARM");
    private static final Map<String, DrugSchedule> SCHEDULES = Map.of("1", DrugSchedule.A, "2", DrugSchedule.B,
            "3", DrugSchedule.C, "4", DrugSchedule.ST);

    public record V1User(String login, String profile, String function, String name) {
    }

    public record Report(boolean applied, long durationMs, Map<String, String> pharmacy, Map<String, Integer> source,
                         Map<String, Long> result, List<V1User> usersToCreate, int anomalyCount, List<String> anomalies) {
    }

    private final CategoryRepository categories;
    private final GlobalCategoryRepository globalCategories;
    private final GlobalProductRepository globalProducts;
    private final ProductRepository products;
    private final ProductBarcodeRepository barcodes;
    private final CatalogService catalog;
    private final StockService stock;
    private final SupplierService supplierService;
    private final SupplierRepository suppliers;
    private final AccountService accounts;
    private final ProductFamilies families;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager txManager;
    private final jakarta.persistence.EntityManager em;

    /** Taille des paquets d'articles entre deux vidages du contexte JPA (performances). */
    static final int FLUSH_EVERY = 100;
    /** Longueurs EAN-8, UPC-A, EAN-13 et GTIN-14 : un tel code dans une colonne grossiste est un code-barres. */
    private static final Set<Integer> BARCODE_LENGTHS = Set.of(8, 12, 13, 14);

    /** Contexte d'une exécution : données lues, compteurs et anomalies. */
    private static final class Run {
        final MysqlDump dump;
        final Map<String, Long> result = new LinkedHashMap<>();
        final List<String> anomalies = new ArrayList<>();
        int anomalyCount;

        Run(MysqlDump dump) {
            this.dump = dump;
        }

        void count(String key, long n) {
            result.merge(key, n, Long::sum);
        }

        void anomaly(String message) {
            anomalyCount++;
            if (anomalies.size() < MAX_ANOMALIES) {
                anomalies.add(message);
            }
        }
    }

    /**
     * @param apply false : contrôle à blanc (tout est annulé, seul le rapport est renvoyé)
     */
    public Report run(byte[] content, boolean apply) {
        long start = System.currentTimeMillis();
        MysqlDump dump = MysqlDump.parse(content, TABLES);
        if (dump.rows("article").isEmpty()) {
            throw new ApiException(ErrorCode.BAD_FILE, "Le fichier ne contient pas la table « article » d'IGS v1");
        }
        Run run = new Run(dump);
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.setTimeout(1800);
        tx.executeWithoutResult(status -> {
            Map<String, UUID> categoryByRubric = migrateCategories(run);
            migrateSuppliers(run);
            migrateProducts(run, categoryByRubric);
            migrateCustomers(run);
            migratePayers(run);
            migrateHistory(run);
            migrateSettings(run);
            if (apply) {
                audit.record("IGS_V1_MIGRATION", "Tenant", TenantContext.requireTenantId(), Map.of("result", run.result,
                        "anomalies", run.anomalyCount));
            } else {
                status.setRollbackOnly();
            }
        });
        return new Report(apply, System.currentTimeMillis() - start, pharmacy(dump), source(dump), run.result,
                users(dump), run.anomalyCount, run.anomalies);
    }

    // ------------------------------------------------------------------ rayons

    private Map<String, UUID> migrateCategories(Run run) {
        Map<String, Category> byKey = new HashMap<>();
        categories.findAll().forEach(c -> byKey.putIfAbsent(key(c.getName()), c));
        Map<String, GlobalCategory> globals = new HashMap<>();
        globalCategories.findAll().forEach(g -> globals.putIfAbsent(key(g.getName()), g));
        Map<String, UUID> out = new HashMap<>();
        int order = 100;
        for (Map<String, String> r : run.dump.rows("rubrique")) {
            String label = text(r, "libelleRubrique");
            if (label == null) {
                continue;
            }
            order++;
            Category c = byKey.get(key(label));
            if (c == null) {
                c = new Category();
                c.setName(label);
                c.setSortOrder(order);
                GlobalCategory g = globals.get(key(label));
                c.setGlobalCategoryId(g == null ? null : g.getId());
                categories.save(c);
                byKey.put(key(label), c);
                run.count(g == null ? "rayonsCrees" : "rayonsCreesLiesAuReferentiel", 1);
            } else {
                run.count("rayonsExistants", 1);
            }
            out.put(r.get("rubriqueID"), c.getId());
        }
        return out;
    }

    // ------------------------------------------------------------- fournisseurs

    private void migrateSuppliers(Run run) {
        supplierService.ensureFromReference();
        List<Supplier> existing = new ArrayList<>(suppliers.findAllByOrderByName());
        for (Map<String, String> f : run.dump.rows("fournisseur")) {
            String name = text(f, "denomination");
            if (name == null) {
                continue;
            }
            String v1Code = Optional.ofNullable(text(f, "code")).map(s -> s.toUpperCase(Locale.ROOT)).orElse(null);
            String code = WHOLESALERS.getOrDefault(v1Code, v1Code);
            Optional<Supplier> match = existing.stream().filter(s -> (code != null && s.getCode().equalsIgnoreCase(code))
                    || key(s.getName()).equals(key(name)) || (WHOLESALERS.containsKey(v1Code)
                    && s.getCode().equalsIgnoreCase(WHOLESALERS.get(v1Code)))).findFirst();
            if (match.isPresent()) {
                Supplier s = match.get();
                if (s.getPhone() == null) {
                    s.setPhone(cut(text(f, "telephone"), 40));
                }
                if (s.getAddress() == null) {
                    s.setAddress(cut(text(f, "adresse"), 300));
                }
                suppliers.save(s);
                run.count("fournisseursExistants", 1);
                continue;
            }
            Supplier s = new Supplier();
            String base = cut(code == null ? key(name).replace(" ", "") : code.replaceAll("[^A-Z0-9_-]", ""), 24);
            String unique = base.isEmpty() ? "V1-" + f.get("fournisseurID") : base;
            if (existing.stream().anyMatch(x -> x.getCode().equalsIgnoreCase(base))) {
                unique = cut(base, 20) + "-" + f.get("fournisseurID");
            }
            s.setCode(unique);
            s.setName(cut(name, 150));
            s.setPhone(cut(text(f, "telephone"), 40));
            s.setAddress(cut(text(f, "adresse"), 300));
            String contact = text(f, "contactPers1");
            if (contact != null) {
                s.setNotes(cut("Contact : " + contact + Optional.ofNullable(text(f, "telephonePers1")).map(t -> " (" + t + ")")
                        .orElse(""), 1000));
            }
            suppliers.save(s);
            existing.add(s);
            run.count("fournisseursCrees", 1);
        }
    }

    // ------------------------------------------------------------------ articles

    private void migrateProducts(Run run, Map<String, UUID> categoryByRubric) {
        List<Map<String, String>> articles = run.dump.rows("article");
        Map<String, Map<String, String>> byId = new HashMap<>();
        articles.forEach(a -> byId.put(a.get("articleID"), a));
        Map<String, Map<String, String>> stockBy = new HashMap<>();
        run.dump.rows("stock").forEach(s -> stockBy.put(s.get("idarticle"), s));
        Map<String, Map<String, String>> chBy = new HashMap<>();
        for (Map<String, String> a : articles) {
            String parent = a.get("idCH");
            if (parent != null && !parent.equals("0") && byId.containsKey(parent)) {
                chBy.putIfAbsent(parent, a);
            }
        }
        Map<String, Set<String>> codesBy = new HashMap<>();
        for (Map<String, String> c : run.dump.rows("codebarre")) {
            String code = digits(c.get("codebarre"));
            if (code != null && byId.containsKey(c.get("idarticle"))) {
                codesBy.computeIfAbsent(c.get("idarticle"), k -> new LinkedHashSet<>()).add(code);
            }
        }
        Map<String, LocalDate> latestExpiry = new HashMap<>();
        for (Map<String, String> l : run.dump.rows("lignebl")) {
            LocalDate d = date(l.get("datePeremption"));
            if (d != null) {
                latestExpiry.merge(l.get("article"), d, (x, y) -> x.isAfter(y) ? x : y);
            }
        }
        LocalDate today = LocalDate.now();
        // Correspondances préchargées (une requête chacune au lieu de plusieurs par article)
        Map<String, UUID> byLegacy = new HashMap<>();
        Map<String, UUID> byName = new HashMap<>();
        jdbc.query("select id, legacy_ref, lower(name) from products", rs -> {
            UUID pid = rs.getObject(1, UUID.class);
            if (rs.getString(2) != null) {
                byLegacy.put(rs.getString(2), pid);
            } else {
                byName.putIfAbsent(rs.getString(3), pid);
            }
        });
        Map<String, UUID> barcodeOwner = new HashMap<>();
        jdbc.query("select code, product_id from product_barcodes", rs -> {
            barcodeOwner.put(rs.getString(1), rs.getObject(2, UUID.class));
        });
        Set<UUID> withStock = new java.util.HashSet<>(jdbc.queryForList("select distinct product_id from batches", UUID.class));
        Map<String, UUID> globalByCode = new HashMap<>();
        jdbc.query("select code, global_product_id from global_product_codes where code_type <> 'INTERNAL'", rs -> {
            globalByCode.putIfAbsent(rs.getString(1), rs.getObject(2, UUID.class));
        });
        Map<String, UUID> globalByName = new HashMap<>();
        jdbc.query("select lower(designation), id from global_products where status = 'ACTIVE'", rs -> {
            globalByName.putIfAbsent(rs.getString(1), rs.getObject(2, UUID.class));
        });
        // Une fiche de référence ne peut être liée qu'à un article de la pharmacie
        Map<UUID, UUID> linkedGlobal = new HashMap<>();
        jdbc.query("select global_product_id, id from products where global_product_id is not null", rs -> {
            linkedGlobal.put(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class));
        });
        // Codes article des grossistes (colonnes codeSOD, codeUBI, codeLBX, codeDUO) : codes propres à chaque grossiste
        // (V30), pas des codes-barres ; un code à 8, 12, 13 ou 14 chiffres saisi dans ces colonnes reste un code-barres
        Map<String, UUID> wholesalerIds = new HashMap<>();
        suppliers.findAllByOrderByName().forEach(s -> WHOLESALERS.forEach((col, code) -> {
            if (code.equalsIgnoreCase(s.getCode())) {
                wholesalerIds.putIfAbsent(col, s.getId());
            }
        }));
        Set<String> productHasSupplierCode = new java.util.HashSet<>();
        Set<String> supplierCodeTaken = new java.util.HashSet<>();
        jdbc.query("select product_id, supplier_id, code from product_supplier_codes", rs -> {
            productHasSupplierCode.add(rs.getString(1) + "|" + rs.getString(2));
            supplierCodeTaken.add(rs.getString(2) + "|" + rs.getString(3));
        });
        List<Object[]> newSupplierCodes = new ArrayList<>();
        Map<String, String> familyCache = new HashMap<>();
        int processed = 0;
        for (Map<String, String> a : articles) {
            if (++processed % FLUSH_EVERY == 0) {
                em.flush();
                em.clear();
            }
            String id = a.get("articleID");
            String parent = a.get("idCH");
            if (parent != null && !parent.equals("0") && byId.containsKey(parent)) {
                continue; // article CH : fusionné dans sa boîte
            }
            String name = text(a, "nom");
            if (name == null) {
                run.count("articlesIgnores", 1);
                continue;
            }
            Map<String, String> st = stockBy.getOrDefault(id, Map.of());
            Set<String> codes = new LinkedHashSet<>(codesBy.getOrDefault(id, Set.of()));
            Optional.ofNullable(digits(a.get("codeArticle"))).ifPresent(codes::add);
            Map<UUID, String> wholesalerCodes = new LinkedHashMap<>();
            for (String col : List.of("SOD", "UBI", "LBX", "DUO")) {
                String raw = a.get("code" + col);
                UUID sid = wholesalerIds.get(col);
                String code = sid == null ? null : wholesalerCode(raw);
                if (code != null && !BARCODE_LENGTHS.contains(code.length())) {
                    wholesalerCodes.putIfAbsent(sid, code);
                } else {
                    Optional.ofNullable(digits(raw)).ifPresent(codes::add);
                }
            }
            String legacy = "v1:" + id;
            UUID existingId = Optional.ofNullable(byLegacy.get(legacy))
                    .or(() -> codes.stream().map(barcodeOwner::get).filter(x -> x != null && !byLegacy.containsValue(x)).findFirst())
                    .or(() -> Optional.ofNullable(byName.get(name.toLowerCase(Locale.ROOT))))
                    .orElse(null);
            Product p = existingId == null ? null : products.findById(existingId).orElse(null);
            boolean creation = p == null;
            if (creation) {
                p = new Product();
            }
            // Désignation exacte d'abord (codes parfois partagés entre articles voisins en v1), puis code ;
            // une fiche déjà liée à un autre article de la pharmacie n'est pas réutilisée
            Product self = p;
            java.util.function.Predicate<UUID> free = x -> x != null
                    && (!linkedGlobal.containsKey(x) || (self != null && linkedGlobal.get(x).equals(self.getId())));
            UUID gid = Optional.ofNullable(globalByName.get(name.toLowerCase(Locale.ROOT))).filter(free)
                    .or(() -> java.util.stream.Stream.concat(codes.stream(), wholesalerCodes.values().stream())
                            .map(globalByCode::get).filter(free).findFirst())
                    .orElse(null);
            GlobalProduct g = gid == null ? null : globalProducts.findById(gid).orElse(null);

            long ppu = number(st.get("ppuDefaut"));
            long pcu = number(st.get("pcuDefaut"));
            if (ppu <= 0) {
                run.anomaly("Prix de vente absent : « " + name + " » (v1 #" + id + ")");
            } else if (pcu > ppu) {
                run.anomaly("Prix d'achat " + pcu + " > prix de vente " + ppu + " : « " + name + " » (v1 #" + id + ")");
            }
            int min = (int) number(st.get("min"));
            int max = (int) number(st.get("max"));
            if (min > max) {
                run.anomaly("Stock min " + min + " > max " + max + " (inversés) : « " + name + " »");
                int t = min;
                min = max;
                max = t;
            }
            Map<String, String> ch = chBy.get(id);
            int unitsPerBox = ch == null ? 1 : (int) number(ch.get("qteCH"));
            long chPrice = ch == null ? 0 : number(stockBy.getOrDefault(ch.get("articleID"), Map.of()).get("ppuDefaut"));
            boolean retail = ch != null && unitsPerBox >= 2 && chPrice > 0;
            if (ch != null && !retail) {
                run.anomaly("Détail CH non repris (unités par boîte ou prix de détail manquant) : « " + name + " »");
            }
            Product cur = p;
            String family = familyCache.computeIfAbsent(String.valueOf(a.get("categorie")), k -> {
                try {
                    return families.normalize(ProductFamilies.fromV1(k));
                } catch (ApiException e) {
                    return null;
                }
            });
            // Extraction partielle (export CSV des articles : ni tableau, ni liste sociale, ni TVA) : ces champs viennent
            // de la fiche du référentiel liée, sinon l'article garde les siens
            boolean withSchedule = a.containsKey("tableau");
            DrugSchedule schedule = withSchedule ? SCHEDULES.getOrDefault(a.get("tableau"), DrugSchedule.NONE)
                    : g != null && g.getDrugSchedule() != null ? g.getDrugSchedule() : cur.getDrugSchedule();
            Boolean rx = withSchedule ? null : g != null ? g.isRxRequired() : cur.isRxRequired();
            boolean social = a.containsKey("ls") ? "1".equals(a.get("ls")) : g != null ? g.isSocialList() : cur.isSocialList();
            BigDecimal vat = a.containsKey("tva") ? ("1".equals(a.get("tva")) ? new BigDecimal("18") : BigDecimal.ZERO)
                    : g != null ? (g.isVatApplicable() ? new BigDecimal("18") : BigDecimal.ZERO) : cur.getVatRate();
            ProductRequest req = new ProductRequest(name, cur.getInternalCode(),
                    first(g == null ? null : g.getDci(), cur.getDci()), first(g == null ? null : g.getDosage(), cur.getDosage()),
                    first(g == null ? null : g.getForm(), cur.getForm()), first(g == null ? null : g.getPackaging(), cur.getPackaging()),
                    first(g == null ? null : g.getLaboratory(), cur.getLaboratory()),
                    // au rejeu, le classement fait dans IGS (catégorie, rubrique, famille, seuils) reste si la source n'en a pas
                    Optional.ofNullable(categoryByRubric.get(a.get("rubrique"))).orElse(cur.getCategoryId()),
                    cur.getShelfId(), schedule, cur.getRubric(), social, rx, vat,
                    Math.max(0, pcu), Math.max(0, ppu), retail, retail ? unitsPerBox : 1, retail ? "unité" : null,
                    retail ? chPrice : null, st.containsKey("min") ? Math.max(0, min) : cur.getReorderMin(),
                    st.containsKey("max") ? Math.max(0, max) : cur.getReorderMax(), true, null, null,
                    g == null ? cur.getGlobalProductId() : g.getId(), family != null ? family : cur.getProductFamily());
            try {
                catalog.apply(p, req, creation);
            } catch (ApiException e) {
                run.anomaly("Article non repris « " + name + " » : " + e.getMessage());
                run.count("articlesIgnores", 1);
                continue;
            }
            p.setLegacyRef(legacy);
            products.save(p);
            byLegacy.put(legacy, p.getId());
            run.count(creation ? "articlesCrees" : "articlesMisAJour", 1);
            if (p.getGlobalProductId() != null) {
                linkedGlobal.put(p.getGlobalProductId(), p.getId());
                run.count("articlesLiesAuReferentiel", 1);
            }
            for (String code : codes) {
                UUID owner = barcodeOwner.get(code);
                if (owner != null) {
                    if (!owner.equals(p.getId())) {
                        run.anomaly("Code " + code + " déjà attribué à un autre article : non repris sur « " + name + " »");
                    }
                    continue;
                }
                ProductBarcode b = new ProductBarcode();
                b.setProductId(p.getId());
                b.setCodeType(code.length() == 7 ? CodeType.CIP : CodeType.EAN);
                b.setCode(code);
                barcodes.save(b);
                barcodeOwner.put(code, p.getId());
                run.count("codesBarres", 1);
            }
            for (Map.Entry<UUID, String> w : wholesalerCodes.entrySet()) {
                if (productHasSupplierCode.contains(p.getId() + "|" + w.getKey())) {
                    continue; // déjà repris, ou saisi dans IGS
                }
                if (!supplierCodeTaken.add(w.getKey() + "|" + w.getValue())) {
                    run.anomaly("Code grossiste " + w.getValue() + " déjà attribué à un autre article : non repris sur « "
                            + name + " »");
                    continue;
                }
                productHasSupplierCode.add(p.getId() + "|" + w.getKey());
                newSupplierCodes.add(new Object[] {UUID.randomUUID(), TenantContext.requireTenantId(), p.getId(),
                        w.getKey(), w.getValue()});
                run.count("codesGrossistes", 1);
            }
            if (creation) {
                catalog.recordPrice(p);
            }
            catalog.updateCompleteness(p);
            if (withStock.contains(p.getId())) {
                run.count("stocksDejaRepris", 1);
            } else if (openingStock(run, p, name, st, ch == null ? null : stockBy.get(ch.get("articleID")), retail, pcu,
                    first(date(st.get("dp")), latestExpiry.get(id)), today)) {
                withStock.add(p.getId());
            }
        }
        if (!newSupplierCodes.isEmpty()) {
            em.flush();
            jdbc.batchUpdate("""
                    insert into product_supplier_codes (id, tenant_id, product_id, supplier_id, code, updated_by)
                    values (?, ?, ?, ?, ?, 'MIGRATION') on conflict do nothing
                    """, newSupplierCodes);
        }
    }

    /** Lot d'ouverture unique (la v1 ne gère pas les lots) ; jamais repris deux fois. */
    /** @return true si un lot a été créé */
    private boolean openingStock(Run run, Product p, String name, Map<String, String> st, Map<String, String> chStock,
                                 boolean retail, long pcu, LocalDate expiry, LocalDate today) {
        long boxes = number(st.get("qteTot"));
        long units = retail && chStock != null ? number(chStock.get("qteTot")) : 0;
        if (boxes < 0 || units < 0) {
            run.anomaly("Stock négatif repris à 0 (inventaire à faire) : « " + name + " » (" + boxes + " boîte(s)"
                    + (units != 0 ? ", " + units + " unité(s)" : "") + ")");
        }
        boxes = Math.max(0, boxes);
        units = Math.max(0, units);
        if (boxes + units == 0) {
            return false;
        }
        if (expiry == null) {
            run.count("lotsSansPeremption", 1);
        } else if (expiry.isBefore(today)) {
            run.anomaly("Lot repris périmé (" + expiry + ") : « " + name + " »");
        }
        stock.receiveInternal(p, LOT, expiry, (int) boxes, (int) units, pcu > 0 ? pcu : null, null, MovementType.OPENING,
                "Reprise IGS v1", "MIGRATION", null);
        run.count("lotsOuverture", 1);
        run.count("valeurStockPCU", boxes * Math.max(0, pcu) + (retail && p.getUnitsPerBox() > 0
                ? units * Math.max(0, pcu) / p.getUnitsPerBox() : 0));
        return true;
    }

    // ------------------------------------------------------------------ clients

    private void migrateCustomers(Run run) {
        Map<String, Long> saleTotal = saleTotals(run.dump);
        Map<String, Long> due = new HashMap<>();
        for (Map<String, String> p : run.dump.rows("pret")) {
            Long t = saleTotal.get(p.get("idvente"));
            if (t == null) {
                run.anomaly("Bon v1 #" + p.get("pretID") + " : vente " + p.get("idvente") + " introuvable (ignoré)");
                continue;
            }
            due.merge(p.get("idClient"), t, Long::sum);
        }
        Map<String, Long> paid = new HashMap<>();
        for (Map<String, String> v : run.dump.rows("versement")) {
            paid.merge(v.get("idclient"), number(v.get("montant")), Long::sum);
        }
        for (Map<String, String> c : run.dump.rows("client")) {
            String name = join(text(c, "nomClient"), text(c, "prenomClient"));
            if (name == null) {
                continue;
            }
            long balance = due.getOrDefault(c.get("clientID"), 0L) - paid.getOrDefault(c.get("clientID"), 0L);
            UUID id = findCustomer(name).orElse(null);
            if (id == null) {
                String email = text(c, "email");
                id = accounts.saveCustomer(null, new AccountService.CustomerRequest(cut(name, 160), "V1-" + c.get("clientID"),
                        cut(text(c, "telephone"), 40), null, email != null && EMAIL.matcher(email).matches() ? email : null,
                        cut(text(c, "adresse"), 300),
                        COMPANY.matcher(key(name)).find() ? CustomerKind.COMPANY : CustomerKind.INDIVIDUAL,
                        Math.max(0, balance), true, "Repris d'IGS v1 : plafond de crédit à confirmer"), true).id();
                run.count("clientsCrees", 1);
            } else {
                run.count("clientsExistants", 1);
            }
            Long already = jdbc.queryForObject("select count(*) from account_movements where account_id = ? and reference = ?",
                    Long.class, id, BALANCE_REF);
            if (balance != 0 && (already == null || already == 0)) {
                accounts.movement(AccountType.CUSTOMER, id, balance > 0 ? AccountMovementType.CHARGE : AccountMovementType.PAYMENT,
                        Math.abs(balance), null, BALANCE_REF, null, null, "Solde des bons repris d'IGS v1");
                run.count(balance > 0 ? "creancesClients" : "avancesClients", Math.abs(balance));
            }
        }
    }

    private Optional<UUID> findCustomer(String name) {
        PageResponse<AccountService.CustomerResponse> page = accounts.searchCustomers(name, null, PageRequest.of(0, 20));
        return page.content().stream().filter(c -> key(c.name()).equals(key(name))).map(AccountService.CustomerResponse::id)
                .findFirst();
    }

    // ------------------------------------------------------------ tiers payants

    private void migratePayers(Run run) {
        Map<String, UUID> payerByV1 = new HashMap<>();
        List<AccountService.PayerResponse> existing = accounts.listPayers();
        for (Map<String, String> co : run.dump.rows("compagnie")) {
            String name = text(co, "nomCompagnie");
            if (name == null) {
                continue;
            }
            Optional<UUID> match = existing.stream().filter(p -> key(p.name()).equals(key(name)))
                    .map(AccountService.PayerResponse::id).findFirst();
            UUID id;
            if (match.isPresent()) {
                id = match.get();
                run.count("tiersPayantsExistants", 1);
            } else {
                String type = key(join(text(co, "typecompagnie"), text(co, "code"), name));
                PayerKind kind = type.contains("IPM") ? PayerKind.IPM : type.contains("MUTUELLE") ? PayerKind.MUTUELLE
                        : type.contains("ASSURANCE") ? PayerKind.ASSURANCE : PayerKind.ENTREPRISE;
                id = accounts.savePayer(null, new AccountService.PayerRequest(cut(name, 160), null, kind, null,
                        text(co, "telephone"), null, text(co, "adresse"), true)).id();
                run.count("tiersPayantsCrees", 1);
            }
            payerByV1.put(co.get("compagnieID"), id);
        }
        for (Map<String, String> ad : run.dump.rows("adherant")) {
            UUID payer = payerByV1.get(ad.get("compagnie"));
            String name = join(text(ad, "nomClient"), text(ad, "prenomClient"));
            if (payer == null || name == null) {
                run.anomaly("Adhérent v1 #" + ad.get("adherantID") + " sans tiers payant connu (ignoré)");
                continue;
            }
            String number = Optional.ofNullable(text(ad, "codeA")).orElse("V1-" + ad.get("adherantID"));
            boolean known = accounts.searchMembers(payer, number, PageRequest.of(0, 5)).content().stream()
                    .anyMatch(m -> m.memberNumber().equalsIgnoreCase(number));
            if (known) {
                run.count("adherentsExistants", 1);
                continue;
            }
            long pct = number(ad.get("pourcentage"));
            accounts.saveMember(payer, null, new AccountService.MemberRequest(cut(name, 160), cut(number, 60),
                    cut(text(ad, "codeF"), 60), null, pct > 0 && pct <= 100 ? BigDecimal.valueOf(pct) : null, null, true));
            run.count("adherentsCrees", 1);
        }
    }

    // ------------------------------------------------------------- historique

    /** Chiffre d'affaires et nombre de ventes par mois (comparaisons du tableau de bord). */
    private void migrateHistory(Run run) {
        Map<String, Long> totals = saleTotals(run.dump);
        Map<YearMonth, long[]> byMonth = new TreeMap<>();
        for (Map<String, String> v : run.dump.rows("vente")) {
            Long total = totals.get(v.get("venteID"));
            LocalDate d = date(v.get("dateVente"));
            if (total == null || d == null) {
                continue;
            }
            long[] m = byMonth.computeIfAbsent(YearMonth.from(d), k -> new long[2]);
            m[0] += total;
            m[1]++;
        }
        int empty = (int) run.dump.rows("vente").stream().filter(v -> !totals.containsKey(v.get("venteID"))).count();
        if (empty > 0) {
            run.anomaly(empty + " vente(s) v1 sans ligne ignorée(s) dans l'historique");
        }
        for (Map.Entry<YearMonth, long[]> e : byMonth.entrySet()) {
            int n = jdbc.update("""
                    insert into sales_history_months (tenant_id, month, revenue, sales_count) values (?, ?, ?, ?)
                    on conflict (tenant_id, month) do nothing
                    """, TenantContext.requireTenantId(), Date.valueOf(e.getKey().atDay(1)), e.getValue()[0],
                    (int) e.getValue()[1]);
            run.count(n > 0 ? "moisHistorique" : "moisHistoriqueDejaPresents", 1);
        }
    }

    /** Réglages v1 (table parametrage) : couverture des commandes en jours. */
    private void migrateSettings(Run run) {
        run.dump.rows("parametrage").stream().findFirst().ifPresent(p -> {
            long cover = number(p.get("nbrJourCom"));
            if (cover >= 1 && cover <= 120) {
                jdbc.update("update tenants set order_cover_days = ? where id = ?", (int) cover, TenantContext.requireTenantId());
                run.count("couvertureCommandeJours", cover);
            }
        });
    }

    /** Total de chaque vente : lignes (quantité × prix) moins la remise ; absente si la vente n'a pas de ligne. */
    private static Map<String, Long> saleTotals(MysqlDump dump) {
        Map<String, Long> lines = new HashMap<>();
        for (Map<String, String> l : dump.rows("lignevente")) {
            lines.merge(l.get("idvente"), number(l.get("quantiteV")) * number(l.get("ppuV")), Long::sum);
        }
        Map<String, Long> out = new HashMap<>();
        for (Map<String, String> v : dump.rows("vente")) {
            Long t = lines.get(v.get("venteID"));
            if (t != null) {
                out.put(v.get("venteID"), t - number(v.get("reduction")));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ rapport

    private static Map<String, String> pharmacy(MysqlDump dump) {
        Map<String, String> out = new LinkedHashMap<>();
        dump.rows("site").stream().findFirst().ifPresent(s -> {
            for (String[] f : new String[][]{{"denomination", "denomination"}, {"titulaire", "pt"}, {"arrete", "numArret"},
                    {"autorisationDPM", "numPharmacie"}, {"autorisationOuverture", "numAutOuv"}, {"ninea", "ninea"},
                    {"registreCommerce", "rcc"}, {"adresse", "adresse"}, {"region", "region"}, {"telephone", "telephone"},
                    {"email", "email"}}) {
                Optional.ofNullable(text(s, f[1])).ifPresent(v -> out.put(f[0], v));
            }
        });
        return out;
    }

    private static Map<String, Integer> source(MysqlDump dump) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String t : TABLES) {
            out.put(t, dump.rows(t).size());
        }
        out.put("articlesEnStock", (int) dump.rows("stock").stream().filter(s -> number(s.get("qteTot")) > 0).count());
        return out;
    }

    /** Comptes v1 à recréer (sans mot de passe : MD5 non repris). */
    private static List<V1User> users(MysqlDump dump) {
        Map<String, Map<String, String>> rh = new HashMap<>();
        dump.rows("ressourcehumaine").forEach(r -> rh.put(r.get("ressourceHumaineID"), r));
        Map<String, String> functions = new HashMap<>();
        dump.rows("fonction").forEach(f -> functions.put(f.get("fonctionID"), text(f, "libelleFonct")));
        List<V1User> out = new ArrayList<>();
        for (Map<String, String> u : dump.rows("users")) {
            Map<String, String> person = rh.getOrDefault(u.get("idRH"), Map.of());
            out.add(new V1User(text(u, "login"), text(u, "profile"), functions.get(person.get("fonction")),
                    join(text(person, "prenom"), text(person, "nom"))));
        }
        return out;
    }

    // ------------------------------------------------------------------ outils

    private static String text(Map<String, String> row, String col) {
        return MysqlDump.repair(row.get(col));
    }

    private static long number(String v) {
        if (v == null || v.isBlank()) {
            return 0;
        }
        try {
            return Math.round(Double.parseDouble(v.trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static LocalDate date(String v) {
        if (v == null || v.length() < 10 || v.startsWith("0000")) {
            return null;
        }
        try {
            return LocalDate.parse(v.substring(0, 10));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Code article d'un grossiste : 5 à 14 chiffres. */
    private static String wholesalerCode(String v) {
        String s = v == null ? "" : v.trim();
        return s.matches("[0-9]{5,14}") && !s.matches("0+") ? s : null;
    }

    /** Code scannable : 7 (CIP) à 14 chiffres. */
    private static String digits(String v) {
        String s = v == null ? "" : v.trim();
        return s.matches("[0-9]{7,14}") && !s.matches("0+") ? s : null;
    }

    private static String join(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) {
            if (p != null && !p.isBlank()) {
                b.append(b.isEmpty() ? "" : " ").append(p.trim());
            }
        }
        return b.isEmpty() ? null : b.toString();
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }

    @SafeVarargs
    private static <T> T first(T... values) {
        for (T v : values) {
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    static String key(String s) {
        return s == null ? "" : Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", " ").trim();
    }
}
