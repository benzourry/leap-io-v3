package com.benzourry.leap.assistant;

import com.benzourry.leap.model.Entry;
import com.benzourry.leap.model.Form;
import com.benzourry.leap.model.Item;
import com.benzourry.leap.model.LookupEntry;
import com.benzourry.leap.model.Section;
import com.benzourry.leap.model.SectionItem;
import com.benzourry.leap.model.Tab;
import com.benzourry.leap.repository.EntryRepository;
import com.benzourry.leap.repository.FormRepository;
import com.benzourry.leap.service.CognaService;
import com.benzourry.leap.service.LookupService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
public class UserAssistantFormSchema {
    private static final Set<String> TYPES = Set.of("text", "number", "scale", "scaleTo5", "scaleTo10",
            "date", "checkbox", "color", "simpleOption");
    /** Lookup-backed choices: only usable when the browser can show the option objects back. */
    private static final Set<String> CHOICE_TYPES = Set.of("select", "radio");
    private static final Set<String> BLOCKED_FACETS = Set.of("none", "hidden", "view", "disabled");
    private static final int MAX_OPTIONS = 50;
    private final FormRepository forms;
    private final EntryRepository entries;
    private final CognaService cogna;
    private final LookupService lookups;
    private final ObjectMapper mapper;

    public UserAssistantFormSchema(FormRepository forms, EntryRepository entries, CognaService cogna,
            LookupService lookups, ObjectMapper mapper) {
        this.forms = forms;
        this.entries = entries;
        this.cogna = cogna;
        this.lookups = lookups;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public boolean isEntryOwner(long formId, Long entryId, String email) {
        if (entryId == null || entryId <= 0 || email == null || email.isBlank()) return false;
        return entries.findById(entryId)
                .filter(entry -> Objects.equals(entry.getFormId(), formId) && Objects.equals(entry.getEmail(), email))
                .isPresent();
    }

    @Transactional(readOnly = true)
    public boolean isEntryApprover(long formId, Long entryId, String email) {
        if (entryId == null || entryId <= 0 || email == null || email.isBlank()) return false;
        return entries.findById(entryId)
                .filter(entry -> Objects.equals(entry.getFormId(), formId) && entry.getApprover() != null
                        && entry.getApprover().values().stream().filter(Objects::nonNull)
                        .flatMap(value -> Arrays.stream(value.split(",")))
                        .anyMatch(value -> value.trim().equals(email)))
                .isPresent();
    }

    @Transactional(readOnly = true)
    public Entry findFormEntry(long formId, Long entryId) {
        if (entryId == null || entryId <= 0) return null;
        return entries.findById(entryId)
                .filter(entry -> Objects.equals(entry.getFormId(), formId))
                .orElse(null);
    }

    /** A dataset entry the current user owns and may still change through the assistant. */
    @Transactional(readOnly = true)
    public Entry findEditableEntry(long formId, Long entryId, String email) {
        Entry entry = findFormEntry(formId, entryId);
        if (entry == null || email == null || !Objects.equals(entry.getEmail(), email)) return null;
        return Entry.STATUS_DRAFTED.equals(entry.getCurrentStatus()) || entry.isCurrentEdit() ? entry : null;
    }

    /** A dataset entry the current user owns or approves. */
    @Transactional(readOnly = true)
    public Entry findChangeableEntry(long formId, Long entryId, String email) {
        Entry entry = findFormEntry(formId, entryId);
        if (entry == null || email == null || email.isBlank()) return null;
        if (isEntryOwner(formId, entryId, email) || isEntryApprover(formId, entryId, email)) return entry;
        return null;
    }

    @Transactional(readOnly = true)
    public ObjectNode schema(long formId, String action, Long entryId, String email) {
        return schema(formId, action, entryId, email, false);
    }

    /**
     * @param allowFormScripts true when filling a standalone form. Its initialization script has
     *                         already run in the browser and computed fields are recalculated by
     *                         the client after the values are applied, and fields with a post
     *                         script are filled too since the client runs that script. Direct
     *                         dataset writes pass false because no client script runs before the
     *                         entry is stored.
     */
    @Transactional(readOnly = true)
    public ObjectNode schema(long formId, String action, Long entryId, String email, boolean allowFormScripts) {
        Form form = forms.findById(formId).orElseThrow(() -> denied("Form cannot be verified."));
        if (!"add".equals(action) && !"edit".equals(action)) {
            throw denied("Only add and edit forms can be filled.");
        }
        if ("add".equals(action) && (entryId != null || form.isInactive() || form.isSingle())) {
            throw denied("This form cannot be filled as a new entry.");
        }
        if ("edit".equals(action) && entryId != null) {
            if (!form.isCanEdit()) throw denied("This entry cannot be edited.");
            Entry entry = entries.findById(entryId).orElseThrow(() -> denied("Entry cannot be verified."));
            if (!Objects.equals(entry.getFormId(), formId) || !Objects.equals(entry.getEmail(), email)
                    || (!Entry.STATUS_DRAFTED.equals(entry.getCurrentStatus()) && !entry.isCurrentEdit())) {
                throw denied("Entry editing access cannot be verified.");
            }
        }
        if (!allowFormScripts
                && (hasText(form.getF()) || form.getItems().values().stream().anyMatch(item -> hasText(item.getF())))) {
            throw denied("Forms with initialization or computed-field scripts cannot be filled automatically.");
        }
        try {
            JsonNode formatter = mapper.readTree(cogna.getFormatter(formId, true).get("schema"));
            if (!(formatter instanceof ObjectNode source) || !source.path("properties").isObject()) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Form formatter is invalid.");
            }
            ObjectNode filtered = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
            ObjectNode properties = filtered.putObject("properties");
            Map<Long, List<String[]>> optionCache = new HashMap<>();
            for (Section section : form.getSections()) {
                if (section.getItems() == null || !sectionAllowed(section, form, action, email)) continue;
                ObjectNode target = properties;
                JsonNode sourceProperties = source.path("properties");
                if ("list".equals(section.getType())) {
                    if (!safeCode(section.getCode())) continue;
                    JsonNode list = sourceProperties.get(section.getCode());
                    if (list == null || !list.path("items").path("properties").isObject()) continue;
                    ObjectNode listSchema = mapper.createObjectNode().put("type", "array")
                            .put("maxItems", section.getMaxChild() != null && section.getMaxChild() > 0
                                    ? Math.min(section.getMaxChild(), 100) : 100);
                    ObjectNode row = listSchema.putObject("items");
                    row.put("type", "object").put("additionalProperties", false);
                    target = row.putObject("properties");
                    sourceProperties = list.path("items").path("properties");
                    for (SectionItem sectionItem : section.getItems()) {
                        addField(form, sectionItem, section, action, sourceProperties, target, allowFormScripts, optionCache);
                    }
                    if (!target.isEmpty()) properties.set(section.getCode(), listSchema);
                } else if ("section".equals(section.getType())) {
                    for (SectionItem sectionItem : section.getItems()) {
                        addField(form, sectionItem, section, action, sourceProperties, target, allowFormScripts, optionCache);
                    }
                }
            }
            if (properties.isEmpty()) {
                throw denied("No fields can be verified for automatic filling. Hidden, read-only, conditional, unsupported fields and sections with custom styles are excluded.");
            }
            return filtered;
        } catch (JsonProcessingException error) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Form formatter is invalid.", error);
        }
    }

    private void addField(Form form, SectionItem sectionItem, Section section, String action,
            JsonNode source, ObjectNode target, boolean allowFormScripts, Map<Long, List<String[]>> optionCache) {
        String code = sectionItem.getCode();
        Item item = form.getItems().get(code);
        if (item == null || !safeCode(code) || item.getType() == null || item.isHidden() || item.isReadOnly()
                || hasText(item.getPre()) || (!allowFormScripts && hasText(item.getPost())) || hasText(item.getF())
                || (item.getSize() != null && item.getSize().contains("d-none"))
                || blocked(item.getX(), action) || blocked(section.getX(), action)) return;
        if (allowFormScripts && CHOICE_TYPES.contains(item.getType())) {
            addChoiceField(item, code, target, optionCache);
            return;
        }
        if (!TYPES.contains(item.getType())) return;
        JsonNode definition = source.get(code);
        if (definition != null && definition.isObject()) target.set(code, definition.deepCopy());
    }

    /**
     * A lookup-backed select or radio is filled with the option object the browser expects
     * ({@code {code, name}}), so the model gets the real codes instead of inventing labels.
     */
    private void addChoiceField(Item item, String code, ObjectNode target, Map<Long, List<String[]>> optionCache) {
        List<String[]> options = options(item.getDataSource(), optionCache);
        if (options.isEmpty()) return;
        boolean multiple = item.getSubType() != null && item.getSubType().contains("multiple");

        ArrayNode codes = mapper.createArrayNode();
        List<String> listing = new ArrayList<>();
        for (String[] option : options) {
            codes.add(option[0]);
            listing.add(option[0] + " = " + option[1]);
        }

        ObjectNode choice = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        choice.put("description", "One option: code from the enum and its name exactly as listed.");
        ObjectNode choiceProperties = choice.putObject("properties");
        choiceProperties.putObject("code").put("type", "string").set("enum", codes);
        choiceProperties.putObject("name").put("type", "string");
        choice.putArray("required").add("code").add("name");

        String description = "Option " + (multiple ? "codes, choose one or more. " : "code, choose one. ")
                + String.join("; ", listing);
        ObjectNode definition = mapper.createObjectNode();
        if (multiple) {
            definition.put("type", "array").put("description", description);
            definition.set("items", choice);
        } else {
            definition.setAll(choice);
            definition.put("description", description);
        }
        target.set(code, definition);
    }

    /** Lookup options as {@code [code, name]} pairs, cached per lookup because a form often repeats one. */
    private List<String[]> options(Long lookupId, Map<Long, List<String[]>> optionCache) {
        if (lookupId == null || lookupId <= 0) return List.of();
        return optionCache.computeIfAbsent(lookupId, id -> {
            try {
                Map<String, Object> page = lookups._findAllEntry(id, null, Map.of(), true, PageRequest.of(0, MAX_OPTIONS));
                List<String[]> options = new ArrayList<>();
                if (page.get("content") instanceof List<?> content) {
                    for (Object value : content) {
                        if (!(value instanceof LookupEntry option) || !hasText(option.getCode())) continue;
                        options.add(new String[]{option.getCode(),
                                hasText(option.getName()) ? option.getName() : option.getCode()});
                    }
                }
                return options;
            } catch (Exception error) {
                return List.of();
            }
        });
    }

    private boolean sectionAllowed(Section section, Form form, String action, String email) {
        if (section.isHidden() || hasText(section.getPre()) || hasText(section.getStyle())
                || (section.getSize() != null && section.getSize().contains("d-none"))
                || blocked(section.getX(), action)) return false;
        if (hasText(section.getEnabledFor())) {
            boolean allowed = false;
            for (String value : section.getEnabledFor().split("[,;\\s]+")) {
                if (value.equals(email)) allowed = true;
            }
            if (!allowed) return false;
        }
        if ("simple".equals(form.getNav())) return true;
        Long parent = section.getParent();
        if (Objects.equals(parent, -1L) || Objects.equals(parent, -999L)) return true;
        if (parent == null) return false;
        Tab tab = form.getTabs().stream().filter(candidate -> Objects.equals(candidate.getId(), parent))
                .findFirst().orElse(null);
        return tab != null && !hasText(tab.getPre()) && !blocked(tab.getX(), action)
                && (tab.getX() == null || !hasText(tab.getX().path("enableCond").asText(null)));
    }

    private boolean blocked(JsonNode x, String action) {
        if (x == null) return false;
        JsonNode facet = x.path("facet").path(action);
        return !facet.isMissingNode() && !facet.isNull()
                && (!facet.isTextual() || BLOCKED_FACETS.contains(facet.asText()));
    }

    private boolean safeCode(String code) {
        return code != null && code.matches("[A-Za-z_][A-Za-z0-9_]*")
                && !Set.of("__proto__", "prototype", "constructor").contains(code);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private ResponseStatusException denied(String message) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, message);
    }
}
