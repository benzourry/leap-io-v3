package com.benzourry.leap.controller;

import com.benzourry.leap.payload.AuthResponse;
import com.benzourry.leap.payload.AuthSessionRequest;
import com.benzourry.leap.repository.ApiKeyRepository;
import com.benzourry.leap.repository.AppRepository;
import com.benzourry.leap.repository.UserRepository;
import com.benzourry.leap.security.TokenProvider;
import com.benzourry.leap.service.MailService;
import com.benzourry.leap.service.NotificationService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthSessionIsolationTest {
    @Test
    void sessionsRestoreOnlyTheirOwnCredential() {
        TokenProvider tokens = mock(TokenProvider.class);
        when(tokens.validateToken("creator.jwt.token")).thenReturn(true);
        when(tokens.validateToken("runtime.jwt.token")).thenReturn(true);
        when(tokens.getTokenExpirationMsec()).thenReturn(3600000L);
        AuthController controller = new AuthController(mock(AuthenticationManager.class), mock(UserRepository.class),
                mock(ApiKeyRepository.class), mock(PasswordEncoder.class), tokens, mock(AppRepository.class),
                mock(NotificationService.class), mock(MailService.class));

        MockHttpServletRequest designer = request("designer");
        MockHttpServletResponse designerResponse = new MockHttpServletResponse();
        controller.establishSession(new AuthSessionRequest("creator.jwt.token", null), designer, designerResponse);
        assertTrue(designerResponse.getHeader("Set-Cookie").contains("leap_designer_auth=creator.jwt.token"));

        MockHttpServletRequest runtime = request("runtime");
        MockHttpServletResponse runtimeResponse = new MockHttpServletResponse();
        controller.establishSession(new AuthSessionRequest("runtime.jwt.token", null), runtime, runtimeResponse);
        assertTrue(runtimeResponse.getHeader("Set-Cookie").contains("leap_runtime_auth=runtime.jwt.token"));

        Cookie[] cookies = { new Cookie("leap_designer_auth", "creator.jwt.token"),
                new Cookie("leap_runtime_auth", "runtime.jwt.token") };
        designer.setCookies(cookies);
        runtime.setCookies(cookies);
        assertEquals("creator.jwt.token", ((AuthResponse) controller.getSession(designer, new MockHttpServletResponse()).getBody()).getAccessToken());
        assertEquals("runtime.jwt.token", ((AuthResponse) controller.getSession(runtime, new MockHttpServletResponse()).getBody()).getAccessToken());

        runtime.setCookies(new Cookie("leap_designer_auth", "creator.jwt.token"));
        ResponseEntity<?> missingRuntime = controller.getSession(runtime, new MockHttpServletResponse());
        assertEquals(HttpStatus.UNAUTHORIZED, missingRuntime.getStatusCode());
    }

    private MockHttpServletRequest request(String context) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Client-Context", context);
        return request;
    }
}
