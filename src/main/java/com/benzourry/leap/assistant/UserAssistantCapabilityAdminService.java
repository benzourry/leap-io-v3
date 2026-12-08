package com.benzourry.leap.assistant;

import com.benzourry.leap.model.UserAssistantCapability;
import com.benzourry.leap.repository.UserAssistantCapabilityRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Platform administration of the capability catalog. Edits are ordinary rows, so a capability can
 * be added, relabelled, reordered, disabled or removed without a code change.
 */
@Service
public class UserAssistantCapabilityAdminService {

    /** A catalog row as the admin UI sees it. {@code builtin} marks rows seeded from code. */
    public record Entry(String key, String group, String label, String kind,
                        List<String> resourceTypes, List<String> requires,
                        List<UserAssistantCapabilityCatalog.Route> routes,
                        int sortOrder, boolean enabled, boolean builtin) {
    }

    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z][A-Za-z0-9]{1,63}");
    private static final Pattern RESOURCE_PATTERN = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,31}");
    /**
     * A route template is only the path inside the application, so it always starts with
     * {@code /}: the runtime prefix is added by the client, which is the only side that knows
     * whether it is the designer preview or the published runtime.
     */
    private static final Pattern ROUTE_PATTERN = Pattern.compile("^/[A-Za-z0-9\\-_{}/.?&=#%+:,]*$");
    private static final List<String> ROUTE_PLACEHOLDERS = List.of("{appId}", "{id}", "{entryId}");
    private static final int MAX_RESOURCE_TYPES = 12;
    private static final int MAX_REQUIRES = 20;
    private static final int MAX_ROUTES = 12;
    private static final int MAX_ROUTE_LENGTH = 500;
    private static final int MAX_ROUTE_LABEL = 120;

    private final UserAssistantCapabilityRepository repository;
    private final UserAssistantCapabilityCatalog catalog;
    private final ObjectMapper mapper;

    public UserAssistantCapabilityAdminService(UserAssistantCapabilityRepository repository,
                                              UserAssistantCapabilityCatalog catalog, ObjectMapper mapper) {
        this.repository = repository;
        this.catalog = catalog;
        this.mapper = mapper;
    }

    public List<Entry> list() {
        Set<String> builtins = catalog.builtinKeys();
        return catalog.definitions().stream()
                .map(definition -> new Entry(definition.key(), definition.group(), definition.label(),
                        definition.kind(), definition.resourceTypes(), definition.requires(),
                        definition.routes(), definition.sort(), definition.enabled(),
                        builtins.contains(definition.key())))
                .toList();
    }

    @Transactional
    public Entry save(Entry request) {
        if (request == null) {
            throw badRequest("A capability definition is required.");
        }
        String key = request.key() == null ? "" : request.key().trim();
        if (!KEY_PATTERN.matcher(key).matches()) {
            throw badRequest("The key must start with a letter and contain only letters and digits.");
        }
        String group = trimmed(request.group());
        if (group.isEmpty() || group.length() > 64) {
            throw badRequest("Enter a group of at most 64 characters.");
        }
        String label = trimmed(request.label());
        if (label.isEmpty() || label.length() > 200) {
            throw badRequest("Enter a label of at most 200 characters.");
        }
        String kind = trimmed(request.kind()).toUpperCase(java.util.Locale.ROOT);
        if (!UserAssistantCapabilityCatalog.KINDS.contains(kind)) {
            throw badRequest("Choose a kind from " + String.join(", ", UserAssistantCapabilityCatalog.KINDS) + ".");
        }
        List<String> resourceTypes = strings(request.resourceTypes(), MAX_RESOURCE_TYPES, "resource type");
        for (String type : resourceTypes) {
            if (!RESOURCE_PATTERN.matcher(type).matches()) {
                throw badRequest("Invalid resource type: " + type + ".");
            }
        }
        List<String> requires = strings(request.requires(), MAX_REQUIRES, "required capability");
        Set<String> known = catalog.keys();
        for (String requirement : requires) {
            if (requirement.equals(key)) {
                throw badRequest("A capability cannot require itself.");
            }
            if (!known.contains(requirement)) {
                throw badRequest("Unknown required capability: " + requirement + ".");
            }
        }
        List<UserAssistantCapabilityCatalog.Route> routes = routes(request.routes(), resourceTypes);

        UserAssistantCapability existing = repository.findById(key).orElse(null);
        boolean builtin = catalog.builtinKeys().contains(key);
        if (builtin && existing != null) {
            String currentKind = existing.getKind() == null
                    ? UserAssistantCapabilityCatalog.KIND_EXECUTE : existing.getKind();
            if (!currentKind.equalsIgnoreCase(kind)) {
                throw badRequest("The kind of a built-in capability cannot be changed.");
            }
        }

        boolean enabled = request.enabled();
        if (enabled && UserAssistantCapabilityCatalog.KIND_READ.equals(kind)) {
            for (String type : resourceTypes) {
                String clash = catalog.definitions().stream()
                        .filter(d -> d.enabled() && !d.key().equals(key))
                        .filter(d -> UserAssistantCapabilityCatalog.KIND_READ.equals(d.kind()))
                        .filter(d -> d.resourceTypes().contains(type))
                        .map(d -> d.key())
                        .findFirst()
                        .orElse(null);
                if (clash != null) {
                    throw badRequest("The resource type '" + type + "' already has the read capability "
                            + clash + ". Only one enabled read capability may guard a resource type.");
                }
            }
        }

        UserAssistantCapability entity = existing == null ? new UserAssistantCapability() : existing;
        entity.setCapKey(key);
        entity.setGroupLabel(group);
        entity.setLabel(label);
        entity.setKind(kind);
        entity.setSortOrder(request.sortOrder() > 0 ? request.sortOrder() : nextSortOrder());
        entity.setResourceTypes(mapper.valueToTree(resourceTypes));
        entity.setRequires(mapper.valueToTree(requires));
        entity.setRoutes(routes.isEmpty() ? null : mapper.valueToTree(routes));
        entity.setEnabled(enabled);
        repository.save(entity);
        return new Entry(key, group, label, kind, resourceTypes, requires, routes,
                entity.getSortOrder(), enabled, builtin);
    }

    @Transactional
    public void delete(String key) {
        if (key == null || key.isBlank()) {
            throw badRequest("A capability key is required.");
        }
        if (catalog.builtinKeys().contains(key)) {
            throw conflict("Built-in capabilities cannot be deleted. Disable it instead.");
        }
        if (!repository.existsById(key)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Capability not found: " + key);
        }
        String dependent = catalog.definitions().stream()
                .filter(d -> !d.key().equals(key) && d.requires().contains(key))
                .map(UserAssistantCapabilityCatalog.Definition::key)
                .findFirst()
                .orElse(null);
        if (dependent != null) {
            throw conflict("The capability " + dependent + " still requires this one.");
        }
        repository.deleteById(key);
    }

    private int nextSortOrder() {
        return catalog.definitions().stream().mapToInt(UserAssistantCapabilityCatalog.Definition::sort)
                .max().orElse(0) + 10;
    }

    private List<String> strings(List<String> values, int max, String label) {
        if (values == null) {
            return List.of();
        }
        List<String> normalized = new ArrayList<>();
        for (String value : values) {
            String trimmed = trimmed(value);
            if (trimmed.isEmpty()) {
                continue;
            }
            if (!normalized.contains(trimmed)) {
                normalized.add(trimmed);
            }
        }
        if (normalized.size() > max) {
            throw badRequest("At most " + max + " " + label + "s are allowed.");
        }
        return List.copyOf(normalized);
    }

    private String trimmed(String value) {
        return value == null ? "" : value.trim();
    }

    /**
     * Validates the declared navigation routes. Templates stay inside the run application and may
     * only use the supported placeholders, which keeps an admin edit from turning the assistant
     * into an open redirect.
     */
    private List<UserAssistantCapabilityCatalog.Route> routes(
            List<UserAssistantCapabilityCatalog.Route> values, List<String> resourceTypes) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        List<UserAssistantCapabilityCatalog.Route> normalized = new ArrayList<>();
        for (UserAssistantCapabilityCatalog.Route route : values) {
            if (route == null) continue;
            String type = trimmed(route.resourceType());
            String template = trimmed(UserAssistantCapabilityCatalog.relativeTemplate(route.template()));
            if (type.isEmpty() && template.isEmpty()) continue;
            String label = trimmed(route.label());
            if (!UserAssistantCapabilityCatalog.RECORD_TYPE.equals(type) && !resourceTypes.contains(type)) {
                throw badRequest("Add '" + type + "' to the resource types before declaring a route for it.");
            }
            if (template.isEmpty() || template.length() > MAX_ROUTE_LENGTH
                    || template.contains("..") || !ROUTE_PATTERN.matcher(template).matches()) {
                throw badRequest("Route templates are relative to the application and start with /,"
                        + " for example /form/{id}/view. The runtime prefix is added automatically.");
            }
            String remainder = template;
            for (String placeholder : ROUTE_PLACEHOLDERS) {
                remainder = remainder.replace(placeholder, "");
            }
            if (remainder.indexOf('{') >= 0 || remainder.indexOf('}') >= 0) {
                throw badRequest("Route templates support only the placeholders "
                        + String.join(", ", ROUTE_PLACEHOLDERS) + ".");
            }
            if (label.length() > MAX_ROUTE_LABEL) {
                throw badRequest("Route labels must be at most " + MAX_ROUTE_LABEL + " characters.");
            }
            normalized.add(new UserAssistantCapabilityCatalog.Route(type,
                    label.isEmpty() ? type : label, template));
        }
        if (normalized.size() > MAX_ROUTES) {
            throw badRequest("At most " + MAX_ROUTES + " routes are allowed.");
        }
        return List.copyOf(normalized);
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
