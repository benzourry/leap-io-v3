package com.benzourry.leap.service;

import com.benzourry.leap.exception.ResourceNotFoundException;
import com.benzourry.leap.model.User;
import com.benzourry.leap.repository.*;
import com.benzourry.leap.security.AuthorizationLogic;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AppServiceOnceDoneTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final AppUserRepository appUserRepository = mock(AppUserRepository.class);
    private final AppService appService = new AppService(
            mock(AppRepository.class),
            mock(AppLogRepository.class),
            mock(FormRepository.class),
            mock(TabRepository.class),
            mock(CloneRequestRepository.class),
            mock(DatasetRepository.class),
            mock(DashboardRepository.class),
            mock(ScreenRepository.class),
            mock(ScreenActionRepository.class),
            mock(LookupRepository.class),
            mock(LookupEntryRepository.class),
            mock(UserGroupRepository.class),
            mock(LambdaRepository.class),
            mock(NaviGroupRepository.class),
            mock(NaviItemRepository.class),
            mock(EmailTemplateRepository.class),
            appUserRepository,
            mock(EntryRepository.class),
            mock(EntryAttachmentRepository.class),
            mock(EndpointRepository.class),
            mock(ScheduleRepository.class),
            userRepository,
            mock(PushSubRepository.class),
            mock(ItemRepository.class),
            mock(SectionRepository.class),
            mock(BucketRepository.class),
            mock(ApiKeyRepository.class),
            mock(KryptaContractRepository.class),
            mock(KryptaWalletRepository.class),
            mock(SignaRepository.class),
            mock(AppSmtpConfigRepository.class),
            mock(NotificationRepository.class),
            mock(RestorePointRepository.class),
            mock(EntryTrailRepository.class),
            mock(CognaPromptHistoryRepository.class),
            mock(CognaRepository.class),
            mock(TierRepository.class),
            mock(SecretRepository.class),
            mock(DynamicOauth2ProviderRepository.class),
            mock(MailService.class),
            mock(KeyValueService.class),
            mock(AppService.class),
            new ObjectMapper(),
            mock(AuthorizationLogic.class)
    );

    private final User user = new User();

    @BeforeEach
    void resetMocks() {
        org.mockito.Mockito.reset(userRepository, appUserRepository);
        user.setId(7L);
        user.setEmail("member@example.com");
        user.setAppId(3L);
    }

    @Test
    void reportsMissingAppUserInsteadOfFailingWithNoSuchElement() {
        when(userRepository.findFirstByEmailAndAppId("member@example.com", 3L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class,
                () -> appService.onceDone(3L, "member@example.com", true));
    }

    @Test
    void storesTheAcceptanceForTheUsersAppRow() {
        when(userRepository.findFirstByEmailAndAppId("member@example.com", 3L)).thenReturn(Optional.of(user));
        when(appUserRepository.findByUserIdAndStatus(7L, "approved")).thenReturn(List.of());

        Map<String, Object> result = appService.onceDone(3L, "member@example.com", true);

        assertTrue((Boolean) result.get("once"));
        verify(userRepository).save(user);
    }

    @Test
    void prefersThePrincipalsOwnRowOverTheEmailLookup() {
        User appRow = new User();
        appRow.setId(99L);
        appRow.setEmail("member@example.com");
        appRow.setAppId(3L);

        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        when(userRepository.findFirstByEmailAndAppId("member@example.com", 3L)).thenReturn(Optional.of(appRow));
        when(appUserRepository.findByUserIdAndStatus(7L, "approved")).thenReturn(List.of());

        Map<String, Object> result = appService.onceDone(3L, 7L, "member@example.com", true);

        assertTrue((Boolean) result.get("once"));
        verify(userRepository).save(user);
        verify(userRepository, never()).save(appRow);
    }

    @Test
    void fallsBackToTheEmailLookupWhenThePrincipalRowIsMissing() {
        when(userRepository.findById(7L)).thenReturn(Optional.empty());
        when(userRepository.findFirstByEmailAndAppId("member@example.com", 3L)).thenReturn(Optional.of(user));
        when(appUserRepository.findByUserIdAndStatus(7L, "approved")).thenReturn(List.of());

        Map<String, Object> result = appService.onceDone(3L, 7L, "member@example.com", true);

        assertTrue((Boolean) result.get("once"));
        verify(userRepository).save(user);
    }
}
