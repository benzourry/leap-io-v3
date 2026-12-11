package com.benzourry.leap.config;

import com.benzourry.leap.repository.DynamicOauth2ProviderRepository;
import com.benzourry.leap.security.ApiKeyAuthFilter;
import com.benzourry.leap.security.AuthCookieUtils;
import com.benzourry.leap.security.CustomUserDetailsService;
import com.benzourry.leap.security.ImpersonationFilter;
import com.benzourry.leap.security.TokenProvider;
import com.benzourry.leap.security.oauth2.CustomOAuth2UserService;
import com.benzourry.leap.security.oauth2.HttpSessionOAuth2AuthorizationRequestRepository;
import com.benzourry.leap.security.oauth2.OAuth2AuthenticationFailureHandler;
import com.benzourry.leap.security.oauth2.OAuth2AuthenticationSuccessHandler;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.web.authentication.logout.LogoutFilter;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.any;

class LogoutCorsTest {

    @Test
    void securityContextStartsWithRealOauthHandlers() {
        try (AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext()) {
            context.setServletContext(new MockServletContext());
            context.register(SecurityFilterConfig.class, WebMvcConfig.class, StartupTestDependencies.class,
                    OAuth2AuthenticationSuccessHandler.class, OAuth2AuthenticationFailureHandler.class);
            context.refresh();

            assertTrue(context.containsBean("springSecurityFilterChain"));
            assertEquals(1, context.getBeansOfType(HttpSessionOAuth2AuthorizationRequestRepository.class).size());
        }
    }

    @Test
    void configuredSecurityChainAppliesCorsToLogout() throws Exception {
        try (AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext()) {
            context.setServletContext(new MockServletContext());
            context.register(SecurityFilterConfig.class, WebMvcConfig.class, SecurityTestDependencies.class);
            context.refresh();

            MockHttpServletRequest request = request("POST", "http://localhost:4200");
            MockHttpServletResponse response = new MockHttpServletResponse();
            Filter security = context.getBean("springSecurityFilterChain", Filter.class);
            security.doFilter(request, response, new MockFilterChain());

            assertEquals(HttpStatus.OK.value(), response.getStatus());
            assertEquals("http://localhost:4200", response.getHeader("Access-Control-Allow-Origin"));
            assertEquals("true", response.getHeader("Access-Control-Allow-Credentials"));
            assertTrue(response.getHeaders("Set-Cookie").stream()
                    .anyMatch(cookie -> cookie.contains("leap_auth=") && cookie.contains("Max-Age=0")));
        }
    }

    @Test
    void logoutReturnsCredentialedCorsHeadersAndClearsCookie() throws Exception {
        MockHttpServletRequest request = request("POST", "http://localhost:4200");
        MockHttpServletResponse response = new MockHttpServletResponse();

        chain().doFilter(request, response);

        assertEquals(HttpStatus.OK.value(), response.getStatus());
        assertEquals("http://localhost:4200", response.getHeader("Access-Control-Allow-Origin"));
        assertEquals("true", response.getHeader("Access-Control-Allow-Credentials"));
        assertTrue(response.getHeaders("Set-Cookie").stream()
                .anyMatch(cookie -> cookie.contains("leap_auth=") && cookie.contains("Max-Age=0")));
    }

    @Test
    void logoutPreflightAllowsConfiguredOrigin() throws Exception {
        MockHttpServletRequest request = request("OPTIONS", "http://localhost:4200");
        request.addHeader("Access-Control-Request-Method", "POST");
        request.addHeader("Access-Control-Request-Headers", "content-type");
        MockHttpServletResponse response = new MockHttpServletResponse();

        chain().doFilter(request, response);

        assertEquals(HttpStatus.OK.value(), response.getStatus());
        assertEquals("http://localhost:4200", response.getHeader("Access-Control-Allow-Origin"));
        assertEquals("true", response.getHeader("Access-Control-Allow-Credentials"));
    }

    @Test
    void configuredSecurityChainClearsOnlySelectedSession() throws Exception {
        try (AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext()) {
            context.setServletContext(new MockServletContext());
            context.register(SecurityFilterConfig.class, WebMvcConfig.class, SecurityTestDependencies.class);
            context.refresh();

            MockHttpServletRequest request = request("POST", "http://localhost:4200");
            request.addHeader("X-Client-Context", "runtime");
            MockHttpSession session = (MockHttpSession) request.getSession();
            MockHttpServletResponse response = new MockHttpServletResponse();
            context.getBean("springSecurityFilterChain", Filter.class).doFilter(request, response, new MockFilterChain());

            assertEquals(HttpStatus.OK.value(), response.getStatus());
            assertTrue(response.getHeaders("Set-Cookie").stream()
                    .anyMatch(cookie -> cookie.contains("leap_runtime_auth=") && cookie.contains("Max-Age=0")));
            assertTrue(response.getHeaders("Set-Cookie").stream()
                    .noneMatch(cookie -> cookie.contains("leap_designer_auth=")));
            assertFalse(session.isInvalid());
            assertTrue(response.getHeaders("Set-Cookie").stream().noneMatch(cookie -> cookie.startsWith("JSESSIONID=")));
        }
    }

    @Test
    void configuredLogoutRevokesPresentedTokensBeforeJwtFilter() throws Exception {
        try (AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext()) {
            context.setServletContext(new MockServletContext());
            context.register(SecurityFilterConfig.class, WebMvcConfig.class, SecurityTestDependencies.class);
            context.refresh();

            MockHttpServletRequest request = request("POST", "http://localhost:4200");
            request.addHeader("X-Client-Context", "runtime");
            request.addHeader("Authorization", "Bearer bearer.jwt.token");
            request.setParameter("token", "query.jwt.token");
            request.setCookies(new Cookie("leap_runtime_auth", "cookie.jwt.token"),
                    new Cookie("leap_designer_auth", "designer.jwt.token"));
            MockHttpServletResponse response = new MockHttpServletResponse();
            context.getBean("springSecurityFilterChain", Filter.class).doFilter(request, response, new MockFilterChain());

            assertEquals(HttpStatus.OK.value(), response.getStatus());
            verify(context.getBean(TokenProvider.class)).revokeTokens(
                    Set.of("bearer.jwt.token", "cookie.jwt.token", "query.jwt.token"));
        }
    }

    @Test
    void failedRevocationDoesNotClearCookieOrInvalidateSession() throws Exception {
        try (AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext()) {
            context.setServletContext(new MockServletContext());
            context.register(SecurityFilterConfig.class, WebMvcConfig.class, SecurityTestDependencies.class);
            context.refresh();
            doThrow(new DataAccessResourceFailureException("database unavailable"))
                    .when(context.getBean(TokenProvider.class)).revokeTokens(any());

            MockHttpServletRequest request = request("POST", "http://localhost:4200");
            request.setCookies(new Cookie("leap_auth", "cookie.jwt.token"));
            MockHttpSession session = (MockHttpSession) request.getSession();
            MockHttpServletResponse response = new MockHttpServletResponse();
            context.getBean("springSecurityFilterChain", Filter.class).doFilter(request, response, new MockFilterChain());

            assertEquals(HttpStatus.SERVICE_UNAVAILABLE.value(), response.getStatus());
            assertNull(response.getHeader("Set-Cookie"));
            assertFalse(session.isInvalid());
        }
    }

    @Test
    void configuredSecurityChainRejectsInvalidClientContext() throws Exception {
        try (AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext()) {
            context.setServletContext(new MockServletContext());
            context.register(SecurityFilterConfig.class, WebMvcConfig.class, SecurityTestDependencies.class);
            context.refresh();

            MockHttpServletRequest request = request("POST", "http://localhost:4200");
            request.addHeader("X-Client-Context", "invalid");
            MockHttpServletResponse response = new MockHttpServletResponse();
            context.getBean("springSecurityFilterChain", Filter.class).doFilter(request, response, new MockFilterChain());

            assertEquals(HttpStatus.BAD_REQUEST.value(), response.getStatus());
            assertNull(response.getHeader("Set-Cookie"));
        }
    }

    @Test
    void oauthCallbackConsumesServerStateBeforeFailureHandler() throws Exception {
        try (AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext()) {
            context.setServletContext(new MockServletContext());
            context.register(SecurityFilterConfig.class, WebMvcConfig.class, StartupTestDependencies.class,
                    OAuth2AuthenticationSuccessHandler.class, OAuth2AuthenticationFailureHandler.class);
            context.refresh();

            ClientRegistration registration = ClientRegistration.withRegistrationId("example")
                    .clientId("client")
                    .clientSecret("secret")
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri("http://localhost:8882/login/oauth2/code/{registrationId}")
                    .authorizationUri("https://provider.example/authorize")
                    .tokenUri("https://provider.example/token")
                    .userInfoUri("https://provider.example/user")
                    .userNameAttributeName("sub")
                    .build();
            when(context.getBean(ClientRegistrationRepository.class).findByRegistrationId("example"))
                    .thenReturn(registration);
            Filter security = context.getBean("springSecurityFilterChain", Filter.class);
            MockHttpServletRequest start = new MockHttpServletRequest("GET", "/oauth2/authorize/example");
            start.setServletPath("/oauth2/authorize/example");
            start.setParameter("client_context", "runtime");
            start.setParameter("appId", "42");
            start.setParameter("redirect_uri", "http://localhost:4200/#/");
            MockHttpServletResponse startResponse = new MockHttpServletResponse();
            security.doFilter(start, startResponse, new MockFilterChain());

            assertEquals(HttpStatus.FOUND.value(), startResponse.getStatus());
            String encodedState = UriComponentsBuilder.fromUriString(startResponse.getRedirectedUrl())
                    .build().getQueryParams().getFirst("state");
            String state = UriUtils.decode(encodedState, StandardCharsets.UTF_8);
            MockHttpServletRequest callback = new MockHttpServletRequest("GET", "/login/oauth2/code/example");
            callback.setServletPath("/login/oauth2/code/example");
            callback.setSession((MockHttpSession) start.getSession(false));
            callback.setParameter("state", state);
            callback.setParameter("error", "access_denied");
            MockHttpServletResponse callbackResponse = new MockHttpServletResponse();
            security.doFilter(callback, callbackResponse, new MockFilterChain());

            assertEquals(HttpStatus.FOUND.value(), callbackResponse.getStatus());
            String redirect = callbackResponse.getRedirectedUrl();
            assertTrue(redirect.startsWith("http://localhost:4200/"));
            // The failure redirect must stay a valid HTTP request target: encoded code, no "[...]".
            assertFalse(redirect.contains("["), redirect);
            assertFalse(redirect.contains("]"), redirect);
            assertFalse(redirect.contains(" "), redirect);
            assertTrue(redirect.startsWith("http://localhost:4200/?error=access_denied"), redirect);
            assertEquals("/", UriComponentsBuilder.fromUriString(redirect).build().getFragment(), redirect);
            assertEquals("runtime", callback.getAttribute(AuthCookieUtils.CLIENT_CONTEXT_ATTRIBUTE));
            assertEquals("42", callback.getAttribute(HttpSessionOAuth2AuthorizationRequestRepository.APP_ID_ATTRIBUTE));
            HttpSessionOAuth2AuthorizationRequestRepository repository = context.getBean(HttpSessionOAuth2AuthorizationRequestRepository.class);
            assertEquals("http://localhost:4200/#/", repository.getRedirectUri(callback).orElseThrow());
            MockHttpServletRequest replay = new MockHttpServletRequest();
            replay.setSession((MockHttpSession) start.getSession(false));
            replay.setParameter("state", state);
            assertNull(repository.loadAuthorizationRequest(replay));
        }
    }

    @Test
    void logoutRejectsUntrustedBrowserOrigin() throws Exception {
        MockHttpServletRequest request = request("POST", "http://attacker.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        chain().doFilter(request, response);

        assertEquals(HttpStatus.FORBIDDEN.value(), response.getStatus());
        assertNull(response.getHeader("Access-Control-Allow-Origin"));
        assertNull(response.getHeader("Set-Cookie"));
    }

    private MockFilterChain chain() {
        AppProperties properties = new AppProperties();
        properties.getOauth2().getAuthorizedRedirectUris().add("http://localhost:**");
        AuthorizedOriginPolicy policy = new AuthorizedOriginPolicy(properties);
        CorsFilter corsFilter = new CorsFilter(new WebMvcConfig(policy).corsConfigurationSource());
        LogoutFilter logoutFilter = new LogoutFilter(
                new LogoutSuccessHandler(HttpStatus.OK, mock(TokenProvider.class)), new SecurityContextLogoutHandler());
        logoutFilter.setFilterProcessesUrl("/oauth2/logout");
        return new MockFilterChain(new HttpServlet() { }, corsFilter, new OriginValidationFilter(policy), logoutFilter);
    }

    private MockHttpServletRequest request(String method, String origin) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/oauth2/logout");
        request.setServerName("localhost");
        request.setServerPort(8882);
        request.addHeader("Origin", origin);
        return request;
    }

    @Configuration
    static class SecurityTestDependencies {
        @Bean
        AuthorizedOriginPolicy originPolicy() {
            AppProperties properties = new AppProperties();
            properties.getOauth2().getAuthorizedRedirectUris().add("http://localhost:**");
            return new AuthorizedOriginPolicy(properties);
        }

        @Bean OriginValidationFilter originValidationFilter(AuthorizedOriginPolicy policy) { return new OriginValidationFilter(policy); }
        @Bean @Primary HttpSessionOAuth2AuthorizationRequestRepository authorizationRequests() { return new HttpSessionOAuth2AuthorizationRequestRepository(); }
        @Bean TokenProvider tokenProvider() { return mock(TokenProvider.class); }
        @Bean CustomUserDetailsService userDetailsService() { return mock(CustomUserDetailsService.class); }
        @Bean CustomOAuth2UserService oauth2UserService() { return mock(CustomOAuth2UserService.class); }
        @Bean ClientRegistrationRepository clientRegistrations() { return mock(ClientRegistrationRepository.class); }
        @Bean OAuth2AuthenticationSuccessHandler successHandler() { return mock(OAuth2AuthenticationSuccessHandler.class); }
        @Bean OAuth2AuthenticationFailureHandler failureHandler() { return mock(OAuth2AuthenticationFailureHandler.class); }
        @Bean ApiKeyAuthFilter apiKeyAuthFilter() { return mock(ApiKeyAuthFilter.class); }
        @Bean ImpersonationFilter impersonationFilter() { return mock(ImpersonationFilter.class); }
        @Bean DynamicOauth2ProviderRepository providerRepository() { return mock(DynamicOauth2ProviderRepository.class); }
    }

    @Configuration
    @ComponentScan(basePackageClasses = HttpSessionOAuth2AuthorizationRequestRepository.class,
            excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
                    pattern = "com\\.benzourry\\.leap\\.security\\.oauth2\\.(?!HttpSessionOAuth2AuthorizationRequestRepository$).*"))
    static class StartupTestDependencies {
        @Bean AppProperties appProperties() {
            AppProperties properties = new AppProperties();
            properties.getOauth2().authorizedRedirectUris(List.of("http://localhost:**", "http://localhost:**/#/**"));
            return properties;
        }
        @Bean AuthorizedOriginPolicy originPolicy(AppProperties properties) { return new AuthorizedOriginPolicy(properties); }
        @Bean OriginValidationFilter originValidationFilter(AuthorizedOriginPolicy policy) { return new OriginValidationFilter(policy); }
        @Bean TokenProvider tokenProvider() { return mock(TokenProvider.class); }
        @Bean CustomUserDetailsService userDetailsService() { return mock(CustomUserDetailsService.class); }
        @Bean CustomOAuth2UserService oauth2UserService() { return mock(CustomOAuth2UserService.class); }
        @Bean ClientRegistrationRepository clientRegistrations() { return mock(ClientRegistrationRepository.class); }
        @Bean ApiKeyAuthFilter apiKeyAuthFilter() { return mock(ApiKeyAuthFilter.class); }
        @Bean ImpersonationFilter impersonationFilter() { return mock(ImpersonationFilter.class); }
        @Bean DynamicOauth2ProviderRepository providerRepository() { return mock(DynamicOauth2ProviderRepository.class); }
    }
}
