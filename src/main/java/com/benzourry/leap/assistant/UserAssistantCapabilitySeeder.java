package com.benzourry.leap.assistant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Seeds missing built-in capability definitions on startup. */
@Component
public class UserAssistantCapabilitySeeder implements ApplicationRunner {

    private static final Logger logger = LoggerFactory.getLogger(UserAssistantCapabilitySeeder.class);

    private final UserAssistantCapabilityCatalog catalog;

    public UserAssistantCapabilitySeeder(UserAssistantCapabilityCatalog catalog) {
        this.catalog = catalog;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            catalog.seed();
        } catch (RuntimeException ex) {
            logger.warn("Skipping user assistant capability seed: {}", ex.getMessage());
        }
    }
}
