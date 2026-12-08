package com.benzourry.leap.utility;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Turns a free-text query into the tokens used for unstructured search on entry data.
 *
 * <p>Tokens are whitespace separated, lower-cased, de-duplicated and capped, so a pasted
 * paragraph cannot turn into a predicate with dozens of full document scans. Every token is
 * matched as a plain substring: <code>%</code>, <code>_</code> and <code>\</code> in the user
 * input are escaped and therefore matched literally.</p>
 */
public final class SearchTextTokens {

    /** Maximum number of tokens AND-ed together for a single search. */
    public static final int MAX_TOKENS = 6;

    /** Longer queries are truncated before tokenising. */
    public static final int MAX_TEXT_LENGTH = 200;

    /** Escape character used when building LIKE patterns. */
    public static final char LIKE_ESCAPE = '\\';

    private SearchTextTokens() {
    }

    public static List<String> tokenize(String text) {
        if (text == null) {
            return List.of();
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return List.of();
        }
        if (trimmed.length() > MAX_TEXT_LENGTH) {
            trimmed = trimmed.substring(0, MAX_TEXT_LENGTH);
        }
        Set<String> tokens = new LinkedHashSet<>();
        for (String part : trimmed.split("\\s+")) {
            if (part.isEmpty()) {
                continue;
            }
            if (tokens.size() >= MAX_TOKENS) {
                break;
            }
            tokens.add(part.toLowerCase(Locale.ROOT));
        }
        return tokens.isEmpty() ? List.of() : List.copyOf(tokens);
    }

    public static String toLikePattern(String token) {
        StringBuilder pattern = new StringBuilder(token.length() + 2).append('%');
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c == LIKE_ESCAPE || c == '%' || c == '_') {
                pattern.append(LIKE_ESCAPE);
            }
            pattern.append(c);
        }
        return pattern.append('%').toString();
    }
}
