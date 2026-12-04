package com.benzourry.leap.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AuthCookieUtilsTest {

    @Test
    void createsSecureHttpOnlyCookieForHttpsRequests() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSecure(true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        AuthCookieUtils.addAuthCookie(request, response, "jwt-value", Duration.ofHours(1));

        String header = response.getHeader("Set-Cookie");
        assertTrue(header.contains("leap_auth=jwt-value"));
        assertTrue(header.contains("HttpOnly"));
        assertTrue(header.contains("Secure"));
        assertTrue(header.contains("SameSite=None"));
    }

    @Test
    void readsOnlyTheAuthenticationCookie() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("other", "value"), new Cookie("leap_auth", "jwt-value"));

        assertEquals(Optional.of("jwt-value"), AuthCookieUtils.getAuthCookie(request));
    }

    @Test
    void isolatesDesignerAndRuntimeCookiesWithoutLegacyFallback() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("leap_auth", "legacy"),
                new Cookie("leap_designer_auth", "creator"),
                new Cookie("leap_runtime_auth", "runtime"));

        request.addHeader(AuthCookieUtils.CLIENT_CONTEXT_HEADER, "designer");
        assertEquals(Optional.of("creator"), AuthCookieUtils.getAuthCookie(request));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AuthCookieUtils.clearAuthCookie(request, response);
        assertTrue(response.getHeader("Set-Cookie").contains("leap_designer_auth="));

        MockHttpServletRequest runtime = new MockHttpServletRequest();
        runtime.addHeader(AuthCookieUtils.CLIENT_CONTEXT_HEADER, "runtime");
        runtime.setCookies(request.getCookies());
        assertEquals(Optional.of("runtime"), AuthCookieUtils.getAuthCookie(runtime));
        MockHttpServletResponse runtimeResponse = new MockHttpServletResponse();
        AuthCookieUtils.addAuthCookie(runtime, runtimeResponse, "new-runtime", Duration.ofHours(1));
        assertTrue(runtimeResponse.getHeader("Set-Cookie").contains("leap_runtime_auth=new-runtime"));

        runtime.setCookies(new Cookie("leap_auth", "legacy"), new Cookie("leap_designer_auth", "creator"));
        assertEquals(Optional.empty(), AuthCookieUtils.getAuthCookie(runtime));
    }

    @Test
    void rejectsUnknownClientContext() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(AuthCookieUtils.CLIENT_CONTEXT_HEADER, "unknown");
        request.setCookies(new Cookie("leap_auth", "legacy"));
        assertThrows(IllegalArgumentException.class, () -> AuthCookieUtils.getAuthCookie(request));
    }
}
