package com.igspharma.console;

import com.igspharma.ai.AiKnowledgeService;
import com.igspharma.ai.AiProvider;
import com.igspharma.ai.AiUsageService;
import com.igspharma.ai.AssistantService;
import com.igspharma.ai.PlatformAiConfig;
import com.igspharma.common.tenant.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Assistant IA commun à toutes les pharmacies : fournisseur, modèle et clé (chiffrée, jamais renvoyée), usages ouverts,
 * plafond mensuel, pharmacies exclues, essai, consommation du mois par pharmacie, et base de connaissances (aide du
 * logiciel, IGS Dico).
 */
@Tag(name = "Console - Assistant IA", description = "API d'IA commune, consommation par pharmacie et base de connaissances")
@SecurityRequirement(name = "bearer-console")
@RestController
@RequestMapping("/api/console/v1/ai")
@RequiredArgsConstructor
public class ConsoleAiController {

    private final PlatformAiConfig config;
    private final AssistantService assistant;
    private final AiUsageService usage;
    private final AiKnowledgeService knowledge;

    @Operation(summary = "Réglage (sans clé), fournisseurs proposés, consommation du mois par pharmacie, contenu de la base")
    @GetMapping
    public Map<String, Object> overview() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("settings", config.view());
        List<Map<String, Object>> providers = new ArrayList<>();
        for (AiProvider p : AiProvider.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", p.name());
            m.put("label", p.label());
            m.put("url", p.defaultUrl());
            m.put("model", p.defaultModel());
            m.put("images", p.images());
            m.put("pdf", p.pdf());
            providers.add(m);
        }
        out.put("providers", providers);
        out.put("usage", usage.byTenant());
        out.put("knowledge", Map.of("help", knowledge.count("HELP"), "dico", knowledge.count("DICO")));
        out.put("tools", assistant.toolCatalog());
        return out;
    }

    @Operation(summary = "Enregistre le réglage de l'IA (clé chiffrée ; vide = inchangée)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PutMapping
    public PlatformAiConfig.View save(@Valid @RequestBody PlatformAiConfig.SaveRequest req) {
        return config.save(req, TenantContext.actorName());
    }

    @Operation(summary = "Essai : courte requête au fournisseur avec la clé et le modèle enregistrés")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/test")
    public Map<String, Object> test() {
        return assistant.test();
    }

    @Operation(summary = "Fiches de la base de connaissances (source HELP ou DICO, recherche dans le texte)")
    @GetMapping("/knowledge")
    public List<AiKnowledgeService.Entry> knowledge(@RequestParam(required = false) String source,
                                                    @RequestParam(required = false) String q) {
        return knowledge.list(source == null || source.isBlank() ? null : source.toUpperCase(), q);
    }

    @Operation(summary = "Ajoute ou remplace une fiche (un texte long est découpé en parties)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/knowledge")
    public List<AiKnowledgeService.Entry> saveKnowledge(@Valid @RequestBody AiKnowledgeService.SaveRequest req) {
        return knowledge.save(req, TenantContext.actorName());
    }

    @Operation(summary = "Supprime une fiche (une fiche de l'aide fournie est seulement désactivée)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @DeleteMapping("/knowledge/{slug}")
    public Map<String, Object> deleteKnowledge(@PathVariable String slug) {
        knowledge.delete(slug);
        return Map.of("ok", true);
    }

    @Operation(summary = "Recharge l'aide fournie avec le logiciel (fiches non modifiées dans la console)")
    @PreAuthorize(ConsoleRoles.WRITE)
    @PostMapping("/knowledge/reseed")
    public Map<String, Object> reseed() {
        return Map.of("entries", knowledge.seed());
    }
}
