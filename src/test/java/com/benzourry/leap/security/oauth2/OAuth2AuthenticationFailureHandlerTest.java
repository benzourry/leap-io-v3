package com.benzourry.leap.security.oauth2;

import com.benzourry.leap.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OAuth2AuthenticationFailureHandlerTest {

    private final HttpSessionOAuth2AuthorizationRequestRepository repository =
            mock(HttpSessionOAuth2AuthorizationRequestRepository.class);

    @Test
    void replayedStateRedirectsToFallbackWithoutBracketsOrUnencodedCharacters() throws Exception {
        when(repository.getRedirectUri(any())).thenReturn(Optional.empty());

        MockHttpServletResponse response = fail(new OAuth2AuthenticationException(new OAuth2Error("authorization_request_not_found")));

        assertEquals("/?error=authorization_request_not_found", response.getRedirectedUrl());
        assertValidRequestTarget(response.getRedirectedUrl());
    }

    @Test
    void authorizedRedirectUriKeepsItsFragment() throws Exception {
        when(repository.getRedirectUri(any())).thenReturn(Optional.of("https://designer.example/#/"));

        MockHttpServletResponse response = fail(new OAuth2AuthenticationException(new OAuth2Error("access_denied")),
                authorized("https://designer.example/**"));

        String redirect = response.getRedirectedUrl();
        assertValidRequestTarget(redirect);
        assertEquals("https://designer.example/?error=access_denied#/", redirect);
        assertEquals("/", UriComponentsBuilder.fromUriString(redirect).build().getFragment());
    }

    @Test
    void unauthorizedRedirectUriFallsBackToTheConfiguredFailureUri() throws Exception {
        when(repository.getRedirectUri(any())).thenReturn(Optional.of("https://attacker.example/#/"));

        MockHttpServletResponse response = fail(new OAuth2AuthenticationException(new OAuth2Error("access_denied")),
                failureRedirect("https://designer.example/**", "https://designer.example/#/"));

        String redirect = response.getRedirectedUrl();
        assertFalse(redirect.contains("attacker.example"), redirect);
        assertEquals("https://designer.example/?error=access_denied#/", redirect);
    }

    @Test
    void nonOAuth2FailureUsesAGenericErrorCode() throws Exception {
        when(repository.getRedirectUri(any())).thenReturn(Optional.empty());

        MockHttpServletResponse response = fail(new BadCredentialsException("provider returned nonsense"));

        assertEquals("/?error=server_error", response.getRedirectedUrl());
    }

    private static AppProperties authorized(String... patterns) {
        AppProperties properties = new AppProperties();
        properties.getOauth2().authorizedRedirectUris(List.of(patterns));
        return properties;
    }

    private static AppProperties failureRedirect(String pattern, String failureRedirectUri) {
        AppProperties properties = authorized(pattern);
        properties.getOauth2().failureRedirectUri(failureRedirectUri);
        return properties;
    }

    private MockHttpServletResponse fail(AuthenticationException exception) throws Exception {
        return fail(exception, new AppProperties());
    }

    private MockHttpServletResponse fail(AuthenticationException exception, AppProperties properties) throws Exception {
        OAuth2AuthenticationFailureHandler handler = new OAuth2AuthenticationFailureHandler();
        handler.authorizationRequestRepository = repository;
        handler.appProperties = properties;
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/example");
        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationFailure(request, response, exception);
        return response;
    }

    private static void assertValidRequestTarget(String url) {
        assertFalse(url.contains("["), url);
        assertFalse(url.contains("]"), url);
        assertFalse(url.contains(" "), url);
    }
}
