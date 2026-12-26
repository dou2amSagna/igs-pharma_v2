package com.igspharma.ai;

/**
 * Fournisseurs d'IA pris en charge. Anthropic par son API Messages ; OpenAI, DeepSeek et tout service compatible par
 * l'API Chat Completions d'OpenAI. Modèle et adresse sont modifiables dans la console (nouvelle version d'un modèle).
 */
public enum AiProvider {
    ANTHROPIC("Anthropic (Claude)", "https://api.anthropic.com", "claude-haiku-5-5", true, true),
    OPENAI("OpenAI (GPT)", "https://api.openai.com/v1", "gpt-6-luna", true, true),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com", "deepseek-flash", false, false),
    OPENAI_COMPATIBLE("Autre service compatible OpenAI", "", "", true, false);

    private final String label;
    private final String defaultUrl;
    private final String defaultModel;
    private final boolean images;
    private final boolean pdf;

    AiProvider(String label, String defaultUrl, String defaultModel, boolean images, boolean pdf) {
        this.label = label;
        this.defaultUrl = defaultUrl;
        this.defaultModel = defaultModel;
        this.images = images;
        this.pdf = pdf;
    }

    public String label() {
        return label;
    }

    public String defaultUrl() {
        return defaultUrl;
    }

    public String defaultModel() {
        return defaultModel;
    }

    /** Lit les photos (sinon : la lecture d'un BL photographié est refusée). */
    public boolean images() {
        return images;
    }

    /** Lit les PDF tels quels (sinon : leur texte extrait est envoyé). */
    public boolean pdf() {
        return pdf;
    }

    public boolean anthropic() {
        return this == ANTHROPIC;
    }

    public static AiProvider of(String code) {
        try {
            return code == null ? ANTHROPIC : valueOf(code);
        } catch (IllegalArgumentException e) {
            return ANTHROPIC;
        }
    }
}
