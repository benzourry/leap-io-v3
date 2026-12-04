package com.benzourry.leap.security;

import com.benzourry.leap.config.AppProperties;
import com.benzourry.leap.repository.RevokedAuthTokenRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.CannotCreateTransactionException;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TokenProviderTest {

    @Test
    void createsExpiringJwtTokens() {
        AppProperties properties = new AppProperties();
        properties.getAuth().setTokenSecret(Base64.getEncoder().encodeToString(
                "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)));
        properties.getAuth().setTokenExpirationMsec(60_000);
        TokenProvider tokenProvider = new TokenProvider(properties, mock(RevokedAuthTokenRepository.class));
        UserPrincipal principal = new UserPrincipal(12L, "user@example.com", "", -1L, null, Collections.emptyList());

        String token = tokenProvider.createToken(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        String payload = new String(
                Base64.getUrlDecoder().decode(token.split("\\.")[1]),
                StandardCharsets.UTF_8);

        assertTrue(payload.contains("\"exp\""));
        assertTrue(tokenProvider.validateToken(token));
    }

    @Test
    void databaseTransactionFailureDoesNotContinueTheFilterChain() throws Exception {
        AppProperties properties = new AppProperties();
        properties.getAuth().setTokenSecret(Base64.getEncoder().encodeToString(
                "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)));
        RevokedAuthTokenRepository repository = mock(RevokedAuthTokenRepository.class);
        when(repository.existsById(anyString())).thenThrow(new CannotCreateTransactionException("database unavailable"));
        TokenProvider provider = new TokenProvider(properties, repository);
        UserPrincipal principal = new UserPrincipal(12L, "user@example.com", "", -1L, null, Collections.emptyList());
        String token = provider.createToken(new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        TokenAuthenticationFilter filter = new TokenAuthenticationFilter(mock(CustomUserDetailsService.class));
        ReflectionTestUtils.setField(filter, "tokenProvider", provider);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(503, response.getStatus());
        assertNull(chain.getRequest());
    }
}
