package com.benzourry.leap.service;

import com.benzourry.leap.config.Constant;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.AnnotationConfigUtils;

import java.net.http.HttpClient;

import static org.junit.jupiter.api.Assertions.assertNotNull;

class LambdaServiceInitializationTest {
    @Test
    void initializesConstantsBeforeConstructingLambdaService() {
        String uploadRoot = Constant.UPLOAD_ROOT_DIR;
        String mailer = Constant.LEAP_MAILER;
        String uiDomain = Constant.UI_BASE_DOMAIN;
        String ioDomain = Constant.IO_BASE_DOMAIN;
        String broker = Constant.BROKER_BASE_HTTP;
        Constant.UPLOAD_ROOT_DIR = null;
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.removeBeanDefinition(AnnotationConfigUtils.COMMON_ANNOTATION_PROCESSOR_BEAN_NAME);
            context.registerBean("lambdaService", LambdaService.class, () -> new LambdaService(
                    null, null, null, null, null, null, null, null, null, null, null, null, null,
                    null, null, null, new ObjectMapper(), HttpClient.newHttpClient(), new CaffeineCacheManager()));
            context.registerBean("constant", Constant.class, () -> new Constant(
                    System.getProperty("java.io.tmpdir"), "", "", "", ""));
            context.refresh();
            assertNotNull(context.getBean(LambdaService.class));
        } finally {
            Constant.UPLOAD_ROOT_DIR = uploadRoot;
            Constant.LEAP_MAILER = mailer;
            Constant.UI_BASE_DOMAIN = uiDomain;
            Constant.IO_BASE_DOMAIN = ioDomain;
            Constant.BROKER_BASE_HTTP = broker;
        }
    }
}
