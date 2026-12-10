package com.igspharma.reference;

import com.igspharma.audit.AuditService;
import com.igspharma.common.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Classement d'un catalogue de pharmacie selon le référentiel IGS : catégorie (rayons de base R1 à R22), rubrique,
 * famille de produit et, en option, rayon physique R1 à R22. Sert aux pharmacies reprises d'un autre logiciel
 * (PillTrack, fichiers) dont les articles n'ont pas de classement exploitable.
 * <p>
 * Règles de sûreté : seuls les champs vides sont remplis (un classement saisi par la pharmacie n'est jamais remplacé),
 * le stock, les prix, les codes et les ventes ne sont pas touchés, et l'appel par défaut est un contrôle à blanc.
 * <p>
 * Rapprochement d'un article avec le référentiel, dans l'ordre : fiche déjà liée, code-barres, nom identique (sans
 * accents ni ponctuation), article « CH » / « IB » (rayon R7 du référentiel), nom approché (même nom commercial, mêmes
 * nombres, mots communs), forme lue dans le nom (mots que le référentiel range presque toujours dans le même rayon),
 * nom commercial dont toutes les fiches du référentiel sont dans le même rayon. Les fiches du référentiel sans
 * catégorie reçoivent celle des fiches de même forme et de même tableau.
 * À exécuter dans le contexte RLS de la pharmacie cible.
 */
@Service
@RequiredArgsConstructor
public class CatalogClassifyService {

    public record Options(boolean apply, boolean shelves) {
    }

    /**
     * Une ligne du rapport par article examiné.
     * @param method CATEGORIE, RUBRIQUE (classement déjà commencé par la pharmacie), LIEE, CODE, NOM, CH_IB, APPROCHE,
     *               FORME, MARQUE ou NON_CLASSE
     * @param fields champs remplis (ou à remplir en contrôle à blanc)
     */
    public record Line(UUID productId, String product, String method, String code, String category, String family,
                       String reference, String detail, String fields) {
    }

    public record Report(boolean applied, boolean shelves, int products, int alreadyClassified, int examined,
                         Map<String, Integer> byMethod, Map<String, Integer> byCategory,
                         int categoriesCreated, int shelvesCreated, int categorySet, int rubricSet, int familySet,
                         int shelfSet, int unclassified, List<Line> lines) {
    }

    /** Méthodes sûres (rapprochement exact) et méthodes à relire. */
    public static final Set<String> TO_REVIEW = Set.of("APPROCHE", "FORME", "MARQUE", "CH_IB");

    private final JdbcTemplate jdbc;
    private final ProductFamilies families;
    private final AuditService audit;

    private record GCat(UUID id, String code, String name, String icon, int sort) {
    }

    private record Ref(UUID id, String designation, String key, String first, List<String> words, List<String> numbers,
                       String catCode, String rubric, String family, String form, String schedule) {
    }

    private record Prod(UUID id, String name, UUID categoryId, String rubric, String family, UUID shelfId,
                        UUID globalId, String schedule) {
    }

    private record Decision(String method, String code, Ref ref, String detail) {
    }

    @Transactional
    public Report classify(Options opt) {
        // ------------------------------------------------------------------ référentiel
        Map<String, GCat> gcats = new LinkedHashMap<>();
        Map<UUID, String> gcatCode = new HashMap<>();
        jdbc.query("select id, code, name, icon, sort_order from global_categories where active order by sort_order", rs -> {
            GCat g = new GCat(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5));
            gcats.put(g.code(), g);
            gcatCode.put(g.id(), g.code());
        });
        List<Ref> refs = new ArrayList<>();
        jdbc.query("""
                select id, designation, category_id, rubric, product_family, form, drug_schedule
                from global_products where status = 'ACTIVE'
                """, rs -> {
            String d = rs.getString(2);
            List<String> words = words(d);
            String cat = gcatCode.get(rs.getObject(3, UUID.class));
            String rubric = rs.getString(4);
            if (cat == null && rubric != null && gcats.containsKey(rubric.trim().toUpperCase(Locale.ROOT))) {
                cat = rubric.trim().toUpperCase(Locale.ROOT);
            }
            refs.add(new Ref(rs.getObject(1, UUID.class), d, key(d), words.isEmpty() ? "" : words.get(0), words,
                    numbers(d), cat, rubric, rs.getString(5), formKey(rs.getString(6)), rs.getString(7)));
        });
        Map<UUID, Ref> refById = new HashMap<>();
        Map<String, List<Ref>> refByKey = new HashMap<>();
        Map<String, List<Ref>> refByFirst = new HashMap<>();
        for (Ref r : refs) {
            refById.put(r.id(), r);
            refByKey.computeIfAbsent(r.key(), k -> new ArrayList<>()).add(r);
            refByFirst.computeIfAbsent(r.first(), k -> new ArrayList<>()).add(r);
        }
        Map<String, UUID> refByCode = new HashMap<>();
        jdbc.query("select code, global_product_id from global_product_codes where code_type <> 'INTERNAL'",
                rs -> {
                    refByCode.putIfAbsent(rs.getString(1), rs.getObject(2, UUID.class));
                });

        // Statistiques apprises du référentiel (fiches classées) : forme + tableau, mots de forme, famille par rayon
        Map<String, Map<String, Integer>> byFormSchedule = new HashMap<>();
        Map<String, Map<String, Integer>> byWord = new HashMap<>();
        Map<String, Map<String, Integer>> familyByCat = new HashMap<>();
        for (Ref r : refs) {
            if (r.catCode() == null) {
                continue;
            }
            if (r.form() != null) {
                inc(byFormSchedule, r.form() + "|" + r.schedule(), r.catCode());
            }
            for (String w : new HashSet<>(r.words().subList(Math.min(1, r.words().size()), r.words().size()))) {
                inc(byWord, w, r.catCode());
            }
            if (r.family() != null) {
                inc(familyByCat, r.catCode(), r.family());
            }
        }
        Map<UUID, String> refCat = new HashMap<>();
        for (Ref r : refs) {
            String c = r.catCode();
            if (c == null && r.form() != null) {
                c = consensus(byFormSchedule.get(r.form() + "|" + r.schedule()), 10, 0.6);
            }
            if (c != null) {
                refCat.put(r.id(), c);
            }
        }

        // ------------------------------------------------------------------ pharmacie
        Map<UUID, UUID> catByGlobal = new HashMap<>();
        Map<String, UUID> catByName = new HashMap<>();
        Map<UUID, String> codeOfCategory = new HashMap<>();
        jdbc.query("select id, global_category_id, name from categories", rs -> {
            UUID g = rs.getObject(2, UUID.class);
            if (g != null) {
                catByGlobal.putIfAbsent(g, rs.getObject(1, UUID.class));
                if (gcatCode.containsKey(g)) {
                    codeOfCategory.put(rs.getObject(1, UUID.class), gcatCode.get(g));
                }
            }
            catByName.putIfAbsent(rs.getString(3).trim().toLowerCase(Locale.ROOT), rs.getObject(1, UUID.class));
        });
        Map<String, UUID> shelfByCode = new HashMap<>();
        Map<String, UUID> shelfByName = new HashMap<>();
        jdbc.query("select id, code, name from shelves", rs -> {
            shelfByCode.putIfAbsent(rs.getString(2).trim().toUpperCase(Locale.ROOT), rs.getObject(1, UUID.class));
            shelfByName.putIfAbsent(rs.getString(3).trim().toLowerCase(Locale.ROOT), rs.getObject(1, UUID.class));
        });
        Map<UUID, List<String>> codesByProduct = new HashMap<>();
        jdbc.query("select product_id, code from product_barcodes", rs -> {
            codesByProduct.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>()).add(rs.getString(2));
        });
        List<Prod> prods = new ArrayList<>();
        jdbc.query("""
                select id, name, category_id, rubric, product_family, shelf_id, global_product_id, drug_schedule
                from products where merged_into_id is null order by name
                """, rs -> {
            prods.add(new Prod(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
                    blank(rs.getString(4)), blank(rs.getString(5)), rs.getObject(6, UUID.class),
                    rs.getObject(7, UUID.class), rs.getString(8)));
        });

        // ------------------------------------------------------------------ décisions
        Map<String, Integer> byMethod = new LinkedHashMap<>();
        Map<String, Integer> byCategory = new TreeMap<>(Comparator.comparingInt(CatalogClassifyService::codeOrder));
        List<Line> lines = new ArrayList<>();
        List<Object[]> updates = new ArrayList<>();
        Map<String, UUID> createdCats = new HashMap<>();
        Map<String, UUID> createdShelves = new HashMap<>();
        int already = 0;
        int catSet = 0;
        int rubSet = 0;
        int famSet = 0;
        int shelfSet = 0;
        int unclassified = 0;
        for (Prod p : prods) {
            boolean needCat = p.categoryId() == null;
            boolean needRub = p.rubric() == null;
            boolean needFam = p.family() == null;
            boolean needShelf = opt.shelves() && p.shelfId() == null;
            if (!needCat && !needRub && !needFam && !needShelf) {
                already++;
                continue;
            }
            Decision d;
            if (p.categoryId() != null && codeOfCategory.containsKey(p.categoryId())) {
                // la pharmacie a déjà rangé l'article dans un rayon de base : on complète à partir de ce rayon
                d = new Decision("CATEGORIE", codeOfCategory.get(p.categoryId()), null, "catégorie déjà choisie");
            } else if (p.rubric() != null && gcats.containsKey(p.rubric().toUpperCase(Locale.ROOT))) {
                d = new Decision("RUBRIQUE", p.rubric().toUpperCase(Locale.ROOT), null, "rubrique déjà saisie");
            } else {
                d = decide(p, codesByProduct.getOrDefault(p.id(), List.of()), refById, refByCode, refByKey,
                        refByFirst, refCat, byWord);
            }
            if (d.code() == null) {
                byMethod.merge(d.method(), 1, Integer::sum);
                unclassified++;
                lines.add(new Line(p.id(), p.name(), d.method(), null, null, null,
                        d.ref() == null ? null : d.ref().designation(), d.detail(), ""));
                continue;
            }
            GCat gc = gcats.get(d.code());
            String family = null;
            if (needFam) {
                family = familyOf(d.ref() != null ? d.ref().family() : null);
                if (family == null) {
                    family = familyOf(consensus(familyByCat.get(d.code()), 5, 0.5));
                }
            }
            UUID catId = null;
            if (needCat) {
                catId = catByGlobal.get(gc.id());
                if (catId == null) {
                    catId = catByName.get(gc.name().trim().toLowerCase(Locale.ROOT));
                }
                if (catId == null) {
                    catId = createdCats.computeIfAbsent(gc.code(), c -> opt.apply() ? createCategory(gc) : UUID.randomUUID());
                }
            }
            UUID shelfId = null;
            if (needShelf) {
                shelfId = shelfByCode.get(gc.code());
                if (shelfId == null) {
                    shelfId = shelfByName.get(gc.name().trim().toLowerCase(Locale.ROOT));
                }
                if (shelfId == null) {
                    shelfId = createdShelves.computeIfAbsent(gc.code(), c -> opt.apply() ? createShelf(gc) : UUID.randomUUID());
                }
            }
            if (catId == null && !needRub && family == null && shelfId == null) {
                // rien à compléter (ex. famille introuvable au rejeu) : l'article n'est pas réécrit
                already++;
                continue;
            }
            byMethod.merge(d.method(), 1, Integer::sum);
            byCategory.merge(d.code(), 1, Integer::sum);
            List<String> fields = new ArrayList<>();
            if (catId != null) {
                fields.add("catégorie");
                catSet++;
            }
            if (needRub) {
                fields.add("rubrique");
                rubSet++;
            }
            if (family != null) {
                fields.add("famille");
                famSet++;
            }
            if (shelfId != null) {
                fields.add("rayon");
                shelfSet++;
            }
            lines.add(new Line(p.id(), p.name(), d.method(), d.code(), gc.name(), family,
                    d.ref() == null ? null : d.ref().designation(), d.detail(), String.join(", ", fields)));
            updates.add(new Object[]{catId, needRub ? d.code() : null, family, shelfId, p.id()});
        }

        if (opt.apply() && !updates.isEmpty()) {
            String actor = cut(TenantContext.actorName(), 160);
            List<Object[]> args = updates.stream().map(u -> new Object[]{u[0], u[1], u[2], u[3], actor, u[4]}).toList();
            // coalesce : une valeur saisie entre la lecture et l'écriture n'est jamais remplacée
            jdbc.batchUpdate("""
                    update products set category_id = coalesce(category_id, ?), rubric = coalesce(nullif(rubric, ''), ?),
                           product_family = coalesce(nullif(product_family, ''), ?), shelf_id = coalesce(shelf_id, ?),
                           updated_at = now(), updated_by = ?, version = version + 1
                    where id = ?
                    """, args);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("articles", updates.size());
            details.put("categories", catSet);
            details.put("rubriques", rubSet);
            details.put("familles", famSet);
            details.put("rayons", shelfSet);
            details.put("nonClasses", unclassified);
            details.put("methodes", byMethod);
            audit.record("CATALOG_CLASSIFIED", "Tenant", null, details);
        }
        return new Report(opt.apply(), opt.shelves(), prods.size(), already, prods.size() - already, byMethod, byCategory,
                createdCats.size(), createdShelves.size(), catSet, rubSet, famSet, shelfSet, unclassified, lines);
    }

    // ------------------------------------------------------------------ rapprochement

    private Decision decide(Prod p, List<String> codes, Map<UUID, Ref> refById, Map<String, UUID> refByCode,
                            Map<String, List<Ref>> refByKey, Map<String, List<Ref>> refByFirst, Map<UUID, String> refCat,
                            Map<String, Map<String, Integer>> byWord) {
        // 1. fiche déjà liée au référentiel
        Ref linked = p.globalId() == null ? null : refById.get(p.globalId());
        if (linked != null && refCat.containsKey(linked.id())) {
            return new Decision("LIEE", refCat.get(linked.id()), linked, "fiche liée au référentiel");
        }
        // 2. code-barres connu du référentiel
        for (String c : codes) {
            Ref r = refById.get(refByCode.get(c));
            if (r != null && refCat.containsKey(r.id())) {
                return new Decision("CODE", refCat.get(r.id()), r, "code " + c);
            }
        }
        // 3. nom identique (une seule catégorie parmi les fiches de même nom)
        String key = key(p.name());
        List<Ref> same = refByKey.getOrDefault(key, List.of()).stream().filter(r -> refCat.containsKey(r.id())).toList();
        if (!same.isEmpty() && same.stream().map(r -> refCat.get(r.id())).distinct().count() == 1) {
            return new Decision("NOM", refCat.get(same.get(0).id()), same.get(0), "nom identique");
        }
        List<String> words = words(p.name());
        // 4. articles CH / IB (conditionnement hospitalier, Initiative de Bamako) : rayon R7 du référentiel
        if (!words.isEmpty() && (words.get(words.size() - 1).equals("CH") || words.get(words.size() - 1).equals("IB"))) {
            Ref near = nearest(words, numbers(p.name()), refByFirst, refCat);
            return new Decision("CH_IB", "R7", near, "article « " + words.get(words.size() - 1) + " »");
        }
        // 5. nom approché
        Ref near = nearest(words, numbers(p.name()), refByFirst, refCat);
        if (near != null) {
            return new Decision("APPROCHE", refCat.get(near.id()), near, "nom approché");
        }
        // 6. forme lue dans le nom
        Map<String, Double> votes = new HashMap<>();
        List<String> used = new ArrayList<>();
        for (String w : new LinkedHashSet<>(words.subList(Math.min(1, words.size()), words.size()))) {
            Map<String, Integer> dist = byWord.get(w);
            String c = consensus(dist, 15, 0.7);
            if (c != null) {
                double share = (double) dist.get(c) / dist.values().stream().mapToInt(Integer::intValue).sum();
                votes.merge(c, share, Double::sum);
                used.add(w);
            }
        }
        if (!votes.isEmpty()) {
            double total = votes.values().stream().mapToDouble(Double::doubleValue).sum();
            Map.Entry<String, Double> best = votes.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow();
            if (best.getValue() / total >= 0.7) {
                return new Decision("FORME", best.getKey(), null, "mot(s) " + String.join(", ", used));
            }
        }
        // 7. nom commercial dont toutes les fiches du référentiel sont dans le même rayon
        if (!words.isEmpty() && words.get(0).length() >= 3) {
            Map<String, Integer> dist = new HashMap<>();
            for (Ref r : refByFirst.getOrDefault(words.get(0), List.of())) {
                if (refCat.containsKey(r.id())) {
                    dist.merge(refCat.get(r.id()), 1, Integer::sum);
                }
            }
            String c = consensus(dist, 2, 0.75);
            if (c != null && !contradicted(c, words, byWord)) {
                return new Decision("MARQUE", c, null, "fiches « " + words.get(0) + " » du référentiel");
            }
        }
        // Sans indice fiable (ex. comprimé sans tableau connu : R1, R2 ou R3), l'article reste à classer à la main
        return new Decision("NON_CLASSE", null, null, "aucun indice fiable");
    }

    /**
     * Un mot du nom (hors nom commercial et nombres) que le référentiel ne range presque jamais dans ce rayon
     * contredit le rayon de la marque : « FLUDOL 300MG CAPS » n'est pas un sirop même si les autres FLUDOL le sont.
     */
    static boolean contradicted(String category, List<String> words, Map<String, Map<String, Integer>> byWord) {
        for (String w : words.subList(Math.min(1, words.size()), words.size())) {
            Map<String, Integer> dist = byWord.get(w);
            if (dist == null || w.chars().anyMatch(Character::isDigit)) {
                continue;
            }
            int total = dist.values().stream().mapToInt(Integer::intValue).sum();
            if (total >= 15 && dist.getOrDefault(category, 0) < 0.02 * total) {
                return true;
            }
        }
        return false;
    }

    /** Fiche la plus proche : même premier mot, mêmes nombres, au moins 60 % de mots communs, sans ex aequo de rayons différents. */
    private static Ref nearest(List<String> words, List<String> nums, Map<String, List<Ref>> refByFirst, Map<UUID, String> refCat) {
        if (words.isEmpty()) {
            return null;
        }
        Set<String> a = new HashSet<>(words);
        a.removeAll(Set.of("CH", "IB"));
        double best = 0;
        List<Ref> bests = new ArrayList<>();
        for (Ref r : refByFirst.getOrDefault(words.get(0), List.of())) {
            if (!refCat.containsKey(r.id()) || !r.numbers().equals(nums)) {
                continue;
            }
            Set<String> b = new HashSet<>(r.words());
            b.removeAll(Set.of("CH", "IB"));
            Set<String> inter = new HashSet<>(a);
            inter.retainAll(b);
            double score = (double) inter.size() / (a.size() + b.size() - inter.size());
            if (score > best + 1e-9) {
                best = score;
                bests = new ArrayList<>(List.of(r));
            } else if (Math.abs(score - best) < 1e-9) {
                bests.add(r);
            }
        }
        if (best < 0.6 || bests.isEmpty() || bests.stream().map(r -> refCat.get(r.id())).distinct().count() > 1) {
            return null;
        }
        return bests.get(0);
    }

    // ------------------------------------------------------------------ écritures

    private UUID createCategory(GCat gc) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into categories (id, tenant_id, global_category_id, name, icon, sort_order, active, created_by, updated_by)
                values (?, ?, ?, ?, ?, ?, true, ?, ?)
                """, id, TenantContext.requireTenantId(), gc.id(), gc.name(), gc.icon(), gc.sort(),
                cut(TenantContext.actorName(), 160), cut(TenantContext.actorName(), 160));
        return id;
    }

    private UUID createShelf(GCat gc) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into shelves (id, tenant_id, code, name, location, active, created_by, updated_by)
                values (?, ?, ?, ?, 'SALES_FLOOR', true, ?, ?)
                """, id, TenantContext.requireTenantId(), cut(gc.code(), 30), cut(gc.name(), 100),
                cut(TenantContext.actorName(), 160), cut(TenantContext.actorName(), 160));
        return id;
    }

    // ------------------------------------------------------------------ outils

    private String familyOf(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return families.normalize(raw);
        } catch (RuntimeException e) {
            return null; // famille inconnue de la liste : laissée vide plutôt que de bloquer le classement
        }
    }

    /** Valeur majoritaire si elle a assez d'occurrences et une part suffisante, sinon null. */
    static String consensus(Map<String, Integer> dist, int minSupport, double minShare) {
        if (dist == null || dist.isEmpty()) {
            return null;
        }
        int total = dist.values().stream().mapToInt(Integer::intValue).sum();
        Map.Entry<String, Integer> top = dist.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow();
        return total >= minSupport && (double) top.getValue() / total >= minShare ? top.getKey() : null;
    }

    private static void inc(Map<String, Map<String, Integer>> m, String k, String v) {
        m.computeIfAbsent(k, x -> new HashMap<>()).merge(v, 1, Integer::sum);
    }

    /** Clé de nom : majuscules, sans accents ni ponctuation (même clé que la reprise PillTrack). */
    static String key(String s) {
        if (s == null) {
            return "";
        }
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9/]+", " ").trim();
    }

    private static final Map<String, String> SYNONYMS = Map.ofEntries(
            Map.entry("CPR", "CP"), Map.entry("CPRS", "CP"), Map.entry("COMP", "CP"), Map.entry("CPS", "CP"),
            Map.entry("COMPRIME", "CP"), Map.entry("COMPRIMES", "CP"),
            Map.entry("GLE", "GLLE"), Map.entry("GLES", "GLLE"), Map.entry("GELULE", "GLLE"), Map.entry("GELULES", "GLLE"),
            Map.entry("SIROP", "SP"), Map.entry("SIR", "SP"),
            Map.entry("SUPP", "SUPPO"), Map.entry("SUPPOS", "SUPPO"), Map.entry("SUPPOSITOIRE", "SUPPO"),
            Map.entry("SUPPOSITOIRES", "SUPPO"),
            Map.entry("AMPOULE", "AMP"), Map.entry("AMPOULES", "AMP"), Map.entry("INJECTABLE", "INJ"),
            Map.entry("SACHET", "SACH"), Map.entry("SACHETS", "SACH"), Map.entry("SCH", "SACH"),
            Map.entry("GTTES", "GTTE"), Map.entry("GOUTTE", "GTTE"), Map.entry("GOUTTES", "GTTE"),
            Map.entry("POMMADE", "POM"), Map.entry("CREME", "CR"), Map.entry("COLLY", "COLLYRE"),
            Map.entry("FLACON", "FL"), Map.entry("BTE", "B"), Map.entry("BT", "B"), Map.entry("BOITE", "B"));

    /** Mots alphabétiques du nom, synonymes de forme ramenés à une seule écriture (CPR, COMP → CP…). */
    static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        for (String t : key(s).split("[ /]+")) {
            String w = t.replaceAll("[0-9]+", "");
            if (w.length() >= 2 || (!w.isEmpty() && w.equals(t))) {
                out.add(SYNONYMS.getOrDefault(w, w));
            }
        }
        return out;
    }

    private static final Pattern NUM = Pattern.compile("\\d+(?:[.,]\\d+)?");

    /** Nombres du nom (dosage, contenance), triés : 500MG B/20 → [20, 500]. */
    static List<String> numbers(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = NUM.matcher(s == null ? "" : s);
        while (m.find()) {
            out.add(m.group().replace(',', '.').replaceAll("\\.0+$", ""));
        }
        out.sort(null);
        return out;
    }

    private static String formKey(String form) {
        return form == null || form.isBlank() ? null : key(form);
    }

    private static int codeOrder(String code) {
        try {
            return Integer.parseInt(code.replaceAll("\\D", ""));
        } catch (NumberFormatException e) {
            return 999;
        }
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() > max ? s.substring(0, max) : s;
    }
}
