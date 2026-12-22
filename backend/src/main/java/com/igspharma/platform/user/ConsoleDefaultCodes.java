package com.igspharma.platform.user;

import com.igspharma.common.util.SecretBox;
import com.igspharma.config.AppProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Codes à 6 chiffres par défaut de la console : 4 codes valables pour tous les comptes de l'équipe, à la place du code
 * de l'application Authenticator (première connexion, téléphone perdu). Ils ne figurent nulle part dans le code source :
 * chaque installation tire les siens, chiffrés en base, visibles et renouvelables par un administrateur de la console.
 */
@Service
@RequiredArgsConstructor
public class ConsoleDefaultCodes {

    public static final int COUNT = 4;
    private static final String PURPOSE = "console-default-codes";
    private static final SecureRandom RANDOM = new SecureRandom();

    public record View(List<String> codes, Instant updatedAt, String updatedBy) {
    }

    private final JdbcTemplate jdbc;
    private final AppProperties props;

    /** Codes en vigueur ; tirés au premier appel (ou si le secret du serveur a changé). */
    @Transactional
    public View view() {
        View v = read();
        if (v == null) {
            draw(null, false);
            v = read();
        }
        return v;
    }

    /** Nouveaux codes : les précédents cessent aussitôt de fonctionner. */
    @Transactional
    public View regenerate(String by) {
        draw(by, true);
        return read();
    }

    @Transactional(readOnly = true)
    public boolean matches(String code) {
        View v = code == null ? null : read();
        if (v == null) {
            return false;
        }
        byte[] given = code.trim().getBytes(StandardCharsets.UTF_8);
        boolean ok = false;
        for (String c : v.codes()) {
            ok |= MessageDigest.isEqual(c.getBytes(StandardCharsets.UTF_8), given);
        }
        return ok;
    }

    private View read() {
        List<Map<String, Object>> rows = jdbc.queryForList("select * from platform_security where id = 1");
        String plain = rows.isEmpty() ? null
                : SecretBox.open(props.jwt().secret(), PURPOSE, (String) rows.get(0).get("default_codes_enc"));
        return plain == null ? null : new View(List.of(plain.split(",")),
                ((Timestamp) rows.get(0).get("updated_at")).toInstant(), (String) rows.get(0).get("updated_by"));
    }

    private void draw(String by, boolean replace) {
        Set<String> codes = new LinkedHashSet<>();
        while (codes.size() < COUNT) {
            codes.add(String.format("%06d", RANDOM.nextInt(1_000_000)));
        }
        String sealed = SecretBox.seal(props.jwt().secret(), PURPOSE, String.join(",", codes));
        // deux premiers affichages en même temps : le premier tirage lisible est gardé
        jdbc.update("""
                insert into platform_security (id, default_codes_enc, updated_by) values (1, ?, ?)
                on conflict (id) do nothing
                """, sealed, by);
        if (replace || read() == null) {
            jdbc.update("update platform_security set default_codes_enc = ?, updated_at = now(), updated_by = ? where id = 1",
                    sealed, by);
        }
    }
}
