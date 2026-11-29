package com.igspharma.security;

import com.igspharma.config.AppProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Cookies de renouvellement : HttpOnly (inaccessibles au JavaScript), Secure en production,
 * SameSite=Strict, limités au chemin des endpoints d'authentification.
 */
@Component
@RequiredArgsConstructor
public class AuthCookies {

    public static final String APP_COOKIE = "igs_rt";
    public static final String APP_PATH = "/api/v1/auth";
    public static final String CONSOLE_COOKIE = "igs_console_rt";
    public static final String CONSOLE_PATH = "/api/console/v1/auth";

    private final AppProperties props;

    public void set(HttpServletResponse response, String name, String path, String value, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(props.security().cookieSecure())
                .sameSite("Strict")
                .path(path)
                .maxAge(maxAge)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public void clear(HttpServletResponse response, String name, String path) {
        set(response, name, path, "", Duration.ZERO);
    }

    public static String read(HttpServletRequest request, String name) {
        if (request.getCookies() == null) {
            return null;
        }
        for (Cookie c : request.getCookies()) {
            if (name.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }
}
