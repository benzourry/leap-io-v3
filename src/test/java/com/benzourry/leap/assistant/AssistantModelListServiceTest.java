package com.benzourry.leap.assistant;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssistantModelListServiceTest {

    @Test
    void fetchesAndReturnsOnlyTheSelectedProvidersModels() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<byte[]> response = response(200, "{\"data\":[{\"id\":\"model-b\"},{\"id\":\"model-a\"},{\"id\":\"model-a\"}]}");
        when(client.sendAsync(any(), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any()))
                .thenReturn(CompletableFuture.completedFuture(response));
        AssistantModelListService service = new AssistantModelListService(new ObjectMapper(), client);

        List<String> models = service.list(new AssistantDtos.ModelSettings("https://provider.example/v1", "model", "secret"));

        assertEquals(List.of("model-a", "model-b"), models);
        ArgumentCaptor<HttpRequest> request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).sendAsync(request.capture(), any());
        assertEquals("https://provider.example/v1/models", request.getValue().uri().toString());
        assertEquals("Bearer secret", request.getValue().headers().firstValue("Authorization").orElseThrow());
    }

    @Test
    void reportsProviderErrorsAndMalformedResponses() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<byte[]> unauthorized = response(401, "bad key");
        HttpResponse<byte[]> malformed = response(200, "{\"unexpected\":[]}");
        when(client.sendAsync(any(), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any()))
                .thenReturn(CompletableFuture.completedFuture(unauthorized), CompletableFuture.completedFuture(malformed));
        AssistantModelListService service = new AssistantModelListService(new ObjectMapper(), client);
        AssistantDtos.ModelSettings settings = new AssistantDtos.ModelSettings("https://provider.example/v1", "model", "secret");

        assertThrows(ResponseStatusException.class, () -> service.list(settings));
        assertThrows(ResponseStatusException.class, () -> service.list(settings));
    }

    @Test
    void loadsModelsFromTheRequestedEndpointAndDoesNotFollowRedirects() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicBoolean redirected = new AtomicBoolean();
        server.createContext("/openai/models", exchange -> {
            byte[] body = "{\"data\":[{\"id\":\"openai-model\"}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var stream = exchange.getResponseBody()) {
                stream.write(body);
            }
        });
        server.createContext("/other/models", exchange -> {
            byte[] body = "{\"data\":[{\"id\":\"other-model\"}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var stream = exchange.getResponseBody()) {
                stream.write(body);
            }
        });
        server.createContext("/redirect/models", exchange -> {
            exchange.getResponseHeaders().add("Location", "/target");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/large/models", exchange -> {
            byte[] body = new byte[2 * 1024 * 1024 + 1];
            Arrays.fill(body, (byte) ' ');
            byte[] json = "{\"data\":[]}".getBytes(StandardCharsets.UTF_8);
            System.arraycopy(json, 0, body, 0, json.length);
            exchange.sendResponseHeaders(200, body.length);
            try (var stream = exchange.getResponseBody()) {
                stream.write(body);
            }
        });
        server.createContext("/target", exchange -> {
            redirected.set(true);
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            AssistantModelListService service = new AssistantModelListService(new ObjectMapper());
            assertEquals(List.of("openai-model"), service.list(
                    new AssistantDtos.ModelSettings(base + "/openai", "model", "key")));
            assertEquals(List.of("other-model"), service.list(
                    new AssistantDtos.ModelSettings(base + "/other", "model", "key")));
            assertThrows(ResponseStatusException.class, () -> service.list(
                    new AssistantDtos.ModelSettings(base + "/redirect", "model", "key")));
            assertEquals(false, redirected.get());
            assertThrows(ResponseStatusException.class, () -> service.list(
                    new AssistantDtos.ModelSettings(base + "/large", "model", "key")));
        } finally {
            server.stop(0);
        }
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<byte[]> response(int status, String body) {
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
        return response;
    }
}
