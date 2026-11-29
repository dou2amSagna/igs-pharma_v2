package com.igspharma.pos;

import com.igspharma.audit.AuditService;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.api.PageResponse;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.notification.NotificationService;
import com.igspharma.pos.domain.Reading;
import com.igspharma.pos.domain.ReadingRepository;
import com.igspharma.pos.domain.ReadingType;
import com.igspharma.pos.domain.ReadingTypeRepository;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Relevés de conservation (températures, humidité, compteur Woyofal) avec alertes hors plage. */
@Service
@RequiredArgsConstructor
public class ReadingService {

    public record TypeResponse(UUID id, String code, String label, String unit, BigDecimal minValue,
                               BigDecimal maxValue, boolean requiredAtClose, boolean active, int sortOrder) {
        static TypeResponse of(ReadingType t) {
            return new TypeResponse(t.getId(), t.getCode(), t.getLabel(), t.getUnit(), t.getMinValue(), t.getMaxValue(),
                    t.isRequiredAtClose(), t.isActive(), t.getSortOrder());
        }
    }

    public record TypeRequest(@NotBlank @Size(max = 100) String label, @NotBlank @Size(max = 20) String unit,
                              BigDecimal minValue, BigDecimal maxValue, boolean requiredAtClose, boolean active) {
    }

    public record ReadingRequest(@NotBlank String typeCode, @NotNull BigDecimal value, @Size(max = 300) String comment) {
    }

    public record ReadingResponse(UUID id, String typeCode, String label, String unit, BigDecimal value,
                                  boolean outOfRange, UUID sessionId, String comment, String recordedBy,
                                  Instant recordedAt) {
    }

    private record Default(String code, String label, String unit, String min, String max, boolean required) {
    }

    private static final List<Default> DEFAULTS = List.of(
            new Default("TEMP_SALLE", "Température salle de vente", "°C", "15", "25", true),
            new Default("TEMP_FRIGO", "Température frigo", "°C", "2", "8", true),
            new Default("HUMIDITE", "Humidité", "%", "30", "65", false),
            new Default("WOYOFAL", "Compteur Woyofal (kWh restants)", "kWh", null, null, true),
            new Default("LUMINOSITE", "Luminosité", "%", null, null, false),
            new Default("INDEX_COMPTEUR", "Index du compteur électrique", "kWh", null, null, false));

    private final ReadingTypeRepository types;
    private final ReadingRepository readings;
    private final UserRepository users;
    private final NotificationService notifications;
    private final AuditService audit;

    /** Types par défaut d'une nouvelle pharmacie. */
    @Transactional
    public void ensureDefaults() {
        if (types.count() > 0) {
            return;
        }
        int order = 1;
        for (Default d : DEFAULTS) {
            ReadingType t = new ReadingType();
            t.setCode(d.code());
            t.setLabel(d.label());
            t.setUnit(d.unit());
            t.setMinValue(d.min() == null ? null : new BigDecimal(d.min()));
            t.setMaxValue(d.max() == null ? null : new BigDecimal(d.max()));
            t.setRequiredAtClose(d.required());
            t.setSortOrder(order++);
            types.save(t);
        }
    }

    @Transactional(readOnly = true)
    public List<TypeResponse> listTypes() {
        return types.findAllByOrderBySortOrder().stream().map(TypeResponse::of).toList();
    }

    @Transactional
    public TypeResponse updateType(UUID id, TypeRequest req) {
        ReadingType t = types.findById(id).orElseThrow(() -> ApiException.notFound("Type de relevé"));
        t.setLabel(req.label());
        t.setUnit(req.unit());
        t.setMinValue(req.minValue());
        t.setMaxValue(req.maxValue());
        t.setRequiredAtClose(req.requiredAtClose());
        t.setActive(req.active());
        types.save(t);
        audit.record("READING_TYPE_UPDATED", "ReadingType", t.getId(), Map.of("code", t.getCode()));
        return TypeResponse.of(t);
    }

    /** Enregistre des relevés ; un relevé hors plage déclenche une notification aux titulaires. */
    @Transactional
    public List<ReadingResponse> record(List<ReadingRequest> requests, UUID sessionId) {
        Map<String, ReadingType> byCode = types.findAllByOrderBySortOrder().stream()
                .collect(Collectors.toMap(ReadingType::getCode, Function.identity()));
        List<ReadingResponse> out = new ArrayList<>();
        for (ReadingRequest r : requests) {
            ReadingType t = byCode.get(r.typeCode());
            if (t == null || !t.isActive()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Type de relevé inconnu : " + r.typeCode());
            }
            Reading reading = new Reading();
            reading.setId(UUID.randomUUID());
            reading.setTypeId(t.getId());
            reading.setValue(r.value());
            reading.setOutOfRange(t.isOutOfRange(r.value()));
            reading.setSessionId(sessionId);
            reading.setComment(r.comment());
            reading.setRecordedBy(TenantContext.actorName());
            readings.save(reading);
            if (reading.isOutOfRange()) {
                alertOwners(t, r.value());
                audit.record("READING_OUT_OF_RANGE", "Reading", reading.getId(), Map.of("type", t.getCode(),
                        "value", r.value()));
            }
            out.add(toResponse(reading, t));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public PageResponse<ReadingResponse> search(String typeCode, Instant from, Instant to, Pageable pageable) {
        Map<UUID, ReadingType> all = types.findAll().stream().collect(Collectors.toMap(ReadingType::getId, Function.identity()));
        UUID typeId = typeCode == null ? null : types.findByCode(typeCode).map(ReadingType::getId)
                .orElseThrow(() -> ApiException.notFound("Type de relevé"));
        return PageResponse.of(readings.search(typeId, from, to, pageable), r -> toResponse(r, all.get(r.getTypeId())));
    }

    /** Codes des relevés obligatoires à la clôture de caisse. */
    @Transactional(readOnly = true)
    public List<String> requiredAtClose() {
        return types.findAllByOrderBySortOrder().stream().filter(t -> t.isActive() && t.isRequiredAtClose())
                .map(ReadingType::getCode).toList();
    }

    @Transactional(readOnly = true)
    public List<ReadingResponse> forSession(UUID sessionId) {
        Map<UUID, ReadingType> all = types.findAll().stream().collect(Collectors.toMap(ReadingType::getId, Function.identity()));
        return readings.findBySessionId(sessionId).stream().map(r -> toResponse(r, all.get(r.getTypeId()))).toList();
    }

    private void alertOwners(ReadingType t, BigDecimal value) {
        for (User u : users.findAll()) {
            boolean owner = u.getStatus() == User.Status.ACTIVE
                    && u.getRoles().stream().anyMatch(r -> "TITULAIRE".equals(r.getCode()));
            if (owner) {
                notifications.notifyUser(u.getId(), "READING_OUT_OF_RANGE", "Relevé hors plage : " + t.getLabel(),
                        value + " " + t.getUnit() + " (plage " + t.getMinValue() + " - " + t.getMaxValue() + ")",
                        "/conservation");
            }
        }
    }

    private static ReadingResponse toResponse(Reading r, ReadingType t) {
        return new ReadingResponse(r.getId(), t == null ? null : t.getCode(), t == null ? null : t.getLabel(),
                t == null ? null : t.getUnit(), r.getValue(), r.isOutOfRange(), r.getSessionId(), r.getComment(),
                r.getRecordedBy(), r.getRecordedAt());
    }
}
