package com.benzourry.leap.service;

import com.benzourry.leap.model.Form;
import com.benzourry.leap.model.Tier;
import com.benzourry.leap.repository.AppRepository;
import com.benzourry.leap.repository.DatasetItemRepository;
import com.benzourry.leap.repository.DatasetRepository;
import com.benzourry.leap.repository.DynamicSQLRepository;
import com.benzourry.leap.repository.EntryApprovalTrailRepository;
import com.benzourry.leap.repository.EntryAttachmentRepository;
import com.benzourry.leap.repository.EntryRepository;
import com.benzourry.leap.repository.EntryTrailRepository;
import com.benzourry.leap.repository.FormRepository;
import com.benzourry.leap.repository.ItemRepository;
import com.benzourry.leap.repository.LookupRepository;
import com.benzourry.leap.repository.ScreenRepository;
import com.benzourry.leap.repository.SectionItemRepository;
import com.benzourry.leap.repository.SectionRepository;
import com.benzourry.leap.repository.TabRepository;
import com.benzourry.leap.repository.TierActionRepository;
import com.benzourry.leap.repository.TierRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FormServiceTierOwnershipTest {

    private final FormRepository formRepository = mock(FormRepository.class);
    private final TierRepository tierRepository = mock(TierRepository.class);
    private final FormService formService = new FormService(
            formRepository,
            mock(ItemRepository.class),
            mock(DatasetItemRepository.class),
            mock(SectionRepository.class),
            mock(SectionItemRepository.class),
            mock(AppRepository.class),
            tierRepository,
            mock(TierActionRepository.class),
            mock(TabRepository.class),
            mock(EntryRepository.class),
            mock(EntryApprovalTrailRepository.class),
            mock(EntryTrailRepository.class),
            mock(EntryAttachmentRepository.class),
            mock(DynamicSQLRepository.class),
            mock(LookupRepository.class),
            mock(DatasetRepository.class),
            mock(ScreenRepository.class),
            new ObjectMapper(),
            null
    );

    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void resetMocks() {
        org.mockito.Mockito.reset(formRepository, tierRepository);
    }

    @Test
    void rejectsTierCreationOnExtendedForm() {
        Form extendedForm = form(20L);
        extendedForm.setX(mapper.createObjectNode().put("extended", 10L));
        when(formRepository.findById(20L)).thenReturn(Optional.of(extendedForm));

        assertThrows(IllegalStateException.class, () -> formService.saveTier(20L, new Tier()));

        verify(tierRepository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void rejectsMovingExistingTierToAnotherForm() {
        Form originalForm = form(10L);
        Form requestedForm = form(20L);
        Tier existingTier = tier(5L, originalForm);
        Tier incomingTier = tier(5L, requestedForm);
        when(formRepository.findById(20L)).thenReturn(Optional.of(requestedForm));
        when(tierRepository.findById(5L)).thenReturn(Optional.of(existingTier));

        assertThrows(IllegalArgumentException.class, () -> formService.saveTier(20L, incomingTier));

        verify(tierRepository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void keepsExistingTierOnItsOwningForm() {
        Form originalForm = form(10L);
        Tier existingTier = tier(5L, originalForm);
        Tier incomingTier = tier(5L, null);
        when(formRepository.findById(10L)).thenReturn(Optional.of(originalForm));
        when(tierRepository.findById(5L)).thenReturn(Optional.of(existingTier));
        when(tierRepository.save(incomingTier)).thenReturn(incomingTier);

        Tier savedTier = formService.saveTier(10L, incomingTier);

        assertSame(originalForm, savedTier.getForm());
        verify(tierRepository).save(incomingTier);
    }

    private Form form(long id) {
        Form form = new Form();
        form.setId(id);
        return form;
    }

    private Tier tier(long id, Form owner) {
        Tier tier = new Tier();
        tier.setId(id);
        tier.setForm(owner);
        return tier;
    }
}
