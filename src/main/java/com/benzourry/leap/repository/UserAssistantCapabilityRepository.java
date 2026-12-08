package com.benzourry.leap.repository;

import com.benzourry.leap.model.UserAssistantCapability;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface UserAssistantCapabilityRepository extends JpaRepository<UserAssistantCapability, String> {

    List<UserAssistantCapability> findAllByOrderBySortOrderAsc();

    boolean existsByCapKey(String capKey);
}
