package com.benzourry.leap.assistant;

import com.benzourry.leap.security.CurrentUser;
import com.benzourry.leap.security.UserPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pins the wire contract the Angular drawer is written against: the three URLs, the request body
 * shape, the plain-text streaming headers, and the status codes the drawer translates into hints.
 */
class AssistantControllerTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final UserPrincipal principal = new UserPrincipal(2L, "creator@example.com", "", 1L, null, List.of());

    private AssistantService service;
    private AssistantProfileService profileService;
    private AssistantController controller;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(AssistantService.class);
        profileService = mock(AssistantProfileService.class);
        controller = new AssistantController(service, profileService);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new CurrentUserResolver(principal))
                .build();
    }

    @Test
    void healthAnswersWhereTheDrawerLooksForIt() throws Exception {
        when(service.health()).thenReturn(Map.of("enabled", true, "provider", "openai"));

        mvc.perform(get("/api/assistant/health"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.provider").value("openai"));
    }

    @Test
    void planAcceptsTheBrowserContractAndForwardsTheContext() throws Exception {
        ObjectNode answer = mapper.createObjectNode();
        answer.put("summary", "Adds a leave form");
        when(service.plan(anyLong(), any())).thenReturn(answer);

        String body = """
                {
                  "prompt": "make a leave form",
                  "history": [{"role": "user", "content": "hi"}],
                  "context": {"app": {"id": 7, "name": "Acme"}},
                  "attachments": [{
                    "name": "leave-form.pdf",
                    "mimeType": "application/pdf",
                    "dataBase64": "JVBERi0="
                  }],
                  "settings": {
                    "apiBaseUrl": "https://api.example.com/v1",
                    "model": "test-model",
                    "apiKey": "test-key"
                  }
                }
                """;

        mvc.perform(post("/api/assistant/7/plan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary").value("Adds a leave form"));

        ArgumentCaptor<AssistantDtos.PlanRequest> captor = ArgumentCaptor.forClass(AssistantDtos.PlanRequest.class);
        verify(service).plan(eq(7L), captor.capture());
        AssistantDtos.PlanRequest sent = captor.getValue();
        assertEquals("make a leave form", sent.prompt());
        assertEquals(1, sent.history().size());
        assertEquals("user", sent.history().get(0).role());
        assertEquals("Acme", sent.context().at("/app/name").asText());
        assertEquals("test-model", sent.settings().model());
        assertEquals("leave-form.pdf", sent.attachments().get(0).name());
    }

    @Test
    void streamFailsBeforeCommittingSoTheDrawerCanShowTheReason() throws Exception {
        doThrow(new AssistantUnavailableException("The assistant model could not be configured"))
                .when(service).requireReady(any());

        mvc.perform(post("/api/assistant/7/plan-stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prompt\":\"make a leave form\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string("The assistant model could not be configured"));
    }

    @Test
    void streamAnnouncesUncompressedPlainTextSoTokensArriveOneByOne() throws Exception {
        ResponseEntity<StreamingResponseBody> response = controller.planStream(7L, request());

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("text/plain;charset=UTF-8", response.getHeaders().getContentType().toString());
        assertEquals("no-cache, no-transform", response.getHeaders().getFirst("Cache-Control"));
        assertEquals("identity", response.getHeaders().getFirst("Content-Encoding"));
        assertEquals("no", response.getHeaders().getFirst("X-Accel-Buffering"));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        response.getBody().writeTo(out);
        verify(service).streamPlan(eq(7L), any(), any());
    }

    @Test
    void rejectedPromptsAndMissingConfigurationUseDistinctStatuses() throws Exception {
        doThrow(new IllegalArgumentException("Prompt is required.")).when(service).checkRequest(any());

        mvc.perform(post("/api/assistant/7/plan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prompt\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Prompt is required."));

        ResponseEntity<String> unavailable =
                controller.unavailable(new AssistantUnavailableException("Assistant is switched off."));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, unavailable.getStatusCode());
        assertTrue(unavailable.getBody().contains("switched off"));
    }

    @Test
    void completeResolvesTheSelectedProfileAndReturnsInsertableText() throws Exception {
        when(profileService.modelSettings("creator@example.com", null))
                .thenReturn(new AssistantDtos.ModelSettings("https://api.example.com/v1", "test-model", "test-key"));
        when(service.complete(any(), any())).thenReturn("  .subscribe(res => {})");

        mvc.perform(post("/api/assistant/complete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prefix\":\"$http$('/api/leave', \",\"suffix\":\")\",\"lang\":\"javascript\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("  .subscribe(res => {})"));

        ArgumentCaptor<AssistantDtos.CompletionRequest> captor =
                ArgumentCaptor.forClass(AssistantDtos.CompletionRequest.class);
        verify(service).complete(captor.capture(), any());
        assertEquals("$http$('/api/leave', ", captor.getValue().prefix());
        assertEquals(")", captor.getValue().suffix());
        assertEquals("javascript", captor.getValue().lang());
    }

    @Test
    void completeWithoutASelectedAssistantAnswersNotFound() throws Exception {
        when(profileService.modelSettings("creator@example.com", null))
                .thenThrow(new org.springframework.web.server.ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Select an assistant in your developer profile first."));

        mvc.perform(post("/api/assistant/complete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prefix\":\"x\",\"suffix\":\"\",\"lang\":\"javascript\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void profileEndpointsStayUnderTheAssistantControllerRoutes() throws Exception {
        when(profileService.list("creator@example.com")).thenReturn(List.of(profileResponse(true)));
        when(profileService.listModels(eq("creator@example.com"), any())).thenReturn(List.of("model-a"));
        when(profileService.create(any(), any())).thenReturn(profileResponse(true));
        when(profileService.update(any(), anyLong(), any())).thenReturn(profileResponse(false));
        when(profileService.select("creator@example.com", 12L)).thenReturn(profileResponse(true));

        mvc.perform(get("/api/assistant/profiles"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(12));
        mvc.perform(post("/api/assistant/profiles/models")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"apiBaseUrl\":\"https://api.openai.com/v1\",\"apiKey\":\"test-key\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value("model-a"));
        mvc.perform(post("/api/assistant/profiles")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(profileBody()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("OpenAI"));
        mvc.perform(put("/api/assistant/profiles/12")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(profileBody()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selected").value(false));
        mvc.perform(put("/api/assistant/profiles/12/select"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selected").value(true));
        mvc.perform(delete("/api/assistant/profiles/12"))
                .andExpect(status().isOk());

        verify(profileService).update(eq("creator@example.com"), eq(12L), any());
        verify(profileService).delete("creator@example.com", 12L);
    }

    @Test
    void profileValidationErrorsReuseTheAssistantProblemHandler() throws Exception {
        doThrow(new IllegalArgumentException("Assistant name is required and must be 100 characters or fewer."))
                .when(profileService).create(any(), any());

        mvc.perform(post("/api/assistant/profiles")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(profileBody()))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Assistant name is required and must be 100 characters or fewer."));
    }

    private static String profileBody() {
        return """
                {
                  "name": "OpenAI",
                  "apiBaseUrl": "https://api.openai.com/v1",
                  "model": "gpt-4o-mini",
                  "apiKey": "test-key",
                  "additionalInstructions": "",
                  "maxActions": 12
                }
                """;
    }

    private static AssistantDtos.ProfileResponse profileResponse(boolean selected) {
        return new AssistantDtos.ProfileResponse(12L, "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini",
                "", 12, selected, true);
    }

    private AssistantDtos.PlanRequest request() {
        return new AssistantDtos.PlanRequest("make a leave form", null, mapper.createObjectNode(),
                new AssistantDtos.ModelSettings("https://api.example.com/v1", "test-model", "test-key"));
    }

    /** Stands in for the security filter that fills {@code @AuthenticationPrincipal} in the app. */
    private record CurrentUserResolver(UserPrincipal principal) implements HandlerMethodArgumentResolver {

        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return parameter.hasParameterAnnotation(CurrentUser.class);
        }

        @Override
        public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container,
                                      NativeWebRequest request,
                                      org.springframework.web.bind.support.WebDataBinderFactory binderFactory) {
            return principal;
        }
    }
}
