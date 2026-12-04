package com.benzourry.leap.security;

import com.benzourry.leap.config.AppProperties;
import com.benzourry.leap.controller.AuthController;
import com.benzourry.leap.model.RevokedAuthToken;
import com.benzourry.leap.payload.AuthSessionRequest;
import com.benzourry.leap.repository.ApiKeyRepository;
import com.benzourry.leap.repository.AppRepository;
import com.benzourry.leap.repository.RevokedAuthTokenRepository;
import com.benzourry.leap.repository.UserRepository;
import com.benzourry.leap.service.MailService;
import com.benzourry.leap.service.NotificationService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.util.AbstractCollection;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringJUnitConfig(TokenRevocationIntegrationTest.Config.class)
class TokenRevocationIntegrationTest {
    private static final String SECRET = Base64.getEncoder().encodeToString(
            "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    @Autowired private TokenProvider tokens;
    @Autowired private RevokedAuthTokenRepository repository;

    @BeforeEach
    void clean() {
        repository.deleteAll();
    }

    @Test
    void revocationPersistsAcrossProvidersAndRejectsLegacySessionRestore() {
        String oldToken = Jwts.builder().setSubject("12")
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET)), Jwts.SIG.HS256).compact();
        String designerToken = newToken();
        String runtimeToken = newToken();
        assertNotEquals(designerToken, runtimeToken);

        tokens.revokeTokens(List.of(oldToken, runtimeToken));
        TokenProvider anotherNode = new TokenProvider(properties(), repository);
        assertFalse(anotherNode.validateToken(oldToken));
        assertFalse(anotherNode.validateToken(runtimeToken));
        assertTrue(anotherNode.validateToken(designerToken));

        AuthController controller = new AuthController(mock(AuthenticationManager.class), mock(UserRepository.class),
                mock(ApiKeyRepository.class), mock(PasswordEncoder.class), anotherNode, mock(AppRepository.class),
                mock(NotificationService.class), mock(MailService.class));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Client-Context", "runtime");
        request.setCookies(new Cookie("leap_runtime_auth", runtimeToken));
        assertEquals(HttpStatus.UNAUTHORIZED, controller.getSession(request, new MockHttpServletResponse()).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, controller.establishSession(
                new AuthSessionRequest(oldToken, null), request, new MockHttpServletResponse()).getStatusCode());
    }

    @Test
    void concurrentRevocationIsIdempotentAndCleanupKeepsLiveTokens() throws Exception {
        String token = newToken();
        var executor = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        try {
            var tasks = java.util.stream.IntStream.range(0, 4)
                    .mapToObj(index -> executor.submit(() -> {
                        start.await();
                        tokens.revokeTokens(List.of(token));
                        return null;
                    })).toList();
            start.countDown();
            for (Future<?> task : tasks) {
                task.get(10, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }
        assertEquals(1, repository.count());
        repository.revoke("expired", System.currentTimeMillis() - 1);
        tokens.deleteExpiredRevocations();
        assertFalse(repository.existsById("expired"));
        assertFalse(tokens.validateToken(token));
    }

    @Test
    void revocationRollsBackWhenProcessingFails() {
        String token = newToken();
        var failingTokens = new AbstractCollection<String>() {
            @Override public int size() { return 2; }
            @Override public Iterator<String> iterator() {
                return new Iterator<>() {
                    private int position;
                    @Override public boolean hasNext() { return position < 2; }
                    @Override public String next() {
                        if (position++ == 0) return token;
                        throw new IllegalStateException("simulated failure");
                    }
                };
            }
        };
        assertThrows(IllegalStateException.class, () -> tokens.revokeTokens(failingTokens));
        assertTrue(tokens.validateToken(token));
    }

    @Test
    void revokedTokensCannotAuthenticateThroughAnyCredentialPath() throws Exception {
        String token = newToken();
        CustomUserDetailsService users = mock(CustomUserDetailsService.class);
        when(users.loadUserById(12L)).thenReturn(User.withUsername("test").password("unused").authorities("USER").build());
        TokenAuthenticationFilter filter = new TokenAuthenticationFilter(users);
        ReflectionTestUtils.setField(filter, "tokenProvider", tokens);
        try {
            MockHttpServletRequest before = new MockHttpServletRequest();
            before.addHeader("Authorization", "Bearer " + token);
            filter.doFilter(before, new MockHttpServletResponse(), new MockFilterChain());
            assertNotNull(SecurityContextHolder.getContext().getAuthentication());
            SecurityContextHolder.clearContext();

            tokens.revokeTokens(List.of(token));
            for (int path = 0; path < 3; path++) {
                MockHttpServletRequest request = new MockHttpServletRequest();
                if (path == 0) request.addHeader("Authorization", "Bearer " + token);
                if (path == 1) request.setCookies(new Cookie("leap_auth", token));
                if (path == 2) request.setParameter("token", token);
                filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
                assertNull(SecurityContextHolder.getContext().getAuthentication());
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private String newToken() {
        UserPrincipal principal = new UserPrincipal(12L, "user@example.com", "", -1L, null, Collections.emptyList());
        return tokens.createToken(new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private static AppProperties properties() {
        AppProperties properties = new AppProperties();
        properties.getAuth().setTokenSecret(SECRET);
        properties.getAuth().setTokenExpirationMsec(60_000);
        return properties;
    }

    @Configuration
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackageClasses = RevokedAuthTokenRepository.class,
            excludeFilters = @org.springframework.context.annotation.ComponentScan.Filter(
                    type = org.springframework.context.annotation.FilterType.REGEX,
                    pattern = "com\\.benzourry\\.leap\\.repository\\.(?!RevokedAuthTokenRepository$).*"))
    static class Config {
        @Bean DataSource dataSource() {
            return new DriverManagerDataSource("jdbc:h2:mem:revocation;MODE=MariaDB;DB_CLOSE_DELAY=-1", "sa", "");
        }
        @Bean LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(dataSource);
            factory.setManagedTypes(PersistenceManagedTypes.of(RevokedAuthToken.class.getName()));
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create-drop"));
            return factory;
        }
        @Bean PlatformTransactionManager transactionManager(EntityManagerFactory factory) {
            return new JpaTransactionManager(factory);
        }
        @Bean TokenProvider tokenProvider(RevokedAuthTokenRepository repository) {
            return new TokenProvider(properties(), repository);
        }
    }
}
