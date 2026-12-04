package com.benzourry.leap.assistant;

import com.benzourry.leap.controller.AppController;
import com.benzourry.leap.model.App;
import com.benzourry.leap.model.UserAssistantConfig;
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
    private final UserAssistantConfigController controller = new UserAssistantConfigController(
            repository, appService, appController, cipher, new AssistantModelFactory(),
            mock(AssistantModelListService.class), mapper);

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
}
