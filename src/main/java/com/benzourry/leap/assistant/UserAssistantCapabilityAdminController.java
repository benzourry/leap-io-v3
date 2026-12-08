package com.benzourry.leap.assistant;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * Platform-level maintenance of the user-assistant capability catalog. Any change here is picked
 * up by the designer settings screen and the runtime on the next request.
 */
@RestController
@RequestMapping("/api/platform/user-assistant/capability")
@PreAuthorize("@authz.isManager()")
public class UserAssistantCapabilityAdminController {

    private final UserAssistantCapabilityAdminService service;

    public UserAssistantCapabilityAdminController(UserAssistantCapabilityAdminService service) {
        this.service = service;
    }

    @GetMapping
    public List<UserAssistantCapabilityAdminService.Entry> list() {
        return service.list();
    }

    @PostMapping
    public UserAssistantCapabilityAdminService.Entry save(
            @RequestBody UserAssistantCapabilityAdminService.Entry request) {
        return service.save(request);
    }

    @DeleteMapping("/{key}")
    public Map<String, Object> remove(@PathVariable String key) {
        service.delete(key);
        return Map.of("success", true);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<String> requestError(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(error.getReason());
    }
}
