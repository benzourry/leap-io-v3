package com.benzourry.leap.security;

import com.benzourry.leap.model.App;
import com.benzourry.leap.utility.Helper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppEmailPolicyTest {

    private static App appWithX(String json) throws Exception {
        App app = new App();
        app.setX(Helper.MAPPER.readTree(json));
        return app;
    }

    @Test
    void allowsEveryoneWhenNoRestrictionIsConfigured() throws Exception {
        assertTrue(AppEmailPolicy.isAllowed(appWithX("{}"), "anyone@example.com"));
        assertTrue(AppEmailPolicy.isAllowed(appWithX("{\"allowedUserEmail\":\"  \"}"), "anyone@example.com"));
        assertTrue(AppEmailPolicy.isAllowed(appWithX("{\"allowedUserEmail\":null}"), "anyone@example.com"));
        assertTrue(AppEmailPolicy.isAllowed(new App(), null));
    }

    @Test
    void matchesDomainWildcard() throws Exception {
        App app = appWithX("{\"allowedUserEmail\":\"*@moh.gov.my\"}");

        assertTrue(AppEmailPolicy.isAllowed(app, "someone@moh.gov.my"));
        assertFalse(AppEmailPolicy.isAllowed(app, "someone@example.com"));
        assertFalse(AppEmailPolicy.isAllowed(app, "someone@moh.gov.my.example.com"));
    }

    @Test
    void ignoresSurroundingSpacesAndCase() throws Exception {
        App app = appWithX("{\"allowedUserEmail\":\" *@MOH.gov.my , boss@example.com \"}");

        assertTrue(AppEmailPolicy.isAllowed(app, "  someone@moh.gov.my "));
        assertTrue(AppEmailPolicy.isAllowed(app, "boss@example.com"));
        assertFalse(AppEmailPolicy.isAllowed(app, "other@example.com"));
    }

    @Test
    void deniesEmptyEmailWhenRestricted() throws Exception {
        App app = appWithX("{\"allowedUserEmail\":\"*@moh.gov.my\"}");

        assertFalse(AppEmailPolicy.isAllowed(app, null));
        assertFalse(AppEmailPolicy.isAllowed(app, "   "));
    }

    @Test
    void withoutRestrictionRemovesOnlyThatKeyAndKeepsTheSourceIntact() throws Exception {
        JsonNode source = Helper.MAPPER.readTree("{\"allowedUserEmail\":\"*@moh.gov.my\",\"welcomeText\":\"hi\"}");

        JsonNode stripped = AppEmailPolicy.withoutRestriction(source);

        assertFalse(stripped.has(AppEmailPolicy.KEY));
        assertEquals("hi", stripped.get("welcomeText").asText());
        assertTrue(source.has(AppEmailPolicy.KEY), "source node must not be mutated");
    }

    @Test
    void withoutRestrictionHandlesMissingData() throws Exception {
        JsonNode withoutKey = Helper.MAPPER.readTree("{\"welcomeText\":\"hi\"}");
        assertSame(withoutKey, AppEmailPolicy.withoutRestriction(withoutKey));

        JsonNode notObject = Helper.MAPPER.readTree("[]");
        assertSame(notObject, AppEmailPolicy.withoutRestriction(notObject));

        assertNull(AppEmailPolicy.withoutRestriction(null));
    }

    @Test
    void patternsIgnoresBlankValues() {
        ObjectNode node = Helper.MAPPER.createObjectNode();
        node.put(AppEmailPolicy.KEY, "  ");

        assertEquals("", AppEmailPolicy.patterns(node));
    }
}
