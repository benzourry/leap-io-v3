package com.benzourry.leap.assistant;

import com.benzourry.leap.controller.AppController;
import com.benzourry.leap.model.App;
import com.benzourry.leap.model.UserAssistantConfig;
import com.benzourry.leap.repository.UserAssistantConfigRepository;
import com.benzourry.leap.security.CurrentUser;
import com.benzourry.leap.security.UserPrincipal;
import com.benzourry.leap.service.AppService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/app/{appId}/user-assistant")
@PreAuthorize("@authz.isDesigner()")
public class UserAssistantConfigController {

    public record Settings(boolean enabled, String name, String greeting, String instructions,
                           String apiBaseUrl, String model, Map<String, Boolean> capabilities,
                           Map<String, List<Long>> resources, List<String> profileFields) {
        public Settings(boolean enabled, String name, String greeting, String instructions,
                        String apiBaseUrl, String model, Map<String, Boolean> capabilities,
                        Map<String, List<Long>> resources) {
            this(enabled, name, greeting, instructions, apiBaseUrl, model, capabilities, resources, null);
        }
    }
    public record SaveRequest(Settings settings, String apiKey) {}
    public record SettingsResponse(Settings settings, boolean apiKeyConfigured) {}
    public record ModelsRequest(String apiBaseUrl, String apiKey) {}

    private static final int PROFILE_FIELD_MAX_LENGTH = 128;
    static final List<String> DEFAULT_PROFILE_FIELDS = List.of("name", "email");
    private static final Pattern PROFILE_FIELD = Pattern
            .compile("[A-Za-z][A-Za-z0-9_]{0,63}(\\.[A-Za-z][A-Za-z0-9_]{0,63}){0,3}");
    private static final Pattern PROFILE_FIELD_SECRET = Pattern.compile(
            ".*(password|passwd|passphrase|secret|token|credential|authorization|cookie|api_?key|private_?key|access_?key|client_?key|signing_?key|jwt).*");
    private static final Set<String> PROFILE_FIELD_BLOCKED = Set.of("pin", "otp", "mfa");

    private final UserAssistantConfigRepository repository;
    private final AppService appService;
    private final AppController appController;
    private final AssistantCredentialCipher cipher;
    private final AssistantModelFactory modelFactory;
    private final AssistantModelListService modelList;
    private final UserAssistantCapabilityCatalog catalog;
    private final ObjectMapper mapper;

    public UserAssistantConfigController(UserAssistantConfigRepository repository, AppService appService,
                                        AppController appController, AssistantCredentialCipher cipher,
                                        AssistantModelFactory modelFactory, AssistantModelListService modelList,
                                        UserAssistantCapabilityCatalog catalog, ObjectMapper mapper) {
        this.repository = repository;
        this.appService = appService;
        this.appController = appController;
        this.cipher = cipher;
        this.modelFactory = modelFactory;
        this.modelList = modelList;
        this.catalog = catalog;
        this.mapper = mapper;
    }

    @GetMapping
    public SettingsResponse get(@PathVariable long appId, @CurrentUser UserPrincipal principal) {
        checkAccess(appId, principal);
        return repository.findById(appId).map(this::response)
                .orElse(new SettingsResponse(null, false));
    }

    /** Capabilities the designer can grant, so the client renders whatever the catalog defines. */
    @GetMapping("/catalog")
    public List<UserAssistantCapabilityCatalog.Capability> catalog(@PathVariable long appId,
                                                                  @CurrentUser UserPrincipal principal) {
        checkAccess(appId, principal);
        return catalog.list();
    }

    @PutMapping
    @Transactional
    public SettingsResponse save(@PathVariable long appId, @CurrentUser UserPrincipal principal,
                                 @RequestBody SaveRequest request) {
        App app = checkAccess(appId, principal);
        if (request == null || request.settings() == null) {
            throw badRequest("Assistant settings are required.");
        }
        Settings settings = request.settings();
        java.util.LinkedHashMap<String, Boolean> normalizedCapabilities = new java.util.LinkedHashMap<>();
        if (settings.capabilities() != null) normalizedCapabilities.putAll(settings.capabilities());
        catalog.list().forEach(capability -> normalizedCapabilities.putIfAbsent(capability.key(), false));
        java.util.LinkedHashMap<String, java.util.List<Long>> normalizedResources = new java.util.LinkedHashMap<>();
        if (settings.resources() != null) normalizedResources.putAll(settings.resources());
        catalog.resourceKeys().forEach(type -> normalizedResources.putIfAbsent(type, java.util.List.of()));
        normalizedResources.putIfAbsent("start", java.util.List.of(appId));
        List<String> profileFields = settings.profileFields() == null || settings.profileFields().isEmpty()
                ? DEFAULT_PROFILE_FIELDS : settings.profileFields();
        settings = new Settings(settings.enabled(), settings.name(), settings.greeting(), settings.instructions(),
                settings.apiBaseUrl(), settings.model(), normalizedCapabilities, normalizedResources,
                profileFields);
        validate(settings);
        UserAssistantConfig config = repository.findById(appId).orElseGet(UserAssistantConfig::new);
        Settings previous = config.getConfig() == null ? null : mapper.convertValue(config.getConfig(), Settings.class);
        String key = request.apiKey() == null ? "" : request.apiKey().trim();
        if (!key.isEmpty()) {
            validateKey(key);
            config.setEncryptedApiKey(cipher.encrypt(key));
        } else if (previous != null && !previous.apiBaseUrl().equals(settings.apiBaseUrl())
                && config.getEncryptedApiKey() != null) {
            throw badRequest("Enter a new API key when changing providers.");
        }
        if (settings.enabled() && (config.getEncryptedApiKey() == null || config.getEncryptedApiKey().isBlank())) {
            throw badRequest("Enter an API key before enabling the assistant.");
        }
        config.setAppId(appId);
        config.setApp(app);
        config.setConfig(mapper.valueToTree(settings));
        return response(repository.save(config));
    }

    @PostMapping("/models")
    public List<String> models(@PathVariable long appId, @CurrentUser UserPrincipal principal,
                               @RequestBody ModelsRequest request) {
        checkAccess(appId, principal);
        if (request == null) throw badRequest("Provider settings are required.");
        String key = request.apiKey() == null ? "" : request.apiKey().trim();
        if (key.isEmpty()) {
            UserAssistantConfig config = repository.findById(appId)
                    .orElseThrow(() -> badRequest("Enter an API key to load models."));
            Settings previous = mapper.convertValue(config.getConfig(), Settings.class);
            if (!previous.apiBaseUrl().equals(request.apiBaseUrl()) || config.getEncryptedApiKey() == null) {
                throw badRequest("Enter an API key for this provider.");
            }
            key = cipher.decrypt(config.getEncryptedApiKey());
        }
        validateKey(key);
        return modelList.list(modelFactory.normalize(new AssistantDtos.ModelSettings(request.apiBaseUrl(), "model", key)));
    }

    private App checkAccess(long appId, UserPrincipal principal) {
        App app = appService.findById(appId);
        if (!appController.allowAccess(principal, app)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You cannot configure this app.");
        }
        return app;
    }

    private SettingsResponse response(UserAssistantConfig config) {
        return new SettingsResponse(mapper.convertValue(config.getConfig(), Settings.class),
                config.getEncryptedApiKey() != null && !config.getEncryptedApiKey().isBlank());
    }

    private void validate(Settings settings) {
        if (settings.name() == null || settings.name().isBlank() || settings.name().length() > 100
                || settings.greeting() == null || settings.greeting().length() > 2000
                || settings.instructions() == null || settings.instructions().length() > 10000
                || settings.apiBaseUrl() == null || settings.model() == null) {
            throw badRequest("Check the assistant name, greeting and instructions.");
        }
        if (settings.capabilities() == null || !catalog.keys().containsAll(settings.capabilities().keySet())
                || settings.capabilities().values().stream().anyMatch(Objects::isNull) || settings.resources() == null
                || !catalog.resourceKeys().containsAll(settings.resources().keySet())) {
            throw badRequest("Invalid assistant capability or resource scopes.");
        }
        for (List<Long> ids : settings.resources().values()) {
            if (ids == null || ids.size() > 10000 || ids.stream().anyMatch(id -> id == null || id <= 0)) {
                throw badRequest("Invalid assistant resource IDs.");
            }
        }
        if (settings.profileFields() != null && (settings.profileFields().size() > 50
                || settings.profileFields().stream().anyMatch(field -> !isAllowedProfileField(field)))) {
            throw badRequest("Invalid profile field. Use field names or dot-separated paths without credential or token fields.");
        }
        if (settings.enabled() || (settings.apiBaseUrl() != null && !settings.apiBaseUrl().isBlank())
                || (settings.model() != null && !settings.model().isBlank())) {
            modelFactory.normalize(new AssistantDtos.ModelSettings(settings.apiBaseUrl(), settings.model(), "validation-key"));
        }
    }

    static boolean isAllowedProfileField(String field) {
        if (field == null || field.length() > PROFILE_FIELD_MAX_LENGTH || !PROFILE_FIELD.matcher(field).matches()) {
            return false;
        }
        for (String segment : field.split("\\.")) {
            String normalized = segment.toLowerCase(Locale.ROOT);
            if (PROFILE_FIELD_SECRET.matcher(normalized).matches() || PROFILE_FIELD_BLOCKED.contains(normalized)) {
                return false;
            }
        }
        return true;
    }

    private void validateKey(String key) {
        if (key.length() > 4096 || key.chars().anyMatch(character -> character < 33 || character > 126)) {
            throw badRequest("The API key contains unsupported characters.");
        }
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<String> invalidSettings(IllegalArgumentException error) {
        return ResponseEntity.badRequest().body(error.getMessage());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<String> requestError(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(error.getReason());
    }
}
