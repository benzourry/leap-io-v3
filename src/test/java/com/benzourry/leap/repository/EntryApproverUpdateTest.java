package com.benzourry.leap.repository;

import com.benzourry.leap.model.App;
import com.benzourry.leap.model.Entry;
import com.benzourry.leap.model.Form;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.hibernate.HibernateException;
import org.hibernate.Session;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression test for "Immutable collection was modified" on /entry/update-approver-alltier.
 * <p>
 * {@link EntryRepository#findByFormId(Long, Boolean)} is a read-only query (HINT_READONLY), so the
 * {@code approver} collection of the entities it returns cannot be modified. Bulk approver updates must
 * therefore re-load the entries as writable entities, see
 * {@link EntryRepository#findAllByIdInWithPrev(List)}.
 */
@DataJpaTest(properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:entry-approver;MODE=MySQL;DB_CLOSE_DELAY=-1"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
@ContextConfiguration(classes = EntryApproverUpdateTest.JpaTestConfig.class)
class EntryApproverUpdateTest {

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = Entry.class)
    @EnableJpaRepositories(basePackageClasses = EntryRepository.class)
    static class JpaTestConfig {}

    @Autowired private EntityManager entityManager;
    @Autowired private AppRepository appRepository;
    @Autowired private FormRepository formRepository;
    @Autowired private EntryRepository entryRepository;

    @Test
    void mutatingApproverOnReadOnlyEntryFails() throws Exception {
        Entry entry = createEntry();
        entityManager.clear();

        try (Stream<Entry> stream = entryRepository.findByFormId(entry.getForm().getId(), true)) {
            Entry readOnly = stream.findFirst().orElseThrow();
            assertTrue(entityManager.unwrap(Session.class).isReadOnly(readOnly));

            assertThrows(HibernateException.class, () -> {
                readOnly.getApprover().put(2L, "approver-two@example.com");
                entityManager.flush();
            });
        }
    }

    @Test
    void entriesReloadedForBulkUpdateAreWritable() throws Exception {
        Entry entry = createEntry();
        Long formId = entry.getForm().getId();
        entityManager.clear();

        List<Long> ids = entryRepository.findIdsByFormId(formId, true, PageRequest.of(0, 100));
        assertEquals(List.of(entry.getId()), ids);

        Entry writable = entryRepository.findAllByIdInWithPrev(ids).get(0);
        assertFalse(entityManager.unwrap(Session.class).isReadOnly(writable));

        writable.getApprover().put(2L, "approver-two@example.com");
        entryRepository.saveAllAndFlush(List.of(writable));
        entityManager.clear();

        Map<Long, String> approver = entryRepository.findById(entry.getId()).orElseThrow().getApprover();
        assertEquals("approver-one@example.com", approver.get(1L));
        assertEquals("approver-two@example.com", approver.get(2L));
    }

    private Entry createEntry() throws Exception {
        App app = new App();
        appRepository.save(app);

        Form form = new Form();
        form.setApp(app);
        formRepository.save(form);

        Entry entry = new Entry();
        entry.setForm(form);
        entry.setEmail("first@example.com");
        entry.setLive(true);
        entry.setData(new ObjectMapper().createObjectNode());
        entry.setApprover(new HashMap<>(Map.of(1L, "approver-one@example.com")));
        return entryRepository.saveAndFlush(entry);
    }
}
