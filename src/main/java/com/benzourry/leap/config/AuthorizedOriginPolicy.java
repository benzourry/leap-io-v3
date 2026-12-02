package com.benzourry.leap.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class AuthorizedOriginPolicy {

    private static final Pattern ORIGIN_PATTERN = Pattern.compile("^(https?://[^/]+)", Pattern.CASE_INSENSITIVE);
    private static final List<String> LOCAL_ORIGINS = List.of("http://localhost:*", "http://127.0.0.1:*");

    private final List<String> originPatterns;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    public AuthorizedOriginPolicy(AppProperties appProperties) {
        LinkedHashSet<String> origins = new LinkedHashSet<>();
        for (String redirectUri : appProperties.getOauth2().getAuthorizedRedirectUris()) {
            Matcher matcher = ORIGIN_PATTERN.matcher(redirectUri);
            if (matcher.find()) {
                origins.add(matcher.group(1));
            }
        }
        this.originPatterns = origins.isEmpty() ? LOCAL_ORIGINS : List.copyOf(origins);
    }

    public List<String> getOriginPatterns() {
        return originPatterns;
    }

    public boolean isAllowed(String origin) {
        return originPatterns.stream().anyMatch(pattern -> pathMatcher.match(pattern, origin));
    }

    public boolean isAllowed(String origin, HttpServletRequest request) {
        return isSameOrigin(origin, request) || isAllowed(origin);
    }

    private boolean isSameOrigin(String origin, HttpServletRequest request) {
        String scheme = firstHeaderValue(request.getHeader("X-Forwarded-Proto"), request.getScheme());
        String forwardedHost = firstHeaderValue(request.getHeader("X-Forwarded-Host"), null);
        String host = forwardedHost == null ? request.getServerName() : forwardedHost;
        int port = request.getServerPort();

        if (forwardedHost != null || request.getHeader("X-Forwarded-Proto") != null
                || ("http".equalsIgnoreCase(scheme) && port == 80)
                || ("https".equalsIgnoreCase(scheme) && port == 443)) {
            port = -1;
        }
        String requestOrigin = scheme + "://" + host + (port > 0 && !host.contains(":") ? ":" + port : "");
        return requestOrigin.equalsIgnoreCase(origin);
    }

    private String firstHeaderValue(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value.split(",", 2)[0].trim();
    }
}
