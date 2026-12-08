package com.benzourry.leap.filter;

import com.benzourry.leap.model.Entry;
import com.benzourry.leap.model.Form;
import com.benzourry.leap.utility.SearchTextTokens;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.jpa.domain.Specification;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifies how the free-text search text is translated into LIKE predicates. The data document
 * itself is scanned by the database (no JSON_SEARCH, no field allowlist), so the only thing worth
 * asserting here is the shape of the generated predicates.
 */
class EntryFilterSearchTextTest {

    @SuppressWarnings("unchecked")
    private List<String> likePatterns(String searchText) {
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        CriteriaQuery<?> cq = mock(CriteriaQuery.class);
        Root<Entry> root = mock(Root.class);
        Path<Object> path = mock(Path.class);
        Join<Entry, Entry> prevJoin = mock(Join.class);
        Form form = mock(Form.class);

        when(form.isLive()).thenReturn(true);
        doReturn(path).when(root).get(anyString());
        doReturn(path).when(prevJoin).get(anyString());
        doReturn(path).when(path).get(anyString());
        doReturn(prevJoin).when(root).join("prevEntry", JoinType.LEFT);

        Specification<Entry> spec = EntryFilter.builder()
                .searchText(searchText)
                .form(form)
                .build()
                .filter();
        spec.toPredicate(root, cq, cb);

        ArgumentCaptor<String> patterns = ArgumentCaptor.forClass(String.class);
        verify(cb, atLeast(0)).like(any(), patterns.capture(), eq(SearchTextTokens.LIKE_ESCAPE));
        return patterns.getAllValues();
    }

    @Test
    void everyTokenIsMatchedAgainstCurrentAndPreviousData() {
        assertEquals(List.of("%invoice%", "%acme%", "%invoice%", "%acme%"),
                likePatterns("Invoice ACME"));
    }

    @Test
    void wildcardsInInputAreEscaped() {
        assertEquals(List.of("%50\\%%", "%50\\%%"), likePatterns("50%"));
        assertEquals(List.of("%a\\_b%", "%a\\_b%"), likePatterns("a_b"));
    }

    @Test
    void blankSearchTextAddsNoPredicate() {
        assertTrue(likePatterns("   ").isEmpty());
        assertTrue(likePatterns(null).isEmpty());
    }

    @Test
    void tokenCountIsCapped() {
        List<String> patterns = likePatterns("t1 t2 t3 t4 t5 t6 t7 t8");
        assertEquals(SearchTextTokens.MAX_TOKENS * 2, patterns.size());
    }
}
