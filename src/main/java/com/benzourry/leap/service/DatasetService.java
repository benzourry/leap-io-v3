package com.benzourry.leap.service;

import com.benzourry.leap.exception.ResourceNotFoundException;
import com.benzourry.leap.model.*;
import com.benzourry.leap.repository.*;
import org.springframework.beans.BeanUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.*;
import java.util.concurrent.CompletableFuture;

@Service
public class DatasetService {

    final DatasetRepository datasetRepository;

    final DatasetActionRepository datasetActionRepository;

    final ScreenRepository screenRepository;

    final DatasetItemRepository datasetItemRepository;

    final DatasetFilterRepository datasetFilterRepository;

    final AppRepository appRepository;

    final EntryService entryService;

    public DatasetService(DatasetRepository datasetRepository,
                          DatasetActionRepository datasetActionRepository,
                          ScreenRepository screenRepository,
                          DatasetItemRepository datasetItemRepository,
                          DatasetFilterRepository datasetFilterRepository,
                          EntryService entryService,
                          AppRepository appRepository){
        this.datasetRepository = datasetRepository;
        this.datasetActionRepository = datasetActionRepository;
        this.screenRepository = screenRepository;
        this.datasetItemRepository = datasetItemRepository;
        this.datasetFilterRepository = datasetFilterRepository;
        this.entryService = entryService;
        this.appRepository = appRepository;
    }

    @Transactional
    public Dataset saveDataset(long appId, Dataset dataset){
        App app = appRepository.findById(appId)
                .orElseThrow(() -> new ResourceNotFoundException("App", "id", appId));
        if (dataset.getId() != null) {
            Dataset existing = datasetRepository.findById(dataset.getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Dataset", "id", dataset.getId()));
            Long existingAppId = existing.getAppId();
            if (existing.getApp() != null) existingAppId = existing.getApp().getId();
            if (!Objects.equals(existingAppId, appId)) {
                throw new IllegalArgumentException(
                        "Dataset " + dataset.getId() + " does not belong to app " + appId
                );
            }
        }
        dataset.setApp(app);
        if (dataset.getItems() != null) {
            dataset.getItems().forEach(item -> item.setDataset(dataset));
        }
        if (dataset.getActions() != null) {
            dataset.getActions().forEach(action -> action.setDataset(dataset));
        }
        if (dataset.getFilters() != null) {
            dataset.getFilters().forEach(filter -> filter.setDataset(dataset));
        }
        return datasetRepository.save(dataset);
    }

    @Transactional
    public List<Dataset> getByAppId(@RequestParam long appId, Pageable pageable){
        return datasetRepository.findByAppId(appId, pageable);
    }


//    @Transactional
//    public List<Dataset> getByFormId(@RequestParam long formId, Pageable pageable){
//        return datasetRepository.findByFormId(formId, pageable);
//    }


    @Transactional
    public void removeDataset(long datasetId) {
//        Form f = formRepository.findById(formId).get();
//        f.getDs().remove(key);
//        formRepository.save(f);

        List<Screen> screenList = screenRepository.findByDatasetId(datasetId);

        if (screenList.size()>0){
            screenRepository.deleteAll(screenList);
        }

        datasetRepository.deleteById(datasetId);
    }

    @Transactional
    public void removeDsItem(long datasetItemId) {

        DatasetItem di = datasetItemRepository.getReferenceById(datasetItemId);
        datasetFilterRepository.deleteByDatasetIdAndCode(di.getCode(),di.getDataset().getId());

        datasetItemRepository.deleteById(datasetItemId);
    }

    public Dataset getDataset(long id) {
        return datasetRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Dataset", "id", id));
    }

    public List<Map<String,Long>> saveDsOrder(List<Map<String, Long>> dsItemList) {
        for(Map<String, Long> element: dsItemList){
            DatasetItem fi = datasetItemRepository.getReferenceById(element.get("id"));
            fi.setSortOrder(element.get("sortOrder"));
            datasetItemRepository.save(fi);
        }
        return dsItemList;
    }


    @Transactional
    public DatasetItem saveDsItem(long datasetId, DatasetItem di) {
        Dataset dataset = datasetRepository.findById(datasetId)
                .orElseThrow(() -> new ResourceNotFoundException("Dataset", "id", datasetId));
        if (di.getId() == null) {
            di.setDataset(dataset);
            if (di.getSortOrder() == null) {
                di.setSortOrder(dataset.getItems() == null ? 0L : (long) dataset.getItems().size());
            }
            return datasetItemRepository.save(di);
        }

        DatasetItem existing = datasetItemRepository.findById(di.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Dataset item", "id", di.getId()));
        if (existing.getDataset() == null || !Objects.equals(existing.getDataset().getId(), datasetId)) {
            throw new ResourceNotFoundException("Dataset item", "id", di.getId());
        }
        existing.setLabel(di.getLabel());
        existing.setSubs(di.getSubs());
        existing.setPre(di.getPre());
        existing.setX(di.getX());
        return datasetItemRepository.save(existing);
    }

    @Async("asyncExec")
    @Transactional
    public CompletableFuture<Map<String, Object>> clearEntry(long datasetId, String email) {

        Pageable pageRequest = PageRequest.of(0, 4000);
        Page<Long> onePage = entryService.findIdListByDataset(datasetId,"",email,null, null,"AND",null,null,pageRequest,null);

        long total = onePage.getTotalElements();

        while (!onePage.isEmpty()) {
//            pageRequest = pageRequest.next(); // this will make it skip each next page.

            //DO SOMETHING WITH ENTITIES
            onePage.forEach(id -> {
                entryService.deleteEntry(id, email);
            });

            onePage = entryService.findIdListByDataset(datasetId,"",email,null, null,"AND",null,null,pageRequest,null);
        }

        Map<String, Object> data = new HashMap<>();

        data.put("rows", total);
        data.put("success", true);

        return CompletableFuture.completedFuture(data);
    }

    @Transactional
    public Dataset cloneDataset(Long datasetId, Long appId) {
        // COPY DATASET
        Dataset oldDataset = datasetRepository.findById(datasetId)
                .orElseThrow(() -> new ResourceNotFoundException("Dataset", "id", datasetId));
        App destApp = appRepository.findById(appId)
                .orElseThrow(() -> new ResourceNotFoundException("App", "id", appId));

        Dataset newDataset = new Dataset();

        // 1. CRITICAL FIX: Exclude child collections from the root copy
        BeanUtils.copyProperties(oldDataset, newDataset, "id", "items", "actions", "filters");

        newDataset.setApp(destApp);
        if (oldDataset.getAccessList() != null) {
            newDataset.setAccessList(null);
        }

        List<DatasetItem> newDatasetItemList = new ArrayList<>();
        List<DatasetAction> newDatasetActionList = new ArrayList<>();
        Set<DatasetFilter> newDatasetFilterList = new HashSet<>();

        if (oldDataset.getItems() != null) {
            oldDataset.getItems().forEach(oldDatasetItem -> {
                DatasetItem newDatasetItem = new DatasetItem();
                // 2. CRITICAL FIX: Exclude parent reference
                BeanUtils.copyProperties(oldDatasetItem, newDatasetItem, "id", "dataset");
                newDatasetItem.setDataset(newDataset);
                newDatasetItemList.add(newDatasetItem);
            });
        }

        if (oldDataset.getActions() != null) {
            oldDataset.getActions().forEach(oldDatasetAction -> {
                DatasetAction newDatasetAction = new DatasetAction();
                // Exclude parent reference
                BeanUtils.copyProperties(oldDatasetAction, newDatasetAction, "id", "dataset");
                newDatasetAction.setDataset(newDataset);
                newDatasetActionList.add(newDatasetAction);
            });
        }

        if (oldDataset.getFilters() != null) {
            oldDataset.getFilters().forEach(oldDatasetFilter -> {
                DatasetFilter newDatasetFilter = new DatasetFilter();
                // Exclude parent reference
                BeanUtils.copyProperties(oldDatasetFilter, newDatasetFilter, "id", "dataset");
                newDatasetFilter.setDataset(newDataset);
                newDatasetFilterList.add(newDatasetFilter);
            });
        }

        // Safely map the new collections
        newDataset.setItems(newDatasetItemList);
        newDataset.setActions(newDatasetActionList);
        newDataset.setFilters(newDatasetFilterList);

        return datasetRepository.save(newDataset);
    }

    public DatasetAction saveAction(Long dsId, DatasetAction action) {
        Dataset ds = datasetRepository.findById(dsId)
                .orElseThrow(() -> new ResourceNotFoundException("Dataset", "id", dsId));
        if (action.getId() != null) {
            DatasetAction existing = datasetActionRepository.findById(action.getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Dataset action", "id", action.getId()));
            Long existingDatasetId = existing.getDatasetId();
            if (existing.getDataset() != null) existingDatasetId = existing.getDataset().getId();
            if (!Objects.equals(existingDatasetId, dsId)) {
                throw new IllegalArgumentException(
                        "Dataset action " + action.getId() + " does not belong to dataset " + dsId
                );
            }
        }
        action.setDataset(ds);
        return datasetActionRepository.save(action);
    }

    public void removeAction(long daId) {
        datasetActionRepository.deleteById(daId);
    }

    @Transactional
    public List<Map<String, Long>> saveDatasetOrder(List<Map<String, Long>> datasetList) {
        for (Map<String, Long> element : datasetList) {
            Dataset fi = datasetRepository.findById(element.get("id")).orElseThrow(()->new ResourceNotFoundException("Dataset","id",element.get("id")));
            fi.setSortOrder(element.get("sortOrder"));
            datasetRepository.save(fi);
        }
        return datasetList;
    }

}
