package com.benzourry.leap.security;

import com.benzourry.leap.config.AppProperties;
import com.benzourry.leap.repository.RevokedAuthTokenRepository;
import io.jsonwebtoken.*;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.Date;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class TokenProvider {

    private static final long DEFAULT_TOKEN_EXPIRATION_MSEC = 24 * 60 * 60 * 1000L;
    private static final Logger logger = LoggerFactory.getLogger(TokenProvider.class);
    private final AppProperties appProperties;
    private final RevokedAuthTokenRepository revokedTokens;
    static String SECRET;
    static SecretKey SECRET_KEY;


    public TokenProvider(AppProperties appProperties, RevokedAuthTokenRepository revokedTokens) {
        this.appProperties = appProperties;
        this.revokedTokens = revokedTokens;

        SECRET = appProperties.getAuth().getTokenSecret();

        byte[] keyBytes = Decoders.BASE64.decode(SECRET);

        SECRET_KEY = Keys.hmacShaKeyFor(keyBytes);
    }

    public String createToken(Authentication authentication) {
        UserPrincipal userPrincipal = (UserPrincipal) authentication.getPrincipal();

        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + getTokenExpirationMsec());

        return Jwts.builder()
                .setSubject(Long.toString(userPrincipal.getId()))
                .setId(UUID.randomUUID().toString())
                .setIssuedAt(now)
                .setExpiration(expiryDate)
                .signWith(SECRET_KEY, Jwts.SIG.HS256)
                .compact();
    }

    public long getTokenExpirationMsec() {
        long configuredExpiration = appProperties.getAuth().getTokenExpirationMsec();
        return configuredExpiration > 0 ? configuredExpiration : DEFAULT_TOKEN_EXPIRATION_MSEC;
    }

    public Long getUserIdFromToken(String token) {

        Claims claims = Jwts.parser()
                .verifyWith(SECRET_KEY)
                .build()
                .parseSignedClaims(token)
                .getPayload();

        return Long.parseLong(claims.getSubject());
    }

    public boolean validateToken(String authToken) {
        try {
            Jwts.parser()
                    .verifyWith(SECRET_KEY)
                    .build()
                    .parseSignedClaims(authToken);
        } catch (JwtException | IllegalArgumentException ex) {
            logger.warn("Invalid or expired JWT: {}", ex.getClass().getSimpleName());
            return false;
        }
        return !revokedTokens.existsById(hash(authToken));
    }

    @Transactional
    public void revokeTokens(Collection<String> tokens) {
        for (String token : tokens) {
            Claims claims;
            try {
                claims = Jwts.parser().verifyWith(SECRET_KEY).build()
                        .parseSignedClaims(token).getPayload();
            } catch (JwtException | IllegalArgumentException ex) {
                logger.debug("Ignoring invalid or expired token during logout");
                continue;
            }
            Date expiration = claims.getExpiration();
            revokedTokens.revoke(hash(token), expiration == null ? Long.MAX_VALUE : expiration.getTime());
        }
    }

    @Scheduled(fixedDelay = 3_600_000)
    public void deleteExpiredRevocations() {
        revokedTokens.deleteExpired(System.currentTimeMillis());
    }

    private String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }
}
