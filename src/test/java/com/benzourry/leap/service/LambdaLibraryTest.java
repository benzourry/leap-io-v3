package com.benzourry.leap.service;

import com.benzourry.leap.model.App;
import com.benzourry.leap.model.Lambda;
import com.benzourry.leap.model.LambdaBind;
import com.benzourry.leap.config.Constant;
import com.benzourry.leap.repository.LambdaRepository;
import com.benzourry.leap.repository.AppRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.data.domain.PageImpl;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.http.HttpClient;
import java.util.Map;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LambdaLibraryTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final LambdaRepository repository = mock(LambdaRepository.class);
    private final AppRepository appRepository = mock(AppRepository.class);
    private final CaffeineCacheManager cacheManager = new CaffeineCacheManager();
    private LambdaService service;
    private String previousUploadDir;
    private String previousIoDomain;

    @BeforeEach
    void setUp() {
        previousUploadDir = Constant.UPLOAD_ROOT_DIR;
        previousIoDomain = Constant.IO_BASE_DOMAIN;
        Constant.UPLOAD_ROOT_DIR = System.getProperty("java.io.tmpdir");
        Constant.IO_BASE_DOMAIN = "https://example.test";
        cacheManager.setAsyncCacheMode(true);
        service = new LambdaService(repository, appRepository, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, mapper, HttpClient.newHttpClient(), cacheManager);
    }

    @AfterEach
    void tearDown() {
        Constant.UPLOAD_ROOT_DIR = previousUploadDir;
        Constant.IO_BASE_DOMAIN = previousIoDomain;
    }

    @Test
    void runsExistingLambdaWithoutLibraryBindings() {
        Lambda caller = lambda(1, 10, "_out.put('value', 7);", false);
        when(repository.findById(1L)).thenReturn(Optional.of(caller));

        assertEquals(7, output(1).get("value"));
        verify(repository, times(1)).findById(1L);
    }

    @Test
    void runsLibraryDirectlyWithExportsAvailable() {
        Lambda library = lambda(2, 10, "exports.getValue = () => 7; _out.put('value', exports.getValue());", true);
        when(repository.findById(2L)).thenReturn(Optional.of(library));

        assertEquals(7, output(2).get("value"));
    }

    @Test
    void exportsFunctionsInCallerContextAndReloadsLibraryEachInvocation() {
        Lambda caller = lambda(1, 10,
                "_out.put('value', lambda_2.next()); _out.put('hidden', typeof hidden);", false);
        caller.getBinds().add(binding("lambda", 2L));
        caller.getBinds().add(binding("_util", null));
        Lambda library = lambda(2, 10,
                "let hidden = 0; exports.next = () => _util.btoa(String(++hidden));", true);
        library.getBinds().add(binding("_util", null));
        when(repository.findById(1L)).thenReturn(Optional.of(caller));
        when(repository.findById(2L)).thenReturn(Optional.of(library));

        assertEquals("MQ==", output(1).get("value"));
        assertEquals("undefined", output(1).get("hidden"));
        library.setData(mapper.createObjectNode().put("library", true)
                .put("f", "exports.next = () => 'updated';"));
        assertEquals("updated", output(1).get("value"));
    }

    @Test
    void rejectsMissingCapabilitiesAndCrossAppLibraries() {
        Lambda caller = lambda(1, 10, "", false);
        caller.getBinds().add(binding("lambda", 2L));
        Lambda library = lambda(2, 10, "", true);
        library.getBinds().add(binding("_util", null));
        when(repository.findById(1L)).thenReturn(Optional.of(caller));
        when(repository.findById(2L)).thenReturn(Optional.of(library));

        assertTrue(assertThrows(RuntimeException.class, () -> output(1)).getMessage().contains("requires binding _util"));
        library.setAppId(11L);
        assertTrue(assertThrows(RuntimeException.class, () -> output(1)).getMessage().contains("not a JavaScript library in this app"));
    }

    @Test
    void runsPlatformLibraryFromAnotherAppWithCallerBindings() {
        Lambda caller = lambda(1, 10, "_out.put('value', lambda_2.value());", false);
        caller.getBinds().add(binding("lambda", 2L));
        caller.getBinds().add(binding("_util", null));
        Lambda library = lambda(2, 11, "exports.value = () => _util.btoa('ok');", true);
        ((com.fasterxml.jackson.databind.node.ObjectNode) library.getData()).put("platformLibrary", true);
        library.getBinds().add(binding("_util", null));
        when(repository.findById(1L)).thenReturn(Optional.of(caller));
        when(repository.findById(2L)).thenReturn(Optional.of(library));

        assertEquals("b2s=", output(1).get("value"));
        caller.getBinds().removeIf(bind -> "_util".equals(bind.getType()));
        assertTrue(assertThrows(RuntimeException.class, () -> output(1)).getMessage().contains("requires binding _util"));
        library.getBinds().add(binding("dataset", 12L));
        assertTrue(assertThrows(RuntimeException.class, () -> output(1)).getMessage().contains("common service bindings"));
    }

    @Test
    void platformLibrariesMustBeJavascriptAndHaveOnlyCommonBindings() {
        Lambda library = lambda(2, 10, "", false);
        ((com.fasterxml.jackson.databind.node.ObjectNode) library.getData()).put("platformLibrary", true);
        assertThrows(IllegalArgumentException.class, () -> LambdaService.validatePlatformLibrary(library));
        ((com.fasterxml.jackson.databind.node.ObjectNode) library.getData()).put("library", true);
        library.setLang("groovy");
        assertThrows(IllegalArgumentException.class, () -> LambdaService.validatePlatformLibrary(library));
        library.setLang("js");
        library.getBinds().add(binding("_util", 5L));
        assertThrows(IllegalArgumentException.class, () -> LambdaService.validatePlatformLibrary(library));
    }

    @Test
    void listsLocalAndPlatformLibrariesWithoutDuplicatingLocalOnes() {
        Lambda local = lambda(2, 10, "", true);
        Lambda shared = lambda(3, 11, "", true);
        ((com.fasterxml.jackson.databind.node.ObjectNode) local.getData()).put("platformLibrary", true);
        ((com.fasterxml.jackson.databind.node.ObjectNode) shared.getData()).put("platformLibrary", true);
        when(repository.findByAppId(eq(10L), any())).thenReturn(new PageImpl<>(List.of(local)));
        when(repository.findPlatformLibraries()).thenReturn(List.of(local, shared));
        assertEquals(List.of(2L, 3L), service.findLibraries(10).stream().map(LambdaService.LibrarySummary::id).toList());
    }

    @Test
    void rejectsUnmarkedMissingAndNestedLibraries() {
        Lambda caller = lambda(1, 10, "", false);
        caller.getBinds().add(binding("lambda", 2L));
        Lambda library = lambda(2, 10, "", false);
        when(repository.findById(1L)).thenReturn(Optional.of(caller));
        when(repository.findById(2L)).thenReturn(Optional.empty(), Optional.of(library), Optional.of(library));

        assertTrue(assertThrows(RuntimeException.class, () -> output(1)).getMessage().contains("not found"));
        assertTrue(assertThrows(RuntimeException.class, () -> output(1)).getMessage().contains("not a JavaScript library"));
        library.setData(mapper.createObjectNode().put("library", true).put("f", ""));
        library.getBinds().add(binding("lambda", 3L));
        assertTrue(assertThrows(RuntimeException.class, () -> output(1)).getMessage().contains("cannot bind another library"));
    }

    @Test
    void clearsConsumerOutputWhenLibraryBindingIsRemoved() {
        Lambda existing = lambda(1, 10, "", false);
        existing.setCode("consumer");
        existing.getBinds().add(binding("lambda", 2L));
        Lambda updated = lambda(1, 10, "", false);
        updated.setCode("consumer");
        when(repository.findById(1L)).thenReturn(Optional.of(existing));
        when(appRepository.getReferenceById(10L)).thenReturn(existing.getApp());
        when(repository.save(updated)).thenReturn(updated);
        var cache = cacheManager.getCache("lambdas");
        cache.put(List.of("consumer", "out"), "old");
        cache.put(List.of("other", "out"), "unrelated");

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.saveLambda(10, updated, "creator");
            assertNotNull(cache.get(List.of("consumer", "out")));
            TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
            assertNull(cache.get(List.of("consumer", "out")));
            assertNotNull(cache.get(List.of("other", "out")));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void preservesLibraryVariableAndScriptWhenImportingAnApp() {
        LambdaBind libraryBinding = binding("lambda", 2L);
        Lambda library = lambda(20, 10, "exports.get = () => 'ok';", true);
        AppService.remapLibraryBinding(libraryBinding, Map.of(2L, library), repository, false);
        assertEquals(20L, libraryBinding.getSrcId());
        assertEquals("lambda_2", libraryBinding.getParams());

        Lambda caller = lambda(1, 10, "_out.put('lambda_2', lambda_2.get());", false);
        caller.getBinds().add(libraryBinding);
        when(repository.findById(1L)).thenReturn(Optional.of(caller));
        when(repository.findById(20L)).thenReturn(Optional.of(library));
        assertEquals("ok", output(1).get("lambda_2"));

        AppService.remapLibraryBinding(libraryBinding, Map.of(20L, lambda(30, 10, "", true)), repository, false);
        assertEquals("lambda_2", libraryBinding.getParams());
    }

    @Test
    void cloningKeepsAnExternalPlatformLibraryButImportDoesNotAssumeIdsMatch() {
        LambdaBind bind = binding("lambda", 2L);
        Lambda library = lambda(2, 11, "", true);
        ((com.fasterxml.jackson.databind.node.ObjectNode) library.getData()).put("platformLibrary", true);
        when(repository.findById(2L)).thenReturn(Optional.of(library));
        AppService.remapLibraryBinding(bind, Map.of(), repository, true);
        assertEquals(2L, bind.getSrcId());
        assertThrows(IllegalStateException.class, () -> AppService.remapLibraryBinding(bind, Map.of(), repository, false));
        ((com.fasterxml.jackson.databind.node.ObjectNode) library.getData()).put("platformLibrary", false);
        assertThrows(IllegalStateException.class, () -> AppService.remapLibraryBinding(bind, Map.of(), repository, true));
    }

    @Test
    void importedLibrariesAreNotPublishedAndSourceDataIsUnchanged() {
        var source = mapper.createObjectNode().put("library", true).put("platformLibrary", true)
                .put("f", "exports.value = 1;");
        var imported = AppService.importedLambdaData(source);
        assertTrue(imported.path("library").asBoolean());
        assertFalse(imported.has("platformLibrary"));
        assertEquals("exports.value = 1;", imported.path("f").asText());
        assertTrue(source.path("platformLibrary").asBoolean());
    }

    @Test
    void rejectsDuplicateOrUnsafeImportedLibraryVariables() {
        Lambda caller = lambda(1, 10, "", false);
        LambdaBind first = binding("lambda", 2L);
        first.setParams("lambda_42");
        LambdaBind second = binding("lambda", 3L);
        second.setParams("lambda_42");
        caller.getBinds().add(first);
        caller.getBinds().add(second);
        when(repository.findById(1L)).thenReturn(Optional.of(caller));
        when(repository.findById(2L)).thenReturn(Optional.of(lambda(2, 10, "", true)));
        when(repository.findById(3L)).thenReturn(Optional.of(lambda(3, 10, "", true)));
        assertTrue(assertThrows(RuntimeException.class, () -> output(1)).getMessage().contains("duplicate library variable"));

        second.setParams("_out");
        assertTrue(assertThrows(RuntimeException.class, () -> output(1)).getMessage().contains("Invalid or duplicate library variable"));
    }

    @Test
    void checksCacheEligibilityWithoutLoadingLambdaEntities() {
        assertFalse(service.hasLibraryBindings("missing"));
        verify(repository).hasLibraryBindings("missing");
        verify(repository, never()).findFirstByCode("missing");
    }

    private Lambda lambda(long id, long appId, String script, boolean library) {
        App app = new App();
        app.setId(appId);
        Lambda lambda = new Lambda();
        lambda.setId(id);
        lambda.setApp(app);
        lambda.setAppId(appId);
        lambda.setLang("js");
        lambda.setData(mapper.createObjectNode().put("f", script).put("library", library));
        return lambda;
    }

    private LambdaBind binding(String type, Long id) {
        LambdaBind binding = new LambdaBind();
        binding.setType(type);
        binding.setSrcId(id);
        return binding;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> output(long id) {
        return (Map<String, Object>) service.execLambda(id, null, null, null, null, null).get("out");
    }
}
