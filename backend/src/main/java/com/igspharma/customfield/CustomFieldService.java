package com.igspharma.customfield;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.GlobalExceptionHandler;
import com.igspharma.customfield.CustomFieldDefinition.EntityType;
import com.igspharma.customfield.CustomFieldDefinition.FieldType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Champs personnalisés des articles (définis par la pharmacie) : définitions, contrôle et
 * normalisation des valeurs, construction des filtres de recherche.
 */
@Service
@RequiredArgsConstructor
public class CustomFieldService {

    static final int MAX_FIELDS = 30;
    static final int MAX_TEXT = 500;

    public record FieldRequest(
            @NotBlank @Pattern(regexp = "^[a-z][a-z0-9_]{0,39}$",
                    message = "minuscules, chiffres et souligné, commençant par une lettre") String code,
            @NotBlank @Size(max = 100) String label,
            @NotNull FieldType fieldType,
            @Size(max = 100) List<@NotBlank @Size(max = 100) String> options,
            Boolean required,
            Boolean searchable,
            Boolean showInList,
            Integer sortOrder,
            Boolean active) {
    }

    public record FieldResponse(UUID id, String code, String label, FieldType fieldType, List<String> options,
                                boolean required, boolean searchable, boolean showInList, int sortOrder,
                                boolean active) {
        static FieldResponse of(CustomFieldDefinition d) {
            return new FieldResponse(d.getId(), d.getCode(), d.getLabel(), d.getFieldType(), List.copyOf(d.getOptions()),
                    d.isRequired(), d.isSearchable(), d.isShowInList(), d.getSortOrder(), d.isActive());
        }
    }

    private final CustomFieldRepository repository;
    private final AuditService audit;
    private final ObjectMapper mapper;

    // ------------------------------------------------------------ définitions

    @Transactional(readOnly = true)
    public List<FieldResponse> list() {
        return definitions().stream().map(FieldResponse::of).toList();
    }

    @Transactional
    public FieldResponse create(FieldRequest req) {
        if (repository.findByEntityTypeAndCode(EntityType.PRODUCT, req.code()).isPresent()) {
            throw new ApiException(ErrorCode.CONFLICT, "Un champ « " + req.code() + " » existe déjà");
        }
        if (definitions().size() >= MAX_FIELDS) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Limite de " + MAX_FIELDS + " champs personnalisés atteinte");
        }
        CustomFieldDefinition d = new CustomFieldDefinition();
        d.setCode(req.code());
        d.setFieldType(req.fieldType());
        apply(d, req);
        repository.save(d);
        audit.record("CUSTOM_FIELD_CREATED", "CustomField", d.getId(), Map.of("code", d.getCode(),
                "type", d.getFieldType().name()));
        return FieldResponse.of(d);
    }

    /** Le code et le type ne changent pas (les valeurs déjà saisies en dépendent). */
    @Transactional
    public FieldResponse update(UUID id, FieldRequest req) {
        CustomFieldDefinition d = repository.findById(id).orElseThrow(() -> ApiException.notFound("Champ personnalisé"));
        if (!d.getCode().equals(req.code()) || d.getFieldType() != req.fieldType()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Le code et le type d'un champ ne sont pas modifiables : créer un nouveau champ");
        }
        apply(d, req);
        repository.save(d);
        audit.record("CUSTOM_FIELD_UPDATED", "CustomField", d.getId(), Map.of("code", d.getCode(),
                "active", d.isActive()));
        return FieldResponse.of(d);
    }

    private static void apply(CustomFieldDefinition d, FieldRequest req) {
        List<String> options = req.options() == null ? List.of()
                : req.options().stream().map(String::trim).distinct().toList();
        if (d.getFieldType() == FieldType.LIST && options.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Une liste doit proposer au moins une valeur");
        }
        d.setLabel(req.label().trim());
        d.setOptions(new ArrayList<>(d.getFieldType() == FieldType.LIST ? options : List.of()));
        d.setRequired(Boolean.TRUE.equals(req.required()));
        boolean textual = d.getFieldType() == FieldType.TEXT || d.getFieldType() == FieldType.LIST;
        d.setSearchable(textual && Boolean.TRUE.equals(req.searchable()));
        d.setShowInList(Boolean.TRUE.equals(req.showInList()));
        d.setSortOrder(req.sortOrder() == null ? 0 : req.sortOrder());
        d.setActive(req.active() == null || req.active());
    }

    @Transactional(readOnly = true)
    public List<CustomFieldDefinition> definitions() {
        return repository.findByEntityTypeOrderBySortOrderAscLabelAsc(EntityType.PRODUCT);
    }

    // ---------------------------------------------------------------- valeurs

    /**
     * Contrôle et normalise les valeurs envoyées. Les nouvelles clés inconnues sont refusées ; une valeur nulle
     * ou vide efface le champ ; les valeurs des champs désactivés déjà présentes sont conservées.
     *
     * @param enforceRequired true pour une saisie par l'utilisateur (fiche article) : les champs
     *                        obligatoires doivent être renseignés
     */
    public Map<String, Object> normalize(Map<String, ?> submitted, Map<String, Object> current, boolean enforceRequired) {
        Map<String, CustomFieldDefinition> defs = definitions().stream()
                .collect(Collectors.toMap(CustomFieldDefinition::getCode, d -> d));
        Map<String, Object> out = new LinkedHashMap<>();
        if (current != null) {
            current.forEach((k, v) -> {
                CustomFieldDefinition d = defs.get(k);
                // Anciennes clés sans définition et champs désactivés : conservés tels quels
                if (d == null || !d.isActive() || submitted == null) {
                    out.put(k, v);
                }
            });
        }
        if (submitted != null) {
            for (Map.Entry<String, ?> e : submitted.entrySet()) {
                CustomFieldDefinition d = defs.get(e.getKey());
                if (d == null) {
                    if (current != null && same(current.get(e.getKey()), e.getValue())) {
                        continue; // ancienne valeur renvoyée sans changement
                    }
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Champ personnalisé inconnu : " + e.getKey(),
                            GlobalExceptionHandler.details("field", e.getKey()));
                }
                if (!d.isActive()) {
                    continue;
                }
                Object value = convert(d, e.getValue());
                if (value == null) {
                    out.remove(d.getCode());
                } else {
                    out.put(d.getCode(), value);
                }
            }
        }
        if (enforceRequired) {
            List<String> missing = defs.values().stream()
                    .filter(d -> d.isActive() && d.isRequired() && !out.containsKey(d.getCode()))
                    .map(CustomFieldDefinition::getLabel).sorted().toList();
            if (!missing.isEmpty()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Champs obligatoires : " + String.join(", ", missing),
                        GlobalExceptionHandler.details("missing", missing));
            }
        }
        return out;
    }

    /** Valeur typée (String, BigDecimal, Boolean, date ISO) ou null si vide. */
    static Object convert(CustomFieldDefinition d, Object raw) {
        if (raw == null || raw instanceof String s && s.isBlank()) {
            return null;
        }
        String text = raw.toString().trim();
        try {
            return switch (d.getFieldType()) {
                case TEXT -> {
                    if (text.length() > MAX_TEXT) {
                        throw invalid(d, "texte de " + MAX_TEXT + " caractères au plus");
                    }
                    yield text;
                }
                case NUMBER -> raw instanceof Number n ? new BigDecimal(n.toString())
                        : new BigDecimal(text.replace(" ", "").replace(',', '.'));
                case DATE -> LocalDate.parse(text).toString();
                case BOOLEAN -> switch (text.toLowerCase(Locale.ROOT)) {
                    case "true", "oui", "1", "yes", "o", "x" -> Boolean.TRUE;
                    case "false", "non", "0", "no", "n" -> Boolean.FALSE;
                    default -> throw invalid(d, "oui ou non attendu");
                };
                case LIST -> d.getOptions().stream().filter(o -> o.equalsIgnoreCase(text)).findFirst()
                        .orElseThrow(() -> invalid(d, "valeurs possibles : " + String.join(", ", d.getOptions())));
            };
        } catch (NumberFormatException e) {
            throw invalid(d, "nombre attendu");
        } catch (DateTimeParseException e) {
            throw invalid(d, "date attendue (AAAA-MM-JJ)");
        }
    }

    private static ApiException invalid(CustomFieldDefinition d, String expected) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "« " + d.getLabel() + " » : " + expected,
                GlobalExceptionHandler.details("field", d.getCode()));
    }

    // -------------------------------------------------------------- recherche

    /** Filtre exact (JSON) à partir des paramètres {@code cf.<code>=valeur} ; null si aucun. */
    public String filter(Map<String, String> params) {
        if (params == null || params.isEmpty()) {
            return null;
        }
        Map<String, CustomFieldDefinition> defs = definitions().stream()
                .collect(Collectors.toMap(CustomFieldDefinition::getCode, d -> d));
        Map<String, Object> filter = new LinkedHashMap<>();
        params.forEach((code, raw) -> {
            CustomFieldDefinition d = defs.get(code);
            if (d == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Champ personnalisé inconnu : " + code);
            }
            Object value = convert(d, raw);
            if (value != null) {
                filter.put(code, value);
            }
        });
        if (filter.isEmpty()) {
            return null;
        }
        try {
            return mapper.writeValueAsString(filter);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Codes des champs actifs recherchables (séparés par des virgules) ; null si aucun. */
    public String searchableKeys() {
        String keys = definitions().stream().filter(d -> d.isActive() && d.isSearchable())
                .map(CustomFieldDefinition::getCode).collect(Collectors.joining(","));
        return keys.isEmpty() ? null : keys;
    }

    /** Champs actifs, pour les colonnes d'export ({@code cf_<code>}). */
    public List<CustomFieldDefinition> activeDefinitions() {
        return definitions().stream().filter(CustomFieldDefinition::isActive).toList();
    }

    static boolean same(Object a, Object b) {
        return Objects.equals(a, b);
    }
}
