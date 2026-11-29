package com.igspharma.reference;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.reference.domain.ReferenceValue;
import com.igspharma.reference.domain.ReferenceValueRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

/**
 * Familles de produit (liste {@code PRODUCT_FAMILY} : médicament, parapharmacie, pansement…). Accepte le
 * code ou le libellé, sans tenir compte de la casse ni des accents.
 */
@Component
@RequiredArgsConstructor
public class ProductFamilies {

    public static final String LIST = "PRODUCT_FAMILY";

    /** Familles d'IGS v1 (table « categorie », identifiants 1 à 9). */
    public static String fromV1(String id) {
        return switch (id == null ? "" : id.trim()) {
            case "1" -> "MEDICAMENT";
            case "2" -> "PARAPHARMACIE";
            case "3" -> "PANSEMENT";
            case "4" -> "ACCESSOIRE";
            case "5" -> "ORTHOPEDIE";
            case "6" -> "DENTAIRE";
            case "7" -> "VETERINAIRE";
            case "8" -> "NUTRITION";
            case "9" -> "EDULCORANT";
            default -> null;
        };
    }

    private final ReferenceValueRepository values;
    /** Liste mise en cache une minute (validée à chaque fiche article, imports et reprises en masse). */
    private volatile List<ReferenceValue> cache = List.of();
    private volatile long loadedAt;

    /** Code de la famille, null si vide ; refuse une famille inconnue. */
    public String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String key = key(raw);
        if (System.currentTimeMillis() - loadedAt > 60_000 || cache.isEmpty()) {
            cache = List.copyOf(values.findByListTypeAndActiveTrueOrderBySortOrder(LIST));
            loadedAt = System.currentTimeMillis();
        }
        for (ReferenceValue v : cache) {
            if (key(v.getCode()).equals(key) || key(v.getLabel()).equals(key)) {
                return v.getCode();
            }
        }
        throw new ApiException(ErrorCode.VALIDATION_FAILED, "Famille de produit inconnue : " + raw);
    }

    private static String key(String s) {
        return Normalizer.normalize(s.trim(), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "");
    }
}
