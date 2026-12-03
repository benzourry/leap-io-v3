package com.benzourry.leap.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidDefinitionException;
import org.hibernate.bytecode.internal.bytebuddy.ByteBuddyState;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.proxy.pojo.bytebuddy.ByteBuddyProxyFactory;
import org.hibernate.proxy.pojo.bytebuddy.ByteBuddyProxyHelper;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reproduces the mailer failure ("No serializer found for class
 * org.hibernate.proxy.pojo.bytebuddy.ByteBuddyInterceptor") and verifies the
 * Hibernate proxy module registered in {@link JsonConfig} fixes it.
 */
class HibernateProxySerializationTest {

    private static final ObjectMapper PLAIN = new ObjectMapper();
    private static final ObjectMapper WITH_MODULE = new ObjectMapper()
            .registerModule(new JsonConfig().hibernateProxyModule());

    @Test
    void plainMapperFailsOnByteBuddyInterceptor() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> PLAIN.convertValue(proxy(new LazyTarget(1L, "parent")), Map.class));
        assertInstanceOf(InvalidDefinitionException.class, error.getCause());
        assertTrue(error.getMessage().contains("ByteBuddyInterceptor"));
        assertTrue(error.getMessage().contains("hibernateLazyInitializer"));
    }

    @Test
    void moduleSerializesProxyThroughItsImplementation() {
        Map<?, ?> map = WITH_MODULE.convertValue(proxy(new LazyTarget(1L, "parent")), Map.class);
        assertEquals(1L, ((Number) map.get("id")).longValue());
        assertEquals("parent", map.get("name"));
        assertFalse(map.containsKey("hibernateLazyInitializer"));
    }

    private static LazyTarget proxy(LazyTarget target) {
        try {
            ByteBuddyProxyFactory factory = new ByteBuddyProxyFactory(
                    new ByteBuddyProxyHelper(new ByteBuddyState()));
            factory.postInstantiate("LazyTarget", LazyTarget.class, Set.of(HibernateProxy.class),
                    LazyTarget.class.getMethod("getId"),
                    LazyTarget.class.getMethod("setId", Long.class), null);
            HibernateProxy proxy = factory.getProxy(target.getId(), null);
            proxy.getHibernateLazyInitializer().setImplementation(target);
            return (LazyTarget) proxy;
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    public static class LazyTarget {
        private Long id;
        private String name;

        public LazyTarget() {
        }

        public LazyTarget(Long id, String name) {
            this.id = id;
            this.name = name;
        }

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }
}
