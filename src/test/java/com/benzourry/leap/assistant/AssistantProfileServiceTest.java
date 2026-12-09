package com.benzourry.leap.assistant;

import com.benzourry.leap.model.AssistantProfile;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.benzourry.leap.repository.AssistantProfileRepository;
import org.springframework.web.server.ResponseStatusException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AssistantProfileServiceTest {

    private final AssistantModelFactory modelFactory = new AssistantModelFactory(new ObjectMapper());

    @Test
    void storesEncryptedKeyAndReturnsOnlyConfiguredStatus() {
        AssistantProfileRepository repository = mock(AssistantProfileRepository.class);
        AssistantCredentialCipher cipher = new AssistantCredentialCipher("dGVzdC1zZWNyZXQ=");
        AssistantProfileService service = new AssistantProfileService(repository, cipher, modelFactory);
        when(repository.findByUserEmailOrderByIdAsc("creator@example.com")).thenReturn(List.of());
        when(repository.save(any(AssistantProfile.class))).thenAnswer(invocation -> {
            AssistantProfile profile = invocation.getArgument(0);
            profile.setId(12L);
            return profile;
        });

        AssistantDtos.ProfileResponse response = service.create("Creator@example.com",
                new AssistantDtos.ProfileRequest("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini",
                        "private-api-key", "Keep answers concise.", 12));

        ArgumentCaptor<AssistantProfile> saved = ArgumentCaptor.forClass(AssistantProfile.class);
        verify(repository).save(saved.capture());
        assertEquals("creator@example.com", saved.getValue().getUserEmail());
        assertFalse(saved.getValue().getEncryptedApiKey().contains("private-api-key"));
        assertEquals("private-api-key", cipher.decrypt(saved.getValue().getEncryptedApiKey()));
        assertTrue(response.apiKeyConfigured());
        assertFalse(response.toString().contains("private-api-key"));
        assertEquals(Integer.valueOf(12), response.maxActions());
    }

    @Test
    void selectingAProfileSwitchesTheSelectedFlagOnEveryProfileInOneBatch() {
        AssistantProfileRepository repository = mock(AssistantProfileRepository.class);
        AssistantProfileService service = new AssistantProfileService(repository,
                new AssistantCredentialCipher("dGVzdC1zZWNyZXQ="), modelFactory);
        AssistantProfile first = profile(1L, true);
        AssistantProfile second = profile(2L, false);
        when(repository.findByIdAndUserEmail(2L, "creator@example.com")).thenReturn(java.util.Optional.of(second));
        when(repository.findByUserEmailOrderByIdAsc("creator@example.com")).thenReturn(List.of(first, second));

        AssistantDtos.ProfileResponse response = service.select("creator@example.com", 2L);

        assertEquals(Long.valueOf(2L), response.id());
        assertFalse(first.isSelected());
        assertTrue(second.isSelected());
        verify(repository).saveAll(List.of(first, second));
        verify(repository, org.mockito.Mockito.never()).save(any(AssistantProfile.class));
    }

    @Test
    void onlyResolvesProfilesOwnedByTheAuthenticatedEmail() {
        AssistantProfileRepository repository = mock(AssistantProfileRepository.class);
        AssistantProfileService service = new AssistantProfileService(repository,
                new AssistantCredentialCipher("dGVzdC1zZWNyZXQ="), modelFactory);
        when(repository.findByIdAndUserEmail(12L, "other@example.com")).thenReturn(java.util.Optional.empty());
        AssistantDtos.PlanRequest request = new AssistantDtos.PlanRequest(
                "make a form", null, null, null, 12L, null, null);

        org.junit.jupiter.api.Assertions.assertThrows(ResponseStatusException.class,
                () -> service.withProfile(request, "Other@example.com"));

        verify(repository).findByIdAndUserEmail(12L, "other@example.com");
    }

    @Test
    void modelLookupUsesSavedKeyOnlyForTheOwnedProfileAndSameUrl() {
        AssistantProfileRepository repository = mock(AssistantProfileRepository.class);
        AssistantCredentialCipher cipher = new AssistantCredentialCipher("dGVzdC1zZWNyZXQ=");
        AssistantProfileService service = new AssistantProfileService(repository, cipher, modelFactory);
        AssistantProfile profile = new AssistantProfile();
        profile.setApiBaseUrl("https://api.openai.com/v1");
        profile.setEncryptedApiKey(cipher.encrypt("saved-key"));
        when(repository.findByIdAndUserEmail(12L, "creator@example.com"))
                .thenReturn(java.util.Optional.of(profile));

        AssistantDtos.ModelSettings settings = service.modelLookupSettings("Creator@example.com",
                new AssistantDtos.ProfileModelsRequest("https://api.openai.com/v1/", "", 12L));
        assertEquals("saved-key", settings.apiKey());
        assertEquals("https://api.openai.com/v1", settings.apiBaseUrl());
        assertThrows(IllegalArgumentException.class, () -> service.modelLookupSettings("creator@example.com",
                new AssistantDtos.ProfileModelsRequest("https://other.example/v1", "", 12L)));
        assertThrows(ResponseStatusException.class, () -> service.modelLookupSettings("other@example.com",
                new AssistantDtos.ProfileModelsRequest("https://api.openai.com/v1", "", 12L)));
    }

    @Test
    void modelLookupAllowsAnEnteredKeyForANewProvider() {
        AssistantProfileService service = new AssistantProfileService(mock(AssistantProfileRepository.class),
                new AssistantCredentialCipher("dGVzdC1zZWNyZXQ="), modelFactory);
        AssistantDtos.ModelSettings settings = service.modelLookupSettings("creator@example.com",
                new AssistantDtos.ProfileModelsRequest("https://other.example/v1", "new-key", 12L));
        assertEquals("new-key", settings.apiKey());
        assertEquals("https://other.example/v1", settings.apiBaseUrl());
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> service.modelLookupSettings(
                "creator@example.com", new AssistantDtos.ProfileModelsRequest(
                        "https://other.example/v1", "secret\ninvalid", null)));
        assertFalse(error.getMessage().contains("secret"));
    }
    private static AssistantProfile profile(long id, boolean selected) {
        AssistantProfile profile = new AssistantProfile();
        profile.setId(id);
        profile.setUserEmail("creator@example.com");
        profile.setName("Assistant " + id);
        profile.setApiBaseUrl("https://api.openai.com/v1");
        profile.setModel("gpt-4o-mini");
        profile.setAdditionalInstructions("");
        profile.setMaxActions(12);
        profile.setSelected(selected);
        return profile;
    }
}