package com.benzourry.leap.security.oauth2;

import com.benzourry.leap.config.AppProperties;
import com.benzourry.leap.config.CustomAuthorizationRequestResolver;
import com.benzourry.leap.config.LogoutSuccessHandler;
import com.benzourry.leap.security.AuthCookieUtils;
import com.benzourry.leap.security.TokenProvider;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReauthenticationFlowTest {
    private final TokenProvider tokens = mock(TokenProvider.class);
    private final HttpSessionOAuth2AuthorizationRequestRepository repository =
            new HttpSessionOAuth2AuthorizationRequestRepository();

    @Test
    void logoutRequiresReauthenticationOnlyForTheSelectedContext() throws Exception {
        MockHttpServletRequest logout = new MockHttpServletRequest("POST", "/oauth2/logout");
        logout.setSecure(true);
        logout.addHeader(AuthCookieUtils.CLIENT_CONTEXT_HEADER, "runtime");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new LogoutSuccessHandler(HttpStatus.OK, tokens).onLogoutSuccess(logout, response, null);

        String header = response.getHeaders("Set-Cookie").stream()
                .filter(value -> value.startsWith("leap_runtime_reauthenticate=")).findFirst().orElseThrow();
        assertTrue(header.contains("HttpOnly"));
        assertTrue(header.contains("Secure"));
        assertTrue(header.contains("SameSite=None"));
        String marker = header.substring(header.indexOf('=') + 1, header.indexOf(';'));

        for (String provider : List.of("unimasid", "icatsid", "mydigitalid", "ssone", "azuread")) {
            OAuth2AuthorizationRequest authorization = resolve(provider, "runtime", marker);
            assertEquals("login", UriComponentsBuilder.fromUriString(authorization.getAuthorizationRequestUri())
                    .build().getQueryParams().getFirst("prompt"));
            assertEquals(marker, authorization.getAttribute(AuthCookieUtils.REAUTHENTICATION_ATTRIBUTE));
        }
        assertNull(resolve("unimasid", "designer", marker).getAdditionalParameters().get("prompt"));
        assertNull(resolve("unimasid", "runtime", null).getAdditionalParameters().get("prompt"));
        assertNull(resolve("google", "runtime", marker).getAdditionalParameters().get("prompt"));
    }

    @Test
    void successClearsOnlyTheMarkerUsedForThisAuthorization() {
        OAuth2AuthorizationRequest authorization = resolve("unimasid", "runtime", "original");
        MockHttpSession session = new MockHttpSession();
        MockHttpServletRequest start = new MockHttpServletRequest();
        start.setSession(session);
        start.setParameter("client_context", "runtime");
        repository.saveAuthorizationRequest(authorization, start, new MockHttpServletResponse());

        MockHttpServletRequest callback = new MockHttpServletRequest();
        callback.setSession(session);
        callback.setParameter("state", authorization.getState());
        callback.setCookies(new Cookie("leap_runtime_reauthenticate", "original"));
        assertNotNull(repository.removeAuthorizationRequest(callback, new MockHttpServletResponse()));

        MockHttpServletResponse response = success(callback);
        assertTrue(response.getHeaders("Set-Cookie").stream()
                .anyMatch(value -> value.startsWith("leap_runtime_reauthenticate=") && value.contains("Max-Age=0")));
        assertTrue(response.getHeaders("Set-Cookie").stream()
                .anyMatch(value -> value.startsWith("leap_runtime_auth=")));
    }

    @Test
    void successDoesNotClearANewerLogoutOrAnUnsupportedProvidersMarker() {
        for (String provider : List.of("unimasid", "google")) {
            OAuth2AuthorizationRequest authorization = resolve(provider, "runtime", "original");
            MockHttpSession session = new MockHttpSession();
            MockHttpServletRequest start = new MockHttpServletRequest();
            start.setSession(session);
            start.setParameter("client_context", "runtime");
            repository.saveAuthorizationRequest(authorization, start, new MockHttpServletResponse());

            MockHttpServletRequest callback = new MockHttpServletRequest();
            callback.setSession(session);
            callback.setParameter("state", authorization.getState());
            callback.setCookies(new Cookie("leap_runtime_reauthenticate",
                    provider.equals("google") ? "original" : "newer"));
            assertNotNull(repository.removeAuthorizationRequest(callback, new MockHttpServletResponse()));
            assertFalse(success(callback).getHeaders("Set-Cookie").stream()
                    .anyMatch(value -> value.startsWith("leap_runtime_reauthenticate=")));
        }
    }

    @Test
    void failedAuthorizationDoesNotClearTheMarker() throws Exception {
        OAuth2AuthorizationRequest authorization = resolve("unimasid", "runtime", "original");
        MockHttpSession session = new MockHttpSession();
        MockHttpServletRequest start = new MockHttpServletRequest();
        start.setSession(session);
        start.setParameter("client_context", "runtime");
        repository.saveAuthorizationRequest(authorization, start, new MockHttpServletResponse());
        MockHttpServletRequest callback = new MockHttpServletRequest();
        callback.setSession(session);
        callback.setParameter("state", authorization.getState());
        callback.setCookies(new Cookie("leap_runtime_reauthenticate", "original"));
        assertNotNull(repository.removeAuthorizationRequest(callback, new MockHttpServletResponse()));
        OAuth2AuthenticationFailureHandler handler = new OAuth2AuthenticationFailureHandler();
        handler.authorizationRequestRepository = repository;
        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationFailure(callback, response,
                new OAuth2AuthenticationException(new OAuth2Error("access_denied")));
        assertFalse(response.getHeaders("Set-Cookie").stream()
                .anyMatch(value -> value.startsWith("leap_runtime_reauthenticate=")));
    }

    private MockHttpServletResponse success(MockHttpServletRequest callback) {
        Authentication authentication = mock(Authentication.class);
        when(tokens.createToken(authentication)).thenReturn("token");
        when(tokens.getTokenExpirationMsec()).thenReturn(3600000L);
        OAuth2AuthenticationSuccessHandler handler =
                new OAuth2AuthenticationSuccessHandler(tokens, new AppProperties(), repository);
        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.determineTargetUrl(callback, response, authentication);
        return response;
    }

    private OAuth2AuthorizationRequest resolve(String provider, String context, String marker) {
        ClientRegistration registration = ClientRegistration.withRegistrationId(provider)
                .clientId("client")
                .clientSecret("secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("https://backend.example/login/oauth2/code/{registrationId}")
                .authorizationUri("https://provider.example/authorize")
                .tokenUri("https://provider.example/token")
                .scope("profile")
                .build();
        CustomAuthorizationRequestResolver resolver = new CustomAuthorizationRequestResolver(
                new InMemoryClientRegistrationRepository(registration));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/oauth2/authorize/" + provider);
        request.setServletPath("/oauth2/authorize/" + provider);
        request.setParameter("client_context", context);
        if (marker != null) {
            request.setCookies(new Cookie("leap_runtime_reauthenticate", marker));
        }
        return resolver.resolve(request);
    }
}
