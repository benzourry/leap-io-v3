package com.benzourry.leap.security.oauth2;

import com.benzourry.leap.security.AuthCookieUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.util.WebUtils;

import java.io.Serializable;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@Component
public class HttpSessionOAuth2AuthorizationRequestRepository implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {
    public static final String APP_ID_ATTRIBUTE = HttpSessionOAuth2AuthorizationRequestRepository.class.getName() + ".appId";
    private static final String SESSION_ATTRIBUTE = HttpSessionOAuth2AuthorizationRequestRepository.class.getName() + ".pending";
    private static final String CONSUMED_ATTRIBUTE = HttpSessionOAuth2AuthorizationRequestRepository.class.getName() + ".consumed";
    private static final Duration REQUEST_LIFETIME = Duration.ofMinutes(15);
    private static final int MAX_PENDING_REQUESTS = 32;

    private final Clock clock;

    public HttpSessionOAuth2AuthorizationRequestRepository() {
        this(Clock.systemUTC());
    }

    HttpSessionOAuth2AuthorizationRequestRepository(Clock clock) {
        this.clock = clock;
    }

    @Override
    public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
        PendingRequest pending = findRequest(request, false);
        return pending == null ? null : pending.authorizationRequest();
    }

    @Override
    public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorizationRequest,
                                         HttpServletRequest request, HttpServletResponse response) {
        if (authorizationRequest == null) {
            findRequest(request, true);
            return;
        }

        String state = authorizationRequest.getState();
        String context = request.getParameter(AuthCookieUtils.CLIENT_CONTEXT_PARAMETER);
        if (!StringUtils.hasText(state) || (context != null && !AuthCookieUtils.isValidContext(context))) {
            throw new IllegalArgumentException("Invalid OAuth client context or state");
        }
        PendingRequest pending = new PendingRequest(authorizationRequest, context, request.getParameter("appId"),
                request.getParameter("redirect_uri"), clock.instant().plus(REQUEST_LIFETIME));
        HttpSession session = request.getSession();
        synchronized (WebUtils.getSessionMutex(session)) {
            PendingRequests requests = pendingRequests(session);
            removeExpired(requests);
            if (!requests.entries.containsKey(state) && requests.entries.size() >= MAX_PENDING_REQUESTS) {
                throw new IllegalStateException("Too many pending OAuth authorization requests");
            }
            requests.entries.put(state, pending);
            session.setAttribute(SESSION_ATTRIBUTE, requests);
        }
    }

    @Override
    public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request, HttpServletResponse response) {
        PendingRequest pending = findRequest(request, true);
        if (pending == null) {
            return null;
        }
        request.setAttribute(CONSUMED_ATTRIBUTE, pending);
        if (pending.context() != null) {
            request.setAttribute(AuthCookieUtils.CLIENT_CONTEXT_ATTRIBUTE, pending.context());
        }
        if (StringUtils.hasText(pending.appId())) {
            request.setAttribute(APP_ID_ATTRIBUTE, pending.appId());
        }
        return pending.authorizationRequest();
    }

    public Optional<String> getRedirectUri(HttpServletRequest request) {
        Object consumed = request.getAttribute(CONSUMED_ATTRIBUTE);
        PendingRequest pending = consumed instanceof PendingRequest ? (PendingRequest) consumed : findRequest(request, false);
        return pending == null ? Optional.empty() : Optional.ofNullable(pending.redirectUri());
    }

    public Optional<String> getReauthenticationMarker(HttpServletRequest request) {
        Object consumed = request.getAttribute(CONSUMED_ATTRIBUTE);
        if (!(consumed instanceof PendingRequest pending)) {
            return Optional.empty();
        }
        Object marker = pending.authorizationRequest().getAttribute(AuthCookieUtils.REAUTHENTICATION_ATTRIBUTE);
        return marker instanceof String ? Optional.of((String) marker) : Optional.empty();
    }

    private PendingRequest findRequest(HttpServletRequest request, boolean remove) {
        String state = request.getParameter("state");
        HttpSession session = request.getSession(false);
        if (!StringUtils.hasText(state) || session == null) {
            return null;
        }
        synchronized (WebUtils.getSessionMutex(session)) {
            PendingRequests requests = pendingRequests(session);
            removeExpired(requests);
            PendingRequest pending = remove ? requests.entries.remove(state) : requests.entries.get(state);
            if (requests.entries.isEmpty()) {
                session.removeAttribute(SESSION_ATTRIBUTE);
            } else {
                session.setAttribute(SESSION_ATTRIBUTE, requests);
            }
            return pending;
        }
    }

    private PendingRequests pendingRequests(HttpSession session) {
        Object value = session.getAttribute(SESSION_ATTRIBUTE);
        return value instanceof PendingRequests ? (PendingRequests) value : new PendingRequests();
    }

    private void removeExpired(PendingRequests requests) {
        Instant now = clock.instant();
        requests.entries.values().removeIf(pending -> !pending.expiresAt().isAfter(now));
    }

    private static final class PendingRequests implements Serializable {
        private final Map<String, PendingRequest> entries = new LinkedHashMap<>();
    }

    private record PendingRequest(OAuth2AuthorizationRequest authorizationRequest, String context, String appId,
                                  String redirectUri, Instant expiresAt) implements Serializable {
    }
}
