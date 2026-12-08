package com.benzourry.leap.utility;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchTextTokensTest {

    @Test
    void blankTextProducesNoTokens() {
        assertTrue(SearchTextTokens.tokenize(null).isEmpty());
        assertTrue(SearchTextTokens.tokenize("").isEmpty());
        assertTrue(SearchTextTokens.tokenize("   \t\n ").isEmpty());
    }

    @Test
    void splitsOnWhitespaceAndLowercases() {
        assertEquals(List.of("invoice", "acme", "2024"),
                SearchTextTokens.tokenize("  Invoice   ACME\t2024 "));
    }

    @Test
    void deduplicatesAndCapsTokens() {
        assertEquals(List.of("a", "b"), SearchTextTokens.tokenize("a b A B"));

        List<String> capped = SearchTextTokens.tokenize("t1 t2 t3 t4 t5 t6 t7 t8 t9");
        assertEquals(SearchTextTokens.MAX_TOKENS, capped.size());
        assertEquals(List.of("t1", "t2", "t3", "t4", "t5", "t6"), capped);
    }

    @Test
    void truncatesOverlongText() {
        String text = "x".repeat(SearchTextTokens.MAX_TEXT_LENGTH + 50);
        List<String> tokens = SearchTextTokens.tokenize(text);
        assertEquals(List.of("x".repeat(SearchTextTokens.MAX_TEXT_LENGTH)), tokens);
    }

    @Test
    void escapesWildcardsSoTheyMatchLiterally() {
        assertEquals("%invoice%", SearchTextTokens.toLikePattern("invoice"));
        assertEquals("%50\\%%", SearchTextTokens.toLikePattern("50%"));
        assertEquals("%a\\_b%", SearchTextTokens.toLikePattern("a_b"));
        assertEquals("%c:\\\\tmp%", SearchTextTokens.toLikePattern("c:\\tmp"));
    }
}
