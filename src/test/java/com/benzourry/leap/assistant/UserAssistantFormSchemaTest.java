package com.benzourry.leap.assistant;

import com.benzourry.leap.model.Entry;
import com.benzourry.leap.model.Form;
import com.benzourry.leap.model.Item;
import com.benzourry.leap.model.LookupEntry;
import com.benzourry.leap.model.Section;
import com.benzourry.leap.model.SectionItem;
import com.benzourry.leap.model.Tab;
import com.benzourry.leap.repository.EntryRepository;
import com.benzourry.leap.repository.FormRepository;
import com.benzourry.leap.service.CognaService;
import com.benzourry.leap.service.LookupService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserAssistantFormSchemaTest {
    private final FormRepository forms = mock(FormRepository.class);
    private final EntryRepository entries = mock(EntryRepository.class);
    private final CognaService cogna = mock(CognaService.class);
    private final LookupService lookups = mock(LookupService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final UserAssistantFormSchema service = new UserAssistantFormSchema(forms, entries, cogna, lookups, mapper);

    private Item item(String code) {
        Item item = new Item();
        item.setCode(code);
        item.setType("text");
        return item;
    }

    private SectionItem sectionItem(String code) {
        SectionItem item = new SectionItem();
        item.setCode(code);
        return item;
    }

    private LookupEntry option(String code, String name) {
        LookupEntry entry = new LookupEntry();
        entry.setCode(code);
        entry.setName(name);
        return entry;
    }

    @Test
    void filtersHiddenAndDynamicFieldsAndKeepsChildSections() {
        Form form = new Form();
        form.setNav("simple");
        Item visible = item("name");
        Item hidden = item("secret");
        hidden.setHidden(true);
        Item conditional = item("conditional");
        conditional.setPre("return true");
        Item child = item("child");
        form.setItems(Map.of("name", visible, "secret", hidden, "conditional", conditional, "child", child));
        Section main = new Section();
        main.setType("section");
        main.setItems(Set.of(sectionItem("name"), sectionItem("secret"), sectionItem("conditional")));
        Section list = new Section();
        list.setType("list");
        list.setCode("children");
        list.setMaxChild(3L);
        list.setItems(Set.of(sectionItem("child")));
        form.setSections(List.of(main, list));
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(cogna.getFormatter(10L, true)).thenReturn(Map.of("schema", """
                {"type":"object","properties":{
                  "name":{"type":"string"},"secret":{"type":"string"},"conditional":{"type":"string"},
                  "children":{"type":"array","items":{"type":"object","properties":{"child":{"type":"string"}}}}
                }}"""));
        var result = service.schema(10L, "add", null, "user@example.test");
        assertTrue(result.path("properties").has("name"));
        assertFalse(result.path("properties").has("secret"));
        assertFalse(result.path("properties").has("conditional"));
        assertTrue(result.path("properties").path("children").path("items").path("properties").has("child"));
        assertEquals(3, result.path("properties").path("children").path("maxItems").asInt());
        assertFalse(result.path("additionalProperties").asBoolean());
    }

    @Test
    void formFillAllowsScriptsAndExcludesComputedFields() {
        Form form = new Form();
        form.setNav("simple");
        form.setF("$['name'] = 'Default'");
        Item name = item("name");
        Item total = item("total");
        total.setF("$['name'].length");
        form.setItems(Map.of("name", name, "total", total));
        Section main = new Section();
        main.setType("section");
        main.setItems(Set.of(sectionItem("name"), sectionItem("total")));
        form.setSections(List.of(main));
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(cogna.getFormatter(10L, true)).thenReturn(Map.of("schema", """
                {"type":"object","properties":{"name":{"type":"string"},"total":{"type":"number"}}}
                """));

        var properties = service.schema(10L, "add", null, "user@example.test", true).path("properties");
        assertTrue(properties.has("name"));
        assertFalse(properties.has("total"));
        assertThrows(ResponseStatusException.class,
                () -> service.schema(10L, "add", null, "user@example.test"));
    }

    @Test
    void formFillIncludesPostScriptFieldsThatDatasetWritesExclude() {
        Form form = new Form();
        form.setNav("simple");
        Item name = item("nama_sistem");
        name.setPost("$.nama_sistem=$.nama_sistem.toUpperCase()");
        Item purpose = item("fungsi___tujuan");
        form.setItems(Map.of("nama_sistem", name, "fungsi___tujuan", purpose));
        Section main = new Section();
        main.setType("section");
        main.setItems(Set.of(sectionItem("nama_sistem"), sectionItem("fungsi___tujuan")));
        form.setSections(List.of(main));
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(cogna.getFormatter(10L, true)).thenReturn(Map.of("schema", """
                {"type":"object","properties":{
                  "nama_sistem":{"type":"string"},"fungsi___tujuan":{"type":"string"}
                }}"""));

        var filled = service.schema(10L, "add", null, "user@example.test", true).path("properties");
        assertTrue(filled.has("nama_sistem"));
        assertTrue(filled.has("fungsi___tujuan"));
        assertFalse(service.schema(10L, "add", null, "user@example.test").path("properties").has("nama_sistem"));
    }

    @Test
    void formFillOffersLookupCodesForSelects() throws Exception {
        Form form = new Form();
        form.setNav("simple");
        Item status = item("status_projek");
        status.setType("select");
        status.setSubType("single");
        status.setDataSource(77L);
        Item domains = item("domain_sistem");
        domains.setType("select");
        domains.setSubType("multiple");
        domains.setDataSource(77L);
        Item missing = item("cawangan");
        missing.setType("select");
        missing.setDataSource(99L);
        Item note = item("catatan");
        form.setItems(Map.of("status_projek", status, "domain_sistem", domains, "cawangan", missing,
                "catatan", note));
        Section main = new Section();
        main.setType("section");
        main.setItems(Set.of(sectionItem("status_projek"), sectionItem("domain_sistem"), sectionItem("cawangan"),
                sectionItem("catatan")));
        form.setSections(List.of(main));
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(cogna.getFormatter(10L, true)).thenReturn(Map.of("schema", """
                {"type":"object","properties":{
                  "status_projek":{"type":"object"},"domain_sistem":{"type":"array"},"cawangan":{"type":"object"},
                  "catatan":{"type":"string"}
                }}"""));
        when(lookups._findAllEntry(eq(77L), isNull(), anyMap(), eq(true), any()))
                .thenReturn(Map.of("content", List.of(option("AKTIF", "Aktif"), option("TUTUP", "Ditutup"))));
        when(lookups._findAllEntry(eq(99L), isNull(), anyMap(), eq(true), any())).thenReturn(Map.of());

        var properties = service.schema(10L, "add", null, "user@example.test", true).path("properties");
        var single = properties.path("status_projek");
        assertEquals("object", single.path("type").asText());
        assertEquals("AKTIF", single.path("properties").path("code").path("enum").get(0).asText());
        assertTrue(single.path("description").asText().contains("TUTUP = Ditutup"));
        assertFalse(single.path("additionalProperties").asBoolean());
        var multiple = properties.path("domain_sistem");
        assertEquals("array", multiple.path("type").asText());
        assertEquals(2, multiple.path("items").path("properties").path("code").path("enum").size());
        assertFalse(properties.has("cawangan"));
        var dataset = service.schema(10L, "add", null, "user@example.test").path("properties");
        assertFalse(dataset.has("status_projek"));
        assertTrue(dataset.has("catatan"));
    }

    @Test
    void refusesToFillAnotherUsersEntry() {
        Form form = new Form();
        form.setCanEdit(true);
        Entry entry = new Entry();
        entry.setFormId(10L);
        entry.setEmail("other@example.test");
        entry.setApprover(Map.of(1L, "user@example.test"));
        entry.setCurrentStatus(Entry.STATUS_DRAFTED);
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(entries.findById(55L)).thenReturn(Optional.of(entry));
        assertThrows(ResponseStatusException.class, () -> service.schema(10L, "edit", 55L, "user@example.test"));
        verifyNoInteractions(cogna);
    }

    @Test
    void entryOwnerRequiresMatchingFormAndAuthenticatedEmail() {
        Entry entry = new Entry();
        entry.setFormId(10L);
        entry.setEmail("user@example.test");
        when(entries.findById(55L)).thenReturn(Optional.of(entry));
        assertTrue(service.isEntryOwner(10L, 55L, "user@example.test"));
        assertFalse(service.isEntryOwner(11L, 55L, "user@example.test"));
        assertFalse(service.isEntryOwner(10L, 55L, "other@example.test"));
        assertFalse(service.isEntryOwner(10L, null, "user@example.test"));
        assertFalse(service.isEntryOwner(10L, 55L, null));
    }

    @Test
    void entryApproverRequiresMatchingFormAndExactEmail() {
        Entry entry = new Entry();
        entry.setFormId(10L);
        entry.setApprover(Map.of(1L, "other@example.test, user@example.test ,admin@example.test"));
        when(entries.findById(55L)).thenReturn(Optional.of(entry));
        assertTrue(service.isEntryApprover(10L, 55L, "user@example.test"));
        assertFalse(service.isEntryApprover(11L, 55L, "user@example.test"));
        assertFalse(service.isEntryApprover(10L, 55L, "ser@example.test"));
        assertFalse(service.isEntryApprover(10L, 56L, "user@example.test"));
        assertFalse(service.isEntryApprover(10L, null, "user@example.test"));
        assertFalse(service.isEntryApprover(10L, 55L, null));
    }

    @Test
    void simpleFormsIncludeSectionsRegardlessOfTheirStoredParent() {
        Form form = new Form();
        form.setNav("simple");
        form.setItems(Map.of("name", item("name")));
        Section section = new Section();
        section.setType("section");
        section.setParent(-1L);
        section.setItems(Set.of(sectionItem("name")));
        form.setSections(List.of(section));
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(cogna.getFormatter(10L, true)).thenReturn(Map.of("schema",
                "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}}}"));
        assertTrue(service.schema(10L, "add", null, "user@example.test").path("properties").has("name"));
    }

    @Test
    void tabbedFormsIncludePreAndPostSectionsButNotOrphanedOrConditionalTabs() {
        Form form = new Form();
        form.setNav("tabs");
        form.setItems(Map.of("before", item("before"), "after", item("after"),
                "orphan", item("orphan"), "conditional", item("conditional")));
        Section before = new Section();
        before.setType("section");
        before.setParent(-1L);
        before.setItems(Set.of(sectionItem("before")));
        Section after = new Section();
        after.setType("section");
        after.setParent(-999L);
        after.setItems(Set.of(sectionItem("after")));
        Section orphan = new Section();
        orphan.setType("section");
        orphan.setItems(Set.of(sectionItem("orphan")));
        Section conditional = new Section();
        conditional.setType("section");
        conditional.setParent(4L);
        conditional.setItems(Set.of(sectionItem("conditional")));
        Tab tab = new Tab();
        tab.setId(4L);
        tab.setPre("return false");
        form.setTabs(List.of(tab));
        form.setSections(List.of(before, after, orphan, conditional));
        when(forms.findById(10L)).thenReturn(Optional.of(form));
        when(cogna.getFormatter(10L, true)).thenReturn(Map.of("schema", """
                {"type":"object","properties":{
                  "before":{"type":"string"},"after":{"type":"string"},
                  "orphan":{"type":"string"},"conditional":{"type":"string"}
                }}"""));
        var properties = service.schema(10L, "add", null, "user@example.test").path("properties");
        assertTrue(properties.has("before"));
        assertTrue(properties.has("after"));
        assertFalse(properties.has("orphan"));
        assertFalse(properties.has("conditional"));
    }
}
