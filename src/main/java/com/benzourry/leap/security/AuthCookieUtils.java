package com.benzourry.leap.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

public final class AuthCookieUtils {

    public static final String AUTH_COOKIE_NAME = "leap_auth";
    public static final String CLIENT_CONTEXT_HEADER = "X-Client-Context";
    public static final String CLIENT_CONTEXT_PARAMETER = "client_context";
    public static final String CLIENT_CONTEXT_ATTRIBUTE = AuthCookieUtils.class.getName() + ".clientContext";
    public static final String REAUTHENTICATION_ATTRIBUTE = AuthCookieUtils.class.getName() + ".reauthentication";

    private AuthCookieUtils() {
    }

    public static void addAuthCookie(HttpServletRequest request, HttpServletResponse response,
                                     String credential, Duration maxAge) {
        boolean secure = isSecure(request);
        ResponseCookie cookie = ResponseCookie.from(cookieName(request), credential)
                .httpOnly(true)
                .secure(secure)
                .sameSite(secure ? "None" : "Lax")
                .path("/")
                .maxAge(maxAge)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public static void clearAuthCookie(HttpServletRequest request, HttpServletResponse response) {
        boolean secure = isSecure(request);
        ResponseCookie cookie = ResponseCookie.from(cookieName(request), "")
                .httpOnly(true)
                .secure(secure)
                .sameSite(secure ? "None" : "Lax")
                .path("/")
                .maxAge(Duration.ZERO)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public static Optional<String> getAuthCookie(HttpServletRequest request) {
        return getCookie(request, cookieName(request));
    }

    public static void requireReauthentication(HttpServletRequest request, HttpServletResponse response) {
        writeReauthenticationCookie(request, response, UUID.randomUUID().toString(), Duration.ofDays(3650));
    }

    public static void clearReauthentication(HttpServletRequest request, HttpServletResponse response) {
        writeReauthenticationCookie(request, response, "", Duration.ZERO);
    }

    public static Optional<String> getReauthentication(HttpServletRequest request, String context) {
        return getCookie(request, reauthenticationCookieName(context));
    }

    public static Optional<String> getReauthentication(HttpServletRequest request) {
        return getReauthentication(request, clientContext(request));
    }

    private static void writeReauthenticationCookie(HttpServletRequest request, HttpServletResponse response,
                                                    String value, Duration maxAge) {
        boolean secure = isSecure(request);
        ResponseCookie cookie = ResponseCookie.from(reauthenticationCookieName(clientContext(request)), value)
                .httpOnly(true)
                .secure(secure)
                .sameSite(secure ? "None" : "Lax")
                .path("/")
                .maxAge(maxAge)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private static Optional<String> getCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        return Arrays.stream(cookies)
                .filter(cookie -> name.equals(cookie.getName()))
                .map(Cookie::getValue)
                .filter(value -> value != null && !value.isBlank())
                .findFirst();
    }

    public static boolean isValidContext(String context) {
        return "designer".equals(context) || "runtime".equals(context);
    }

    private static String cookieName(HttpServletRequest request) {
        String context = clientContext(request);
        return context == null ? AUTH_COOKIE_NAME : "leap_" + context + "_auth";
    }

    private static String clientContext(HttpServletRequest request) {
        Object savedContext = request.getAttribute(CLIENT_CONTEXT_ATTRIBUTE);
        String context = savedContext instanceof String ? (String) savedContext
                : request.getHeader(CLIENT_CONTEXT_HEADER);
        if (context != null && !isValidContext(context)) {
            throw new IllegalArgumentException("Invalid client context");
        }
        return context;
    }

    private static String reauthenticationCookieName(String context) {
        if (context != null && !isValidContext(context)) {
            throw new IllegalArgumentException("Invalid client context");
        }
        return context == null ? "leap_reauthenticate" : "leap_" + context + "_reauthenticate";
    }

    private static boolean isSecure(HttpServletRequest request) {
        return request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
    }
}
