package com.benzourry.leap.service;

import com.benzourry.leap.config.Constant;
import com.benzourry.leap.controller.FormController;
import com.benzourry.leap.exception.ResourceNotFoundException;
import com.benzourry.leap.model.*;
import com.benzourry.leap.repository.*;
import com.benzourry.leap.security.UserPrincipal;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class FormService {

    private static final Logger logger = LoggerFactory.getLogger(FormService.class);
    private final FormRepository formRepository;

    private final ItemRepository itemRepository;

    private final DatasetItemRepository datasetItemRepository;

    private final SectionRepository sectionRepository;

    private final SectionItemRepository sectionItemRepository;

    private final AppRepository appRepository;

    private final TierRepository tierRepository;

    private final TierActionRepository tierActionRepository;

    private final TabRepository tabRepository;

    private final EntryRepository entryRepository;

    private final EntryAttachmentRepository entryAttachmentRepository;

    private final EntryApprovalTrailRepository entryApprovalTrailRepository;

    private final EntryTrailRepository entryTrailRepository;

    private final DynamicSQLRepository dynamicSQLRepository;

    private final LookupRepository lookupRepository;

    private final DatasetRepository datasetRepository;

    private final ScreenRepository screenRepository;

    @PersistenceContext
    private EntityManager entityManager;

    private final ObjectMapper MAPPER;

    private final HttpClient HTTP_CLIENT;

    public FormService(FormRepository formRepository,
                       ItemRepository itemRepository,
                       DatasetItemRepository datasetItemRepository,
                       SectionRepository sectionRepository,
                       SectionItemRepository sectionItemRepository,
                       AppRepository appRepository,
                       TierRepository tierRepository,
                       TierActionRepository tierActionRepository,
                       TabRepository tabRepository,
                       EntryRepository entryRepository,
                       EntryApprovalTrailRepository entryApprovalTrailRepository,
                       EntryTrailRepository entryTrailRepository,
                       EntryAttachmentRepository entryAttachmentRepository,
                       DynamicSQLRepository dynamicSQLRepository,
                       LookupRepository lookupRepository,
                       DatasetRepository datasetRepository, ScreenRepository screenRepository,
                       ObjectMapper MAPPER, HttpClient HTTP_CLIENT) {
        this.formRepository = formRepository;
        this.itemRepository = itemRepository;
        this.sectionRepository = sectionRepository;
        this.sectionItemRepository = sectionItemRepository;
        this.appRepository = appRepository;
        this.tierRepository = tierRepository;
        this.tierActionRepository = tierActionRepository;
        this.datasetItemRepository = datasetItemRepository;
        this.tabRepository = tabRepository;
        this.entryRepository = entryRepository;
        this.entryApprovalTrailRepository = entryApprovalTrailRepository;
        this.entryTrailRepository = entryTrailRepository;
        this.entryAttachmentRepository = entryAttachmentRepository;
        this.dynamicSQLRepository = dynamicSQLRepository;
        this.lookupRepository = lookupRepository;
        this.datasetRepository = datasetRepository;
        this.screenRepository = screenRepository;
        this.MAPPER = MAPPER;
        this.HTTP_CLIENT = HTTP_CLIENT;
    }


    @CacheEvict(value = "formJsonSchema", key = "#form.id")
    @Transactional
    public Form save(Long appId, Form form) {
        App app = appRepository.findById(appId).orElseThrow(() -> new ResourceNotFoundException("App", "id", appId));

        // 2. Validate App Creator Access
        if (!hasAppCreatorAccess(app)) {
            throw new AccessDeniedException("User is not authorized to create or modify forms for this app.");
        }

        // 3. Validate Form Creator Access
        if (!hasFormCreatorAccess(form)) {
            throw new AccessDeniedException("User is not authorized to save this specific form.");
        }

        validateNoCycle(form); // to validate no cycle in prev forms

        form.setApp(app);

        if (form.getX().get("extended") != null) {
            form.setTiers(List.of());
            form.setPrev(null);
            validateExtendForm(form); // validate form not extend itself. No need for cyclic reference check because it will only load manually once.
        }
        return formRepository.save(form);
    }

    public void validateExtendForm(Form form){
        if (form.getId()==null) return;

        if (form.getX()==null || form.getX().get("extended")==null || form.getX().get("extended").isNull()) return;

        Long extendedId = form.getX().get("extended").asLong();
        if (extendedId.equals(form.getId())){
            throw new IllegalStateException(
                    "Form cannot extend itself for Form id=" + form.getId()
            );
        }
    }

    public void validateNoCycle(Form form) {
        Set<Long> visited = new HashSet<>();

        Long targetId = form.getId();
        Form cursor = form.getPrev();

        while (cursor != null) {
            Long id = cursor.getId();

            if (id == null) {
                return;
            }

            if (!visited.add(id)) {
                throw new IllegalStateException("Cycle detected in Form chain");
            }

            if (id.equals(targetId)) {
                throw new IllegalStateException(
                        "Circular reference detected for Form id=" + targetId
                );
            }

            cursor = cursor.getPrev();
        }
    }

    // solve orphan-remove error with adding @transactional, to-do: research!
    @CacheEvict(value = "formJsonSchema", key = "#item.form.id")
    @Transactional
    public Item saveItem(long formId, long sectionId, Item item, Long sortOrder) {
        if (item.getCode() != null) {
            Section section = sectionRepository.findById(sectionId).get();

            item.setForm(section.getForm());

            final String code = item.getCode();

            if (item.getId() == null) {
                SectionItem si = new SectionItem();
                si.setSection(section);
                si.setCode(item.getCode());
                si.setSortOrder(sortOrder);
                sectionItemRepository.save(si);
            } else {
                Item oldItem = itemRepository.findById(item.getId()).orElseThrow();
                SectionItem si = sectionItemRepository.findBySectionIdAndCode(sectionId, oldItem.getCode());
                si.setCode(item.getCode());
                sectionItemRepository.save(si);

                List<DatasetItem> diList = datasetItemRepository.findByCodeAndFormId(oldItem.getCode(), section.getForm().getId());
                List<DatasetItem> newDiList = new ArrayList<>();
                for (DatasetItem di : diList) {
                    if (di != null) {
                        di.setCode(code);
                        newDiList.add(di);
                    }
                }

                datasetItemRepository.saveAll(newDiList);
            }
            item = itemRepository.save(item);
        }
        return item;
    }

    //    @CacheEvict(value = "formJsonSchema", key = "#item.form?.id")
    @Transactional
    public Item saveItemOnly(Item item) {
        Item newItem = item;
        // only run if items have code and have id
        if (item.getCode() != null && item.getId() != null) {

            Item oldItem = itemRepository.findById(item.getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Item", "id", item.getId()));
            oldItem.setLabel(item.getLabel());
            oldItem.setType(item.getType());
            oldItem.setSubType(item.getSubType());
            oldItem.setF(item.getF());

            newItem = itemRepository.save(oldItem);
        }
        return newItem;
    }

    @Transactional
    public SectionItem moveItem(long formId, long siId, long newSectionId, Long sortOrder) {

        SectionItem si = sectionItemRepository.findById(siId)
                .orElseThrow(() -> new ResourceNotFoundException("SectionItem", "id", siId));

        Section newSection = sectionRepository.getReferenceById(newSectionId);

        si.setSection(newSection);
        si.setSortOrder(sortOrder);

        return sectionItemRepository.save(si);

    }

    @CacheEvict(value = "formJsonSchema", key = "#formId")
    public Section saveSection(long formId, Section section) {
        Form form = formRepository.findById(formId).get();
        section.setForm(form);
        return sectionRepository.save(section);
    }


    public Page<Form> findFormByAppId(Long appId, Pageable pageable) {
        return formRepository.findByAppId(appId, pageable);
    }

    @Transactional(readOnly = true)
    public Form findFormById(Long formId) {
        Form form = formRepository.findById(formId).orElseThrow(() -> new ResourceNotFoundException("Form", "id", formId));
        validateNoCycle(form); // to validate no cycle in prev forms

        if (form.getX().get("extended") != null && !form.getX().get("extended").isNull()) {
            Long extendedId = form.getX().get("extended").asLong();
            Optional<Form> extendedFormOpt = formRepository.findById(extendedId);

            // Detach to prevent unintended updates
            entityManager.detach(form);
            extendedFormOpt.ifPresent(entityManager::detach);

            if (extendedFormOpt.isPresent()) {
                Form extendedForm = extendedFormOpt.get();
                form.setTiers(new ArrayList<>(extendedForm.getTiers()));
                form.setPrev(extendedForm.getPrev());
            }
        }
        return form;
    }

    public Page<Section> findSectionByFormId(long formId, Pageable pageable) {
        return sectionRepository.findByFormId(formId, pageable);
    }

    @Transactional
    public void removeSection(long sectionId) {
        Section section = sectionRepository.findById(sectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Section", "id", sectionId));

        Long formId = section.getForm().getId();

        // Collect IDs first to prevent ConcurrentModificationException if removeItem modifies the list
        List<Long> itemIds = section.getItems().stream()
                .map(SectionItem::getId)
                .toList();

        itemIds.forEach(itemId -> removeItem(formId, itemId));

        sectionRepository.delete(section);
    }

    @Transactional
    public List<Map<String, Long>> saveSectionOrder(List<Map<String, Long>> elementList) {
        for (Map<String, Long> element : elementList) {
            Section fs = sectionRepository.findById(element.get("id")).get();
            fs.setSortOrder(element.get("sortOrder"));
            sectionRepository.save(fs);
        }
        return elementList;
    }

    @Transactional
    public List<Map<String, Long>> saveItemOrder(List<Map<String, Long>> formItemList) {
        for (Map<String, Long> element : formItemList) {
            SectionItem fi = sectionItemRepository.findById(element.get("id")).get();
            fi.setSortOrder(element.get("sortOrder"));
            sectionItemRepository.save(fi);
        }
        return formItemList;
    }

    @Transactional
    @CacheEvict(value = "formJsonSchema", key = "#formId")
    public void removeItem(long formId, long sectionItemId) {
        SectionItem si = sectionItemRepository.findById(sectionItemId).orElseThrow(() -> new ResourceNotFoundException("SectionItem", "id", sectionItemId));
        Form f = formRepository.findById(formId).get();
        if (f.getItems().get(si.getCode()) != null) {
            itemRepository.deleteById(f.getItems().get(si.getCode()).getId());
            f.getItems().remove(si.getCode());
        }
        List<DatasetItem> diList = datasetItemRepository.findByCodeAndFormId(si.getCode(), f.getId());
        datasetItemRepository.deleteAll(diList);
        sectionItemRepository.deleteById(si.getId());
    }

    @CacheEvict(value = "formJsonSchema", key = "#formId")
    @Transactional
    public void removeItemSource(long formId, long itemId) {
        Item item = itemRepository.findById(itemId).orElseThrow(() -> new ResourceNotFoundException("Item", "id", itemId));
        Form f = formRepository.findById(formId).orElseThrow();
        f.getItems().remove(item.getCode());
        itemRepository.deleteById(item.getId());

        List<DatasetItem> diList = datasetItemRepository.findByCodeAndFormId(item.getCode(), f.getId());

        datasetItemRepository.deleteAll(diList);

        SectionItem si = sectionItemRepository.findByFormIdAndCode(f.getId(), item.getCode());
        if (si != null) {
            sectionItemRepository.deleteById(si.getId());
        }
    }

    @CacheEvict(value = "formJsonSchema", key = "#formId")
    @Transactional
    public Map<String, Object> removeForm(long formId) {
        Map<String, Object> data = new HashMap<>();
        entryRepository.deleteApproverByFormId(formId);
        entryRepository.deleteApprovalByFormId(formId);
        entryRepository.deleteApprovalTrailByFormId(formId);
        entryRepository.deleteByFormId(formId);
        formRepository.deleteById(formId);
        return data;
    }

    @Transactional
    public Map<String, Object> unlinkPrev(long formId) {
        formRepository.unlinkPrev(formId);
        return Map.of("success", true);
    }

    @Transactional
    public Tier saveTier(Long formId, Tier tier) {
        Form f = requireProcessOwner(formId);

        if (tier.getId() != null) {
            Tier existingTier = tierRepository.findById(tier.getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Tier", "id", tier.getId()));
            validateTierOwner(existingTier, formId);
            tier.setForm(existingTier.getForm());
        } else {
            tier.setForm(f);
        }
        return tierRepository.save(tier);
    }

    @Transactional
    public void removeTier(Long id) {
        removeTier(null, id);
    }

    @Transactional
    public void removeTier(Long formId, Long id) {
        Tier tier = tierRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Tier", "id", id));
        if (formId != null) {
            requireProcessOwner(formId);
            validateTierOwner(tier, formId);
        }

        entryRepository.deleteApprovalTrailByTierId(id);

        tierRepository.deleteById(id);
    }

    @Transactional
    public List<Map<String, Long>> saveTierOrder(List<Map<String, Long>> formTierList) {
        return saveTierOrder(null, formTierList);
    }

    @Transactional
    public List<Map<String, Long>> saveTierOrder(Long formId, List<Map<String, Long>> formTierList) {
        if (formId != null) {
            requireProcessOwner(formId);
        }

        for (Map<String, Long> element : formTierList) {
            Tier fi = tierRepository.findById(element.get("id")).orElseThrow(() -> new ResourceNotFoundException("Tier", "id", element.get("id")));
            if (formId != null) {
                validateTierOwner(fi, formId);
            }
            fi.setSortOrder(element.get("sortOrder"));
            tierRepository.save(fi);
        }
        return formTierList;
    }

    @Transactional
    public Map<String, TierAction> saveTierActionOrder(Long formId, Long tierId, List<Map<String, Long>> formTierActionList) {
        Tier tier = tierRepository.findById(tierId)
                .orElseThrow(() -> new ResourceNotFoundException("Tier", "id", tierId));
        if (formId != null) {
            requireProcessOwner(formId);
            validateTierOwner(tier, formId);
        }

        for (Map<String, Long> element : formTierActionList) {
            TierAction fi = tierActionRepository.findById(element.get("id"))
                    .orElseThrow(() -> new ResourceNotFoundException("Tier action", "id", element.get("id")));
            validateTierActionOwner(fi, tierId);
            fi.setSortOrder(element.get("sortOrder"));
            tierActionRepository.save(fi);
        }
        return tier.getActions();
    }

    @Transactional
    public Map<String, TierAction> saveTierActionOrder(Long tierId, List<Map<String, Long>> formTierActionList) {
        return saveTierActionOrder(null, tierId, formTierActionList);
    }

    @Transactional(readOnly = true)
    public Page<Item> findItemByFormId(long formId, Pageable pageable) {
        return itemRepository.findByFormId(formId, pageable);
    }

    public Form getFormByDatasetId(long id) {
        return formRepository.getByDatasetId(id);
    }

    public String getOrgMapApprover(Tier tier, String email, Entry entry) throws JsonProcessingException {
        Tier at = tier;//tierRepository.getReferenceById(id);

        /**
         * PROBLEM!!!
         * On submit, action, etc, success to retrieve orgMapParam as proper JsonNode
         * On bulk update, orgMapParam jd string "{json_content}"
         */
        Map<String, String> orgParam;
        if (at.getOrgMapParam().isObject()) {
            orgParam = MAPPER.convertValue(at.getOrgMapParam(), Map.class);
        } else {
            orgParam = MAPPER.readValue(at.getOrgMapParam().asText("{}"), Map.class);
        }


        Map<String, String> translated = new HashMap<>();

        for (String key : orgParam.keySet()) {
            String value = orgParam.get(key);
            if (orgParam.get(key).contains("$")) {
                translated.put(key, entry.getData().at("/" + value.replace("$.", "").replace(".", "/")).asText());
            } else {
                translated.put(key, value);
            }
        }

        StringJoiner joiner = new StringJoiner("&");
        for (Map.Entry<String, String> e : translated.entrySet()) {
            String s = e.getKey() + "=" + e.getValue();
            joiner.add(s);
        }
        String param = joiner.toString();
        String dm = at.getOrgMap().contains("?") ? "&" : "?";

        String finalURL = at.getOrgMap() + dm + "email=" + email + "&" + param;

        HttpResponse<String> response;

        try {
            var httpGet = HttpRequest.newBuilder()
                    .uri(new URI(finalURL))
                    .GET()
                    .build();

            response = HTTP_CLIENT.send(httpGet, HttpResponse.BodyHandlers.ofString());
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Request interrupted -> ", e);
            }
            logger.error("Form::getOrgMapApprover ->" + e.getMessage());
            throw new RuntimeException("Failed to load OrgMap from [" + finalURL + "]", e);
        } catch (URISyntaxException e) {
            throw new RuntimeException(e);
        }

        JsonNode node = MAPPER.readTree(response.body());

        return node.at(at.getOrgMapPointer()).asText();

    }

    @CacheEvict(value = "formJsonSchema", key = "#formId")
    public Tab saveTab(long formId, Tab tab) {
        Form form = formRepository.getReferenceById(formId);
        tab.setForm(form);
        return tabRepository.save(tab);
    }

    public Page<Tab> findTabByFormId(long formId, Pageable pageable) {
        return tabRepository.findByFormId(formId, pageable);
    }

    @CacheEvict(value = "formJsonSchema", allEntries = true)
    public void removeTab(Long id) {
        tabRepository.deleteById(id);
    }

    @Transactional
    public List<Map<String, Long>> saveTabOrder(List<Map<String, Long>> formTabList) {
        for (Map<String, Long> element : formTabList) {
            Tab fi = tabRepository.findById(element.get("id")).get();
            fi.setSortOrder(element.get("sortOrder"));
            tabRepository.save(fi);
        }
        return formTabList;
    }

    @Transactional
    public TierAction saveTierAction(Long tierId, TierAction tierAction) {
        return saveTierAction(null, tierId, tierAction);
    }

    @Transactional
    public TierAction saveTierAction(Long formId, Long tierId, TierAction tierAction) {
        Tier tier = tierRepository.findById(tierId)
                .orElseThrow(() -> new ResourceNotFoundException("Tier", "id", tierId));
        if (formId != null) {
            requireProcessOwner(formId);
            validateTierOwner(tier, formId);
        }

        if (tierAction.getId() != null) {
            TierAction existingAction = tierActionRepository.findById(tierAction.getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Tier action", "id", tierAction.getId()));
            validateTierActionOwner(existingAction, tierId);
        }

        tierAction.setTier(tier);
        return tierActionRepository.save(tierAction);
    }

    @Transactional
    public void removeTierAction(Long formId, Long tierActionId) {
        TierAction tierAction = tierActionRepository.findById(tierActionId)
                .orElseThrow(() -> new ResourceNotFoundException("Tier action", "id", tierActionId));
        if (formId != null) {
            requireProcessOwner(formId);
            validateTierOwner(tierAction.getTier(), formId);
        }
        tierActionRepository.deleteById(tierActionId);
    }

    @Transactional
    public void removeTierAction(Long tierActionId) {
        removeTierAction(null, tierActionId);
    }

    private Form requireProcessOwner(Long formId) {
        Form form = formRepository.findById(formId)
                .orElseThrow(() -> new ResourceNotFoundException("Form", "id", formId));
        if (form.getX() != null && form.getX().hasNonNull("extended")) {
            throw new IllegalStateException(
                    "Process tiers are inherited from form " + form.getX().path("extended").asLong()
                            + " and cannot be modified through extended form " + formId
            );
        }
        return form;
    }

    private void validateTierOwner(Tier tier, Long formId) {
        Long ownerFormId = tier.getForm() != null ? tier.getForm().getId() : null;
        if (!Objects.equals(ownerFormId, formId)) {
            throw new IllegalArgumentException(
                    "Tier " + tier.getId() + " belongs to form " + ownerFormId
                            + " and cannot be modified through form " + formId
            );
        }
    }

    private void validateTierActionOwner(TierAction tierAction, Long tierId) {
        Long ownerTierId = tierAction.getTier() != null ? tierAction.getTier().getId() : null;
        if (!Objects.equals(ownerTierId, tierId)) {
            throw new IllegalArgumentException(
                    "Tier action " + tierAction.getId() + " belongs to tier " + ownerTierId
                            + " and cannot be modified through tier " + tierId
            );
        }
    }

    @Async("asyncExec")
    @Transactional
    public CompletableFuture<Map<String, Object>> clearEntry(long formId) {

        AtomicInteger ai = new AtomicInteger();
        List<EntryAttachment> entryAttachmentList = entryAttachmentRepository.findByFormId(formId);
        entryAttachmentList.forEach(ea -> {
            String destStr = Constant.UPLOAD_ROOT_DIR + "/attachment/";

            if (ea.getBucketId() != null) {
                destStr += "bucket-" + ea.getBucketId() + "/";
            }

            File dir = new File(destStr);
            dir.mkdirs();

            File dest = new File(destStr + ea.getFileUrl());
            dest.delete();
            ai.getAndIncrement();
            entryAttachmentRepository.delete(ea);
        });
        Map<String, Object> data = new HashMap<>();
        data.put("files", ai.get());
        this.entryRepository.deleteApproverByFormId(formId);
        this.entryRepository.deleteApprovalByFormId(formId);
        this.entryRepository.deleteApprovalTrailByFormId(formId);
        data.put("rows", this.entryRepository.deleteByFormId(formId));
        data.put("success", true);
        return CompletableFuture.completedFuture(data);
    }

    @Transactional
    public Form cloneForm(Long formId, Long appId) {
        App destApp = appRepository.findById(appId).orElseThrow(() -> new ResourceNotFoundException("App", "id", appId));
        Form oldForm = formRepository.findById(formId).orElseThrow(() -> new ResourceNotFoundException("Form", "id", formId));
        Form newForm = new Form();

        // 1. CRITICAL FIX: Exclude ALL collections from the root copy
        BeanUtils.copyProperties(oldForm, newForm, "id", "prev", "items", "sections", "tabs", "tiers");

        // Initialize child components as fresh, empty collections
        Map<String, Item> items = new HashMap<>();
        List<Section> sections = new ArrayList<>();
        List<Tab> tabs = new ArrayList<>();
        List<Tier> tiers = new ArrayList<>();

        newForm.setItems(items);
        newForm.setSections(sections);
        newForm.setTabs(tabs);
        newForm.setTiers(tiers);

        newForm.setApp(destApp);
        formRepository.save(newForm);

        Map<Long, Tab> tabMap = new HashMap<>();
        Map<Long, Section> sectionMap = new HashMap<>();

        Map<String, Item> newItemMap = newForm.getItems();
        if (oldForm.getItems() != null) {
            oldForm.getItems().forEach((name, oldItem) -> {
                Item newItem = new Item();
                // Exclude parent reference
                BeanUtils.copyProperties(oldItem, newItem, "id", "form");
                newItem.setForm(newForm);
                newItemMap.put(name, newItem);
            });
        }

        List<Tab> newTabList = newForm.getTabs();
        if (oldForm.getTabs() != null) {
            oldForm.getTabs().forEach(oldTab -> {
                Tab newTab = new Tab();
                // Exclude parent reference
                BeanUtils.copyProperties(oldTab, newTab, "id", "form");
                newTab.setForm(newForm);
                newTabList.add(newTab);
                tabMap.put(oldTab.getId(), newTab);
            });
            tabRepository.saveAll(newTabList);
        }

        List<Section> newSectionList = newForm.getSections();
        if (oldForm.getSections() != null) {
            oldForm.getSections().forEach(oldSection -> {
                Section newSection = new Section();
                // 2. CRITICAL FIX: Exclude the items collection and parent reference!
                BeanUtils.copyProperties(oldSection, newSection, "id", "items", "form");

                Set<SectionItem> siSet = new HashSet<>();
                if (oldSection.getItems() != null) {
                    oldSection.getItems().forEach(si -> {
                        SectionItem si2 = new SectionItem();
                        // Exclude parent reference
                        BeanUtils.copyProperties(si, si2, "id", "section");
                        si2.setSection(newSection);
                        siSet.add(si2);
                    });
                }

                if (oldSection.getParent() != null) {
                    java.util.Optional.ofNullable(tabMap.get(oldSection.getParent()))
                            .ifPresent(o -> newSection.setParent(o.getId()));
                }
                newSection.setForm(newForm);
                newSection.setItems(siSet); // Safe now! It's an empty collection, not the old DB one.
                sectionMap.put(oldSection.getId(), newSection);
                newSectionList.add(newSection);
            });
        }

        // (If you also clone Tiers, apply the exact same exclusions there)

        return formRepository.save(newForm);
    }

    @Transactional
    public Page<EntryTrail> findTrailByFormId(long id, String searchText, List<String> action, Date dateFrom, Date dateTo, Pageable pageable) {
        searchText = "%" + searchText.toUpperCase() + "%";
        return entryTrailRepository.findTrailByFormId(id, searchText, action, dateFrom, dateTo, pageable);
    }

    public Page<EntryApprovalTrail> findTrailByAppId(long id, Pageable pageable) {
        return entryApprovalTrailRepository.findTrailByAppId(id, pageable);
    }

    @Transactional
    public int generateView(Long formId) throws Exception {
        Form f = findFormById(formId);

        List<String> listField = new ArrayList<>();
        listField.add("`$.$code` longtext PATH 'lax $.$code'");
        listField.add("`$.$counter` int(25) PATH 'lax $.$counter'");
        f.getItems().forEach((code, item) -> {
            if (Arrays.asList("text", "file", "eval").contains(item.getType())) {
                listField.add("`$." + code + "` longtext PATH 'lax $." + code + "'");
            } else if (Arrays.asList("select", "radio").contains(item.getType())) {
                Lookup lookup = null;
                listField.add("`$." + code + ".code` longtext PATH 'lax $." + code + ".code'");
                listField.add("`$." + code + ".name` longtext PATH 'lax $." + code + ".name'");
                listField.add("`$." + code + ".extra` longtext PATH 'lax $." + code + ".extra'");
                if (item.getDataSource() != null) {
                    lookup = lookupRepository.getReferenceById(item.getDataSource());
                    if ("db".equals(lookup.getSourceType()) && lookup.getDataFields() != null) {
                        String[] splitted = lookup.getDataFields().split(",");
                        Arrays.asList(splitted).forEach(sp -> {
                            String field = sp.split(":")[0].trim();
                            listField.add("`$." + code + ".data." + field + "` longtext PATH 'lax $." + code + ".data." + field + "'");
                        });
                    }
                }
            } else if (Arrays.asList("checkboxOption").contains(item.getType()) ||
                    Arrays.asList("multiple").contains(item.getSubType())) {
                listField.add("`$." + code + "` longtext PATH 'lax $." + code + "'");
            } else if (Arrays.asList("modelPicker").contains(item.getType())) {
                listField.add("`$." + code + "` longtext PATH 'lax $." + code + "'");
            } else if (Arrays.asList("checkbox").contains(item.getType())) {
                listField.add("`$." + code + "` bit(1) PATH 'lax $." + code + "'");
            } else if (Arrays.asList("number", "scaleTo10", "scaleTo5", "scale").contains(item.getType())) {
                listField.add("`$." + code + "` int(25) PATH 'lax $." + code + "'");
            } else if (Arrays.asList("date").contains(item.getType())) {
                listField.add("`$." + code + "` int(25) PATH 'lax $." + code + "'");
            }
        });

        String sql = "create or replace view app_" + f.getAppId() + "_form_" + formId + " AS (SELECT e.id, e.current_status, e.current_tier, e.current_tier_id, e.email, e.final_tier_id, e.resubmission_date, e.submission_date, e.form, e.created_by, e.created_date, e.modified_by, e.modified_date, e.current_edit, e.prev_entry, t.* " +
                " FROM entry AS e JOIN JSON_TABLE(e.`data`,'$' COLUMNS( "
                + String.join(",", listField) +
                ") ) AS t WHERE e.form = " + formId + " and e.deleted=false)";

        return dynamicSQLRepository.executeQuery(sql, Map.of());
    }


    @Transactional
    public List<Map<String, Long>> saveFormOrder(List<Map<String, Long>> formList) {
        for (Map<String, Long> element : formList) {
            Form fi = formRepository.findById(element.get("id")).orElseThrow(() -> new ResourceNotFoundException("Form", "id", element.get("id")));
            fi.setSortOrder(element.get("sortOrder"));
            formRepository.save(fi);
        }
        return formList;
    }

    @Transactional
    public Map<String, Object> moveToOtherApp(long formId, FormController.FormMoveToApp request) {
        Form form = formRepository.findById(formId).orElseThrow(() -> new ResourceNotFoundException("Form", "id", formId));

        App app = appRepository.findById(request.appId()).orElseThrow(() -> new ResourceNotFoundException("App", "id", request.appId()));

        Long appId = app.getId();

        form.setApp(app);
        form.setAppId(appId);

        // Move datasets
        List<Dataset> datasets = datasetRepository.findByIds(request.datasetIds());
        for (Dataset ds : datasets) {
            ds.setApp(app);
            ds.setAppId(appId);
        }
        datasetRepository.saveAll(datasets);

        // Move screens
        List<Screen> screens = screenRepository.findByIds(request.screenIds());
        for (Screen sc : screens) {
            sc.setApp(app);
            sc.setAppId(appId);
        }
        screenRepository.saveAll(screens);

        return Map.of("success", true);
    }

    public Map<String, Object> relatedComps(long formId) {
        List<Dataset> datasetList = datasetRepository.findByFormId(formId, PageRequest.of(0, Integer.MAX_VALUE));
        List<Screen> screenList = screenRepository.findByFormId(formId, PageRequest.of(0, Integer.MAX_VALUE));
        return Map.of("dataset", datasetList.stream().map(ds -> Map.of("id", ds.getId(), "title", ds.getTitle())).toList(),
                "screen", screenList.stream().map(sc -> Map.of("id", sc.getId(), "title", sc.getTitle())).toList());
    }

    private static final ObjectMapper GETJSONSCHEMA_MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    @Cacheable(value = "formJsonSchema", key = "#form.id")
    public String getJsonSchema(Form form) {
        // Create native JSON nodes
        ObjectNode root = GETJSONSCHEMA_MAPPER.createObjectNode();
        root.put("type", "object");
        root.put("additionalProperties", true);

        ObjectNode rootProperties = root.putObject("properties");
        ArrayNode rootRequired = root.putArray("required");

        for (Section section : form.getSections()) {
            String sectionType = section.getType();
            String sectionCode = section.getCode();

            // Pass the mapper down so processFormatting can create nodes
            ObjectNode sectionSchema = FormService.processFormatting(form, section, GETJSONSCHEMA_MAPPER);

            if ("section".equals(sectionType)) {
                // MERGE: Jackson makes this beautiful and safe
                JsonNode props = sectionSchema.get("properties");
                if (props != null && props.isObject()) {
                    rootProperties.setAll((ObjectNode) props);
                }

                JsonNode reqs = sectionSchema.get("required");
                if (reqs != null && reqs.isArray()) {
                    rootRequired.addAll((ArrayNode) reqs);
                }

            } else if ("list".equals(sectionType)) {
                // EMBED: Directly attach the schema object to the array items
                ObjectNode arraySchema = GETJSONSCHEMA_MAPPER.createObjectNode();
                arraySchema.put("type", "array");
                arraySchema.set("items", sectionSchema);

                rootProperties.set(sectionCode, arraySchema);
            }
        }

        return root.toString(); // ObjectNode serializes itself directly!
    }

    public Optional<Form> findByIdDetached(Long formId) {
        Form form = entityManager.find(Form.class, formId);
        if (form != null) {
            entityManager.detach(form);
        }
        return Optional.ofNullable(form);
    }

    // Masalah nya, nya ambik x dari extended form
    private Form resolveFormDetached(Long formId) {
        Form form = formRepository.findById(formId)
                .orElseThrow(() -> new ResourceNotFoundException("Form", "id", formId));

        JsonNode x = form.getX();
        if (x != null && x.has("extended")) {
            Long extendedId = x.path("extended").asLong();
            return formRepository.findById(extendedId)
                    .orElseThrow(() -> new ResourceNotFoundException("Extended Form", "id", extendedId));
        }

        // Detach to prevent unintended updates
        entityManager.detach(form);
        return form;
    }


    @Transactional
    public int incrementAndGetCounter(Long formId) {
        formRepository.incrementCounter(formId);
        return formRepository.getLatestCounter();
    }

    final static List<String> MULTIPLE_SUBTYPES = List.of("multiple");
    final static List<String> MULTIPLE_FILE_SUBTYPES = List.of("imagemulti", "othermulti");

    public static ObjectNode processFormatting(Form form, Section section, ObjectMapper mapper) {
        ObjectNode schemaObject = mapper.createObjectNode();
        schemaObject.put("type", "object");
        schemaObject.put("additionalProperties", true);

        ObjectNode properties = schemaObject.putObject("properties");
        // ----- Handle special field -----------
        properties.putObject("$id")
                .putArray("type").add("number").add("null");
        properties.putObject("$code")
                .putArray("type").add("string").add("null");
        properties.putObject("$counter")
                .putArray("type").add("number").add("null");
        properties.putObject("$statusText")
                .putArray("type").add("number").add("null");
        // ---------------------------------------
        ArrayNode requiredProp = schemaObject.putArray("required");

        Map<String, Item> formItems = form.getItems();
        boolean conditionalContainer = isConditionalContainer(form, section);

        // Define types that should be completely ignored in the schema
        Set<String> skippedTypes = Set.of("dataset", "screen", "speech", "imagePreview", "qr", "btn");

        for (SectionItem i : section.getItems()) {
            Item item = formItems.get(i.getCode());
            String type = item.getType();
            String itemSubType = Optional.ofNullable(item.getSubType()).orElse("");

            if (skippedTypes.contains(type)) {
                continue;
            }
            if ("static".equals(type) && !"htmlSave".equals(itemSubType)) {
                continue;
            }

            String itemLabel = Optional.ofNullable(item.getLabel()).orElse("").trim();
            String itemCode = i.getCode();

            ObjectNode property = mapper.createObjectNode();
            property.put("description", itemLabel);

            // 1. Create a flag to track if the type was handled
            boolean isHandled = true;

            switch (type) {
                case "text" -> property.put("type", "string");

                case "color" -> {
                    property.put("type", "string");
                    property.put("description", itemLabel + " (HEX color format like #RRGGBB)");
                }

                case "static" -> {
                    property.put("type", "string");
                }

                case "file" -> {
                    if (MULTIPLE_FILE_SUBTYPES.contains(itemSubType)) {
                        property.put("type", "array");
                        property.putObject("items").put("type", "string");
                    } else {
                        property.put("type", "string");
                    }
                }

                case "number", "scale", "scaleTo10", "scaleTo5" -> property.put("type", "number");

                case "date" -> {
                    property.put("description", itemLabel + " as UNIX timestamp in milliseconds");
                    property.put("type", "number");
                }

                case "checkbox" -> property.put("type", "boolean");

                case "select", "radio", "checkboxOption" -> {
                    ObjectNode props = mapper.createObjectNode();
                    props.putObject("code").put("type", "string");
                    props.putObject("name").put("type", "string");

                    if (MULTIPLE_SUBTYPES.contains(itemSubType) || "checkboxOption".equals(type)) {
                        property.put("type", "array");
                        ObjectNode items = property.putObject("items");
                        items.put("type", "object");
                        items.put("description", itemLabel);
                        items.set("properties", props);
                        items.put("additionalProperties", true);
                    } else {
                        property.put("type", "object");
                        property.set("properties", props);
                        property.put("additionalProperties", true);
                    }
                }

                case "modelPicker" -> {
                    if (MULTIPLE_SUBTYPES.contains(itemSubType)) {
                        property.put("type", "array");
                        ObjectNode items = property.putObject("items");
                        items.put("type", "object");
                        items.put("description", itemLabel);
                        items.putObject("properties");
                        items.put("additionalProperties", true);
                    } else {
                        property.put("type", "object");
                        property.putObject("properties");
                        property.put("additionalProperties", true);
                    }
                }

                case "map" -> {
                    ObjectNode props = mapper.createObjectNode();
                    props.putObject("longitude").put("type", "number");
                    props.putObject("latitude").put("type", "number");

                    if (MULTIPLE_SUBTYPES.contains(itemSubType)) {
                        property.put("type", "array");
                        ObjectNode items = property.putObject("items");
                        items.put("type", "object");
                        items.put("description", itemLabel);
                        items.set("properties", props);
                        items.put("additionalProperties", true);
                    } else {
                        property.put("type", "object");
                        property.set("properties", props);
                        property.put("additionalProperties", true);
                    }
                }

                case "simpleOption" -> {
                    ArrayNode types = property.putArray("type");
                    types.add("integer").add("string");

                    ArrayNode enums = property.putArray("enum");
                    Optional.ofNullable(item.getOptions())
                            .ifPresent(opts -> Arrays.stream(opts.split(","))
                                    .map(String::trim)
                                    .forEach(enums::add));
                }

                case "eval" -> property.putArray("type")
                        .add("string")
                        .add("number")
                        .add("boolean")
                        .add("object")
                        .add("array")
                        .add("null");

                // 2. If it's an unknown type, mark it as unhandled
                default -> isHandled = false;
            }

            // 3. Only inject into properties AND check required if we actually handled it
            if (isHandled) {
                properties.set(itemCode, property);

                boolean isRequired = item.getV() != null && item.getV().at("/required").asBoolean(false);

                // Check if 'pre' condition exists and is not just empty whitespace
                boolean hasPre = StringUtils.hasText(item.getPre());

                if (isRequired && !hasPre && !conditionalContainer) {
                    requiredProp.add(itemCode);
                }
            }
        }

        return schemaObject;
    }

    // A section (or its parent tab) with a prerequisite may be hidden, so its fields cannot be statically required
    private static boolean isConditionalContainer(Form form, Section section) {
        if (StringUtils.hasText(section.getPre())) {
            return true;
        }
        // Tabs are not used by the simple layout, so tab.pre has no effect there
        if ("simple".equals(form.getNav())) {
            return false;
        }
        Long parent = section.getParent();
        if (parent == null || parent <= 0) { // -1 / -999 are the head/bottom pseudo tabs
            return false;
        }
        return form.getTabs().stream()
                .anyMatch(tab -> parent.equals(tab.getId()) && StringUtils.hasText(tab.getPre()));
    }

    public static ObjectNode processFormattingSimple(Form form, Section section, ObjectMapper mapper) {
        // 1. Initialize a native Jackson ObjectNode
        ObjectNode sFormatter = mapper.createObjectNode();

        for (SectionItem i : section.getItems()) {
            Item item = form.getItems().get(i.getCode());
            String type = item.getType();
            String subType = Optional.ofNullable(item.getSubType()).orElse("");
            String label = item.getLabel().trim();
            String code = i.getCode();

            String description;

            switch (type) {
                case "text" -> description = label + " as string";

                case "file" -> description = ("imagemulti".equals(subType) || "othermulti".equals(subType))
                        ? label + " as array of string (ie:['filename1.docx','filename2.docx'])"
                        : label + " as string (ie: 'filename.docx')";

                case "number", "scale", "scaleTo10", "scaleTo5" -> description = label + " as number (ie: 10)";

                case "date" -> description = label + " as UNIX timestamp in milliseconds (ie: 1731044396197)";

                case "checkbox" -> description = label + " as boolean (ie: true)";

                case "select", "radio" -> description = "multiple".equals(subType)
                        ? label + " as array of object (ie: [{code:'code1',name:'name1'},{code:'code2',name:'name2'}])"
                        : label + " as object (ie: {code:'code1', name:'name1'})";

                case "modelPicker" -> description = "multiple".equals(subType)
                        ? label + " as array of object"
                        : label + " as object";

                case "map" -> description = label + " as object (ie: {longitude: -77.0364, latitude: 38.8951})";

                case "simpleOption" -> description = label + " as string from the following options: " +
                        Optional.ofNullable(item.getOptions()).orElse("");

                default -> description = label; // fallback
            }

            // 2. Put the string directly into the ObjectNode
            sFormatter.put(code, description);
        }

        return sFormatter;
    }

    // 1. Check if the user is a platform user (appId == -1)
    private boolean isDesigner() {
        UserPrincipal userPrincipal = getCurrentUser();
        return userPrincipal != null && userPrincipal.getAppId() == -1;
    }

    // 2. App-specific helper (Must be designer AND email must match)
    private boolean hasAppCreatorAccess(App app) {
        if (!isDesigner()) {
            return false;
        }

        // We know user is not null if isDesigner() returned true
        UserPrincipal userPrincipal = getCurrentUser();
        return isEmailInList(userPrincipal.getEmail(), app.getEmail());
    }

    // 3. Form-specific helper (No designer check; open to all if email list is empty)
    private boolean hasFormCreatorAccess(Form form) {
        String allowedEmails = form.getEmail();

        if (!StringUtils.hasText(allowedEmails)) {
            return true;
        }

        UserPrincipal userPrincipal = getCurrentUser();
        if (userPrincipal == null) {
            return false;
        }

        return isEmailInList(userPrincipal.getEmail(), allowedEmails);
    }

    // 4. Shared helper to parse and match the email string
    private boolean isEmailInList(String userEmail, String commaSeparatedEmails) {
        if (commaSeparatedEmails == null || userEmail == null) {
            return false;
        }
        return Arrays.stream(commaSeparatedEmails.split(","))
                .map(String::trim)
                .anyMatch(email -> email.equalsIgnoreCase(userEmail));
    }

    // 5. Shared helper to retrieve the current user
    private UserPrincipal getCurrentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof UserPrincipal) {
            return (UserPrincipal) authentication.getPrincipal();
        }
        return null;
    }
}
