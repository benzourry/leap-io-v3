package com.benzourry.leap.assistant;

import com.benzourry.leap.model.App;
import com.benzourry.leap.model.UserAssistantCapability;
import com.benzourry.leap.model.UserAssistantConfig;
import com.benzourry.leap.repository.UserAssistantCapabilityRepository;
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
    @Autowired private UserAssistantCapabilityRepository capabilityRepository;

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

    @Test
    void roundTripsDeclaredNavigationRoutes() throws Exception {
        entityManager.createNativeQuery("""
                create table if not exists user_assistant_capability (
                    cap_key varchar(64) primary key,
                    grp varchar(64),
                    label varchar(200),
                    kind varchar(32),
                    sort_order int,
                    resource_types json,
                    requires_caps json,
                    routes json,
                    enabled boolean
                )
                """).executeUpdate();

        ObjectMapper mapper = new ObjectMapper();
        UserAssistantCapability capability = new UserAssistantCapability();
        capability.setCapKey("resourceCreate");
        capability.setKind("NAVIGATE");
        capability.setResourceTypes(mapper.readTree("[\"form\"]"));
        capability.setRequires(mapper.readTree("[]"));
        capability.setRoutes(mapper.readTree("""
                [{"resourceType":"form","label":"Create a new entry",
                  "template":"/form/{id}/add"}]
                """));
        capability.setEnabled(true);
        capabilityRepository.saveAndFlush(capability);
        entityManager.clear();

        UserAssistantCapability loaded = capabilityRepository.findById("resourceCreate").orElseThrow();
        assertEquals("form", loaded.getRoutes().get(0).get("resourceType").asText());
        assertEquals("Create a new entry", loaded.getRoutes().get(0).get("label").asText());
        assertEquals("/form/{id}/add", loaded.getRoutes().get(0).get("template").asText());
    }

    @Test
    void seedRepairsTemplatesThatStillCarryARuntimePrefix() throws Exception {
        entityManager.createNativeQuery("""
                create table if not exists user_assistant_capability (
                    cap_key varchar(64) primary key,
                    grp varchar(64),
                    label varchar(200),
                    kind varchar(32),
                    sort_order int,
                    resource_types json,
                    requires_caps json,
                    routes json,
                    enabled boolean
                )
                """).executeUpdate();

        ObjectMapper mapper = new ObjectMapper();
        entityManager.createNativeQuery("delete from user_assistant_capability where cap_key = 'resourceNavigate'")
                .executeUpdate();
        entityManager.createNativeQuery("""
                insert into user_assistant_capability
                    (cap_key, grp, label, kind, sort_order, resource_types, requires_caps, routes, enabled)
                values ('resourceNavigate', 'Navigation', 'Navigate to resources and records',
                    'NAVIGATE', 20, '["lookup"]', '[]',
                    '[{"resourceType":"lookup","label":"Open lookup",
                       "template":"$baseUrl$/run/{appId}/lookup/{id}"}]', true)
                """).executeUpdate();

        new UserAssistantCapabilityCatalog(capabilityRepository, mapper).seed();
        capabilityRepository.flush();
        entityManager.clear();

        UserAssistantCapability repaired = capabilityRepository.findById("resourceNavigate").orElseThrow();
        assertEquals("/lookup/{id}", repaired.getRoutes().get(0).get("template").asText());
        assertTrue(capabilityRepository.existsByCapKey("resourceCreate"));
    }
}
