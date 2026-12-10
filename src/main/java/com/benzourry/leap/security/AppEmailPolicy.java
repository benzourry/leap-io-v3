package com.benzourry.leap.security;

import com.benzourry.leap.model.App;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.util.AntPathMatcher;

/**
 * Per-app sign-in restriction stored in {@code app.x.allowedUserEmail}.
 * <p>
 * Comma separated ANT patterns (e.g. {@code *@moh.gov.my}); blank or absent means every
 * email is allowed. Matching is trimmed and case-insensitive, mirroring the platform-wide
 * {@code allowed-creator-email} rule.
 */
public final class AppEmailPolicy {

    public static final String KEY = "allowedUserEmail";

    private static final AntPathMatcher MATCHER = new AntPathMatcher();

    private AppEmailPolicy() {
    }

    /** True when the app has no restriction or the email matches one of its patterns. */
    public static boolean isAllowed(App app, String email) {
        String patterns = patterns(app);
        if (patterns.isEmpty()) return true;
        if (email == null || email.isBlank()) return false;

        String normalized = email.trim().toLowerCase();
        for (String raw : patterns.split(",")) {
            String pattern = raw.trim().toLowerCase();
            if (!pattern.isEmpty() && MATCHER.match(pattern, normalized)) return true;
        }
        return false;
    }

    /** Raw configured patterns, or an empty string when unrestricted. */
    public static String patterns(App app) {
        if (app == null || app.getX() == null) return "";
        return patterns(app.getX());
    }

    public static String patterns(JsonNode x) {
        if (x == null || !x.has(KEY)) return "";
        JsonNode node = x.get(KEY);
        return node == null || node.isNull() ? "" : node.asText("").trim();
    }

    /** Copy of {@code x} without the restriction, so clones and imports start unrestricted. */
    public static JsonNode withoutRestriction(JsonNode x) {
        if (x == null || !x.isObject() || !x.has(KEY)) return x;
        ObjectNode copy = ((ObjectNode) x).deepCopy();
        copy.remove(KEY);
        return copy;
    }
}
