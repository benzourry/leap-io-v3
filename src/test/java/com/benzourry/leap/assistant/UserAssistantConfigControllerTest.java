package com.benzourry.leap.assistant;

import com.benzourry.leap.controller.AppController;
import com.benzourry.leap.model.App;
import com.benzourry.leap.model.UserAssistantConfig;
import com.benzourry.leap.repository.UserAssistantCapabilityRepository;
import com.benzourry.leap.repository.UserAssistantConfigRepository;
import com.benzourry.leap.security.UserPrincipal;
import com.benzourry.leap.service.AppService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserAssistantConfigControllerTest {
    private final UserAssistantConfigRepository repository = mock(UserAssistantConfigRepository.class);
    private final AppService appService = mock(AppService.class);
    private final AppController appController = mock(AppController.class);
    private final UserPrincipal principal = mock(UserPrincipal.class);
    private final App app = new App();
    private final AssistantCredentialCipher cipher = new AssistantCredentialCipher("dGVzdC1zZWNyZXQ=");
    private final ObjectMapper mapper = new ObjectMapper();
    private final UserAssistantCapabilityCatalog catalog = new UserAssistantCapabilityCatalog(
            mock(UserAssistantCapabilityRepository.class), new ObjectMapper());
    private final UserAssistantConfigController controller = new UserAssistantConfigController(
            repository, appService, appController, cipher, new AssistantModelFactory(),
            mock(AssistantModelListService.class), catalog, mapper);

    private UserAssistantConfigController.Settings settings(String url) {
        return new UserAssistantConfigController.Settings(true, "Assistant", "Hello", "", url, "model",
                Map.ofEntries(Map.entry("formFill", true), Map.entry("formSave", false),
                        Map.entry("formSubmit", false), Map.entry("formSummarize", false),
                        Map.entry("datasetList", false), Map.entry("datasetAdd", false),
                        Map.entry("datasetImport", false), Map.entry("dashboardSummarize", false),
                        Map.entry("screenRead", false), Map.entry("lookupSave", false),
                        Map.entry("lookupImport", false), Map.entry("lookupEdit", false),
                        Map.entry("lookupRemove", false)),
                Map.of("form", List.of(10L), "dataset", List.of(), "dashboard", List.of(),
                        "screen", List.of(), "lookup", List.of()));
    }

    private void allow() {
        when(appService.findById(1L)).thenReturn(app);
        when(appController.allowAccess(principal, app)).thenReturn(true);
    }

    @Test
    void encryptsKeyAndReturnsOnlyConfiguredStatus() {
        allow();
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var result = controller.save(1L, principal,
                new UserAssistantConfigController.SaveRequest(settings("https://example.com/v1"), "secret-key"));
        var captor = org.mockito.ArgumentCaptor.forClass(UserAssistantConfig.class);
        verify(repository).save(captor.capture());
        assertEquals("secret-key", cipher.decrypt(captor.getValue().getEncryptedApiKey()));
        assertFalse(captor.getValue().getConfig().toString().contains("secret-key"));
        assertFalse(result.toString().contains("secret-key"));
        assertTrue(result.apiKeyConfigured());
    }

    @Test
    void preventsOtherDesignersFromReadingOrSavingSettings() {
        when(appService.findById(1L)).thenReturn(app);
        assertThrows(ResponseStatusException.class, () -> controller.get(1L, principal));
        assertThrows(ResponseStatusException.class, () -> controller.save(1L, principal,
                new UserAssistantConfigController.SaveRequest(settings("https://example.com/v1"), "key")));
        verifyNoInteractions(repository);
    }

    @Test
    void requiresANewKeyForAChangedProvider() {
        allow();
        var config = new UserAssistantConfig();
        config.setConfig(mapper.valueToTree(settings("https://example.com/v1")));
        config.setEncryptedApiKey(cipher.encrypt("saved-key"));
        when(repository.findById(1L)).thenReturn(Optional.of(config));
        assertThrows(ResponseStatusException.class, () -> controller.save(1L, principal,
                new UserAssistantConfigController.SaveRequest(settings("https://different.example/v1"), "")));
        verify(repository, never()).save(any());
    }

    @Test
    void rejectsEnabledAssistantWithoutKey() {
        allow();
        assertThrows(ResponseStatusException.class, () -> controller.save(1L, principal,
                new UserAssistantConfigController.SaveRequest(settings("https://example.com/v1"), "")));
        verify(repository, never()).save(any());
    }

    @Test
    void rejectsCredentialFieldsInProfileConfiguration() {
        allow();
        var original = settings("https://example.com/v1");
        var withCredential = new UserAssistantConfigController.Settings(original.enabled(), original.name(),
                original.greeting(), original.instructions(), original.apiBaseUrl(), original.model(),
                original.capabilities(), original.resources(), List.of("name", "access_token"));
        assertThrows(ResponseStatusException.class, () -> controller.save(1L, principal,
                new UserAssistantConfigController.SaveRequest(withCredential, "key")));
        verify(repository, never()).save(any());
    }

    @Test
    void acceptsDotSeparatedProfileFieldsButNotIndexesOrNestedCredentials() {
        assertTrue(UserAssistantConfigController.isAllowedProfileField("name"));
        assertTrue(UserAssistantConfigController.isAllowedProfileField("staff.department"));
        assertTrue(UserAssistantConfigController.isAllowedProfileField("realm_access.roles"));
        assertFalse(UserAssistantConfigController.isAllowedProfileField("roles.0"));
        assertFalse(UserAssistantConfigController.isAllowedProfileField("realm_access.password"));
        assertFalse(UserAssistantConfigController.isAllowedProfileField("profile.pin"));
        assertFalse(UserAssistantConfigController.isAllowedProfileField("/staff"));
        assertFalse(UserAssistantConfigController.isAllowedProfileField("$.staff"));
        assertFalse(UserAssistantConfigController.isAllowedProfileField("a.b.c.d.e"));
        assertFalse(UserAssistantConfigController.isAllowedProfileField(""));
    }

    @Test
    void savesDotSeparatedProfileFields() {
        allow();
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var original = settings("https://example.com/v1");
        var withPaths = new UserAssistantConfigController.Settings(original.enabled(), original.name(),
                original.greeting(), original.instructions(), original.apiBaseUrl(), original.model(),
                original.capabilities(), original.resources(), List.of("name", "staff.department", "realm_access.roles"));
        var result = controller.save(1L, principal, new UserAssistantConfigController.SaveRequest(withPaths, "key"));
        assertEquals(List.of("name", "staff.department", "realm_access.roles"), result.settings().profileFields());
    }

    @Test
    void storesDefaultProfileFieldsWhenNoneAreConfigured() {
        allow();
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var original = settings("https://example.com/v1");
        var cleared = new UserAssistantConfigController.Settings(original.enabled(), original.name(),
                original.greeting(), original.instructions(), original.apiBaseUrl(), original.model(),
                original.capabilities(), original.resources(), List.of());
        var result = controller.save(1L, principal, new UserAssistantConfigController.SaveRequest(cleared, "key"));
        assertEquals(List.of("name", "email"), result.settings().profileFields());
    }

    @Test
    void exposesTheCapabilityCatalog() {
        allow();
        var capabilities = controller.catalog(1L, principal);
        assertTrue(capabilities.size() >= 19);
        assertTrue(capabilities.stream().anyMatch(capability -> "formSummarize".equals(capability.key())
                && "Forms".equals(capability.group()) && capability.resourceTypes().contains("form")));
    }

    @Test
    void fillsMissingCapabilitiesFromTheCatalog() {
        allow();
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        controller.save(1L, principal,
                new UserAssistantConfigController.SaveRequest(settings("https://example.com/v1"), "secret-key"));
        var captor = org.mockito.ArgumentCaptor.forClass(UserAssistantConfig.class);
        verify(repository).save(captor.capture());
        var saved = mapper.convertValue(captor.getValue().getConfig(), UserAssistantConfigController.Settings.class);
        assertTrue(saved.capabilities().keySet().containsAll(catalog.keys()));
        assertTrue(saved.resources().containsKey("start"));
    }

    @Test
    void rejectsUnknownCapabilities() {
        allow();
        var original = settings("https://example.com/v1");
        var capabilities = new java.util.LinkedHashMap<>(original.capabilities());
        capabilities.put("runArbitraryCode", true);
        var tampered = new UserAssistantConfigController.Settings(original.enabled(), original.name(),
                original.greeting(), original.instructions(), original.apiBaseUrl(), original.model(),
                capabilities, original.resources());
        assertThrows(ResponseStatusException.class, () -> controller.save(1L, principal,
                new UserAssistantConfigController.SaveRequest(tampered, "key")));
        verify(repository, never()).save(any());
    }

    @Test
    void acceptsCapabilitiesAddedToTheCatalog() {
        var row = new com.benzourry.leap.model.UserAssistantCapability();
        row.setCapKey("formReview");
        row.setGroupLabel("Forms");
        row.setLabel("Review form entries");
        row.setKind(UserAssistantCapabilityCatalog.KIND_READ);
        row.setSortOrder(75);
        row.setResourceTypes(mapper.valueToTree(List.of("form")));
        row.setRequires(mapper.valueToTree(List.of()));
        row.setEnabled(true);
        var repository = mock(UserAssistantCapabilityRepository.class);
        when(repository.findAllByOrderBySortOrderAsc()).thenReturn(List.of(row));
        var controller = new UserAssistantConfigController(this.repository, appService, appController, cipher,
                new AssistantModelFactory(), mock(AssistantModelListService.class),
                new UserAssistantCapabilityCatalog(repository, mapper), mapper);
        allow();
        when(this.repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var original = settings("https://example.com/v1");
        var withCatalogCapability = new UserAssistantConfigController.Settings(original.enabled(), original.name(),
                original.greeting(), original.instructions(), original.apiBaseUrl(), original.model(),
                Map.of("formReview", true), Map.of("form", List.of(10L)));
        controller.save(1L, principal,
                new UserAssistantConfigController.SaveRequest(withCatalogCapability, "secret-key"));
        var captor = org.mockito.ArgumentCaptor.forClass(UserAssistantConfig.class);
        verify(this.repository).save(captor.capture());
        var saved = mapper.convertValue(captor.getValue().getConfig(), UserAssistantConfigController.Settings.class);
        assertEquals(java.util.Set.of("formReview"), saved.capabilities().keySet());
        assertEquals(java.util.Set.of("form", "start"), saved.resources().keySet());
    }
}
