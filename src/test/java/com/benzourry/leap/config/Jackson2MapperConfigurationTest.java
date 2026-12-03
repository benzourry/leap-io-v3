package com.benzourry.leap.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The application serializes with the Jackson 2 mapper (spring-boot-jackson2), whose
 * properties live under spring.jackson2.*. Guards against the migration regression that
 * left FAIL_ON_EMPTY_BEANS enabled for the mapper used by the MVC converter and services.
 */
class Jackson2MapperConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(Jackson2AutoConfiguration.class));

    @Test
    void failOnEmptyBeansIsDisabledForJackson2Mapper() {
        runner.run(context -> assertThat(context.getBean(ObjectMapper.class)
                .isEnabled(SerializationFeature.FAIL_ON_EMPTY_BEANS)).isFalse());
    }
}
