package com.benzourry.leap.config;

import com.benzourry.leap.repository.DynamicOauth2ProviderRepository;
import com.benzourry.leap.security.ApiKeyAuthFilter;
import com.benzourry.leap.security.CustomUserDetailsService;
import com.benzourry.leap.security.ImpersonationFilter;
import com.benzourry.leap.security.TokenProvider;
import com.benzourry.leap.security.oauth2.CustomOAuth2UserService;
import com.benzourry.leap.security.oauth2.HttpCookieOAuth2AuthorizationRequestRepository;
import com.benzourry.leap.security.oauth2.OAuth2AuthenticationFailureHandler;
import com.benzourry.leap.security.oauth2.OAuth2AuthenticationSuccessHandler;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServlet;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.web.authentication.logout.LogoutFilter;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.filter.CorsFilter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class LogoutCorsTest {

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
                new LogoutSuccessHandler(HttpStatus.OK), new SecurityContextLogoutHandler());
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
        @Bean @Primary HttpCookieOAuth2AuthorizationRequestRepository cookieRepository() { return new HttpCookieOAuth2AuthorizationRequestRepository(); }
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
}
