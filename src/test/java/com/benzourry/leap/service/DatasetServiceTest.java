package com.benzourry.leap.service;

import com.benzourry.leap.exception.ResourceNotFoundException;
import com.benzourry.leap.model.Dataset;
import com.benzourry.leap.repository.DatasetRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DatasetServiceTest {
    private final DatasetRepository repository = mock(DatasetRepository.class);
    private final DatasetService service = new DatasetService(repository, null, null, null, null, null, null);

    @Test
    void loadsDatasetRatherThanReturningAReference() {
        Dataset dataset = new Dataset();
        when(repository.findById(3370L)).thenReturn(Optional.of(dataset));

        assertSame(dataset, service.getDataset(3370L));
    }

    @Test
    void reportsMissingDataset() {
        when(repository.findById(3370L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.getDataset(3370L));
    }
}
