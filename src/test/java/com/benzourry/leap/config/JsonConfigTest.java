package com.benzourry.leap.config;

import com.benzourry.leap.utility.jsonresponse.JsonResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.Date;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitWebConfig(JsonConfigTest.TestConfig.class)
class JsonConfigTest {
    private MockMvc mvc;

    @BeforeEach
    void setUp(WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void datesUseEpochMillisecondsInOrdinaryAndWrappedResponses() throws Exception {
        for (String path : new String[]{"/date", "/wrapped-date"}) {
            mvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(content().json("{\"date\":1700000000123}", true));
        }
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
    }
}
