package com.benzourry.leap.security.oauth2;

import com.benzourry.leap.config.AppProperties;
import com.benzourry.leap.security.AuthCookieUtils;
import com.benzourry.leap.security.TokenProvider;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HttpSessionOAuth2AuthorizationRequestRepositoryTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private final HttpSessionOAuth2AuthorizationRequestRepository repository =
            new HttpSessionOAuth2AuthorizationRequestRepository(Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void concurrentLoginsKeepContextAppAndRedirectBoundToState() {
        MockHttpSession session = new MockHttpSession();
        save(session, "designer", "creator-state", "-1", "https://designer.example/#/");
        save(session, "runtime", "runtime-state", "42", "https://runtime.example/#/");

        MockHttpServletRequest designer = callback(session, "creator-state");
        assertEquals("creator-state", repository.loadAuthorizationRequest(designer).getState());
        assertEquals("creator-state", repository.removeAuthorizationRequest(designer, new MockHttpServletResponse()).getState());
        assertEquals("designer", designer.getAttribute(AuthCookieUtils.CLIENT_CONTEXT_ATTRIBUTE));
        assertEquals("-1", designer.getAttribute(HttpSessionOAuth2AuthorizationRequestRepository.APP_ID_ATTRIBUTE));
        assertEquals("https://designer.example/#/", repository.getRedirectUri(designer).orElseThrow());
        assertNull(repository.removeAuthorizationRequest(callback(session, "creator-state"), new MockHttpServletResponse()));

        MockHttpServletRequest runtime = callback(session, "runtime-state");
        assertEquals("runtime-state", repository.removeAuthorizationRequest(runtime, new MockHttpServletResponse()).getState());
        assertEquals("runtime", runtime.getAttribute(AuthCookieUtils.CLIENT_CONTEXT_ATTRIBUTE));
        assertEquals("42", runtime.getAttribute(HttpSessionOAuth2AuthorizationRequestRepository.APP_ID_ATTRIBUTE));
        assertEquals("https://runtime.example/#/", repository.getRedirectUri(runtime).orElseThrow());
    }

    @Test
    void ignoresForgedLegacyCookiesAndOtherBrowserSessions() {
        MockHttpSession session = new MockHttpSession();
        save(session, "designer", "creator-state", "-1", "https://designer.example/#/");

        MockHttpServletRequest forged = callback(new MockHttpSession(), "creator-state");
        forged.setCookies(new Cookie("oauth2_auth_request", "not-a-serialized-request"),
                new Cookie("redirect_uri", "https://attacker.example"));
        assertNull(repository.loadAuthorizationRequest(forged));
        assertNull(repository.removeAuthorizationRequest(forged, new MockHttpServletResponse()));
        assertTrue(repository.getRedirectUri(forged).isEmpty());
        assertNotNull(repository.loadAuthorizationRequest(callback(session, "creator-state")));
    }

    @Test
    void expiresPendingRequestsAfterTheirLifetime() {
        MockHttpSession session = new MockHttpSession();
        save(session, "designer", "creator-state", "-1", "https://designer.example/#/");
        HttpSessionOAuth2AuthorizationRequestRepository stillPending =
                new HttpSessionOAuth2AuthorizationRequestRepository(Clock.fixed(NOW.plus(Duration.ofMinutes(10)), ZoneOffset.UTC));
        assertNotNull(stillPending.loadAuthorizationRequest(callback(session, "creator-state")));
        HttpSessionOAuth2AuthorizationRequestRepository expired =
                new HttpSessionOAuth2AuthorizationRequestRepository(Clock.fixed(NOW.plus(Duration.ofMinutes(15)), ZoneOffset.UTC));
        MockHttpServletRequest callback = callback(session, "creator-state");
        assertNull(expired.removeAuthorizationRequest(callback, new MockHttpServletResponse()));
        assertTrue(expired.getRedirectUri(callback).isEmpty());
        assertNull(callback.getAttribute(AuthCookieUtils.CLIENT_CONTEXT_ATTRIBUTE));
    }

    @Test
    void onlyOneConcurrentCallbackCanConsumeAState() throws Exception {
        MockHttpSession session = new MockHttpSession();
        save(session, "designer", "creator-state", "-1", "https://designer.example/#/");
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            Future<OAuth2AuthorizationRequest> first = executor.submit(() -> {
                start.await();
                return repository.removeAuthorizationRequest(callback(session, "creator-state"), new MockHttpServletResponse());
            });
            Future<OAuth2AuthorizationRequest> second = executor.submit(() -> {
                start.await();
                return repository.removeAuthorizationRequest(callback(session, "creator-state"), new MockHttpServletResponse());
            });
            start.countDown();
            int successes = (first.get() == null ? 0 : 1) + (second.get() == null ? 0 : 1);
            assertEquals(1, successes);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void limitsPendingRequestsPerSession() {
        MockHttpSession session = new MockHttpSession();
        for (int index = 0; index < 32; index++) {
            save(session, "runtime", "state-" + index, "42", "https://runtime.example/#/");
        }
        assertThrows(IllegalStateException.class,
                () -> save(session, "runtime", "overflow", "42", "https://runtime.example/#/"));
    }

    @Test
    void oauthSuccessWritesOnlyTheCookieForTheConsumedFlow() {
        MockHttpSession session = new MockHttpSession();
        save(session, "designer", "creator-state", "-1", "https://designer.example/#/");
        save(session, "runtime", "runtime-state", "42", "https://runtime.example/#/");
        MockHttpServletRequest callback = callback(session, "runtime-state");
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertNotNull(repository.removeAuthorizationRequest(callback, response));
        AppProperties properties = new AppProperties();
        properties.getOauth2().getAuthorizedRedirectUris().add("https://runtime.example/**");
        TokenProvider tokenProvider = mock(TokenProvider.class);
        Authentication authentication = mock(Authentication.class);
        when(tokenProvider.createToken(authentication)).thenReturn("runtime-token");
        when(tokenProvider.getTokenExpirationMsec()).thenReturn(3600000L);
        OAuth2AuthenticationSuccessHandler handler = new OAuth2AuthenticationSuccessHandler(tokenProvider, properties, repository);

        assertEquals("https://runtime.example/#/", handler.determineTargetUrl(callback, response, authentication));
        assertTrue(response.getHeaders("Set-Cookie").stream().anyMatch(value -> value.contains("leap_runtime_auth=runtime-token")));
        assertTrue(response.getHeaders("Set-Cookie").stream().noneMatch(value -> value.contains("leap_designer_auth=")));
        assertNotNull(repository.loadAuthorizationRequest(callback(session, "creator-state")));
    }

    @Test
    void legacyFlowUsesServerSideStateAndLegacyCookie() {
        MockHttpSession session = new MockHttpSession();
        save(session, null, "legacy-state", "42", "https://runtime.example/#/");
        MockHttpServletRequest callback = callback(session, "legacy-state");
        assertNotNull(repository.removeAuthorizationRequest(callback, new MockHttpServletResponse()));
        assertNull(callback.getAttribute(AuthCookieUtils.CLIENT_CONTEXT_ATTRIBUTE));
        assertEquals("42", callback.getAttribute(HttpSessionOAuth2AuthorizationRequestRepository.APP_ID_ATTRIBUTE));
        assertEquals("https://runtime.example/#/", repository.getRedirectUri(callback).orElseThrow());
    }

    private void save(MockHttpSession session, String context, String state, String appId, String redirectUri) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(session);
        if (context != null) {
            request.setParameter(AuthCookieUtils.CLIENT_CONTEXT_PARAMETER, context);
        }
        request.setParameter("appId", appId);
        request.setParameter("redirect_uri", redirectUri);
        MockHttpServletResponse response = new MockHttpServletResponse();
        OAuth2AuthorizationRequest authorization = OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("https://provider.example/authorize")
                .clientId("client")
                .redirectUri("https://backend.example/callback")
                .state(state)
                .build();
        repository.saveAuthorizationRequest(authorization, request, response);
        assertEquals(0, response.getCookies().length);
    }

    private MockHttpServletRequest callback(MockHttpSession session, String state) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(session);
        request.setParameter("state", state);
        return request;
    }
}
