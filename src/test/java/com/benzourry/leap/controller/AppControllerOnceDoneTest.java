package com.benzourry.leap.controller;

import com.benzourry.leap.repository.CodeAutoRepository;
import com.benzourry.leap.security.UserPrincipal;
import com.benzourry.leap.service.AppService;
import com.benzourry.leap.service.KeyValueService;
import com.benzourry.leap.service.NotificationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AppControllerOnceDoneTest {

    private final AppService appService = mock(AppService.class);
    private final AppController controller = new AppController(
            appService,
            mock(NotificationService.class),
            mock(KeyValueService.class),
            mock(CodeAutoRepository.class),
            new ObjectMapper()
    );

    @Test
    void ignoresAClientSuppliedEmailWhenTheCallerIsAuthenticated() {
        UserPrincipal principal = new UserPrincipal(7L, "member@example.com", null, 3L, null, Collections.emptyList());

        controller.onceDone(3L, principal, "someone-else@example.com", true);

        verify(appService).onceDone(3L, 7L, "member@example.com", true);
    }

    @Test
    void keepsSupportingAnonymousCallersWithoutAPrincipal() {
        controller.onceDone(3L, null, "guest@example.com", true);

        verify(appService).onceDone(3L, null, "guest@example.com", true);
    }
}
