package com.benzourry.leap.security.oauth2;

import com.benzourry.leap.config.AppProperties;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

@Component
public class OAuth2AuthenticationFailureHandler extends SimpleUrlAuthenticationFailureHandler {

    private static final Logger logger = LoggerFactory.getLogger(OAuth2AuthenticationFailureHandler.class);

    static final String DEFAULT_ERROR_CODE = "server_error";
    static final String DEFAULT_TARGET_URL = "/";

    @Autowired
    HttpSessionOAuth2AuthorizationRequestRepository authorizationRequestRepository;

    @Autowired(required = false)
    AppProperties appProperties;

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response, AuthenticationException exception) throws IOException, ServletException {
        String errorCode = resolveErrorCode(exception);
        String targetUrl = buildRedirectUrl(resolveTargetUrl(request), errorCode);

        logger.warn("OAuth2 authentication failed for registration [{}] with [{}]",
                registrationId(request), errorCode);
        logger.debug("OAuth2 authentication failure detail", exception);

        getRedirectStrategy().sendRedirect(request, response, targetUrl);
    }

    /**
     * Sends the failure back to the SPA with a plain, URL-encoded error code.
     * The previous implementation forwarded {@code OAuth2Error#toString()}, which wraps the code in
     * brackets, and appended it without encoding, so Tomcat rejected the resulting
     * {@code /?error=[authorization_request_not_found]} request target with a 400.
     */
    private String resolveErrorCode(AuthenticationException exception) {
        if (exception instanceof OAuth2AuthenticationException oauth2Exception) {
            OAuth2Error error = oauth2Exception.getError();
            if (error != null && StringUtils.hasText(error.getErrorCode())) {
                return error.getErrorCode();
            }
        }
        return DEFAULT_ERROR_CODE;
    }

    private String resolveTargetUrl(HttpServletRequest request) {
        Optional<String> redirectUri = authorizationRequestRepository.getRedirectUri(request);
        if (redirectUri.isPresent() && OAuth2RedirectUriMatcher.isAuthorized(appProperties, redirectUri.get())) {
            return redirectUri.get();
        }
        String fallback = appProperties == null ? null : appProperties.getOauth2().getFailureRedirectUri();
        return StringUtils.hasText(fallback) ? fallback : DEFAULT_TARGET_URL;
    }

    private String buildRedirectUrl(String targetUrl, String errorCode) {
        try {
            return UriComponentsBuilder.fromUriString(targetUrl)
                    .replaceQueryParam("error", errorCode)
                    .build()
                    .encode(StandardCharsets.UTF_8)
                    .toUriString();
        } catch (IllegalArgumentException ex) {
            logger.warn("Unusable OAuth2 failure redirect [{}], falling back to [{}]", targetUrl, DEFAULT_TARGET_URL);
            return UriComponentsBuilder.fromPath(DEFAULT_TARGET_URL)
                    .replaceQueryParam("error", errorCode)
                    .build()
                    .encode(StandardCharsets.UTF_8)
                    .toUriString();
        }
    }

    private static String registrationId(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (StringUtils.hasText(contextPath) && path != null && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        if (!StringUtils.hasText(path)) {
            return "-";
        }
        int index = path.lastIndexOf('/');
        return index > -1 && index < path.length() - 1 ? path.substring(index + 1) : path;
    }
}
