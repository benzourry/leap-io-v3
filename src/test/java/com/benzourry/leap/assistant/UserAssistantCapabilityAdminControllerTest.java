package com.benzourry.leap.assistant;

import com.benzourry.leap.model.UserAssistantCapability;
import com.benzourry.leap.repository.UserAssistantCapabilityRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserAssistantCapabilityAdminControllerTest {

    private final UserAssistantCapabilityRepository repository = mock(UserAssistantCapabilityRepository.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final UserAssistantCapabilityCatalog catalog = new UserAssistantCapabilityCatalog(repository, mapper);
    private final UserAssistantCapabilityAdminService service =
            new UserAssistantCapabilityAdminService(repository, catalog, mapper);

    private UserAssistantCapabilityAdminService.Entry entry(String key, String kind, List<String> resourceTypes) {
        return entry(key, kind, resourceTypes, List.of());
    }

    private UserAssistantCapabilityAdminService.Entry entry(String key, String kind, List<String> resourceTypes,
                                                           List<UserAssistantCapabilityCatalog.Route> routes) {
        return new UserAssistantCapabilityAdminService.Entry(key, "Datasets", "Export dataset entries", kind,
                resourceTypes, List.of(), routes, 0, true, false);
    }

    @Test
    void listsBuiltInCapabilitiesWithABuiltinFlag() {
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of());
        var entries = service.list();
        assertEquals(20, entries.size());
        assertTrue(entries.stream().allMatch(UserAssistantCapabilityAdminService.Entry::builtin));
        assertEquals("resourceSearch", entries.get(0).key());
        assertEquals(10, entries.get(0).sortOrder());
    }

    @Test
    void savesANewCapabilityAndReportsItAsCustom() {
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of());
        when(repository.findById("datasetExport")).thenReturn(Optional.empty());
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var saved = service.save(entry("datasetExport", "MUTATE", List.of("dataset")));

        assertFalse(saved.builtin());
        assertEquals("datasetExport", saved.key());
        assertEquals("MUTATE", saved.kind());
        assertTrue(saved.sortOrder() > 190);
        verify(repository).save(any(UserAssistantCapability.class));
    }

    @Test
    void rejectsAnUnknownKind() {
        assertThrows(ResponseStatusException.class,
                () -> service.save(entry("datasetExport", "COMPUTE", List.of("dataset"))));
        verify(repository, never()).save(any());
    }

    @Test
    void rejectsAnInvalidKey() {
        assertThrows(ResponseStatusException.class,
                () -> service.save(entry("3 dataset!", "READ", List.of("dataset"))));
    }

    @Test
    void rejectsARequirementOnAnUnknownCapability() {
        var request = new UserAssistantCapabilityAdminService.Entry("datasetExport", "Datasets", "Export", "READ",
                List.of("dataset"), List.of("missingCapability"), List.of(), 0, true, false);
        assertThrows(ResponseStatusException.class, () -> service.save(request));
    }

    @Test
    void rejectsASecondEnabledReadCapabilityForTheSameResourceType() {
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of());
        assertThrows(ResponseStatusException.class,
                () -> service.save(entry("datasetExport", "READ", List.of("dataset"))));
    }

    @Test
    void allowsASecondReadCapabilityWhileItStaysDisabled() {
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of());
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var request = new UserAssistantCapabilityAdminService.Entry("datasetExport", "Datasets", "Export", "READ",
                List.of("dataset"), List.of(), List.of(), 25, false, false);
        assertFalse(service.save(request).enabled());
    }

    @Test
    void refusesToChangeTheKindOfABuiltInCapability() {
        var existing = new UserAssistantCapability();
        existing.setCapKey("datasetList");
        existing.setKind("READ");
        when(repository.findById("datasetList")).thenReturn(Optional.of(existing));
        assertThrows(ResponseStatusException.class,
                () -> service.save(entry("datasetList", "MUTATE", List.of("dataset"))));
        verify(repository, never()).save(any());
    }

    @Test
    void relabelsABuiltInCapability() {
        var existing = new UserAssistantCapability();
        existing.setCapKey("datasetList");
        existing.setKind("READ");
        when(repository.findById("datasetList")).thenReturn(Optional.of(existing));
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of());
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var saved = service.save(new UserAssistantCapabilityAdminService.Entry(
                "datasetList", "Datasets", "Browse datasets", "READ", List.of("dataset"), List.of(), List.of(),
                80, true, true));

        assertEquals("Browse datasets", saved.label());
        assertTrue(saved.builtin());
    }

    @Test
    void refusesToDeleteABuiltInCapability() {
        var error = assertThrows(ResponseStatusException.class, () -> service.delete("datasetList"));
        assertEquals(409, error.getStatusCode().value());
        verify(repository, never()).deleteById(any());
    }

    @Test
    void deletesACustomCapability() {
        when(repository.existsById("datasetExport")).thenReturn(true);
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of());
        service.delete("datasetExport");
        verify(repository).deleteById("datasetExport");
    }

    @Test
    void refusesToDeleteACapabilityAnotherOneRequires() {
        when(repository.existsById("datasetExport")).thenReturn(true);
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of(
                row("datasetImport", "EXTRACT", List.of("dataset"), List.of("datasetExport"))));
        var error = assertThrows(ResponseStatusException.class, () -> service.delete("datasetExport"));
        assertEquals(409, error.getStatusCode().value());
        verify(repository, never()).deleteById(any());
    }

    @Test
    void exposesASavedCapabilityToTheDesignerCatalogAndRuntime() {
        when(repository.findById("datasetExport")).thenReturn(Optional.empty());
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of());

        service.save(new UserAssistantCapabilityAdminService.Entry("datasetExport", "Datasets",
                "Export dataset entries", "MUTATE", List.of("dataset"), List.of(), List.of(), 200, true, false));

        when(repository.findAllByOrderBySortOrderAsc())
                .thenReturn(List.of(row("datasetExport", "MUTATE", List.of("dataset"), List.of())));

        assertTrue(catalog.list().stream().anyMatch(capability -> capability.key().equals("datasetExport")));
        assertTrue(catalog.resourceCapabilities().get("dataset").contains("datasetExport"));
        assertTrue(catalog.isEnabled("datasetExport"));
    }

    @Test
    void savesNavigationRoutesAsPathsInsideTheApplication() {
        when(repository.findById("datasetCreate")).thenReturn(Optional.empty());
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of());

        var saved = service.save(entry("datasetCreate", "NAVIGATE", List.of("dataset"),
                List.of(new UserAssistantCapabilityCatalog.Route("dataset",
                        "Create a new entry", " /dataset/{id}/add "))));

        assertEquals(1, saved.routes().size());
        assertEquals("/dataset/{id}/add", saved.routes().get(0).template());
        assertEquals("Create a new entry", saved.routes().get(0).label());
    }

    @Test
    void stripsARuntimePrefixWrittenByAnEarlierVersion() {
        when(repository.findById("datasetCreate")).thenReturn(Optional.empty());
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of());

        var saved = service.save(entry("datasetCreate", "NAVIGATE", List.of("dataset"),
                List.of(new UserAssistantCapabilityCatalog.Route("dataset",
                        "Create a new entry", "/run/{appId}/dataset/{id}/add"))));

        assertEquals("/dataset/{id}/add", saved.routes().get(0).template());
    }

    @Test
    void stripsEveryRuntimePrefixWrittenByAnEarlierVersion() {
        when(repository.findById("datasetCreate")).thenReturn(Optional.empty());
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of());

        var saved = service.save(entry("datasetCreate", "NAVIGATE", List.of("dataset"),
                List.of(new UserAssistantCapabilityCatalog.Route("dataset", "Create a new entry",
                        "$baseUrl$/run/{appId}/dataset/{id}/add"))));

        assertEquals("/dataset/{id}/add", saved.routes().get(0).template());
        assertEquals("/dataset/{id}/add",
                UserAssistantCapabilityCatalog.relativeTemplate("/run/3/dataset/{id}/add"));
    }

    @Test
    void rejectsARouteTemplateThatLeavesTheApplication() {
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of());
        assertThrows(ResponseStatusException.class, () -> service.save(entry("datasetCreate", "NAVIGATE",
                List.of("dataset"),
                List.of(new UserAssistantCapabilityCatalog.Route("dataset", "Open dataset",
                        "https://example.com/run/{appId}/dataset/{id}")))));
        verify(repository, never()).save(any());
    }

    @Test
    void rejectsARouteForAResourceTypeTheCapabilityDoesNotDeclare() {
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of());
        assertThrows(ResponseStatusException.class, () -> service.save(entry("datasetCreate", "NAVIGATE",
                List.of("dataset"),
                List.of(new UserAssistantCapabilityCatalog.Route("form", "Open form",
                        "/form/{id}/view")))));
    }

    @Test
    void rejectsAnUnsupportedRoutePlaceholder() {
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of());
        assertThrows(ResponseStatusException.class, () -> service.save(entry("datasetCreate", "NAVIGATE",
                List.of("dataset"),
                List.of(new UserAssistantCapabilityCatalog.Route("dataset", "Open dataset",
                        "/dataset/{datasetId}")))));
    }

    @Test
    void shipsTheCreateEntryDestinationUsedWhenTheAssistantAddsData() {
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of());

        var create = catalog.navigationRoutes().get("form").stream()
                .filter(target -> target.template().endsWith("/{id}/add"))
                .findFirst().orElseThrow();
        assertEquals("resourceCreate", create.capability());
        assertEquals("/form/{id}/add", create.template());
        assertEquals("/form/42/add", catalog.expandRoute(create.template(), 7, 42, null));

        var record = catalog.navigationRoutes().get(UserAssistantCapabilityCatalog.RECORD_TYPE).get(0);
        assertEquals("/form/42/view?entryId=9", catalog.expandRoute(record.template(), 7, 42, 9L));
    }

    private UserAssistantCapability row(String key, String kind, List<String> types, List<String> requires) {
        var entity = new UserAssistantCapability();
        entity.setCapKey(key);
        entity.setGroupLabel("Datasets");
        entity.setLabel(key);
        entity.setKind(kind);
        entity.setSortOrder(5);
        entity.setResourceTypes(mapper.valueToTree(types));
        entity.setRequires(mapper.valueToTree(requires));
        entity.setEnabled(true);
        return entity;
    }
}
