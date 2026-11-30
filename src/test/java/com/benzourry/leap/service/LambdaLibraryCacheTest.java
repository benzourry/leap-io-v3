package com.benzourry.leap.service;

import com.benzourry.leap.controller.LambdaController;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.CompletableFuture;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LambdaLibraryCacheTest {
    @Configuration
    @EnableCaching
    static class Config {
        @Bean
        LambdaService lambdaService() {
            return mock(LambdaService.class);
        }

        @Bean
        CacheManager cacheManager() {
            CaffeineCacheManager manager = new CaffeineCacheManager();
            manager.setAsyncCacheMode(true);
            return manager;
        }

        @Bean
        LambdaController.LambdaControllerPublic publicController(LambdaService service) {
            return new LambdaController(service, null).new LambdaControllerPublic(service);
        }
    }

    @Test
    void preservesLegacyCacheHitsAndDoesNotCacheLibraryConsumers() throws Exception {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(Config.class)) {
            LambdaService service = context.getBean(LambdaService.class);
            LambdaController.LambdaControllerPublic controller = context.getBean(LambdaController.LambdaControllerPublic.class);
            when(service.hasLibraryBindings("consumer")).thenReturn(false, true, true);
            when(service.actionCode(eq("consumer"), isNull(), isNull(), isNull(), isNull(), eq("out")))
                    .thenReturn(CompletableFuture.completedFuture("old"), CompletableFuture.completedFuture("updated"),
                            CompletableFuture.completedFuture("updated again"));

            assertEquals("old", controller.cachedLambdaCode("consumer", "out", null, null, null).get());
            assertEquals("old", controller.cachedLambdaCode("consumer", "out", null, null, null).get());
            verify(service, times(1)).hasLibraryBindings("consumer");
            context.getBean(CacheManager.class).getCache("lambdas").evict(List.of("consumer", "out"));
            assertEquals("updated", controller.cachedLambdaCode("consumer", "out", null, null, null).get());
            assertEquals("updated again", controller.cachedLambdaCode("consumer", "out", null, null, null).get());
            verify(service, times(3)).actionCode(eq("consumer"), isNull(), isNull(), isNull(), isNull(), eq("out"));
        }
    }
}
