package com.benzourry.leap.model;

import jakarta.persistence.Entity;
import jakarta.persistence.MapKey;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import java.sql.Types;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityMappingTest {

    @Test
    void dateFieldsRemainTimestampsAndInverseMapsUseChildCodes() throws Exception {
        StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
                .applySetting("hibernate.dialect", "org.hibernate.dialect.MariaDBDialect")
                .applySetting("hibernate.boot.allow_jdbc_metadata_access", false)
                .build();
        try {
            MetadataSources sources = new MetadataSources(registry);
            var scanner = new ClassPathScanningCandidateComponentProvider(false);
            scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
            for (var candidate : scanner.findCandidateComponents("com.benzourry.leap.model")) {
                sources.addAnnotatedClass(Class.forName(candidate.getBeanClassName()));
            }
            Metadata metadata = sources.buildMetadata();

            int dateFields = 0;
            for (var entity : metadata.getEntityBindings()) {
                for (var property : entity.getPropertyClosure()) {
                    if (property.getType().getReturnedClass() == Date.class) {
                        assertArrayEquals(new int[]{Types.TIMESTAMP},
                                property.getType().getSqlTypeCodes(metadata),
                                entity.getClassName() + "." + property.getName());
                        dateFields++;
                    }
                }
            }
            assertTrue(dateFields > 0);

            assertCodeMap(metadata, Form.class, "items", Item.class);
            assertCodeMap(metadata, Tier.class, "actions", TierAction.class);
        } finally {
            StandardServiceRegistryBuilder.destroy(registry);
        }
    }

    private void assertCodeMap(Metadata metadata, Class<?> owner, String property, Class<?> child)
            throws NoSuchFieldException {
        assertEquals("code", owner.getDeclaredField(property).getAnnotation(MapKey.class).name());
        var collection = (org.hibernate.mapping.Map) metadata.getCollectionBinding(owner.getName() + "." + property);
        assertNotNull(collection);
        var childCode = metadata.getEntityBinding(child.getName()).getProperty("code");
        assertEquals(childCode.getColumns(), collection.getIndex().getColumns());
    }
}
