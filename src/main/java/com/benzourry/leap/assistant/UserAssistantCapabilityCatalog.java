package com.benzourry.leap.assistant;

import com.benzourry.leap.model.UserAssistantCapability;
import com.benzourry.leap.repository.UserAssistantCapabilityRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Single source of truth for user-assistant capabilities. Definitions are read from the
 * {@code USER_ASSISTANT_CAPABILITY} table and fall back to the built-in list when the table is
 * unavailable, so a new capability can be added as a row instead of a code change.
 */
@Component
public class UserAssistantCapabilityCatalog {

    private static final Logger logger = LoggerFactory.getLogger(UserAssistantCapabilityCatalog.class);

    /** Kind used by capabilities the runtime handles with bespoke code. */
    public static final String KIND_READ = "READ";
    public static final String KIND_NAVIGATE = "NAVIGATE";
    public static final String KIND_SUGGEST = "SUGGEST";
    public static final String KIND_EXTRACT = "EXTRACT";
    public static final String KIND_MUTATE = "MUTATE";
    public static final String KIND_EXECUTE = "EXECUTE";

    /** Kinds the runtime understands. Metadata only; the behaviour still lives in code. */
    public static final Set<String> KINDS = Set.of(
            KIND_READ, KIND_NAVIGATE, KIND_SUGGEST, KIND_EXTRACT, KIND_MUTATE, KIND_EXECUTE);

    private static final List<String> ALL_TYPES =
            List.of("form", "dataset", "dashboard", "screen", "lookup", "start");

    public record Definition(String key, String group, String label, String kind,
                             List<String> resourceTypes, List<String> requires,
                             int sort, boolean enabled, List<Route> routes) {
    }

    /** Catalog entry exposed to the client. */
    public record Capability(String key, String group, String label, String kind,
                             List<String> resourceTypes, List<String> requires, List<Route> routes) {
    }

    /**
     * One navigable destination declared as data. {@code resourceType} selects which resource
     * instances receive the destination; {@code template} is a path inside the running
     * application, expanded with {@code {id}} and {@code {entryId}}, for example
     * {@code /form/{id}/add}. The runtime prefix of the app (empty once published,
     * {@code /run/{appId}} in the designer preview) is added by the client.
     */
    public record Route(String resourceType, String label, String template) {
    }

    /** A destination a NAVIGATE capability offers for one resource type. */
    public record NavTarget(String capability, String resourceType, String label, String template) {
    }

    /** Resource type used for destinations that point at a single dataset record. */
    public static final String RECORD_TYPE = "record";

    /**
     * Prefixes written by earlier versions of this catalogue, when a template still carried the
     * runtime prefix itself. Kept only so stored rows keep working: templates are now relative.
     */
    private static final List<String> LEGACY_PREFIXES = List.of("$baseUrl$", "/run/{appId}");

    /** A legacy prefix saved with the app id already substituted, for example {@code /run/3}. */
    private static final Pattern LEGACY_APP_PREFIX = Pattern.compile("^/run/(?:\\{appId\\}|\\d+)(?=/|$)");

    private static final List<Route> VIEW_ROUTES = List.of(
            new Route("form", "Open form", "/form/{id}/view"),
            new Route("dataset", "Open dataset", "/dataset/{id}"),
            new Route("dashboard", "Open dashboard", "/dashboard/{id}"),
            new Route("screen", "Open screen", "/screen/{id}"),
            new Route("lookup", "Open lookup", "/lookup/{id}"),
            new Route("start", "Open start page", "/start"),
            new Route(RECORD_TYPE, "Open record", "/form/{id}/view?entryId={entryId}"));

    private static final List<Definition> BUILTIN = List.of(
            new Definition("resourceSearch", "Navigation", "Search allowed resources and records",
                    KIND_NAVIGATE, ALL_TYPES, List.of(), 10, true, List.of()),
            new Definition("resourceNavigate", "Navigation", "Navigate to resources and records",
                    KIND_NAVIGATE, ALL_TYPES, List.of("resourceSearch"), 20, true, VIEW_ROUTES),
            new Definition("resourceCreate", "Navigation", "Create a new entry",
                    KIND_NAVIGATE, List.of("form"), List.of("resourceNavigate"), 25, true,
                    List.of(new Route("form", "Create a new entry", "/form/{id}/add"))),
            new Definition("workflowSuggest", "Workflows", "Suggest next steps for completing a task",
                    KIND_SUGGEST, ALL_TYPES, List.of(), 30, true, List.of()),
            new Definition("formFill", "Forms", "Fill forms",
                    KIND_EXTRACT, List.of("form"), List.of(), 40, true, List.of()),
            new Definition("formSave", "Forms", "Save forms",
                    KIND_EXECUTE, List.of("form"), List.of("formFill"), 50, true, List.of()),
            new Definition("formSubmit", "Forms", "Submit forms",
                    KIND_EXECUTE, List.of("form"), List.of("formFill"), 60, true, List.of()),
            new Definition("formSummarize", "Forms", "Summarize forms",
                    KIND_READ, List.of("form"), List.of(), 70, true, List.of()),
            new Definition("datasetList", "Datasets", "List and summarize datasets",
                    KIND_READ, List.of("dataset"), List.of(), 80, true, List.of()),
            new Definition("datasetAdd", "Datasets", "Add dataset entries",
                    KIND_EXTRACT, List.of("dataset"), List.of(), 90, true, List.of()),
            new Definition("datasetImport", "Datasets", "Import dataset entries",
                    KIND_EXTRACT, List.of("dataset"), List.of(), 100, true, List.of()),
            new Definition("datasetEdit", "Datasets", "Edit dataset entries",
                    KIND_MUTATE, List.of("dataset"), List.of(), 110, true, List.of()),
            new Definition("datasetRemove", "Datasets", "Remove dataset entries",
                    KIND_MUTATE, List.of("dataset"), List.of(), 120, true, List.of()),
            new Definition("dashboardSummarize", "Dashboards", "Summarize dashboards",
                    KIND_READ, List.of("dashboard"), List.of(), 130, true, List.of()),
            new Definition("screenRead", "Custom screens", "Read custom screens",
                    KIND_READ, List.of("screen"), List.of(), 140, true, List.of()),
            new Definition("startRead", "Start page", "Read start tiles",
                    KIND_READ, List.of("start"), List.of(), 150, true, List.of()),
            new Definition("lookupSave", "Lookups", "Save lookup entries",
                    KIND_EXTRACT, List.of("lookup"), List.of(), 160, true, List.of()),
            new Definition("lookupImport", "Lookups", "Import lookup entries",
                    KIND_EXTRACT, List.of("lookup"), List.of(), 170, true, List.of()),
            new Definition("lookupEdit", "Lookups", "Edit lookup entries",
                    KIND_MUTATE, List.of("lookup"), List.of(), 180, true, List.of()),
            new Definition("lookupRemove", "Lookups", "Remove lookup entries",
                    KIND_MUTATE, List.of("lookup"), List.of(), 190, true, List.of())
    );

    private final UserAssistantCapabilityRepository repository;
    private final ObjectMapper mapper;

    public UserAssistantCapabilityCatalog(UserAssistantCapabilityRepository repository, ObjectMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    /** Every known definition, including disabled ones, so stored configs stay readable. */
    public List<Definition> definitions() {
        try {
            List<UserAssistantCapability> rows = repository.findAllByOrderBySortOrderAsc();
            if (!rows.isEmpty()) {
                return rows.stream().map(this::definition).toList();
            }
        } catch (RuntimeException ex) {
            logger.warn("Falling back to built-in user assistant capabilities: {}", ex.getMessage());
        }
        return BUILTIN;
    }

    /** Enabled definitions exposed to the config UI. */
    public List<Capability> list() {
        return definitions().stream()
                .filter(Definition::enabled)
                .map(d -> new Capability(d.key(), d.group(), d.label(), d.kind(), d.resourceTypes(),
                        d.requires(), d.routes()))
                .toList();
    }

    public Set<String> keys() {
        Set<String> keys = new LinkedHashSet<>();
        definitions().forEach(d -> keys.add(d.key()));
        return keys;
    }

    /** Resource types referenced by any capability, plus the fixed start-page scope. */
    public Set<String> resourceKeys() {
        Set<String> types = new LinkedHashSet<>();
        types.add("start");
        definitions().forEach(d -> types.addAll(d.resourceTypes()));
        return types;
    }

    public boolean isEnabled(String key) {
        return definitions().stream().anyMatch(d -> d.key().equals(key) && d.enabled());
    }

    public boolean isKnown(String key) {
        return definitions().stream().anyMatch(d -> d.key().equals(key));
    }

    /** Keys seeded from code, which the admin UI may edit but never delete. */
    public Set<String> builtinKeys() {
        Set<String> keys = new LinkedHashSet<>();
        BUILTIN.forEach(d -> keys.add(d.key()));
        return keys;
    }

    /** Capability guarding reading of the given resource type, if the catalog defines one. */
    public Optional<String> readCapability(String resourceType) {
        return definitions().stream()
                .filter(Definition::enabled)
                .filter(d -> KIND_READ.equals(d.kind()))
                .filter(d -> d.resourceTypes().contains(resourceType))
                .map(Definition::key)
                .findFirst();
    }

    /** Resource type to the capabilities that act on it, used to drive the assistant UI. */
    public Map<String, List<String>> resourceCapabilities() {
        Map<String, List<String>> grouped = new LinkedHashMap<>();
        definitions().stream().filter(Definition::enabled).forEach(d -> d.resourceTypes().forEach(type -> {
            List<String> keys = grouped.computeIfAbsent(type, key -> new ArrayList<>());
            if (!keys.contains(d.key())) {
                keys.add(d.key());
            }
        }));
        return grouped;
    }

    /**
     * Replaces the resource and record placeholders with the concrete ids. The result is a path
     * inside the application, so the client prefixes it with the runtime of the application.
     */
    public String expandRoute(String template, long appId, long id, Long entryId) {
        String expanded = template
                .replace("{appId}", Long.toString(appId))
                .replace("{id}", Long.toString(id));
        if (entryId != null) {
            expanded = expanded.replace("{entryId}", Long.toString(entryId));
        }
        return expanded;
    }

    /**
     * Strips runtime prefixes written by an earlier version, so stored rows keep working now that
     * a template is only the path inside the application. Repeated prefixes are removed until the
     * value is stable: {@code $baseUrl$/run/{appId}/lookup/{id}} becomes {@code /lookup/{id}}.
     */
    public static String relativeTemplate(String template) {
        if (template == null) {
            return null;
        }
        String value = template.trim();
        boolean stripped = true;
        while (stripped) {
            stripped = false;
            for (String prefix : LEGACY_PREFIXES) {
                if (value.startsWith(prefix)) {
                    value = value.substring(prefix.length()).trim();
                    stripped = true;
                }
            }
            String withoutApp = LEGACY_APP_PREFIX.matcher(value).replaceFirst("");
            if (!withoutApp.equals(value)) {
                value = withoutApp;
                stripped = true;
            }
        }
        return value;
    }

    /**
     * Destinations declared by enabled NAVIGATE capabilities, grouped by resource type. Each route
     * is one candidate the model may choose, so a new destination is a row instead of code.
     */
    public Map<String, List<NavTarget>> navigationRoutes() {
        Map<String, List<NavTarget>> grouped = new LinkedHashMap<>();
        for (Definition definition : definitions()) {
            if (!definition.enabled() || !KIND_NAVIGATE.equals(definition.kind())) continue;
            for (Route route : definition.routes()) {
                if (route.resourceType() == null || route.resourceType().isBlank()
                        || route.template() == null || route.template().isBlank()) {
                    continue;
                }
                grouped.computeIfAbsent(route.resourceType(), key -> new ArrayList<>())
                        .add(new NavTarget(definition.key(), route.resourceType(),
                                route.label(), route.template()));
            }
        }
        return grouped;
    }

    /** Inserts built-in definitions that are not present yet; existing rows are never overwritten. */
    public void seed() {
        List<UserAssistantCapability> missing = BUILTIN.stream()
                .filter(d -> !repository.existsByCapKey(d.key()))
                .map(this::entity)
                .toList();
        if (!missing.isEmpty()) {
            repository.saveAll(missing);
            logger.info("Seeded {} user assistant capabilities", missing.size());
        }
        repairRoutes();
    }

    /**
     * Backfills routes for rows seeded before a built-in declared them, and rewrites templates that
     * still carry a runtime prefix ({@code $baseUrl$}, {@code /run/{appId}}) now that a template is
     * only the path inside the application.
     */
    private void repairRoutes() {
        List<UserAssistantCapability> patched = new ArrayList<>();
        for (UserAssistantCapability row : repository.findAll()) {
            List<Route> normalized = routes(row.getRoutes());
            if (normalized.isEmpty()) {
                Definition builtin = BUILTIN.stream()
                        .filter(d -> d.key().equals(row.getCapKey())).findFirst().orElse(null);
                if (builtin == null || builtin.routes().isEmpty()) continue;
                row.setRoutes(mapper.valueToTree(builtin.routes()));
                patched.add(row);
                continue;
            }
            if (!mapper.valueToTree(normalized).equals(row.getRoutes())) {
                row.setRoutes(mapper.valueToTree(normalized));
                patched.add(row);
            }
        }
        if (!patched.isEmpty()) {
            repository.saveAll(patched);
            logger.info("Repaired routes for {} user assistant capabilities", patched.size());
        }
    }

    private UserAssistantCapability entity(Definition definition) {
        UserAssistantCapability entity = new UserAssistantCapability();
        entity.setCapKey(definition.key());
        entity.setGroupLabel(definition.group());
        entity.setLabel(definition.label());
        entity.setKind(definition.kind());
        entity.setSortOrder(definition.sort());
        entity.setResourceTypes(mapper.valueToTree(definition.resourceTypes()));
        entity.setRequires(mapper.valueToTree(definition.requires()));
        entity.setRoutes(definition.routes().isEmpty() ? null : mapper.valueToTree(definition.routes()));
        entity.setEnabled(definition.enabled());
        return entity;
    }

    private Definition definition(UserAssistantCapability entity) {
        return new Definition(
                entity.getCapKey(),
                entity.getGroupLabel(),
                entity.getLabel(),
                entity.getKind() == null ? KIND_EXECUTE : entity.getKind(),
                strings(entity.getResourceTypes()),
                strings(entity.getRequires()),
                entity.getSortOrder() == null ? 0 : entity.getSortOrder(),
                entity.getEnabled() == null || entity.getEnabled(),
                routes(entity.getRoutes()));
    }

    private List<String> strings(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        node.forEach(item -> {
            if (item.isTextual() && !item.asText().isBlank()) {
                values.add(item.asText());
            }
        });
        return values;
    }

    private List<Route> routes(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (node.isTextual()) {
            // Some databases store the JSON column as an escaped string; tolerate that.
            try {
                node = mapper.readTree(node.asText());
            } catch (JsonProcessingException ex) {
                return List.of();
            }
        }
        if (!node.isArray()) {
            return List.of();
        }
        List<Route> values = new ArrayList<>();
        for (JsonNode item : node) {
            if (!item.isObject()) continue;
            String type = item.path("resourceType").asText("").trim();
            String label = item.path("label").asText("").trim();
            String template = relativeTemplate(item.path("template").asText("").trim());
            if (type.isEmpty() || template == null || template.isEmpty()) continue;
            values.add(new Route(type, label.isEmpty() ? type : label, template));
        }
        return List.copyOf(values);
    }
}
