package com.benzourry.leap.utility;

import com.benzourry.leap.model.App;
import com.benzourry.leap.model.Entry;
import com.benzourry.leap.model.Form;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class PrivacyConsentTest {
    private final ObjectMapper mapper = new ObjectMapper();

    private Form form() throws Exception {
        App app = new App();
        app.setX(mapper.readTree("""
                {"leapPrivacyV1":{"enabled":true,"version":"v1","formIds":[12],
                "noticeEn":"Notice","noticeMs":"Notis","contact":"privacy@example.invalid",
                "purposes":[{"id":"events","en":"Events","ms":"Acara"}]}}
                """));
        Form form = new Form();
        form.setId(12L);
        form.setApp(app);
        return form;
    }

    @Test
    void recordsVersionedChoicesWithServerTimestampInTheSavedEntry() throws Exception {
        Entry entry = new Entry(mapper.readTree("{\"name\":\"Example\"}"));
        entry.setPrivacyConsent(mapper.readTree("{\"version\":\"v1\",\"language\":\"ms\",\"choices\":{\"events\":true}}"));
        PrivacyConsent.capture(form(), entry, "user@example.invalid");

        JsonNode receipt = entry.getData().path("$privacyConsent");
        assertEquals("v1", receipt.path("version").asText());
        assertEquals("ms", receipt.path("language").asText());
        assertEquals("Notice", receipt.path("noticeEn").asText());
        assertTrue(receipt.path("purposes").get(0).path("granted").asBoolean());
        assertFalse(receipt.path("recordedAt").asText().isBlank());
        assertEquals("Example", entry.getData().path("name").asText());
    }

    @Test
    void rejectsStaleOrIncompleteChoicesWithoutModifyingEntry() throws Exception {
        Entry entry = new Entry(mapper.readTree("{\"name\":\"Example\"}"));
        entry.setPrivacyConsent(mapper.readTree("{\"version\":\"old\",\"language\":\"en\",\"choices\":{\"events\":true}}"));
        assertThrows(ResponseStatusException.class, () -> PrivacyConsent.capture(form(), entry, "user"));
        entry.setPrivacyConsent(mapper.readTree("{\"version\":\"v1\",\"language\":\"en\",\"choices\":{}}"));
        assertThrows(ResponseStatusException.class, () -> PrivacyConsent.capture(form(), entry, "user"));
        assertFalse(entry.getData().has("$privacyConsent"));
    }

    @Test
    void rejectsConsentForUnselectedFormsAndReservedDataCollisions() throws Exception {
        Form form = form();
        form.setId(13L);
        Entry entry = new Entry(mapper.readTree("{\"name\":\"Example\"}"));
        entry.setPrivacyConsent(mapper.readTree("{\"version\":\"v1\",\"language\":\"en\",\"choices\":{\"events\":true}}"));
        assertThrows(ResponseStatusException.class, () -> PrivacyConsent.capture(form, entry, "user"));
        entry.setData(mapper.readTree("{\"$privacyConsent\":\"existing\"}"));
        assertThrows(ResponseStatusException.class, () -> PrivacyConsent.capture(form(), entry, "user"));
        assertEquals("existing", entry.getData().path("$privacyConsent").asText());
    }

    @Test
    void leavesLegacyEntriesUntouched() throws Exception {
        Entry entry = new Entry(mapper.readTree("{\"name\":\"Example\"}"));
        PrivacyConsent.capture(form(), entry, "user");
        assertFalse(entry.getData().has("$privacyConsent"));
    }

    @Test
    void preservesRecordedConsentWhenTheEntryIsEdited() throws Exception {
        Entry previous = new Entry(mapper.readTree("{\"$privacyConsent\":{\"format\":\"leap-consent-v1\",\"version\":\"v1\"}}"));
        Entry update = new Entry(mapper.readTree("{\"name\":\"Changed\",\"$privacyConsent\":{\"version\":\"forged\"}}"));
        PrivacyConsent.preserve(update, previous);
        assertEquals("v1", update.getData().path("$privacyConsent").path("version").asText());
        assertEquals("Changed", update.getData().path("name").asText());
    }

    @Test
    void acceptsConsentFromJsonWithoutReturningTheInputProperty() throws Exception {
        Entry entry = mapper.readValue("""
                {"data":{"name":"Example"},"privacyConsent":{"version":"v1","language":"en","choices":{"events":false}}}
                """, Entry.class);
        PrivacyConsent.capture(form(), entry, "user");
        assertFalse(entry.getData().path("$privacyConsent").path("purposes").get(0).path("granted").asBoolean());
        assertFalse(mapper.valueToTree(entry).has("privacyConsent"));
    }
}
