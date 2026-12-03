package com.benzourry.leap.service;

import com.benzourry.leap.exception.ResourceNotFoundException;
import com.benzourry.leap.mixin.AppMixin;
import com.benzourry.leap.model.*;
import com.benzourry.leap.repository.*;
import com.benzourry.leap.utility.jsonresponse.JsonMixin;
import com.benzourry.leap.utility.jsonresponse.JsonResponse;
import com.benzourry.leap.utility.jsonresponse.JsonResponseAwareJsonMessageConverter;
import com.benzourry.leap.utility.jsonresponse.ResponseWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.hibernate.bytecode.internal.bytebuddy.ByteBuddyState;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.proxy.pojo.bytebuddy.ByteBuddyProxyFactory;
import org.hibernate.proxy.pojo.bytebuddy.ByteBuddyProxyHelper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.http.MockHttpOutputMessage;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EntityResponseSerializationTest {
    @Mock AppRepository apps;
    @Mock DatasetRepository datasets;
    @Mock ScreenRepository screens;
    @Mock DashboardRepository dashboards;
    @Mock LookupRepository lookups;
    @Mock EndpointRepository endpoints;
    @Mock ScheduleRepository schedules;
    @Mock EmailTemplateRepository mailers;
    @Mock CognaRepository cognas;
    @Mock ItemRepository items;
    @Mock SectionItemRepository sectionItems;
    @Mock SectionRepository sections;
    @Mock NaviItemRepository naviItems;
    @Mock NaviGroupRepository naviGroups;
    @Mock CloneRequestRepository cloneRequests;
    @Mock MailService mailService;

    @InjectMocks DatasetService datasetService;
    @InjectMocks ScreenService screenService;
    @InjectMocks DashboardService dashboardService;
    @InjectMocks LookupService lookupService;
    @InjectMocks EndpointService endpointService;
    @InjectMocks ScheduleService scheduleService;
    @InjectMocks EmailTemplateService emailTemplateService;
    @InjectMocks CognaService cognaService;
    @InjectMocks FormService formService;
    @InjectMocks AppService appService;

    private final ObjectMapper mapper = new ObjectMapper();
    private App app;

    @BeforeEach
    void setUp() {
        app = new App();
        app.setId(10L);
        app.setTitle("Example");
    }

    @Test
    void savedEntitiesSerializeTheirLoadedApp() throws Exception {
        when(apps.findById(10L)).thenReturn(Optional.of(app));
        when(datasets.save(any(Dataset.class))).thenAnswer(call -> call.getArgument(0));
        when(screens.save(any(Screen.class))).thenAnswer(call -> call.getArgument(0));
        when(dashboards.save(any(Dashboard.class))).thenAnswer(call -> call.getArgument(0));
        when(lookups.save(any(Lookup.class))).thenAnswer(call -> call.getArgument(0));
        when(endpoints.save(any(Endpoint.class))).thenAnswer(call -> call.getArgument(0));
        when(schedules.save(any(Schedule.class))).thenAnswer(call -> call.getArgument(0));
        when(mailers.save(any(EmailTemplate.class))).thenAnswer(call -> call.getArgument(0));
        when(cognas.save(any(Cogna.class))).thenAnswer(call -> call.getArgument(0));

        assertAppResponse(datasetService.saveDataset(10L, new Dataset()));
        assertAppResponse(screenService.saveScreen(10L, new Screen()));
        assertAppResponse(dashboardService.saveDashboard(10L, new Dashboard()));
        assertAppResponse(lookupService.save(new Lookup(), 10L, "creator"));
        assertAppResponse(endpointService.save(new Endpoint(), 10L, "creator"));
        assertAppResponse(scheduleService.save(10L, new Schedule()));
        assertAppResponse(emailTemplateService.create(new EmailTemplate(), 10L, "creator"));
        assertAppResponse(cognaService.saveCogna(10L, new Cogna(), "creator"));
    }

    @Test
    void missingAppIsRejectedBeforeSaving() {
        when(apps.findById(10L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> datasetService.saveDataset(10L, new Dataset()));
        verify(datasets, never()).save(any());
    }

    @Test
    void datasetSaveDoesNotExposeAHibernateAppProxy() throws Exception {
        ByteBuddyProxyFactory factory = new ByteBuddyProxyFactory(new ByteBuddyProxyHelper(new ByteBuddyState()));
        factory.postInstantiate("App", App.class, Set.of(HibernateProxy.class),
                App.class.getMethod("getId"), App.class.getMethod("setId", Long.class), null);
        HibernateProxy proxy = factory.getProxy(10L, null);
        proxy.getHibernateLazyInitializer().setImplementation(app);
        Dataset proxiedDataset = new Dataset();
        proxiedDataset.setApp((App) proxy);
        assertAppResponse(proxiedDataset);
        lenient().when(apps.getReferenceById(10L)).thenReturn((App) proxy);
        when(apps.findById(10L)).thenReturn(Optional.of(app));
        when(datasets.save(any(Dataset.class))).thenAnswer(call -> call.getArgument(0));

        assertAppResponse(datasetService.saveDataset(10L, new Dataset()));
    }

    @Test
    void serializesStandaloneEntityProxyWithoutHibernateInternals() throws Exception {
        DatasetFilter filter = new DatasetFilter();
        filter.setId(11L);
        filter.setLabel("Filter");
        ByteBuddyProxyFactory factory = new ByteBuddyProxyFactory(new ByteBuddyProxyHelper(new ByteBuddyState()));
        factory.postInstantiate("DatasetFilter", DatasetFilter.class, Set.of(HibernateProxy.class),
                DatasetFilter.class.getMethod("getId"), DatasetFilter.class.getMethod("setId", Long.class), null);
        HibernateProxy proxy = factory.getProxy(11L, null);
        proxy.getHibernateLazyInitializer().setImplementation(filter);

        JsonNode result = mapper.valueToTree(proxy);
        assertEquals("Filter", result.path("label").asText());
        assertFalse(result.has("hibernateLazyInitializer"));
    }

    @Test
    void serializesInheritedEntityProxyWithExistingMixin() throws Exception {
        app.setAppDomain("private.example");
        ByteBuddyProxyFactory factory = new ByteBuddyProxyFactory(new ByteBuddyProxyHelper(new ByteBuddyState()));
        factory.postInstantiate("App", App.class, Set.of(HibernateProxy.class),
                App.class.getMethod("getId"), App.class.getMethod("setId", Long.class), null);
        HibernateProxy proxy = factory.getProxy(10L, null);
        proxy.getHibernateLazyInitializer().setImplementation(app);

        JsonResponseAwareJsonMessageConverter converter = new JsonResponseAwareJsonMessageConverter();
        converter.setObjectMapper(mapper);
        MockHttpOutputMessage output = new MockHttpOutputMessage();
        ResponseWrapper response = new ResponseWrapper() {
            public boolean hasJsonMixins() { return true; }
            public JsonResponse getJsonResponse() { return AppResponse.class.getAnnotation(JsonResponse.class); }
            public Object getOriginalResponse() { return proxy; }
        };
        converter.write(response, MediaType.APPLICATION_JSON, output);
        JsonNode result = mapper.readTree(output.getBodyAsString());
        assertEquals("Example", result.path("title").asText());
        assertFalse(result.has("appDomain"));
        assertFalse(result.has("hibernateLazyInitializer"));
    }

    @JsonResponse(mixins = @JsonMixin(target = App.class, mixin = AppMixin.AppBasic.class))
    private static class AppResponse {}

    @Test
    void formUpdatesReturnLoadedEntities() throws Exception {
        Item existing = new Item();
        existing.setId(1L);
        Item update = new Item();
        update.setId(1L);
        update.setCode("field");
        update.setLabel("Updated");
        update.setType("text");
        when(items.findById(1L)).thenReturn(Optional.of(existing));
        when(items.save(existing)).thenReturn(existing);

        Item result = formService.saveItemOnly(update);
        assertSame(existing, result);
        assertEquals("Updated", mapper.readTree(mapper.writeValueAsString(result)).path("label").asText());

        SectionItem sectionItem = new SectionItem();
        sectionItem.setId(2L);
        Section section = new Section();
        when(sectionItems.findById(2L)).thenReturn(Optional.of(sectionItem));
        when(sections.getReferenceById(3L)).thenReturn(section);
        when(sectionItems.save(sectionItem)).thenReturn(sectionItem);

        SectionItem moved = formService.moveItem(10L, 2L, 3L, 4L);
        assertEquals(4L, mapper.readTree(mapper.writeValueAsString(moved)).path("sortOrder").asLong());
        assertSame(section, moved.getSection());
    }

    @Test
    void navigationMoveReturnsLoadedItem() throws Exception {
        NaviItem item = new NaviItem();
        item.setId(1L);
        NaviGroup group = new NaviGroup();
        when(naviItems.findById(1L)).thenReturn(Optional.of(item));
        when(naviGroups.getReferenceById(2L)).thenReturn(group);
        when(naviItems.save(item)).thenReturn(item);

        NaviItem moved = appService.moveItem(1L, 2L, 3L);

        assertEquals(3L, mapper.readTree(mapper.writeValueAsString(moved)).path("sortOrder").asLong());
        assertSame(group, moved.getGroup());
    }

    @Test
    void cloneRequestStatusReturnsLoadedRequest() throws Exception {
        CloneRequest request = new CloneRequest();
        request.setId(1L);
        request.setApp(app);
        request.setEmail("creator@example.com");
        when(cloneRequests.findById(1L)).thenReturn(Optional.of(request));
        when(cloneRequests.save(request)).thenReturn(request);

        CloneRequest result = appService.status(1L, "activated");

        assertEquals("activated", mapper.readTree(mapper.writeValueAsString(result)).path("status").asText());
    }

    private void assertAppResponse(Object entity) throws Exception {
        JsonNode response = mapper.readTree(mapper.writeValueAsString(entity));
        assertEquals(10L, response.path("app").path("id").asLong());
        assertEquals("Example", response.path("app").path("title").asText());
        assertFalse(response.path("app").has("hibernateLazyInitializer"));
    }
}
