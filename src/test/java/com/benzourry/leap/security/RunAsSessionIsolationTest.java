package com.benzourry.leap.security;

import com.benzourry.leap.model.App;
import com.benzourry.leap.repository.AppRepository;
import com.benzourry.leap.repository.UserRepository;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RunAsSessionIsolationTest {
    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void previewAuthenticatesDesignerCookieBeforeImpersonating() throws Exception {
        TokenProvider tokens = mock(TokenProvider.class);
        CustomUserDetailsService users = mock(CustomUserDetailsService.class);
        UserRepository userRepository = mock(UserRepository.class);
        AppRepository appRepository = mock(AppRepository.class);
        UserPrincipal creator = new UserPrincipal(1L, "creator@example.com", "", -1L, null, Collections.emptyList());
        when(tokens.validateToken("creator.jwt.token")).thenReturn(true);
        when(tokens.getUserIdFromToken("creator.jwt.token")).thenReturn(1L);
        when(users.loadUserById(1L)).thenReturn(creator);
        App app = new App();
        app.setEmail("creator@example.com");
        when(appRepository.findById(42L)).thenReturn(Optional.of(app));
        when(userRepository.findFirstByEmailAndAppId("preview@example.com", 42L)).thenReturn(Optional.empty());

        TokenAuthenticationFilter tokenFilter = new TokenAuthenticationFilter(users);
        ReflectionTestUtils.setField(tokenFilter, "tokenProvider", tokens);
        ImpersonationFilter impersonationFilter = new ImpersonationFilter(userRepository, appRepository);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/example");
        request.addHeader("X-Client-Context", "designer");
        request.addHeader("X-Impersonate-User", "preview@example.com");
        request.addHeader("X-Impersonate-App", "42");
        request.setCookies(new Cookie("leap_designer_auth", "creator.jwt.token"),
                new Cookie("leap_runtime_auth", "runtime.jwt.token"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        HttpServlet endpoint = new HttpServlet() {
            @Override
            protected void doGet(HttpServletRequest request, HttpServletResponse response) {
                UserPrincipal principal = (UserPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
                assertEquals("preview@example.com", principal.getEmail());
                assertEquals(42L, principal.getAppId());
            }
        };
        tokenFilter.doFilter(request, response, new MockFilterChain(endpoint, impersonationFilter));
        assertEquals(200, response.getStatus());
    }
}
