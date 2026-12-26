package com.igspharma.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Base de connaissances commune à toutes les pharmacies : aide du logiciel (fournie avec chaque version, fichier
 * {@code ai/aide-logiciel.json}, complétable dans la console) et contenus d'IGS Dico (cours, fiches, saisis ou importés
 * dans la console). Recherche plein texte en français, sans accents ; un texte long est découpé en parties pour que
 * l'assistant n'en reçoive que les passages utiles.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiKnowledgeService {

    static final String SEED = "ai/aide-logiciel.json";
    /** Taille d'une partie (caractères) : assez pour un passage, assez court pour rester bon marché. */
    static final int PART = 1600;

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AuditService audit;

    /** Passage trouvé. */
    public record Hit(String slug, String source, String title, String path, String body, String modules, double rank) {
    }

    /** Fiche de la console (une partie d'un texte long porte le slug de base suivi de #n). */
    public record Entry(UUID id, String source, String slug, String title, String path, String body, String keywords,
                        String modules, String origin, boolean active, Instant updatedAt, String updatedBy) {
    }

    public record SaveRequest(@NotBlank @Size(max = 10) String source, @Size(max = 100) String slug,
                              @NotBlank @Size(max = 200) String title, @Size(max = 200) String path,
                              @NotBlank @Size(max = 200_000) String body, @Size(max = 500) String keywords,
                              @Size(max = 200) String modules, Boolean active) {
    }

    private record Seed(String slug, String title, String path, String modules, String keywords, String body) {
    }

    /** Minuscules sans accents ni ponctuation superflue. */
    static String normalize(String s) {
        if (s == null) {
            return "";
        }
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT)
                .replaceAll("[’']", " ").replaceAll("\\s+", " ").trim();
    }

    /** Requête tsquery : mots de 3 lettres et plus, en préfixe, reliés par « ou ». */
    static String tsQuery(String question) {
        List<String> words = Arrays.stream(normalize(question).split("[^a-z0-9]+"))
                .filter(w -> w.length() >= 3).distinct().limit(14).map(w -> w + ":*").toList();
        return String.join(" | ", words);
    }

    private static String searchText(String title, String keywords, String body) {
        return normalize(title + " " + (keywords == null ? "" : keywords) + " " + body);
    }

    @Transactional(readOnly = true)
    public List<Hit> search(String source, String question, int limit) {
        String q = tsQuery(question);
        if (q.isEmpty()) {
            return List.of();
        }
        return jdbc.query("""
                select slug, source, title, path, body, modules,
                       ts_rank(to_tsvector('french'::regconfig, search_text), q) as rank
                from ai_knowledge, to_tsquery('french', ?) q
                where active and source = ? and to_tsvector('french'::regconfig, search_text) @@ q
                order by rank desc, title limit ?""", (rs, i) -> new Hit(rs.getString("slug"), rs.getString("source"),
                rs.getString("title"), rs.getString("path"), rs.getString("body"), rs.getString("modules"),
                rs.getDouble("rank")), q, source, Math.max(1, Math.min(limit, 10)));
    }

    @Transactional(readOnly = true)
    public int count(String source) {
        Integer n = jdbc.queryForObject("select count(*) from ai_knowledge where active and source = ?", Integer.class, source);
        return n == null ? 0 : n;
    }

    // ------------------------------------------------------------------ aide fournie avec le logiciel

    /** Aide de la version installée : ajoutée ou mise à jour, sans toucher aux fiches modifiées dans la console. */
    @EventListener(ApplicationReadyEvent.class)
    public void seedOnStartup() {
        try {
            TenantContext.asPlatform(() -> {
                seed();
                return null;
            });
        } catch (Exception e) {
            log.warn("Aide de l'assistant IA non chargée : {}", e.toString());
        }
    }

    @Transactional
    public int seed() {
        List<Seed> seeds;
        try (InputStream in = new ClassPathResource(SEED).getInputStream()) {
            seeds = mapper.readValue(in, new TypeReference<List<Seed>>() {
            });
        } catch (Exception e) {
            throw new IllegalStateException("Lecture de " + SEED + " impossible", e);
        }
        List<String> slugs = new ArrayList<>();
        for (Seed s : seeds) {
            String slug = "help:" + s.slug();
            slugs.add(slug);
            jdbc.update("""
                    insert into ai_knowledge (source, slug, title, path, body, keywords, modules, origin, search_text, updated_by)
                    values ('HELP', ?, ?, ?, ?, ?, ?, 'seed', ?, 'IGS Pharma')
                    on conflict (slug) do update set title = excluded.title, path = excluded.path, body = excluded.body,
                        keywords = excluded.keywords, modules = excluded.modules, search_text = excluded.search_text,
                        active = true, updated_at = now()
                    where ai_knowledge.origin = 'seed'""", slug, s.title(), s.path(), s.body(), s.keywords(),
                    s.modules(), searchText(s.title(), s.keywords(), s.body()));
        }
        // fiches retirées de l'aide fournie : désactivées (une fiche reprise dans la console reste)
        if (!slugs.isEmpty()) {
            jdbc.update("update ai_knowledge set active = false where origin = 'seed' and not (slug = any (?))",
                    (Object) slugs.toArray(String[]::new));
        }
        return seeds.size();
    }

    // ------------------------------------------------------------------ console

    @Transactional(readOnly = true)
    public List<Entry> list(String source, String query) {
        String q = query == null ? "" : normalize(query);
        return jdbc.query("""
                select * from ai_knowledge where (? = '' or source = ?) and (? = '' or search_text like ?)
                order by source, title, slug limit 500""", (rs, i) -> new Entry(rs.getObject("id", UUID.class),
                rs.getString("source"), rs.getString("slug"), rs.getString("title"), rs.getString("path"),
                rs.getString("body"), rs.getString("keywords"), rs.getString("modules"), rs.getString("origin"),
                rs.getBoolean("active"), rs.getTimestamp("updated_at").toInstant(), rs.getString("updated_by")),
                source == null ? "" : source, source == null ? "" : source, q, "%" + q + "%");
    }

    /**
     * Enregistre une fiche (création ou remplacement, repérée par son slug) ; un texte long est découpé en parties
     * « Titre (2/3) ». Une fiche de l'aide fournie modifiée ici n'est plus remplacée par les mises à jour.
     */
    @Transactional
    public List<Entry> save(SaveRequest req, String by) {
        String source = req.source().trim().toUpperCase(Locale.ROOT);
        if (!source.equals("HELP") && !source.equals("DICO")) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Source : HELP (aide du logiciel) ou DICO (IGS Dico)");
        }
        String slugIn = req.slug() == null || req.slug().isBlank()
                ? source.toLowerCase(Locale.ROOT) + ":" + normalize(req.title()).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "")
                : req.slug().trim().replaceAll("#\\d+$", "");
        String base = slugIn.length() > 100 ? slugIn.substring(0, 100) : slugIn;
        jdbc.update("delete from ai_knowledge where slug = ? or slug like ?", base, base + "#%");
        List<String> parts = split(req.body().trim());
        boolean active = !Boolean.FALSE.equals(req.active());
        for (int i = 0; i < parts.size(); i++) {
            String title = parts.size() == 1 ? req.title().trim() : req.title().trim() + " (" + (i + 1) + "/" + parts.size() + ")";
            String slug = i == 0 ? base : base + "#" + (i + 1);
            jdbc.update("""
                    insert into ai_knowledge (source, slug, title, path, body, keywords, modules, origin, active, search_text, updated_by)
                    values (?, ?, ?, ?, ?, ?, ?, 'console', ?, ?, ?)""", source, slug, title, blank(req.path()), parts.get(i),
                    blank(req.keywords()), blank(req.modules()), active, searchText(title, req.keywords(), parts.get(i)), by);
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("fiche", base);
        details.put("parties", parts.size());
        audit.record("AI_KNOWLEDGE_SAVED", "AiKnowledge", base, details);
        return list(source, null).stream().filter(e -> e.slug().equals(base) || e.slug().startsWith(base + "#")).toList();
    }

    /** Supprime une fiche et ses parties ; une fiche de l'aide fournie est seulement désactivée. */
    @Transactional
    public void delete(String slug) {
        String base = slug.replaceAll("#\\d+$", "");
        int seeds = jdbc.update("update ai_knowledge set active = false, updated_at = now() where slug = ? and origin = 'seed'", base);
        int n = jdbc.update("delete from ai_knowledge where (slug = ? or slug like ?) and origin = 'console'", base, base + "#%");
        if (seeds + n == 0) {
            throw ApiException.notFound("Fiche");
        }
        audit.record("AI_KNOWLEDGE_DELETED", "AiKnowledge", base, Map.of("fiche", base));
    }

    /** Découpe aux paragraphes, en parties d'environ {@link #PART} caractères. */
    static List<String> split(String body) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String para : body.split("\\n\\s*\\n")) {
            String p = para.trim();
            if (p.isEmpty()) {
                continue;
            }
            while (p.length() > PART) {
                int cut = p.lastIndexOf(' ', PART);
                cut = cut < PART / 2 ? PART : cut;
                if (!cur.isEmpty()) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
                out.add(p.substring(0, cut).trim());
                p = p.substring(cut).trim();
            }
            if (cur.length() + p.length() + 2 > PART && !cur.isEmpty()) {
                out.add(cur.toString());
                cur.setLength(0);
            }
            cur.append(cur.isEmpty() ? "" : "\n\n").append(p);
        }
        if (!cur.isEmpty()) {
            out.add(cur.toString());
        }
        return out.isEmpty() ? List.of(body) : out;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
