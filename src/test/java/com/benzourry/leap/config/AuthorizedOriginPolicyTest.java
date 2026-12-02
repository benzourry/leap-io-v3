package com.benzourry.leap.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthorizedOriginPolicyTest {

    @Test
    void allowsOnlyOriginsFromAuthorizedRedirectUris() {
        AppProperties properties = new AppProperties();
        properties.getOauth2().getAuthorizedRedirectUris().add("https://designer.example/#/");
        AuthorizedOriginPolicy policy = new AuthorizedOriginPolicy(properties);

        assertTrue(policy.isAllowed("https://designer.example"));
        assertFalse(policy.isAllowed("https://attacker.example"));
    }

    @Test
    void permitsLocalDevelopmentOriginsWhenNoRedirectUrisAreConfigured() {
        AuthorizedOriginPolicy policy = new AuthorizedOriginPolicy(new AppProperties());

        assertTrue(policy.isAllowed("http://localhost:4200"));
        assertFalse(policy.isAllowed("https://designer.example"));
    }
}
