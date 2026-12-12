package com.igspharma.office;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Cartes et itinéraires de l'écran « Position de la pharmacie », par le serveur : itinéraire réel par la route (OSRM,
 * données OpenStreetMap), recherche d'adresse et adresse d'un point (Nominatim). Passer par le serveur identifie
 * l'application auprès des services, respecte leur règle d'usage (une recherche par seconde au plus) et garde en
 * mémoire les réponses récentes. Le fond de carte (tuiles OpenStreetMap) est chargé par le navigateur.
 * Services modifiables : igs.geo.router, igs.geo.nominatim, igs.geo.contact.
 */
@Service
public class GeoService {

    public record Step(String type, String modifier, int exit, String name, String ref, double distance) {
    }

    public record Route(double dist, double dur, List<double[]> geom, List<Step> steps) {
    }

    public record Place(String id, double lat, double lng, String name, String full, String shortName, String city) {
    }

    private final String router;
    private final String nominatim;
    private final String userAgent;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final Map<String, Object[]> memo = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) {
            return size() > 500;
        }
    });
    private long nominatimNext;

    public GeoService(ObjectMapper mapper,
                      @Value("${igs.geo.router:https://routing.openstreetmap.de}") String router,
                      @Value("${igs.geo.nominatim:https://nominatim.openstreetmap.org}") String nominatim,
                      @Value("${igs.geo.contact:}") String contact) {
        this.mapper = mapper;
        this.router = router.replaceAll("/$", "");
        this.nominatim = nominatim.replaceAll("/$", "");
        this.userAgent = "IGS-Pharma/2 (logiciel de gestion d'officine" + (contact == null || contact.isBlank() ? "" : "; " + contact) + ")";
    }

    public Route route(String from, String to, String mode) {
        double[] a = pair(from);
        double[] b = pair(to);
        String m = "foot".equals(mode) ? "foot" : "car";
        String key = "route|" + m + "|" + a[0] + "," + a[1] + "|" + b[0] + "," + b[1];
        Route hit = recall(key, 3_600_000L);
        if (hit != null) {
            return hit;
        }
        JsonNode j = getJson(router + "/routed-" + m + "/route/v1/driving/" + a[1] + "," + a[0] + ";" + b[1] + "," + b[0]
                + "?overview=full&geometries=geojson&steps=true");
        if (!"Ok".equals(j.path("code").asText()) || j.path("routes").isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "NoRoute".equals(j.path("code").asText())
                    ? "Aucun itinéraire par la route entre ces deux points"
                    : "Itinéraire introuvable : rapprochez le départ d'une route");
        }
        JsonNode rt = j.path("routes").get(0);
        List<double[]> geom = new ArrayList<>();
        rt.path("geometry").path("coordinates").forEach(c -> geom.add(new double[]{c.get(0).asDouble(), c.get(1).asDouble()}));
        List<Step> steps = new ArrayList<>();
        rt.path("legs").path(0).path("steps").forEach(x -> steps.add(new Step(x.path("maneuver").path("type").asText(""),
                x.path("maneuver").path("modifier").asText(""), x.path("maneuver").path("exit").asInt(0),
                x.path("name").asText(""), x.path("ref").asText(""), x.path("distance").asDouble())));
        return remember(key, new Route(rt.path("distance").asDouble(), rt.path("duration").asDouble(), geom, steps));
    }

    public List<Place> search(String q, String near) {
        String text = q == null ? "" : q.trim();
        if (text.length() < 3) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Tapez au moins 3 lettres");
        }
        if (text.length() > 200) {
            text = text.substring(0, 200);
        }
        String box = "";
        if (near != null && !near.isBlank()) {
            double[] n = pair(near);
            box = String.format(Locale.ROOT, "&viewbox=%f,%f,%f,%f", n[1] - 0.4, n[0] + 0.4, n[1] + 0.4, n[0] - 0.4);
        }
        JsonNode j = nominatim(nominatim + "/search?format=jsonv2&addressdetails=1&limit=6&accept-language=fr" + box
                + "&q=" + URLEncoder.encode(text, StandardCharsets.UTF_8));
        List<Place> out = new ArrayList<>();
        if (j.isArray()) {
            j.forEach(h -> out.add(shape(h)));
        }
        return out;
    }

    public Place reverse(double lat, double lng) {
        if (Math.abs(lat) > 90 || Math.abs(lng) > 180) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Position invalide");
        }
        JsonNode j = nominatim(String.format(Locale.ROOT, "%s/reverse?format=jsonv2&addressdetails=1&accept-language=fr&zoom=18&lat=%f&lon=%f",
                nominatim, lat, lng));
        return j.isObject() && !j.has("error") ? shape(j) : null;
    }

    private static Place shape(JsonNode h) {
        JsonNode a = h.path("address");
        String road = String.join(" ", List.of(a.path("house_number").asText(""), first(a, "road", "pedestrian", "footway")).stream()
                .filter(s -> !s.isBlank()).toList());
        String quarter = first(a, "suburb", "neighbourhood", "quarter", "city_district");
        String city = first(a, "city", "town", "village", "county");
        String display = h.path("display_name").asText("");
        String head = display.split(",")[0];
        String name = !h.path("name").asText("").isBlank() ? h.path("name").asText()
                : !road.isBlank() ? road : !quarter.isBlank() ? quarter : head;
        return new Place(h.has("place_id") ? h.path("place_id").asText() : h.path("osm_id").asText(),
                Math.round(h.path("lat").asDouble() * 1e6) / 1e6, Math.round(h.path("lon").asDouble() * 1e6) / 1e6,
                name, display, road.isBlank() ? head : road,
                String.join(", ", List.of(quarter, city).stream().filter(s -> !s.isBlank()).toList()));
    }

    private static String first(JsonNode a, String... keys) {
        for (String k : keys) {
            String v = a.path(k).asText("");
            if (!v.isBlank()) {
                return v;
            }
        }
        return "";
    }

    /** Nominatim : une requête par seconde au plus pour toute l'application, réponses gardées un jour. */
    private JsonNode nominatim(String url) {
        JsonNode hit = recall(url, 86_400_000L);
        if (hit != null) {
            return hit;
        }
        long wait;
        synchronized (this) {
            long now = System.currentTimeMillis();
            wait = Math.max(0, nominatimNext - now);
            nominatimNext = Math.max(now, nominatimNext) + 1100;
        }
        if (wait > 0) {
            try {
                Thread.sleep(Math.min(wait, 10_000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return remember(url, getJson(url));
    }

    private JsonNode getJson(String url) {
        HttpResponse<String> res;
        try {
            res = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                    .header("User-Agent", userAgent).header("Accept", "application/json").header("Accept-Language", "fr")
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(ErrorCode.REMOTE_UNAVAILABLE, "Service de cartes injoignable depuis le serveur : réessayez dans un instant");
        } catch (Exception e) {
            throw new ApiException(ErrorCode.REMOTE_UNAVAILABLE, "Service de cartes injoignable depuis le serveur : réessayez dans un instant");
        }
        if (res.statusCode() / 100 != 2 && res.statusCode() != 400) {
            throw new ApiException(ErrorCode.REMOTE_UNAVAILABLE, "Service de cartes indisponible (" + res.statusCode() + ")");
        }
        try {
            return mapper.readTree(res.body());
        } catch (Exception e) {
            throw new ApiException(ErrorCode.REMOTE_UNAVAILABLE, "Réponse du service de cartes illisible");
        }
    }

    private static double[] pair(String s) {
        String[] p = s == null ? new String[0] : s.split(",");
        try {
            double lat = Double.parseDouble(p[0].trim());
            double lng = Double.parseDouble(p[1].trim());
            if (Math.abs(lat) <= 90 && Math.abs(lng) <= 180) {
                return new double[]{lat, lng};
            }
        } catch (RuntimeException e) {
            // position mal formée
        }
        throw new ApiException(ErrorCode.VALIDATION_FAILED, "Position invalide (attendu : latitude,longitude)");
    }

    @SuppressWarnings("unchecked")
    private <T> T recall(String key, long ms) {
        Object[] e = memo.get(key);
        return e != null && System.currentTimeMillis() - (long) e[1] < ms ? (T) e[0] : null;
    }

    private <T> T remember(String key, T value) {
        memo.put(key, new Object[]{value, System.currentTimeMillis()});
        return value;
    }
}
