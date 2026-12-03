package com.benzourry.leap.service;

import com.benzourry.leap.config.Constant;
import com.benzourry.leap.model.App;
import com.benzourry.leap.model.EmailTemplate;
import com.benzourry.leap.model.Entry;
import com.benzourry.leap.model.Form;
import com.benzourry.leap.repository.EmailTemplateRepository;
import com.benzourry.leap.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.hibernate.bytecode.internal.bytebuddy.ByteBuddyState;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.proxy.pojo.bytebuddy.ByteBuddyProxyFactory;
import org.hibernate.proxy.pojo.bytebuddy.ByteBuddyProxyHelper;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MailerEntrySerializationTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void preservesFormDataForNestedProxies() throws Exception {
        Entry entry = entryWithProxies();
        Map<?, ?> result = mapper.convertValue(entry, Map.class);
        Map<?, ?> form = (Map<?, ?>) result.get("form");
        Map<?, ?> previousForm = (Map<?, ?>) form.get("prev");
        assertEquals(2L, ((Number) form.get("id")).longValue());
        assertEquals("Previous form", previousForm.get("title"));
        assertFalse(form.containsKey("hibernateLazyInitializer"));
        assertFalse(previousForm.containsKey("hibernateLazyInitializer"));
        assertEquals("value", ((Map<?, ?>) result.get("data")).get("field"));
    }

    @Test
    void bothEntryMailersSendWithNestedProxyBindings() throws Exception {
        MailService mailService = mock(MailService.class);
        EmailTemplateRepository templates = mock(EmailTemplateRepository.class);
        UserRepository users = mock(UserRepository.class);
        EntryService service = new EntryService(
                null, null, null, null, null, null, null, null, null, null,
                mailService, null, null, null, null, null, null, users, null, templates,
                null, null, null, null, null, null, null, null, null,
                mock(PlatformTransactionManager.class), mapper, null, null, null);
        EmailTemplate template = new EmailTemplate(5L);
        template.setToUser(true);
        when(templates.findByIdAndEnabled(5L, Constant.ENABLED)).thenReturn(template);
        when(users.findFirstByEmailAndAppId("user@example.com", 1L)).thenReturn(Optional.empty());
        Entry entry = entryWithProxies();

        service.triggerMailer(5L, entry, null, "initiator");
        service.triggerMailerOld(5L, entry, null, "initiator");

        verify(mailService, times(2)).sendMail(anyString(), aryEq(new String[]{"user@example.com"}),
                any(String[].class), isNull(), eq(template), argThat(MailerEntrySerializationTest::hasPreviousForm),
                any(App.class), eq("initiator"), eq(3L));
    }

    @Test
    void lambdaMailerSendsWithNestedProxyBindings() throws Exception {
        MailService self = mock(MailService.class);
        UserRepository users = mock(UserRepository.class);
        MailService service = new MailService(null, null, null, users, null, null, self, null, mapper);
        when(users.findFirstByEmailAndAppId("user@example.com", 1L)).thenReturn(Optional.empty());
        EmailTemplate template = new EmailTemplate(5L);
        template.setToUser(true);

        service.triggerMailer(template, entryWithProxies(), "initiator");

        verify(self).sendMail(anyString(), aryEq(new String[]{"user@example.com"}), any(String[].class),
                isNull(), eq(template), argThat(MailerEntrySerializationTest::hasPreviousForm),
                any(App.class), eq("initiator"), eq(3L));
    }

    private static boolean hasPreviousForm(Map<String, Object> content) {
        Map<?, ?> entry = (Map<?, ?>) content.get("_");
        Map<?, ?> form = (Map<?, ?>) entry.get("form");
        Map<?, ?> previous = (Map<?, ?>) form.get("prev");
        return "Previous form".equals(previous.get("title"));
    }

    private Entry entryWithProxies() throws Exception {
        App app = new App();
        app.setId(1L);
        app.setAppPath("example");
        Form previous = new Form();
        previous.setId(4L);
        previous.setTitle("Previous form");
        Form form = new Form();
        form.setId(2L);
        form.setApp(app);
        form.setPrev(proxy(previous));
        Entry entry = new Entry();
        entry.setId(3L);
        entry.setEmail("user@example.com");
        entry.setData(mapper.createObjectNode().put("field", "value"));
        entry.setForm(proxy(form));
        return entry;
    }

    private static Form proxy(Form form) throws Exception {
        ByteBuddyProxyFactory factory = new ByteBuddyProxyFactory(new ByteBuddyProxyHelper(new ByteBuddyState()));
        factory.postInstantiate("Form", Form.class, Set.of(HibernateProxy.class),
                Form.class.getMethod("getId"), Form.class.getMethod("setId", Long.class), null);
        HibernateProxy proxy = factory.getProxy(form.getId(), null);
        proxy.getHibernateLazyInitializer().setImplementation(form);
        return (Form) proxy;
    }
}
