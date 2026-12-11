package com.benzourry.leap.security.oauth2;

import com.benzourry.leap.config.AppProperties;
import org.springframework.util.AntPathMatcher;
import org.springframework.util.StringUtils;

/**
 * Matches a redirect URI returned by the SPA against the configured
 * {@code app.oauth2.authorized-redirect-uris} patterns.
 */
final class OAuth2RedirectUriMatcher {

    private static final AntPathMatcher PATH_MATCHER = new AntPathMatcher();

    private OAuth2RedirectUriMatcher() {
    }

    static boolean isAuthorized(AppProperties appProperties, String uri) {
        if (!StringUtils.hasText(uri) || appProperties == null) {
            return false;
        }
        return appProperties.getOauth2().getAuthorizedRedirectUris()
                .stream()
                .filter(StringUtils::hasText)
                .anyMatch(authorizedRedirectUri -> PATH_MATCHER.match(authorizedRedirectUri, uri));
    }
}
