package com.benzourry.leap.assistant;

import com.benzourry.leap.model.App;
import com.benzourry.leap.model.Dashboard;
import com.benzourry.leap.model.Dataset;
import com.benzourry.leap.model.Entry;
import com.benzourry.leap.model.Form;
import com.benzourry.leap.model.Item;
import com.benzourry.leap.model.Lookup;
import com.benzourry.leap.model.LookupEntry;
import com.benzourry.leap.model.NaviGroup;
import com.benzourry.leap.model.NaviItem;
import com.benzourry.leap.model.Screen;
import com.benzourry.leap.model.User;
import com.benzourry.leap.model.UserAssistantConfig;
import com.benzourry.leap.repository.AppRepository;
import com.benzourry.leap.repository.AppUserRepository;
import com.benzourry.leap.repository.DashboardRepository;
import com.benzourry.leap.repository.DatasetRepository;
import com.benzourry.leap.repository.FormRepository;
import com.benzourry.leap.repository.LookupRepository;
import com.benzourry.leap.repository.NaviGroupRepository;
import com.benzourry.leap.repository.ScreenRepository;
import com.benzourry.leap.repository.UserAssistantCapabilityRepository;
import com.benzourry.leap.repository.UserAssistantConfigRepository;
import com.benzourry.leap.repository.UserRepository;
import com.benzourry.leap.security.UserPrincipal;
import com.benzourry.leap.service.LookupService;
import com.benzourry.leap.service.EntryService;
import com.benzourry.leap.service.FormService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.itextpdf.text.Document;
import com.itextpdf.text.Paragraph;
import com.itextpdf.text.Rectangle;
import com.itextpdf.text.pdf.PdfAnnotation;
import com.itextpdf.text.pdf.PdfWriter;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Base64;
import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class UserAssistantRuntimeControllerTest {
    private final UserAssistantConfigRepository configs = mock(UserAssistantConfigRepository.class);
    private final AppRepository apps = mock(AppRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final AppUserRepository appUsers = mock(AppUserRepository.class);
    private final FormRepository forms = mock(FormRepository.class);
    private final DatasetRepository datasets = mock(DatasetRepository.class);
    private final DashboardRepository dashboards = mock(DashboardRepository.class);
    private final ScreenRepository screens = mock(ScreenRepository.class);
    private final LookupRepository lookups = mock(LookupRepository.class);
    private final NaviGroupRepository naviGroups = mock(NaviGroupRepository.class);
    private final LookupService lookupService = mock(LookupService.class);
    private final EntryService entryService = mock(EntryService.class);
    private final FormService formService = mock(FormService.class);
    private final UserAssistantFormSchema formSchema = mock(UserAssistantFormSchema.class);
    private final AssistantModelFactory models = mock(AssistantModelFactory.class);
    private final AssistantCredentialCipher cipher = new AssistantCredentialCipher("dGVzdC1zZWNyZXQ=");
    private final ObjectMapper mapper = new ObjectMapper();
    private final UserAssistantCapabilityCatalog catalog = new UserAssistantCapabilityCatalog(
            mock(UserAssistantCapabilityRepository.class), new ObjectMapper());
    private final UserAssistantRuntimeController controller = new UserAssistantRuntimeController(
            configs, apps, users, appUsers, forms, datasets, dashboards, screens, lookups, naviGroups,
            lookupService, entryService, formService, formSchema, cipher, catalog, models, mapper);
    private final UserPrincipal principal = new UserPrincipal(2L, "user@example.test", "", 1L, null, List.of());
    private final User user = new User();
    private final App app = new App();
    private final UserAssistantConfig config = new UserAssistantConfig();
    private final ChatModel model = mock(ChatModel.class);

    @BeforeEach
    void setUp() {
        user.setId(2L);
        user.setAppId(1L);
        user.setEmail("user@example.test");
        user.setStatus("approved");
        app.setReg(true);
        app.setLive(true);
        when(apps.findById(1L)).thenReturn(Optional.of(app));
        when(users.findById(2L)).thenReturn(Optional.of(user));
        when(appUsers.findIdsByUserIdAndStatus(2L, "approved")).thenReturn(List.of(7L));
        settings(true, true, List.of(10L));
        config.setEncryptedApiKey(cipher.encrypt("secret"));
        when(configs.findById(1L)).thenReturn(Optional.of(config));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    private void settings(boolean enabled, boolean capability, List<Long> resources) {
        var settings = new UserAssistantConfigController.Settings(enabled, "Helper", "Welcome", "",
                "https://example.test/v1", "model",
                Map.of("formSummarize", capability, "datasetList", capability),
                Map.of("form", resources, "dataset", List.of(10L)));
        config.setConfig(mapper.valueToTree(settings));
    }

    private UserAssistantRuntimeController.Question question(String type, long id) {
        return new UserAssistantRuntimeController.Question(type, id, "Summarize", "Visible text", List.of());
    }

    @Test
    void availabilityDoesNotReturnProviderSettingsOrCredential() {
        var response = controller.availability(1L, principal);
        assertTrue(response.enabled());
        assertEquals("Helper", response.name());
        assertEquals(Map.of("form", List.of(10L), "dataset", List.of(10L)), response.resources());
        assertTrue(response.resourceCapabilities().get("form").contains("formSummarize"));
        assertTrue(response.resourceCapabilities().get("start").contains("startRead"));
        assertFalse(response.toString().contains("secret"));
        settings(false, true, List.of(10L));
        var disabled = controller.availability(1L, principal);
        assertFalse(disabled.enabled());
        assertEquals(Map.of(), disabled.resources());
    }

    @Test
    void rejectsUnverifiedOrUnapprovedUsersBeforeLoadingConfiguration() {
        user.setStatus("pending");
        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(ResponseStatusException.class, () -> controller.availability(1L, principal)).getStatusCode());
        verifyNoInteractions(configs);
        assertThrows(ResponseStatusException.class, () -> controller.availability(3L, principal));
    }

    @Test
    void verifiesNormalRuntimeUserByAppOwnedUserRecordWhenPrincipalAppIdIsDifferent() {
        var principalWithoutMatchingAppId = new UserPrincipal(
                2L, "user@example.test", "", 999L, null, List.of());
        assertTrue(controller.availability(1L, principalWithoutMatchingAppId).enabled());
    }

    @Test
    void deniesAppUnderMaintenance() {
        app.setLive(false);
        assertThrows(ResponseStatusException.class, () -> controller.availability(1L, principal));
        verifyNoInteractions(configs);
    }

    @Test
    void allowsVerifiedCreatorImpersonationDuringPreview() {
        app.setLive(false);
        app.setEmail("owner@example.test");
        var authentication = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
        authentication.setDetails(Map.of("isImpersonation", true, "impersonatorEmail", "owner@example.test"));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        assertTrue(controller.availability(1L, principal).enabled());
    }

    @Test
    void allowsNormalCreatorAccessToDevApp() {
        app.setLive(false);
        app.setEmail("user@example.test");
        assertTrue(controller.availability(1L, principal).enabled());
    }

    @Test
    void allowsCreatorPreviewGhostUserDuringPreview() {
        app.setLive(false);
        app.setEmail("owner@example.test");
        var ghost = new UserPrincipal(-1L, "ghost@example.test", "", 1L, null, List.of());
        var authentication = new UsernamePasswordAuthenticationToken(ghost, null, ghost.getAuthorities());
        authentication.setDetails(Map.of("isImpersonation", true, "impersonatorEmail", "owner@example.test"));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        assertTrue(controller.availability(1L, ghost).enabled());
    }

    @Test
    void rejectsDisabledCapabilitiesAndOutOfScopeResourcesBeforeAccessingModel() {
        settings(true, false, List.of(10L));
        assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, question("form", 10L)));
        settings(true, true, List.of(11L));
        assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, question("form", 10L)));
        verifyNoInteractions(forms, models);
    }

    @Test
    void rejectsRestrictedFormWhenOnlyDynamicAuthorizationMightGrantAccess() {
        Form form = new Form();
        form.setAppId(1L);
        form.setAccessList(List.of(8L));
        form.setX(mapper.valueToTree(Map.of("restrictAccess", true, "accessByCond", "return true")));
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, question("form", 10L)));
        verifyNoInteractions(models);
    }

    @Test
    void allowsRestrictedAddWithoutGroupsAcrossIntentExtractionAndVerification() {
        var settings = new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model", Map.of("formFill", true, "formSummarize", true),
                Map.of("form", List.of(10L)));
        config.setConfig(mapper.valueToTree(settings));
        Form form = new Form();
        form.setAppId(1L);
        form.setX(mapper.valueToTree(Map.of("restrictAccess", true)));
        form.setAccessList(List.of());
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        var schema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        schema.putObject("properties").putObject("name").put("type", "string");
        when(formSchema.schema(10L, "add", null, principal.getEmail(), true)).thenReturn(schema);
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("{\"intent\":\"fill\"}")).build(),
                ChatResponse.builder().aiMessage(AiMessage.from("{\"data\":{\"name\":\"Alice\"}}")).build());
        assertEquals("fill", controller.formIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.FormIntentRequest("Fill", "add", null)).intent());
        var data = controller.extractForm(1L, 10L, principal,
                new UserAssistantRuntimeController.FormExtraction("add", null, "Fill"));
        assertEquals(data.data(), controller.verifyForm(1L, 10L, principal,
                new UserAssistantRuntimeController.FormApply("add", null, data.data())).data());
        when(models.createChatModel(any(), isNull())).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder().aiMessage(AiMessage.from("Answer")).build());
        assertEquals("Answer", controller.chat(1L, principal, new UserAssistantRuntimeController.Question(
                "form", 10L, "Help", "", List.of(), false, null, "add", null)).answer());
        assertThrows(ResponseStatusException.class, () -> controller.formIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.FormIntentRequest("Fill", "edit", 55L)));
        assertThrows(ResponseStatusException.class, () -> controller.formIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.FormIntentRequest("Fill", "add", 55L)));
        form.setAccessList(List.of(8L));
        assertThrows(ResponseStatusException.class, () -> controller.formIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.FormIntentRequest("Fill", "add", null)));
        form.setAccessList(List.of());
        form.setAppId(2L);
        assertThrows(ResponseStatusException.class, () -> controller.formIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.FormIntentRequest("Fill", "add", null)));
        verify(model, times(3)).chat(any(ChatRequest.class));
    }

    @Test
    void restrictedOwnerEditRequiresConfiguredOwnerAccessAndVerifiedEntry() {
        var settings = new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model", Map.of("formFill", true), Map.of("form", List.of(10L)));
        config.setConfig(mapper.valueToTree(settings));
        Form form = new Form();
        form.setAppId(1L);
        form.setAccessList(List.of(8L));
        form.setX(mapper.valueToTree(Map.of("restrictAccess", true, "accessByUser", true)));
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(formSchema.isEntryOwner(10L, 55L, principal.getEmail())).thenReturn(true);
        var schema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        schema.putObject("properties").putObject("name").put("type", "string");
        when(formSchema.schema(10L, "edit", 55L, principal.getEmail(), true)).thenReturn(schema);
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("{\"intent\":\"fill\"}")).build(),
                ChatResponse.builder().aiMessage(AiMessage.from("{\"data\":{\"name\":\"Alice\"}}")).build());
        assertEquals("fill", controller.formIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.FormIntentRequest("Fill", "edit", 55L)).intent());
        var data = controller.extractForm(1L, 10L, principal,
                new UserAssistantRuntimeController.FormExtraction("edit", 55L, "Fill"));
        assertEquals(data.data(), controller.verifyForm(1L, 10L, principal,
                new UserAssistantRuntimeController.FormApply("edit", 55L, data.data())).data());
        assertThrows(ResponseStatusException.class, () -> controller.formIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.FormIntentRequest("Fill", "edit", 56L)));
        form.setX(mapper.valueToTree(Map.of("restrictAccess", true, "accessByCond", "return true")));
        assertThrows(ResponseStatusException.class, () -> controller.formIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.FormIntentRequest("Fill", "edit", 55L)));
        assertThrows(ResponseStatusException.class, () -> controller.verifyForm(1L, 10L, principal,
                new UserAssistantRuntimeController.FormApply("edit", 55L, data.data())));
        verify(model, times(2)).chat(any(ChatRequest.class));
    }

    @Test
    void restrictedViewAllowsOnlyConfiguredAndVerifiedOwnerOrApprover() {
        Form form = new Form();
        form.setAppId(1L);
        form.setAccessList(List.of(8L));
        form.setX(mapper.valueToTree(Map.of("restrictAccess", true, "accessByUser", true, "accessByApprover", true)));
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(formSchema.isEntryOwner(10L, 55L, principal.getEmail())).thenReturn(true);
        when(formSchema.isEntryApprover(10L, 56L, principal.getEmail())).thenReturn(true);
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), isNull())).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder().aiMessage(AiMessage.from("Answer")).build());
        var owner = new UserAssistantRuntimeController.Question("form", 10L, "Help", "", List.of(), false, null, "view", 55L);
        var approver = new UserAssistantRuntimeController.Question("form", 10L, "Help", "", List.of(), false, null, "view", 56L);
        assertEquals("Answer", controller.chat(1L, principal, owner).answer());
        assertEquals("Answer", controller.chat(1L, principal, approver).answer());
        var other = new UserAssistantRuntimeController.Question("form", 10L, "Help", "", List.of(), false, null, "view", 57L);
        assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, other));
        form.setX(mapper.valueToTree(Map.of("restrictAccess", true)));
        assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, owner));
        assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, approver));
        form.setX(mapper.valueToTree(Map.of("restrictAccess", true, "accessByUser", true)));
        assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, approver));
        form.setAppId(2L);
        assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, owner));
        verify(model, times(2)).chat(any(ChatRequest.class));
    }

    @Test
    void rejectsDatasetFromAnotherAppEvenWhenSelected() {
        Dataset dataset = new Dataset();
        dataset.setAppId(3L);
        when(datasets.findById(10L)).thenReturn(Optional.of(dataset));
        assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, question("dataset", 10L)));
        verifyNoInteractions(models);
    }

    private Form datasetForAssistant() {
        var settings = new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model",
                Map.of("datasetAdd", true, "datasetImport", true, "datasetList", true),
                Map.of("dataset", List.of(10L)));
        config.setConfig(mapper.valueToTree(settings));
        Form form = new Form();
        form.setId(20L);
        form.setAppId(1L);
        form.setCanSave(true);
        Dataset dataset = new Dataset();
        dataset.setAppId(1L);
        dataset.setX(mapper.valueToTree(Map.of("canAdd", true)));
        dataset.setForm(form);
        when(datasets.findById(10L)).thenReturn(Optional.of(dataset));
        when(forms.findById(20L)).thenReturn(Optional.of(form));
        var schema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        schema.putObject("properties").putObject("name").put("type", "string");
        when(formSchema.schema(20L, "add", null, principal.getEmail())).thenReturn(schema);
        return form;
    }

    @Test
    void extractsAndSavesReviewedDatasetEntriesAsDrafts() throws Exception {
        datasetForAssistant();
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("{\"intent\":\"add\"}")).build(),
                ChatResponse.builder().aiMessage(AiMessage.from("{\"entries\":[{\"name\":\"Alice\"}]}")).build());
        assertEquals("add", controller.datasetIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetIntentRequest("Add Alice", false)).intent());
        var extracted = controller.extractDataset(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetExtraction("Add Alice", false, false, null));
        assertEquals(20L, extracted.formId());
        assertEquals("Alice", extracted.entries().get(0).path("name").asText());
        verifyNoInteractions(entryService);
        assertEquals(1, controller.saveDataset(1L, 10L, principal, extracted).saved());
        ArgumentCaptor<Entry> entry = ArgumentCaptor.forClass(Entry.class);
        verify(entryService).save(eq(20L), entry.capture(), isNull(), eq(principal.getEmail()), eq(true));
        assertNull(entry.getValue().getId());
        assertEquals(principal.getEmail(), entry.getValue().getEmail());
        assertEquals("Alice", entry.getValue().getData().path("name").asText());
    }

    @Test
    void datasetImportReportsPartialSaveAndStopsOnFailure() throws Exception {
        datasetForAssistant();
        List<JsonNode> entries = List.of(mapper.valueToTree(Map.of("name", "Alice")),
                mapper.valueToTree(Map.of("name", "Bob")), mapper.valueToTree(Map.of("name", "Carol")));
        when(entryService.save(eq(20L), any(Entry.class), isNull(), eq(principal.getEmail()), eq(true)))
                .thenReturn(new Entry()).thenThrow(new IllegalStateException("save failed"));

        var error = assertThrows(ResponseStatusException.class, () -> controller.saveDataset(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetEntries(true, 20L, entries)));
        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertTrue(error.getReason().contains("1 entries were saved"));
        assertTrue(error.getReason().contains("Another entry may also have been saved"));
        verify(entryService, times(2)).save(eq(20L), any(Entry.class), isNull(), eq(principal.getEmail()), eq(true));
    }

    @Test
    void datasetSaveRechecksCapabilitiesAccessAndEveryEntryBeforeWriting() throws Exception {
        Form form = datasetForAssistant();
        var valid = mapper.valueToTree(Map.of("name", "Alice"));
        var invalid = mapper.valueToTree(Map.of("name", "Bob", "secret", "bad"));
        var importRequest = new UserAssistantRuntimeController.DatasetEntries(true, 20L, List.of(valid, invalid));
        assertThrows(ResponseStatusException.class, () -> controller.saveDataset(1L, 10L, principal, importRequest));
        var tooMany = new UserAssistantRuntimeController.DatasetEntries(false, 20L, List.of(valid, valid));
        assertThrows(ResponseStatusException.class, () -> controller.saveDataset(1L, 10L, principal, tooMany));
        var wrongForm = new UserAssistantRuntimeController.DatasetEntries(false, 21L, List.of(valid));
        assertThrows(ResponseStatusException.class, () -> controller.saveDataset(1L, 10L, principal, wrongForm));
        var validRequest = new UserAssistantRuntimeController.DatasetEntries(false, 20L, List.of(valid));
        form.setX(mapper.valueToTree(Map.of("restrictAccess", true)));
        form.setAccessList(List.of(8L));
        assertThrows(ResponseStatusException.class, () -> controller.saveDataset(1L, 10L, principal, validRequest));
        form.setAccessList(List.of(7L));
        form.setValidateSave(true);
        when(formService.getJsonSchema(form)).thenReturn(
                "{\"type\":\"object\",\"required\":[\"name\",\"requiredField\"],\"properties\":{\"name\":{\"type\":\"string\"}}}");
        assertThrows(ResponseStatusException.class, () -> controller.saveDataset(1L, 10L, principal, validRequest));
        verifyNoInteractions(entryService);
    }

    @Test
    void datasetAddRejectsDisabledConditionsPreviousFormsAndPrivacy() throws Exception {
        Form form = datasetForAssistant();
        Dataset dataset = datasets.findById(10L).orElseThrow();
        var request = new UserAssistantRuntimeController.DatasetEntries(false, 20L,
                List.of(mapper.valueToTree(Map.of("name", "Alice"))));
        dataset.setX(mapper.valueToTree(Map.of("canAdd", false)));
        assertThrows(ResponseStatusException.class, () -> controller.saveDataset(1L, 10L, principal, request));
        dataset.setX(mapper.valueToTree(Map.of("canAdd", true, "addPre", "$user$.enabled")));
        assertThrows(ResponseStatusException.class, () -> controller.saveDataset(1L, 10L, principal, request));
        dataset.setX(mapper.valueToTree(Map.of("canAdd", true)));
        form.setPrev(new Form());
        assertThrows(ResponseStatusException.class, () -> controller.saveDataset(1L, 10L, principal, request));
        form.setPrev(null);
        app.setX(mapper.valueToTree(Map.of("leapPrivacyV1", Map.of("enabled", true, "formIds", List.of(20)))));
        assertThrows(ResponseStatusException.class, () -> controller.saveDataset(1L, 10L, principal, request));
        verifyNoInteractions(entryService);
    }

    @Test
    void datasetAddRejectsFieldsWithClientSideDefaultsOrPostActions() {
        Form form = datasetForAssistant();
        Item field = new Item();
        form.getItems().put("name", field);
        var request = new UserAssistantRuntimeController.DatasetEntries(false, 20L,
                List.of(mapper.valueToTree(Map.of("name", "Alice"))));
        field.setX(mapper.valueToTree(Map.of("dyn_default", "getDefault()")));
        assertThrows(ResponseStatusException.class, () -> controller.saveDataset(1L, 10L, principal, request));
        field.setX(null);
        field.setPost("updateOtherFields()");
        assertThrows(ResponseStatusException.class, () -> controller.saveDataset(1L, 10L, principal, request));
        verifyNoInteractions(entryService);
    }

    @Test
    void datasetImportCapabilityAndResourceScopeAreIndependentlyEnforced() throws Exception {
        datasetForAssistant();
        var settings = new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model", Map.of("datasetAdd", true),
                Map.of("dataset", List.of(10L)));
        config.setConfig(mapper.valueToTree(settings));
        List<JsonNode> entries = List.of(mapper.valueToTree(Map.of("name", "Alice")));
        var request = new UserAssistantRuntimeController.DatasetEntries(true, 20L, entries);
        assertThrows(ResponseStatusException.class, () -> controller.saveDataset(1L, 10L, principal, request));
        assertThrows(ResponseStatusException.class, () -> controller.saveDataset(1L, 11L, principal,
                new UserAssistantRuntimeController.DatasetEntries(false, 20L, entries)));
        verifyNoInteractions(entryService);
    }

    @Test
    void datasetIntentReportsEditAndRemoveOnlyWhenTheirCapabilitiesAreEnabled() {
        datasetForAssistant();
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("{\"intent\":\"edit\"}")).build());
        config.setConfig(mapper.valueToTree(new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model",
                Map.of("datasetAdd", true, "datasetEdit", true, "datasetRemove", true),
                Map.of("dataset", List.of(10L)))));
        assertEquals("edit", controller.datasetIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetIntentRequest("rename the entry", false)).intent());

        var request = ArgumentCaptor.forClass(ChatRequest.class);
        verify(model).chat(request.capture());
        String system = request.getValue().messages().get(0).toString();
        assertTrue(system.contains("add"));
        assertTrue(system.contains("edit"));
        assertTrue(system.contains("remove"));

        config.setConfig(mapper.valueToTree(new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model", Map.of("datasetAdd", true),
                Map.of("dataset", List.of(10L)))));
        var error = assertThrows(ResponseStatusException.class, () -> controller.datasetIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetIntentRequest("rename the entry", false)));
        assertEquals(HttpStatus.BAD_GATEWAY, error.getStatusCode());

        config.setConfig(mapper.valueToTree(new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model", Map.of("datasetList", true),
                Map.of("dataset", List.of(10L)))));
        assertThrows(ResponseStatusException.class, () -> controller.datasetIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetIntentRequest("rename the entry", false)));
    }

    @Test
    void datasetEditExtractsFromVerifiedVisibleCandidatesOnly() {
        datasetForChange(true, true);
        var item = new com.benzourry.leap.model.DatasetItem();
        item.setCode("name");
        datasets.findById(10L).orElseThrow().setItems(List.of(item));
        when(formSchema.findEditableEntry(20L, 100L, principal.getEmail()))
                .thenReturn(datasetEntry(100L, Map.of("name", "Alice")));
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder()
                .aiMessage(AiMessage.from("{\"entryId\":100,\"data\":{\"name\":\"Alicia\"}}")).build());

        var change = controller.extractDatasetEdit(1L, 10L, principal, new UserAssistantRuntimeController
                .DatasetChangeRequest("rename Alice to Alicia", List.of(
                        new UserAssistantRuntimeController.DatasetCandidate(100L, "Alice"),
                        new UserAssistantRuntimeController.DatasetCandidate(200L, "#200"))));
        assertEquals(100L, change.entryId());
        assertEquals("Alicia", change.data().path("name").asText());

        var request = ArgumentCaptor.forClass(ChatRequest.class);
        verify(model).chat(request.capture());
        assertTrue(request.getValue().messages().get(0).toString().contains("\"label\":\"Alice\""));

        assertThrows(ResponseStatusException.class, () -> controller.extractDatasetEdit(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetChangeRequest("rename", List.of())));
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder()
                .aiMessage(AiMessage.from("{\"entryId\":999,\"data\":{\"name\":\"Alicia\"}}")).build());
        assertThrows(ResponseStatusException.class, () -> controller.extractDatasetEdit(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetChangeRequest("rename", List.of(
                        new UserAssistantRuntimeController.DatasetCandidate(100L, "Alice")))));
    }

    @Test
    void datasetEditAppliesValidatedMergeAndRejectsUnverifiedEntries() throws Exception {
        Form form = datasetForChange(true, true);
        Entry entry = datasetEntry(100L, Map.of("name", "Alice", "age", 30));
        when(formSchema.findFormEntry(20L, 100L)).thenReturn(entry);

        assertEquals(1, controller.applyDatasetEdit(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetApply(100L, mapper.valueToTree(Map.of("age", 31)))).saved());

        var saved = ArgumentCaptor.forClass(Entry.class);
        verify(entryService).save(eq(20L), saved.capture(), isNull(), eq(principal.getEmail()), eq(true));
        assertEquals(100L, saved.getValue().getId());
        assertEquals("Alice", saved.getValue().getData().path("name").asText());
        assertEquals(31, saved.getValue().getData().path("age").asInt());

        assertThrows(ResponseStatusException.class, () -> controller.applyDatasetEdit(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetApply(100L, mapper.valueToTree(Map.of("age", "old")))));

        when(formSchema.findFormEntry(20L, 200L)).thenReturn(null);
        when(formSchema.schema(20L, "edit", 200L, principal.getEmail())).thenThrow(new ResponseStatusException(
                HttpStatus.FORBIDDEN, "Entry editing access cannot be verified."));
        assertThrows(ResponseStatusException.class, () -> controller.applyDatasetEdit(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetApply(200L, mapper.valueToTree(Map.of("age", 31)))));

        when(formSchema.schema(20L, "edit", 300L, principal.getEmail())).thenThrow(new ResponseStatusException(
                HttpStatus.FORBIDDEN, "Entry editing access cannot be verified."));
        assertThrows(ResponseStatusException.class, () -> controller.applyDatasetEdit(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetApply(300L, mapper.valueToTree(Map.of("age", 31)))));

        form.setValidateSave(true);
        when(formService.getJsonSchema(form)).thenReturn(
                "{\"type\":\"object\",\"required\":[\"name\"],\"properties\":{\"name\":{\"type\":\"string\"}}}");
        entry.setData(mapper.valueToTree(Map.of("age", 30)));
        assertThrows(ResponseStatusException.class, () -> controller.applyDatasetEdit(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetApply(100L, mapper.valueToTree(Map.of("age", 31)))));
        verify(entryService, times(1)).save(eq(20L), any(Entry.class), isNull(), eq(principal.getEmail()), eq(true));
    }

    @Test
    void datasetRemoveDeletesOnlyVerifiedOwnedEntries() throws Exception {
        datasetForChange(true, true);
        when(formSchema.findChangeableEntry(20L, 100L, principal.getEmail()))
                .thenReturn(datasetEntry(100L, Map.of("name", "Alice")));

        assertEquals(1, controller.applyDatasetRemoval(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetRemove(100L)).saved());
        verify(entryService).deleteEntry(100L, principal.getEmail());

        when(formSchema.findChangeableEntry(20L, 200L, principal.getEmail())).thenReturn(null);
        assertThrows(ResponseStatusException.class, () -> controller.applyDatasetRemoval(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetRemove(200L)));
        verify(entryService, never()).deleteEntry(eq(200L), anyString());

        datasetForChange(true, false);
        assertThrows(ResponseStatusException.class, () -> controller.applyDatasetRemoval(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetRemove(100L)));
        verify(entryService, times(1)).deleteEntry(anyLong(), anyString());
    }

    @Test
    void datasetRemoveExtractsTheCandidateChosenByTheAssistant() {
        datasetForChange(true, true);
        when(formSchema.findChangeableEntry(20L, 100L, principal.getEmail()))
                .thenReturn(datasetEntry(100L, Map.of("name", "Alice")));
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("{\"entryId\":100}")).build());

        var removal = controller.extractDatasetRemoval(1L, 10L, principal, new UserAssistantRuntimeController
                .DatasetChangeRequest("delete Alice", List.of(
                        new UserAssistantRuntimeController.DatasetCandidate(100L, "Alice"))));
        assertEquals(100L, removal.entryId());
    }

    @Test
    void datasetEditAndRemoveRejectDisabledConditionsAndUnverifiableForms() {
        Form form = datasetForChange(true, true);
        Dataset dataset = datasets.findById(10L).orElseThrow();
        dataset.setX(mapper.valueToTree(Map.of("canAdd", true, "editPre", "$user$.disabled")));
        assertThrows(ResponseStatusException.class, () -> controller.extractDatasetEdit(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetChangeRequest("rename", List.of(
                        new UserAssistantRuntimeController.DatasetCandidate(100L, "Alice")))));
        dataset.setX(mapper.valueToTree(Map.of("canAdd", true, "deletePre", "$user$.disabled")));
        assertThrows(ResponseStatusException.class, () -> controller.applyDatasetRemoval(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetRemove(100L)));
        dataset.setX(mapper.valueToTree(Map.of("canAdd", true)));
        form.setCanEdit(false);
        assertThrows(ResponseStatusException.class, () -> controller.extractDatasetEdit(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetChangeRequest("rename", List.of(
                        new UserAssistantRuntimeController.DatasetCandidate(100L, "Alice")))));
        form.setCanEdit(true);
        dataset.setForm(null);
        assertThrows(ResponseStatusException.class, () -> controller.applyDatasetRemoval(1L, 10L, principal,
                new UserAssistantRuntimeController.DatasetRemove(100L)));
        verifyNoInteractions(entryService, models);
    }

    private Form datasetForChange(boolean canEdit, boolean canRemove) {
        Form form = datasetForAssistant();
        form.setCanEdit(canEdit);
        config.setConfig(mapper.valueToTree(new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model",
                Map.of("datasetAdd", true, "datasetEdit", canEdit, "datasetRemove", canRemove),
                Map.of("dataset", List.of(10L)))));
        when(formSchema.schema(20L, "edit", null, principal.getEmail())).thenReturn(editSchema());
        when(formSchema.schema(20L, "edit", 100L, principal.getEmail())).thenReturn(editSchema());
        return form;
    }

    private com.fasterxml.jackson.databind.node.ObjectNode editSchema() {
        var schema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        var properties = schema.putObject("properties");
        properties.putObject("name").put("type", "string");
        properties.putObject("age").put("type", "number");
        return schema;
    }

    private Entry datasetEntry(long id, Map<String, Object> data) {
        Entry entry = new Entry();
        entry.setId(id);
        entry.setEmail(principal.getEmail());
        entry.setCurrentStatus(Entry.STATUS_DRAFTED);
        entry.setData(mapper.valueToTree(data));
        return entry;
    }

    @Test
    void rejectsUnmatchedDashboardAndRestrictedScreenGroups() {
        var settings = new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model",
                Map.of("dashboardSummarize", true, "screenRead", true),
                Map.of("dashboard", List.of(10L), "screen", List.of(10L)));
        config.setConfig(mapper.valueToTree(settings));
        Dashboard dashboard = new Dashboard();
        dashboard.setAppId(1L);
        dashboard.setAccessList(List.of(8L));
        when(dashboards.findById(10L)).thenReturn(Optional.of(dashboard));
        Screen screen = new Screen();
        screen.setAppId(1L);
        screen.setAccessList(List.of(8L));
        screen.setData(mapper.valueToTree(Map.of("restrictAccess", true, "accessByCond", "return true")));
        when(screens.findById(10L)).thenReturn(Optional.of(screen));
        assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, question("dashboard", 10L)));
        assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, question("screen", 10L)));
        verifyNoInteractions(models);
    }

    @Test
    void answersOnlyAfterCheckingResourceAndGroup() {
        Form form = new Form();
        form.setAppId(1L);
        form.setAccessList(List.of(7L));
        form.setX(mapper.valueToTree(Map.of("restrictAccess", true)));
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), isNull())).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder().aiMessage(AiMessage.from("Answer")).build());
        assertEquals("Answer", controller.chat(1L, principal, question("form", 10L)).answer());
        verify(model).chat(any(ChatRequest.class));
    }

    @Test
    void navigationUsesTheRouteTemplatesStoredInTheCatalog() {
        var settings = new UserAssistantConfigController.Settings(true, "Helper", "Welcome", "",
                "https://example.test/v1", "model",
                Map.of("resourceSearch", true, "resourceNavigate", true),
                Map.of("form", List.of(10L)));
        config.setConfig(mapper.valueToTree(settings));
        Form form = new Form();
        form.setAppId(1L);
        form.setTitle("Leave form");
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder()
                .aiMessage(AiMessage.from("""
                        {"navigation":true,"targetType":"form","targetId":10,
                         "route":"/form/10/add","searchText":""}
                        """)).build());

        var plan = controller.searchNavigation(1L, principal,
                new UserAssistantRuntimeController.NavigationRequest("add a new leave entry"), null);

        assertTrue(plan.navigation());
        assertEquals(1, plan.matches().size());
        assertEquals("/form/10/add", plan.matches().get(0).route());
        assertEquals("Create a new entry", plan.matches().get(0).destination());

        ArgumentCaptor<ChatRequest> request = ArgumentCaptor.forClass(ChatRequest.class);
        verify(model).chat(request.capture());
        String candidates = ((SystemMessage) request.getValue().messages().get(0)).text();
        assertTrue(candidates.contains("\"/form/10/add\""), candidates);
        assertTrue(candidates.contains("\"/form/10/view\""), candidates);
        assertFalse(candidates.contains("/run/1/"), candidates);
    }

    private void navigationResources(Map<String, Boolean> capabilities, Map<String, List<Long>> resources) {
        config.setConfig(mapper.valueToTree(new UserAssistantConfigController.Settings(true, "Helper", "Welcome", "",
                "https://example.test/v1", "model", capabilities, resources)));
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
    }

    private void naviMenuItem(String type, long screenId, String title) {
        NaviItem item = new NaviItem();
        item.setType(type);
        item.setScreenId(screenId);
        item.setTitle(title);
        NaviGroup group = new NaviGroup();
        group.setItems(List.of(item));
        when(naviGroups.findByAppIdWithItems(1L)).thenReturn(List.of(group));
    }

    private String capturedNavigationCandidates() {
        ArgumentCaptor<ChatRequest> request = ArgumentCaptor.forClass(ChatRequest.class);
        verify(model).chat(request.capture());
        return ((SystemMessage) request.getValue().messages().get(0)).text();
    }

    @Test
    void navigationFollowsTheMenuLabelInsteadOfASimilarDataset() {
        navigationResources(Map.of("resourceSearch", true, "resourceNavigate", true),
                Map.of("form", List.of(10L), "dataset", List.of(20L)));
        Form form = new Form();
        form.setAppId(1L);
        form.setTitle("Permohonan");
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        Dataset dataset = new Dataset();
        dataset.setAppId(1L);
        dataset.setTitle("test");
        when(datasets.findById(20L)).thenReturn(Optional.of(dataset));
        naviMenuItem("form", 10L, "maklumat permohonan");
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder()
                .aiMessage(AiMessage.from("""
                        {"navigation":true,"targetType":"dataset","targetId":20,
                         "route":"/dataset/20","searchText":"permohonan"}
                        """)).build());

        var plan = controller.searchNavigation(1L, principal,
                new UserAssistantRuntimeController.NavigationRequest("open maklumat permohonan"), null);

        assertTrue(plan.navigation());
        assertEquals(1, plan.matches().size());
        assertEquals("form", plan.matches().get(0).type());
        assertEquals(10L, plan.matches().get(0).id());
        assertEquals("/form/10/view", plan.matches().get(0).route());
        String candidates = capturedNavigationCandidates();
        assertTrue(candidates.contains("\"maklumat permohonan\""), candidates);
        verifyNoInteractions(entryService);
    }

    @Test
    void navigationKeepsOnlyTheResourceTypeTheRequestNames() {
        navigationResources(Map.of("resourceSearch", true, "resourceNavigate", true),
                Map.of("form", List.of(10L), "dataset", List.of(20L)));
        Form form = new Form();
        form.setAppId(1L);
        form.setTitle("Leave form");
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        Dataset dataset = new Dataset();
        dataset.setAppId(1L);
        dataset.setTitle("Leave");
        when(datasets.findById(20L)).thenReturn(Optional.of(dataset));
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder()
                .aiMessage(AiMessage.from("""
                        {"navigation":true,"targetType":"dataset","targetId":20,
                         "route":"/dataset/20","searchText":""}
                        """)).build());

        var plan = controller.searchNavigation(1L, principal,
                new UserAssistantRuntimeController.NavigationRequest("open the leave form"), null);

        assertTrue(plan.navigation());
        assertTrue(plan.matches().isEmpty());
        String candidates = capturedNavigationCandidates();
        assertTrue(candidates.contains("resource type form"), candidates);
        assertFalse(candidates.contains("/dataset/20"), candidates);
    }

    @Test
    void navigationDropsUnopenableResourcesAndStillPlans() {
        navigationResources(Map.of("resourceSearch", true, "resourceNavigate", true),
                Map.of("form", List.of(10L, 11L)));
        Form allowed = new Form();
        allowed.setAppId(1L);
        allowed.setTitle("Leave form");
        when(forms.findById(10L)).thenReturn(Optional.of(allowed));
        Form restricted = new Form();
        restricted.setAppId(1L);
        restricted.setTitle("Secret form");
        restricted.setAccessList(List.of(99L));
        restricted.setX(mapper.valueToTree(Map.of("restrictAccess", true)));
        when(forms.findById(11L)).thenReturn(Optional.of(restricted));
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder()
                .aiMessage(AiMessage.from("""
                        {"navigation":true,"targetType":"form","targetId":10,
                         "route":"/form/10/view","searchText":""}
                        """)).build());

        var plan = controller.searchNavigation(1L, principal,
                new UserAssistantRuntimeController.NavigationRequest("open the leave form"), null);

        assertEquals(1, plan.matches().size());
        assertEquals("/form/10/view", plan.matches().get(0).route());
        String candidates = capturedNavigationCandidates();
        assertTrue(candidates.contains("/form/10/view"), candidates);
        assertFalse(candidates.contains("/form/11/view"), candidates);
    }

    @Test
    void navigationRejectsARouteThatNoCandidateDeclares() {
        navigationResources(Map.of("resourceSearch", true, "resourceNavigate", true),
                Map.of("form", List.of(10L)));
        Form form = new Form();
        form.setAppId(1L);
        form.setTitle("Leave form");
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder()
                .aiMessage(AiMessage.from("""
                        {"navigation":true,"targetType":"form","targetId":10,
                         "route":"/form/10/submit","searchText":""}
                        """)).build());

        var plan = controller.searchNavigation(1L, principal,
                new UserAssistantRuntimeController.NavigationRequest("submit the leave form"), null);

        assertTrue(plan.navigation());
        assertTrue(plan.matches().isEmpty());
    }

    @Test
    void attachmentChatExtractsPdfAndRejectsInvalidFilesBeforeProvider() throws Exception {
        Form form = new Form();
        form.setAppId(1L);
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), isNull())).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder().aiMessage(AiMessage.from("Answer")).build());
        var bytes = new ByteArrayOutputStream();
        var document = new Document();
        var writer = PdfWriter.getInstance(document, bytes);
        document.open();
        document.add(new Paragraph("Name:"));
        var visible = PdfAnnotation.createFreeText(writer, new Rectangle(100, 700, 300, 720),
                "Example Person", writer.getDirectContent());
        writer.addAnnotation(visible);
        var hidden = PdfAnnotation.createFreeText(writer, new Rectangle(100, 650, 300, 670),
                "Hidden information", writer.getDirectContent());
        hidden.setFlags(PdfAnnotation.FLAGS_HIDDEN);
        writer.addAnnotation(hidden);
        writer.addAnnotation(PdfAnnotation.createText(writer, new Rectangle(100, 600, 120, 620),
                "Comment", "Private comment", false, null));
        document.close();
        var pdf = new AssistantDtos.Attachment("document.pdf", "application/pdf",
                Base64.getEncoder().encodeToString(bytes.toByteArray()));
        var image = new AssistantDtos.Attachment("image.png", "image/png", "aW1hZ2U=");
        controller.chat(1L, principal, new UserAssistantRuntimeController.Question(
                "form", 10L, "Summarize", "", List.of(), false, List.of(pdf, image)));
        var request = org.mockito.ArgumentCaptor.forClass(ChatRequest.class);
        verify(model).chat(request.capture());
        var content = ((UserMessage) request.getValue().messages().get(1)).contents();
        assertTrue(content.toString().contains("Name:"));
        assertTrue(content.toString().contains("Example Person"));
        assertFalse(content.toString().contains("Hidden information"));
        assertFalse(content.toString().contains("Private comment"));
        assertTrue(content.stream().anyMatch(ImageContent.class::isInstance));

        var invalid = new AssistantDtos.Attachment("bad.pdf", "application/pdf", "bm90IHBkZg==");
        var badRequest = new UserAssistantRuntimeController.Question("form", 10L, "Summarize", "", List.of(),
                false, List.of(invalid));
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, badRequest)).getStatusCode());
        verify(model, times(1)).chat(any(ChatRequest.class));
        settings(true, false, List.of(10L));
        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, badRequest)).getStatusCode());
    }

    @Test
    void rejectsTooManyOrTooLargeAttachmentsBeforeModelCall() {
        Form form = new Form();
        form.setAppId(1L);
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var image = new AssistantDtos.Attachment("image.png", "image/png", "aW1hZ2U=");
        var tooMany = new UserAssistantRuntimeController.Question("form", 10L, "Summarize", "", List.of(),
                false, List.of(image, image, image, image, image));
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, tooMany)).getStatusCode());
        var large = new AssistantDtos.Attachment("image.png", "image/png",
                Base64.getEncoder().encodeToString(new byte[3 * 1024 * 1024]));
        var tooLarge = new UserAssistantRuntimeController.Question("form", 10L, "Summarize", "", List.of(),
                false, List.of(large, large, large));
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, tooLarge)).getStatusCode());
        verify(models, never()).createChatModel(any(), isNull());
    }

    @Test
    void formAndLookupExtractionIncludeAttachmentsInAuthorizedModelRequests() {
        var settings = new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model", Map.of("formFill", true, "lookupImport", true),
                Map.of("form", List.of(10L), "lookup", List.of(10L)));
        config.setConfig(mapper.valueToTree(settings));
        Form form = new Form();
        form.setAppId(1L);
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        Lookup lookup = new Lookup();
        lookup.setAppId(1L);
        lookup.setSourceType("db");
        lookup.setAccessList(List.of(7L));
        when(lookups.findById(10L)).thenReturn(Optional.of(lookup));
        var schema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        schema.putObject("properties").putObject("name").put("type", "string");
        when(formSchema.schema(10L, "add", null, principal.getEmail(), true)).thenReturn(schema);
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("{\"data\":{\"name\":\"Alice\"}}")).build(),
                ChatResponse.builder().aiMessage(AiMessage.from("{\"entries\":[{\"code\":\"a\",\"name\":\"Alice\"}]}")).build());
        var image = new AssistantDtos.Attachment("image.png", "image/png", "aW1hZ2U=");
        controller.extractForm(1L, 10L, principal,
                new UserAssistantRuntimeController.FormExtraction("add", null, "Fill", false, List.of(image)));
        controller.extractLookup(1L, 10L, principal,
                new UserAssistantRuntimeController.LookupExtraction("Import", true, false, List.of(image)));
        var requests = org.mockito.ArgumentCaptor.forClass(ChatRequest.class);
        verify(model, times(2)).chat(requests.capture());
        for (var request : requests.getAllValues()) {
            assertTrue(((UserMessage) request.messages().get(1)).contents().stream().anyMatch(ImageContent.class::isInstance));
        }
        verifyNoInteractions(lookupService);
    }

    @Test
    void rejectsInvalidHistoryWithoutCallingProvider() {
        var question = new UserAssistantRuntimeController.Question("form", 10L, "Hello", "",
                List.of(new AssistantDtos.ChatMessage(null, "message")));
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class, () -> controller.chat(1L, principal, question)).getStatusCode());
        verifyNoInteractions(models);
    }

    @Test
    void acceptsOptInAndOlderRequestsWithoutProfileField() throws Exception {
        var oldRequest = mapper.readValue("{\"action\":\"add\",\"prompt\":\"fill\"}",
                UserAssistantRuntimeController.FormExtraction.class);
        var optedIn = mapper.readValue("{\"action\":\"add\",\"prompt\":\"fill\",\"includeProfile\":true}",
                UserAssistantRuntimeController.FormExtraction.class);
        var withFile = mapper.readValue("{\"action\":\"add\",\"prompt\":\"fill\",\"attachments\":"
                + "[{\"name\":\"photo.png\",\"mimeType\":\"image/png\",\"dataBase64\":\"aW1hZ2U=\"}]}",
                UserAssistantRuntimeController.FormExtraction.class);
        assertFalse(oldRequest.includeProfile());
        assertTrue(optedIn.includeProfile());
        assertEquals("photo.png", withFile.attachments().get(0).name());
    }

    private Lookup lookup(boolean canSave, boolean canImport) {
        return lookup(canSave, canImport, false, false);
    }

    private Lookup lookup(boolean canSave, boolean canImport, boolean canEdit, boolean canRemove) {
        var settings = new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model",
                Map.of("lookupSave", canSave, "lookupImport", canImport,
                        "lookupEdit", canEdit, "lookupRemove", canRemove),
                Map.of("lookup", List.of(10L)));
        config.setConfig(mapper.valueToTree(settings));
        Lookup lookup = new Lookup();
        lookup.setAppId(1L);
        lookup.setSourceType("db");
        lookup.setDataEnabled(true);
        lookup.setDataFields("age:number,category:options:A|B");
        lookup.setAccessList(List.of(7L));
        when(lookups.findById(10L)).thenReturn(Optional.of(lookup));
        return lookup;
    }

    @Test
    void lookupExtractRequiresCapabilityAndGroupBeforeModelCall() {
        Lookup lookup = lookup(false, true);
        assertThrows(ResponseStatusException.class, () -> controller.extractLookup(1L, 10L, principal,
                new UserAssistantRuntimeController.LookupExtraction("name", false)));
        lookup.setAccessList(List.of(8L));
        assertThrows(ResponseStatusException.class, () -> controller.extractLookup(1L, 10L, principal,
                new UserAssistantRuntimeController.LookupExtraction("name", true)));
        verifyNoInteractions(models, lookupService);
    }

    @Test
    void extractsAndSavesOnlyNewValidatedLookupEntries() {
        lookup(true, true);
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder()
                .aiMessage(AiMessage.from("{\"entries\":[{\"code\":\"a\",\"name\":\"Alice\",\"data\":{\"age\":30}}]}")).build());
        var entries = controller.extractLookup(1L, 10L, principal,
                new UserAssistantRuntimeController.LookupExtraction("Alice, age 30", false));
        assertEquals(1, entries.entries().size());
        assertEquals(1, controller.saveLookup(1L, 10L, principal, entries).saved());
        var saved = org.mockito.ArgumentCaptor.forClass(LookupEntry.class);
        verify(lookupService).saveLookupEntry(eq(10L), saved.capture());
        assertNull(saved.getValue().getId());
        assertEquals("Alice", saved.getValue().getName());
        assertEquals(30, saved.getValue().getData().get("age").asInt());
        assertEquals(1, saved.getValue().getEnabled());
    }

    @Test
    void rejectsWholeImportBeforeSavingWhenAnyEntryIsInvalid() {
        lookup(true, true);
        var good = mapper.valueToTree(Map.of("code", "a", "name", "Alice"));
        var bad = mapper.valueToTree(Map.of("code", "b", "name", "Bob", "data", Map.of("category", "wrong")));
        assertThrows(ResponseStatusException.class, () -> controller.saveLookup(1L, 10L, principal,
                new UserAssistantRuntimeController.LookupEntries(true, List.of(good, bad))));
        verifyNoInteractions(lookupService);
    }

    @Test
    void rejectsUpdatesAndExternalLookups() {
        Lookup lookup = lookup(true, true);
        var update = mapper.valueToTree(Map.of("id", 100, "code", "a", "name", "Alice"));
        assertThrows(ResponseStatusException.class, () -> controller.saveLookup(1L, 10L, principal,
                new UserAssistantRuntimeController.LookupEntries(false, List.of(update))));
        lookup.setSourceType("rest");
        assertThrows(ResponseStatusException.class, () -> controller.saveLookup(1L, 10L, principal,
                new UserAssistantRuntimeController.LookupEntries(false,
                        List.of(mapper.valueToTree(Map.of("code", "a", "name", "Alice"))))));
        verifyNoInteractions(lookupService);
    }

    @Test
    void lookupEditAppliesValidatedMergeAndRejectsForeignEntries() {
        lookup(true, true, true, true);
        LookupEntry entry = lookupEntry(100L, "Alice", "a");
        when(lookupService.findLookupEntry(10L, 100L)).thenReturn(entry);

        controller.applyLookupEdit(1L, 10L, principal,
                new UserAssistantRuntimeController.LookupApply(100L, "Alicia", null, null,
                        mapper.valueToTree(Map.of("age", 31))));

        var patch = ArgumentCaptor.forClass(JsonNode.class);
        verify(lookupService).updateLookupEntry(eq(100L), patch.capture());
        assertEquals("Alicia", patch.getValue().get("name").asText());
        assertEquals(31, patch.getValue().get("data").get("age").asInt());

        when(lookupService.findLookupEntry(10L, 200L)).thenReturn(null);
        assertThrows(ResponseStatusException.class, () -> controller.applyLookupEdit(1L, 10L, principal,
                new UserAssistantRuntimeController.LookupApply(200L, "Bob", null, null, null)));
        assertThrows(ResponseStatusException.class, () -> controller.applyLookupEdit(1L, 10L, principal,
                new UserAssistantRuntimeController.LookupApply(100L, "Bob", null, null,
                        mapper.valueToTree(Map.of("age", "old")))));
        verify(lookupService, times(1)).updateLookupEntry(any(), any());
    }

    @Test
    void lookupRemoveRequiresCapabilityAndBelongsToTheLookup() {
        lookup(true, true, false, true);
        when(lookupService.findLookupEntry(10L, 100L)).thenReturn(lookupEntry(100L, "Alice", "a"));

        controller.applyLookupRemoval(1L, 10L, principal,
                new UserAssistantRuntimeController.LookupRemove(100L));
        verify(lookupService).removeLookupEntry(100L);

        when(lookupService.findLookupEntry(10L, 200L)).thenReturn(null);
        assertThrows(ResponseStatusException.class, () -> controller.applyLookupRemoval(1L, 10L, principal,
                new UserAssistantRuntimeController.LookupRemove(200L)));
        verify(lookupService, never()).removeLookupEntry(200L);

        lookup(true, true, true, false);
        assertThrows(ResponseStatusException.class, () -> controller.applyLookupRemoval(1L, 10L, principal,
                new UserAssistantRuntimeController.LookupRemove(100L)));
        verify(lookupService, times(1)).removeLookupEntry(any());
    }

    private LookupEntry lookupEntry(long id, String name, String code) {
        LookupEntry entry = new LookupEntry();
        entry.setId(id);
        entry.setName(name);
        entry.setCode(code);
        return entry;
    }

    @Test
    void formValuesAreCheckedAgainstTheAllowedSchemaAgainBeforeApplying() {
        var settings = new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model",
                Map.of("formFill", true), Map.of("form", List.of(10L)));
        config.setConfig(mapper.valueToTree(settings));
        Form form = new Form();
        form.setAppId(1L);
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        var schema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        schema.putObject("properties").putObject("name").put("type", "string");
        when(formSchema.schema(10L, "add", null, principal.getEmail(), true)).thenReturn(schema);
        var valid = mapper.valueToTree(Map.of("name", "Alice"));
        assertEquals(valid, controller.verifyForm(1L, 10L, principal,
                new UserAssistantRuntimeController.FormApply("add", null, valid)).data());
        var invalid = mapper.valueToTree(Map.of("hidden", "secret"));
        assertThrows(ResponseStatusException.class, () -> controller.verifyForm(1L, 10L, principal,
                new UserAssistantRuntimeController.FormApply("add", null, invalid)));
        verifyNoInteractions(models);
    }

    @Test
    void sharesOnlyConfiguredSafeProfileFieldsAfterExplicitOptIn() {
        var settings = new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model", Map.of("formFill", true),
                Map.of("form", List.of(10L)), List.of("name", "email", "department", "access_token", "nested",
                        "staff.department", "realm_access.roles"));
        config.setConfig(mapper.valueToTree(settings));
        user.setName("Alice");
        user.setAttributes(mapper.valueToTree(Map.of("department", "Sales", "access_token", "private-token",
                "nested", Map.of("password", "private-password"),
                "staff", Map.of("department", "Engineering", "password", "private-staff-password"),
                "realm_access", Map.of("roles", List.of("auditor", "reviewer"),
                        "password", "private-nested-password",
                        "details", List.of(Map.of("name", "private-object-array"))),
                "unselected", "private-unselected")));
        Form form = new Form();
        form.setAppId(1L);
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        var schema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        schema.putObject("properties").putObject("name").put("type", "string");
        when(formSchema.schema(10L, "add", null, principal.getEmail(), true)).thenReturn(schema);
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder()
                .aiMessage(AiMessage.from("{\"data\":{\"name\":\"Alice\"}}")).build());

        controller.extractForm(1L, 10L, principal, new UserAssistantRuntimeController.FormExtraction("add", null, "Fill", false));
        controller.extractForm(1L, 10L, principal, new UserAssistantRuntimeController.FormExtraction("add", null, "Fill", true));
        var requests = org.mockito.ArgumentCaptor.forClass(ChatRequest.class);
        verify(model, times(2)).chat(requests.capture());
        String withoutProfile = requests.getAllValues().get(0).messages().toString();
        String withProfile = requests.getAllValues().get(1).messages().toString();
        assertFalse(withoutProfile.contains("user@example.test"));
        assertTrue(withProfile.contains("Alice"));
        assertTrue(withProfile.contains("user@example.test"));
        assertTrue(withProfile.contains("Sales"));
        assertTrue(withProfile.contains("Engineering"));
        assertTrue(withProfile.contains("auditor"));
        assertTrue(withProfile.contains("reviewer"));
        assertTrue(withProfile.contains("[\"auditor\",\"reviewer\"]"));
        assertFalse(withProfile.contains("private-token"));
        assertFalse(withProfile.contains("private-password"));
        assertFalse(withProfile.contains("private-staff-password"));
        assertFalse(withProfile.contains("private-nested-password"));
        assertFalse(withProfile.contains("private-object-array"));
        assertFalse(withProfile.contains("private-unselected"));
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder()
                .aiMessage(AiMessage.from("{\"data\":{}}")).build());
        var empty = assertThrows(ResponseStatusException.class, () -> controller.extractForm(1L, 10L, principal,
                new UserAssistantRuntimeController.FormExtraction("add", null, "Fill", false)));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, empty.getStatusCode());
    }

    @Test
    void acceptsAttributesPrefixedProfileFields() {
        var settings = new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model", Map.of("formFill", true),
                Map.of("form", List.of(10L)),
                List.of("name", "email", "attributes.departmentName", "user.attributes.extra.designation",
                        "attributes.extra.grade"));
        config.setConfig(mapper.valueToTree(settings));
        user.setName("Razif");
        user.setAttributes(mapper.valueToTree(Map.of(
                "departmentName", "Pusat Digital Tun Abg Hj Openg",
                "extra", Map.of("designation", "Pegawai Teknologi Maklumat", "grade", "F10",
                        "nationalId", "871206525333"))));
        Form form = new Form();
        form.setAppId(1L);
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        var schema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        schema.putObject("properties").putObject("name").put("type", "string");
        when(formSchema.schema(10L, "add", null, principal.getEmail(), true)).thenReturn(schema);
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder()
                .aiMessage(AiMessage.from("{\"data\":{\"name\":\"Razif\"}}")).build());

        controller.extractForm(1L, 10L, principal, new UserAssistantRuntimeController.FormExtraction("add", null, "Fill", true));
        String prompt = captureFormsRequests(1).get(0).messages().toString();
        assertTrue(prompt.contains("Pusat Digital Tun Abg Hj Openg"));
        assertTrue(prompt.contains("Pegawai Teknologi Maklumat"));
        assertTrue(prompt.contains("F10"));
        assertFalse(prompt.contains("871206525333"));
        assertTrue(prompt.contains("departmentName"));
        assertFalse(prompt.contains("attributes.departmentName"));
    }

    @Test
    void fallsBackToNameAndEmailWhenNoProfileFieldsAreConfigured() {
        var settings = new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model", Map.of("formFill", true),
                Map.of("form", List.of(10L)), List.of());
        config.setConfig(mapper.valueToTree(settings));
        user.setName("Alice");
        user.setEmail("user@example.test");
        user.setAttributes(mapper.valueToTree(Map.of("department", "Sales")));
        Form form = new Form();
        form.setAppId(1L);
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        var schema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        schema.putObject("properties").putObject("name").put("type", "string");
        when(formSchema.schema(10L, "add", null, principal.getEmail(), true)).thenReturn(schema);
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder()
                .aiMessage(AiMessage.from("{\"data\":{\"name\":\"Alice\"}}")).build());

        assertEquals(List.of("name", "email"), controller.availability(1L, principal).profileFields());
        controller.extractForm(1L, 10L, principal, new UserAssistantRuntimeController.FormExtraction("add", null, "Fill", true));
        String prompt = captureFormsRequests(1).get(0).messages().toString();
        assertTrue(prompt.contains("Alice"));
        assertTrue(prompt.contains("user@example.test"));
        assertFalse(prompt.contains("Sales"));
    }

    @Test
    void allowsSaveAndSubmitIntentsOnlyWhenTheirCapabilitiesAreEnabled() {
        var settings = new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model",
                Map.of("formFill", true, "formSave", true, "formSubmit", true),
                Map.of("form", List.of(10L)));
        config.setConfig(mapper.valueToTree(settings));
        Form form = new Form();
        form.setAppId(1L);
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("{\"intent\":\"save\"}")).build(),
                ChatResponse.builder().aiMessage(AiMessage.from("{\"intent\":\"submit\"}")).build());
        assertEquals("save", controller.formIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.FormIntentRequest("Save the form", "add", null)).intent());
        assertEquals("submit", controller.formIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.FormIntentRequest("Submit it", "add", null)).intent());
        List<ChatRequest> requests = captureFormsRequests(2);
        assertTrue(requests.get(0).messages().toString().contains("Allowed intents: fill, save, submit, chat"));

        config.setConfig(mapper.valueToTree(new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model", Map.of("formFill", true), Map.of("form", List.of(10L)))));
        when(model.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("{\"intent\":\"save\"}")).build());
        assertThrows(ResponseStatusException.class, () -> controller.formIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.FormIntentRequest("Save the form", "add", null)));
        var last = captureFormsRequests(1).get(0);
        assertTrue(last.messages().toString().contains("Allowed intents: fill, chat"));
        assertFalse(last.messages().toString().contains("submit"));
    }

    private List<ChatRequest> captureFormsRequests(int expected) {
        ArgumentCaptor<ChatRequest> captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(model, atLeast(expected)).chat(captor.capture());
        var requests = captor.getAllValues();
        return requests.subList(requests.size() - expected, requests.size());
    }

    @Test
    void classifiesFillRequestsOnlyAfterAuthorization() {
        var settings = new UserAssistantConfigController.Settings(true, "Helper", "", "",
                "https://example.test/v1", "model", Map.of("formFill", true), Map.of("form", List.of(10L)));
        config.setConfig(mapper.valueToTree(settings));
        Form form = new Form();
        form.setAppId(1L);
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(models.normalize(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(models.createChatModel(any(), eq("json_object"))).thenReturn(model);
        when(model.chat(any(ChatRequest.class))).thenReturn(ChatResponse.builder()
                .aiMessage(AiMessage.from("{\"intent\":\"fill\"}")).build());
        assertEquals("fill", controller.formIntent(1L, 10L, principal,
                new UserAssistantRuntimeController.FormIntentRequest("Fill in the form with my info")).intent());
        assertThrows(ResponseStatusException.class, () -> controller.formIntent(1L, 11L, principal,
                new UserAssistantRuntimeController.FormIntentRequest("Fill")));
        verify(model, times(1)).chat(any(ChatRequest.class));
    }
}
