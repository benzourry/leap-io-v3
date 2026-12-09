package com.benzourry.leap.service;

import com.benzourry.leap.config.Constant;
import com.benzourry.leap.utility.WsContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LambdaLivePublishTest {

    private final List<Message<?>> sent = new ArrayList<>();
    private String uploadRoot;

    @BeforeEach
    void setUp() {
        uploadRoot = Constant.UPLOAD_ROOT_DIR;
        Constant.UPLOAD_ROOT_DIR = System.getProperty("java.io.tmpdir");
    }

    @AfterEach
    void tearDown() {
        Constant.UPLOAD_ROOT_DIR = uploadRoot;
    }

    private LambdaService newService() {
        SimpMessagingTemplate template = new SimpMessagingTemplate((message, timeout) -> sent.add(message));
        new WsContext(template);
        return new LambdaService(
                null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, new ObjectMapper(), HttpClient.newHttpClient(), new CaffeineCacheManager());
    }

    @Test
    void publishesToAppScopedDestinationsWatchedByFrontend() {
        Map<String, String> destinations =
                newService().publishLive(7L, List.of("channel-list", "chat"), "url");

        assertEquals(Map.of("channel-list", "/app-7-channel-list", "chat", "/app-7-chat"), destinations);
        assertEquals(2, sent.size());
        assertEquals("/app-7-channel-list", sent.get(0).getHeaders().get(SimpMessageHeaderAccessor.DESTINATION_HEADER));
        assertEquals("url", sent.get(0).getPayload());
        assertEquals("/app-7-chat", sent.get(1).getHeaders().get(SimpMessageHeaderAccessor.DESTINATION_HEADER));
    }

    @Test
    void publishesEmptyBodyWhenMessageIsNull() {
        newService().publishLive(3L, List.of("channel-list"), null);

        assertEquals(1, sent.size());
        assertEquals("", sent.get(0).getPayload());
        assertEquals("/app-3-channel-list",
                sent.get(0).getHeaders().get(SimpMessageHeaderAccessor.DESTINATION_HEADER));
    }
}
