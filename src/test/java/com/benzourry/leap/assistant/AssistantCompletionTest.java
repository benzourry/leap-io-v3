package com.benzourry.leap.assistant;

import com.benzourry.leap.repository.KeyValueRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Covers the inline completion path with a fake model: what reaches the provider, how much of it,
 * and the cleanup that turns an answer into text that is safe to insert at the caret.
 */
class AssistantCompletionTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private AssistantService serviceFor(ChatModel model) {
        return serviceFor(new AssistantProperties(), model);
    }

    private AssistantService serviceFor(AssistantProperties properties, ChatModel model) {
        AssistantModelFactory factory = mock(AssistantModelFactory.class);
        when(factory.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(factory.createChatModel(any(), any(), any())).thenReturn(model);
        return new AssistantService(properties, factory, mapper, mock(KeyValueRepository.class));
    }

    private ChatModel answering(String raw, AtomicReference<ChatRequest> captured) {
        ChatModel model = mock(ChatModel.class);
        when(model.chat(any(ChatRequest.class))).thenAnswer(invocation -> {
            captured.set(invocation.getArgument(0));
            return ChatResponse.builder().aiMessage(AiMessage.from(raw)).build();
        });
        return model;
    }

    private static AssistantDtos.ModelSettings settings() {
        return new AssistantDtos.ModelSettings("https://api.example.com/v1", "test-model", "test-key");
    }

    private static AssistantDtos.CompletionRequest request(String prefix, String suffix) {
        return new AssistantDtos.CompletionRequest(prefix, suffix, "javascript");
    }

    @Test
    void marksTheCaretInsideTheTextAroundIt() {
        AtomicReference<ChatRequest> captured = new AtomicReference<>();
        serviceFor(answering(".subscribe()", captured)).complete(
                request("$http$('/api/leave', res => {\n  ", "\n})"), settings());

        List<ChatMessage> messages = captured.get().messages();
        String system = ((dev.langchain4j.data.message.SystemMessage) messages.get(0)).text();
        String user = ((dev.langchain4j.data.message.UserMessage) messages.get(messages.size() - 1)).singleText();

        assertTrue(system.contains("$http$"));
        assertTrue(user.indexOf("$http$('/api/leave', res => {") < user.indexOf(AssistantPrompts.CURSOR_MARKER));
        assertTrue(user.indexOf(AssistantPrompts.CURSOR_MARKER) < user.indexOf("})"));
    }

    @Test
    void stripsFencesAndDropsTheIndentationOfTheFirstLine() {
        ChatModel model = answering("```js\n  if (a) {\n    b();\n  }\n```", new AtomicReference<>());

        String text = serviceFor(model).complete(request("$http$(", ""), settings());

        assertEquals("if (a) {\n    b();\n  }", text);
    }

    @Test
    void boundsASuggestionThatSpansTooManyLines() {
        ChatModel model = answering("one\ntwo\nthree\nfour", new AtomicReference<>());

        assertEquals("one\ntwo\nthree", serviceFor(model).complete(request("x", ""), settings()));
    }

    @Test
    void treatsABlankAnswerAsNothingToSuggest() {
        ChatModel model = answering("   \n```\n```", new AtomicReference<>());

        assertEquals("", serviceFor(model).complete(request("x", ""), settings()));
    }

    @Test
    void keepsOnlyTheTextNextToTheCaret() {
        assertEquals("tail", AssistantService.tail("headtail", 4));
        assertEquals("head", AssistantService.head("headtail", 4));
        assertEquals("", AssistantService.tail(null, 10));
        assertEquals("", AssistantService.head(null, 10));
        assertEquals("headtail", AssistantService.tail("headtail", 0));
    }

    @Test
    void rejectsARequestWithNothingAroundTheCaret() {
        ChatModel model = mock(ChatModel.class);

        assertThrows(IllegalArgumentException.class,
                () -> serviceFor(model).complete(request("  ", ""), settings()));
    }

    @Test
    void reportsWhenTheDeploymentSwitchedCompletionOff() {
        AssistantProperties properties = new AssistantProperties();
        properties.setCompletionEnabled(false);
        ChatModel model = mock(ChatModel.class);

        assertThrows(AssistantUnavailableException.class,
                () -> serviceFor(properties, model).complete(request("x", ""), settings()));
    }
}
