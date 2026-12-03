package com.benzourry.leap.service;

import com.benzourry.leap.model.Lookup;
import com.benzourry.leap.model.LookupEntry;
import com.benzourry.leap.repository.LookupEntryRepository;
import com.benzourry.leap.repository.LookupRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LookupServiceAssistantTest {
    @Test
    void schedulesLookupResyncOnlyAfterCommit() {
        var lookups = mock(LookupRepository.class);
        var entries = mock(LookupEntryRepository.class);
        var self = mock(LookupService.class);
        var mapper = new ObjectMapper();
        Lookup lookup = new Lookup();
        lookup.setId(10L);
        lookup.setX(mapper.valueToTree(Map.of("autoResync", true)));
        when(lookups.findById(10L)).thenReturn(Optional.of(lookup));
        when(entries.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        LookupService service = new LookupService(lookups, null, entries, null, null, null, null,
                null, null, null, null, null, mapper, null, self);
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.saveLookupEntry(10L, new LookupEntry());
            verifyNoInteractions(self);
            TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
            verify(self).resyncEntryData_Lookup(eq(10L), eq("code"), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
