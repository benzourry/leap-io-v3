package com.benzourry.leap.assistant;

import com.benzourry.leap.model.App;
import com.benzourry.leap.model.UserAssistantConfig;
import com.benzourry.leap.repository.UserAssistantConfigRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(properties = {
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect.storage_engine="
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
@ContextConfiguration(classes = UserAssistantConfigPersistenceTest.JpaTestConfig.class)
class UserAssistantConfigPersistenceTest {
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = App.class)
    @EnableJpaRepositories(basePackageClasses = UserAssistantConfigRepository.class)
    static class JpaTestConfig {}

    @Autowired private EntityManager entityManager;
    @Autowired private UserAssistantConfigRepository repository;

    @Test
    void createsAndUpdatesConfigurationUsingAppId() throws Exception {
        entityManager.createNativeQuery("create table app (id bigint primary key)").executeUpdate();
        entityManager.createNativeQuery("""
                create table user_assistant_config (
                    app_id bigint primary key references app(id) on delete cascade,
                    config json not null, api_key text
                )
                """).executeUpdate();
        entityManager.createNativeQuery("insert into app (id) values (1)").executeUpdate();
        Long appId = 1L;
        App app = entityManager.getReference(App.class, appId);
        assertTrue(repository.findById(appId).isEmpty());

        UserAssistantConfig config = new UserAssistantConfig();
        config.setAppId(appId);
        config.setApp(app);
        config.setConfig(new ObjectMapper().readTree("{\"enabled\":true}"));
        config.setEncryptedApiKey("encrypted");
        repository.saveAndFlush(config);
        entityManager.clear();

        UserAssistantConfig loaded = repository.findById(appId).orElseThrow();
        assertTrue(loaded.getConfig().get("enabled").asBoolean());
        loaded.setConfig(new ObjectMapper().readTree("{\"enabled\":false}"));
        repository.saveAndFlush(loaded);
        entityManager.clear();
        assertFalse(repository.findById(appId).orElseThrow().getConfig().get("enabled").asBoolean());
    }
}
