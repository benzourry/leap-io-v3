package com.benzourry.leap.service;

import com.benzourry.leap.repository.LambdaRepository;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class LambdaLibraryQueryTest {
    @Entity(name = "Lambda")
    static class TestLambda {
        @Id Long id;
        String code;
    }

    @Entity(name = "LambdaBind")
    static class TestBinding {
        @Id Long id;
        @ManyToOne TestLambda lambda;
        String type;
    }

    @Test
    void cacheEligibilityQueryIsValidHibernateQuery() throws Exception {
        String query = LambdaRepository.class.getMethod("hasLibraryBindings", String.class)
                .getAnnotation(Query.class).value();
        var registry = new StandardServiceRegistryBuilder()
                .applySetting("hibernate.boot.allow_jdbc_metadata_access", "false")
                .applySetting("hibernate.dialect", "org.hibernate.dialect.MariaDBDialect")
                .applySetting("hibernate.hbm2ddl.auto", "none")
                .build();
        try {
            var metadata = new MetadataSources(registry)
                    .addAnnotatedClass(TestLambda.class)
                    .addAnnotatedClass(TestBinding.class)
                    .buildMetadata();
            try (var factory = metadata.buildSessionFactory(); var session = factory.openSession()) {
                assertDoesNotThrow(() -> session.createQuery(query, Boolean.class));
                String lockQuery = LambdaRepository.class.getMethod("findByIdForUpdate", Long.class)
                        .getAnnotation(Query.class).value();
                assertDoesNotThrow(() -> session.createQuery(lockQuery, TestLambda.class));
            }
        } finally {
            StandardServiceRegistryBuilder.destroy(registry);
        }
    }
}
