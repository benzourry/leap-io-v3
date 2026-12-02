package com.benzourry.leap.security;

import com.benzourry.leap.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenProviderTest {

    @Test
    void createsExpiringJwtTokens() {
        AppProperties properties = new AppProperties();
        properties.getAuth().setTokenSecret(Base64.getEncoder().encodeToString(
                "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)));
        properties.getAuth().setTokenExpirationMsec(60_000);
        TokenProvider tokenProvider = new TokenProvider(properties);
        UserPrincipal principal = new UserPrincipal(12L, "user@example.com", "", -1L, null, Collections.emptyList());

        String token = tokenProvider.createToken(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        String payload = new String(
                Base64.getUrlDecoder().decode(token.split("\\.")[1]),
                StandardCharsets.UTF_8);

        assertTrue(payload.contains("\"exp\""));
        assertTrue(tokenProvider.validateToken(token));
    }
}
