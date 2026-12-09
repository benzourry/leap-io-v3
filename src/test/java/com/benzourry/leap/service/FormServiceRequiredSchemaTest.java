package com.benzourry.leap.service;

import com.benzourry.leap.model.Form;
import com.benzourry.leap.model.Item;
import com.benzourry.leap.model.Section;
import com.benzourry.leap.model.SectionItem;
import com.benzourry.leap.model.Tab;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FormServiceRequiredSchemaTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Form form(String nav, String sectionPre, String tabPre) {
        Form form = new Form();
        form.setNav(nav);

        Item item = new Item();
        item.setCode("name");
        item.setType("text");
        item.setV(MAPPER.createObjectNode().put("required", true));
        form.getItems().put("name", item);

        Tab tab = new Tab();
        tab.setId(5L);
        tab.setPre(tabPre);
        form.setTabs(List.of(tab));

        Section section = new Section();
        section.setId(10L);
        section.setType("section");
        section.setParent(5L);
        section.setPre(sectionPre);
        SectionItem si = new SectionItem();
        si.setCode("name");
        section.setItems(Set.of(si));
        form.setSections(List.of(section));
        return form;
    }

    private int requiredCount(Form form) {
        ObjectNode schema = FormService.processFormatting(form, form.getSections().get(0), MAPPER);
        return schema.get("required").size();
    }

    @Test
    void requiredWhenNoPrerequisite() {
        assertEquals(1, requiredCount(form("tabs", null, null)));
    }

    @Test
    void notRequiredWhenSectionHasPrerequisite() {
        assertEquals(0, requiredCount(form("tabs", "$.a == 1", null)));
    }

    @Test
    void notRequiredWhenParentTabHasPrerequisite() {
        assertEquals(0, requiredCount(form("tabs", null, "$.a == 1")));
    }

    @Test
    void tabPrerequisiteIgnoredForSimpleNav() {
        assertEquals(1, requiredCount(form("simple", null, "$.a == 1")));
    }
}
