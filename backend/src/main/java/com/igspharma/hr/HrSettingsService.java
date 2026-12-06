package com.igspharma.hr;

import com.igspharma.audit.AuditService;
import com.igspharma.hr.domain.HrSettings;
import com.igspharma.hr.domain.HrSettingsRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Réglages RH de la pharmacie, créés avec des valeurs par défaut à la première lecture. */
@Service
@RequiredArgsConstructor
public class HrSettingsService {

    public record NotificationSettings(boolean notifyEmail, boolean notifyWhatsapp) {
    }

    private final HrSettingsRepository repo;
    private final AuditService audit;

    @Transactional
    public HrSettings current() {
        return repo.findFirstBy().orElseGet(() -> {
            HrSettings s = new HrSettings();
            s.setId(UUID.randomUUID());
            s.setPlanningNeeds(defaultNeeds());
            for (int d = 1; d <= 6; d++) {
                s.getOpeningHours().put(String.valueOf(d), List.of("08:00", "21:00"));
            }
            return repo.save(s);
        });
    }

    @Transactional
    public HrSettings saveNeeds(List<HrSettings.Need> needs) {
        HrSettings s = current();
        s.setPlanningNeeds(new ArrayList<>(needs));
        s.setUpdatedAt(Instant.now());
        audit.record("PLANNING_NEEDS_UPDATED", "HrSettings", s.getId(), Map.of("slots", needs.size()));
        return repo.save(s);
    }

    @Transactional
    public HrSettings saveOpeningHours(Map<String, List<String>> hours) {
        HrSettings s = current();
        s.setOpeningHours(new java.util.LinkedHashMap<>(hours));
        s.setUpdatedAt(Instant.now());
        audit.record("OPENING_HOURS_UPDATED", "HrSettings", s.getId(), Map.of("days", hours.size()));
        return repo.save(s);
    }

    @Transactional
    public HrSettings saveNotifications(NotificationSettings n) {
        HrSettings s = current();
        s.setNotifyEmail(n.notifyEmail());
        s.setNotifyWhatsapp(n.notifyWhatsapp());
        s.setUpdatedAt(Instant.now());
        audit.record("HR_NOTIFICATIONS_UPDATED", "HrSettings", s.getId(), Map.of("email", n.notifyEmail(), "whatsapp", n.notifyWhatsapp()));
        return repo.save(s);
    }

    @Transactional
    public HrSettings save(HrSettings s) {
        s.setUpdatedAt(Instant.now());
        return repo.save(s);
    }

    /** Par défaut : 2 créneaux du lundi au samedi (dont 1 pharmacien), gardiennage de nuit chaque jour. */
    static List<HrSettings.Need> defaultNeeds() {
        List<HrSettings.Need> out = new ArrayList<>();
        for (int d = 1; d <= 6; d++) {
            out.add(new HrSettings.Need(d, "08:00", "14:30", "Officine", 2, 1, false));
            out.add(new HrSettings.Need(d, "14:30", "21:00", "Officine", 2, 1, false));
        }
        for (int d = 1; d <= 7; d++) {
            out.add(new HrSettings.Need(d, "22:00", "07:00", "Gardiennage", 1, 0, false));
        }
        return out;
    }
}
