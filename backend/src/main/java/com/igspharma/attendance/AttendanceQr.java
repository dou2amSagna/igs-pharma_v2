package com.igspharma.attendance;

import com.igspharma.config.AppProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

/**
 * QR de pointage affiché sur la caisse principale, renouvelé toutes les {@value #PERIOD_SECONDS} s :
 * {@code IGS-ATT|<code pharmacie>|<fenêtre>|<signature>}. La signature (HMAC) lie la pharmacie et la
 * fenêtre de temps ; la fenêtre précédente reste acceptée (délai de scan).
 */
@Component
public class AttendanceQr {

    public static final int PERIOD_SECONDS = 30;
    static final String PREFIX = "IGS-ATT";

    private final byte[] key;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public AttendanceQr(AppProperties props) {
        this(props, Clock.systemUTC());
    }

    AttendanceQr(AppProperties props, Clock clock) {
        this.key = ("attendance:" + props.jwt().secret()).getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    /**
     * @param shortCode code à 6 chiffres de la même fenêtre, affiché sous le QR : saisi à la main quand le
     *                  téléphone ne peut pas lire le QR (caméra en panne, malvoyance)
     */
    public record Code(String payload, Instant expiresAt, int periodSeconds, String shortCode) {
    }

    long window(Instant at) {
        return at.getEpochSecond() / PERIOD_SECONDS;
    }

    public Code current(UUID tenantId, String tenantCode) {
        long w = window(clock.instant());
        return new Code(PREFIX + "|" + tenantCode + "|" + w + "|" + sign(tenantId, w),
                Instant.ofEpochSecond((w + 1) * PERIOD_SECONDS), PERIOD_SECONDS, shortCode(tenantId, w));
    }

    /** Le texte saisi est-il un code court (6 chiffres, espaces tolérés) plutôt que le contenu du QR ? */
    public static boolean isShortCode(String payload) {
        return payload != null && payload.replaceAll("\\s", "").matches("\\d{6}");
    }

    String shortCode(UUID tenantId, long window) {
        long v = Long.parseUnsignedLong(sign(tenantId, window).substring(0, 12), 16) % 1_000_000L;
        return String.format("%06d", v);
    }

    public boolean verify(UUID tenantId, String tenantCode, String payload) {
        if (payload == null) {
            return false;
        }
        if (isShortCode(payload)) {
            String code = payload.replaceAll("\\s", "");
            long now = window(clock.instant());
            return MessageDigest.isEqual(shortCode(tenantId, now).getBytes(StandardCharsets.UTF_8), code.getBytes(StandardCharsets.UTF_8))
                    || MessageDigest.isEqual(shortCode(tenantId, now - 1).getBytes(StandardCharsets.UTF_8), code.getBytes(StandardCharsets.UTF_8));
        }
        String[] parts = payload.trim().split("\\|");
        if (parts.length != 4 || !PREFIX.equals(parts[0]) || !tenantCode.equalsIgnoreCase(parts[1])) {
            return false;
        }
        long w;
        try {
            w = Long.parseLong(parts[2]);
        } catch (NumberFormatException e) {
            return false;
        }
        long now = window(clock.instant());
        if (w != now && w != now - 1) {
            return false;
        }
        return MessageDigest.isEqual(sign(tenantId, w).getBytes(StandardCharsets.UTF_8),
                parts[3].getBytes(StandardCharsets.UTF_8));
    }

    private String sign(UUID tenantId, long window) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((tenantId + ":" + window).getBytes(StandardCharsets.UTF_8)))
                    .substring(0, 16);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Distance en mètres entre deux points GPS (formule de Haversine). */
    public static double distanceMeters(double lat1, double lon1, double lat2, double lon2) {
        double r = 6_371_000d;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
    }
}
