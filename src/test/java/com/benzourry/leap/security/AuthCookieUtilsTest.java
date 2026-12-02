package com.benzourry.leap.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
