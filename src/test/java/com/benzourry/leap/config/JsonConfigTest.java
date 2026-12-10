package com.benzourry.leap.config;

import com.benzourry.leap.utility.jsonresponse.JsonResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.benzourry.leap.utility.jsonresponse.JsonResponseAwareJsonMessageConverter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

import java.io.IOException;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitWebConfig(JsonConfigTest.TestConfig.class)
class JsonConfigTest {
    private MockMvc mvc;

    @BeforeEach
    void setUp(WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void customJsonConverterIsRegisteredOnceAndBehindStringConverter(WebApplicationContext context) {
        List<HttpMessageConverter<?>> converters =
                context.getBean(RequestMappingHandlerAdapter.class).getMessageConverters();

        assertEquals(1, countOf(JsonResponseAwareJsonMessageConverter.class, converters));
        assertTrue(indexOf(StringHttpMessageConverter.class, converters)
                        < indexOf(JsonResponseAwareJsonMessageConverter.class, converters),
                "a JSON converter placed before StringHttpMessageConverter JSON-encodes every String body");
    }

    @Test
    void stringBodiesAreNotJsonEncodedWhenJsonIsAccepted() throws Exception {
        mvc.perform(get("/text").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().string("Sorry, I don't have the answer"));
    }

    @Test
    void emitterTokensAreWrittenAsPlainText() throws Exception {
        MvcResult result = mvc.perform(get("/stream")
                        .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_PLAIN, MediaType.ALL))
                .andExpect(request().asyncStarted())
                .andReturn();

        mvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().string("Sorry, I don't"));
    }

    @Test
    void datesUseEpochMillisecondsInOrdinaryAndWrappedResponses() throws Exception {
        for (String path : new String[]{"/date", "/wrapped-date"}) {
            mvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(content().json("{\"date\":1700000000123}", true));
        }
    }

    private static int indexOf(Class<?> type, List<HttpMessageConverter<?>> converters) {
        for (int i = 0; i < converters.size(); i++) {
            if (type.isInstance(converters.get(i))) {
                return i;
            }
        }
        return -1;
    }

    private static int countOf(Class<?> type, List<HttpMessageConverter<?>> converters) {
        int count = 0;
        for (HttpMessageConverter<?> converter : converters) {
            if (type.isInstance(converter)) {
                count++;
            }
        }
        return count;
    }

    @Configuration
    @EnableWebMvc
    @Import(JsonConfig.class)
    static class TestConfig {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        }

        @Bean
        DateController dateController() {
            return new DateController();
        }
    }

    @RestController
    static class DateController {
        @GetMapping("/date")
        Map<String, Date> date() {
            return Map.of("date", new Date(1700000000123L));
        }

        @JsonResponse(mixins = {})
        @GetMapping("/wrapped-date")
        Map<String, Date> wrappedDate() {
            return date();
        }

        @GetMapping("/text")
        String text() {
            return "Sorry, I don't have the answer";
        }

        @GetMapping("/stream")
        ResponseBodyEmitter stream() throws IOException {
            ResponseBodyEmitter emitter = new ResponseBodyEmitter();
            emitter.send("Sorry, ");
            emitter.send("I don't");
            emitter.complete();
            return emitter;
        }
    }
}
