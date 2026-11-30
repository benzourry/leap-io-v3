package com.benzourry.leap.utility;

import com.benzourry.leap.model.Entry;
import com.benzourry.leap.model.Form;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

public final class PrivacyConsent {
    private PrivacyConsent() {}

    public static void capture(Form form, Entry entry, String email) {
        JsonNode input = entry.getPrivacyConsent();
        if (input == null || input.isNull()) return;

        JsonNode appSettings = form.getApp().getX();
        JsonNode settings = appSettings == null ? null : appSettings.path("leapPrivacyV1");
        if (entry.getId() != null || settings == null || !settings.path("enabled").asBoolean()
                || !settings.path("formIds").isArray() || !selected(settings.path("formIds"), form.getId())) {
            throw invalid("Privacy consent is not configured for this new entry");
        }
        String version = settings.path("version").asText("");
        if (version.isBlank() || !version.equals(input.path("version").asText())) {
            throw invalid("Privacy settings changed; reload the form before saving");
        }
        JsonNode purposes = settings.path("purposes");
        JsonNode choices = input.path("choices");
        String language = input.path("language").asText("");
        if (!purposes.isArray() || purposes.isEmpty() || !choices.isObject()
                || !("en".equals(language) || "ms".equals(language))
                || settings.path("noticeEn").asText("").isBlank()
                || settings.path("noticeMs").asText("").isBlank()
                || settings.path("contact").asText("").isBlank()
                || entry.getData() == null || !entry.getData().isObject() || entry.getData().has("$privacyConsent")) {
            throw invalid("Invalid privacy consent");
        }

        ObjectNode data = (ObjectNode) entry.getData().deepCopy();
        ObjectNode receipt = data.putObject("$privacyConsent");
        receipt.put("format", "leap-consent-v1");
        receipt.put("version", version);
        receipt.put("language", language);
        receipt.put("recordedAt", Instant.now().toString());
        receipt.put("formId", form.getId());
        if (email != null) receipt.put("recordedBy", email);
        receipt.put("noticeEn", settings.path("noticeEn").asText(""));
        receipt.put("noticeMs", settings.path("noticeMs").asText(""));
        receipt.put("contact", settings.path("contact").asText(""));
        ArrayNode recordedPurposes = receipt.putArray("purposes");
        Set<String> ids = new HashSet<>();
        for (JsonNode purpose : purposes) {
            String id = purpose.path("id").asText("");
            JsonNode choice = choices.get(id);
            if (id.isBlank() || !ids.add(id) || choice == null || !choice.isBoolean()
                    || purpose.path("en").asText("").isBlank() || purpose.path("ms").asText("").isBlank()) {
                throw invalid("Invalid privacy consent purpose");
            }
            ObjectNode recorded = recordedPurposes.addObject();
            recorded.put("id", id);
            recorded.put("en", purpose.path("en").asText());
            recorded.put("ms", purpose.path("ms").asText());
            recorded.put("granted", choice.booleanValue());
        }
        if (choices.size() != ids.size()) throw invalid("Invalid privacy consent choices");
        entry.setData(data);
    }

    public static void preserve(Entry entry, Entry previous) {
        JsonNode previousData = previous.getData();
        if (previousData == null || !"leap-consent-v1".equals(previousData.path("$privacyConsent").path("format").asText())) {
            return;
        }
        if (entry.getData() == null || !entry.getData().isObject()) {
            throw invalid("Entry data must be an object to retain privacy consent");
        }
        ObjectNode data = (ObjectNode) entry.getData().deepCopy();
        data.set("$privacyConsent", previousData.path("$privacyConsent").deepCopy());
        entry.setData(data);
    }

    private static boolean selected(JsonNode formIds, Long formId) {
        for (JsonNode id : formIds) {
            if (id.isIntegralNumber() && id.asLong() == formId) return true;
        }
        return false;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
