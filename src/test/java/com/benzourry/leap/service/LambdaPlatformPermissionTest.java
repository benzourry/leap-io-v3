package com.benzourry.leap.service;

import com.benzourry.leap.controller.LambdaController;
import com.benzourry.leap.model.Lambda;
import com.benzourry.leap.model.MetaTrail;
import com.benzourry.leap.repository.MetaTrailRepository;
import com.benzourry.leap.security.AuthorizationLogic;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AuthorizationServiceException;

import java.security.Principal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LambdaPlatformPermissionTest {
    private final LambdaService service = mock(LambdaService.class);
    private final AuthorizationLogic authz = mock(AuthorizationLogic.class);
    private final LambdaController controller = new LambdaController(service, authz);
    private final Principal creator = () -> "creator@example.test";
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void onlyManagersCanPublishChangeUnpublishOrDelete() {
        Lambda local = lambda(false);
        Lambda published = lambda(true);
        when(service.getLambdaForUpdate(1)).thenReturn(local);
        assertThrows(AuthorizationServiceException.class, () -> controller.saveLambda(10, published, creator.getName(), creator));
        when(service.getLambdaForUpdate(1)).thenReturn(published);
        assertThrows(AuthorizationServiceException.class, () -> controller.saveLambda(10, local, creator.getName(), creator));
        assertThrows(AuthorizationServiceException.class, () -> controller.saveLambda(10, published, creator.getName(), creator));
        assertThrows(AuthorizationServiceException.class, () -> controller.removeLambda(1L, creator));
        verify(service, never()).saveLambda(anyLong(), any(), anyString());
        verify(service, never()).removeLambda(anyLong());

        when(authz.isManager()).thenReturn(true);
        controller.saveLambda(10, published, creator.getName(), creator);
        controller.removeLambda(1L, creator);
        verify(service).saveLambda(10, published, creator.getName());
        verify(service).removeLambda(1L);
    }

    @Test
    void nonManagerCannotRestoreAnExistingOrPreviouslyPublishedLibrary() throws Exception {
        MetaTrailRepository trails = mock(MetaTrailRepository.class);
        EntityManager entities = mock(EntityManager.class);
        MetaTrailService trailService = new MetaTrailService(null, null, null, null, null, null,
                null, null, trails, mapper, null, entities, authz);
        MetaTrail trail = new MetaTrail();
        trail.setModule("lambda");
        trail.setModuleId(1L);
        trail.setData(mapper.createObjectNode().set("data", mapper.createObjectNode().put("platformLibrary", false)));
        when(trails.findById("trail")).thenReturn(Optional.of(trail));
        when(entities.find(Lambda.class, 1L, LockModeType.PESSIMISTIC_WRITE)).thenReturn(lambda(true), lambda(false));
        assertThrows(AuthorizationServiceException.class, () -> trailService.revertTrail("trail"));

        trail.setData(mapper.createObjectNode().set("data", mapper.createObjectNode().put("platformLibrary", true)));
        assertThrows(AuthorizationServiceException.class, () -> trailService.revertTrail("trail"));
        verify(entities, never()).merge(any());
    }

    private Lambda lambda(boolean platformWide) {
        Lambda lambda = new Lambda();
        lambda.setId(1L);
        lambda.setEmail(creator.getName());
        lambda.setData(mapper.createObjectNode().put("library", true).put("platformLibrary", platformWide));
        return lambda;
    }
}
