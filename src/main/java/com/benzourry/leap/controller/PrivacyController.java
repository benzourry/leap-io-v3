package com.benzourry.leap.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/privacy")
public class PrivacyController {
    @GetMapping("/capabilities")
    public Map<String, Integer> capabilities() {
        return Map.of("consentVersion", 1);
    }
}
