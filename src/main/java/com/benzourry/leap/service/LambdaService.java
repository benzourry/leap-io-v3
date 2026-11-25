package com.benzourry.leap.service;

import com.benzourry.leap.config.Constant;
import com.benzourry.leap.exception.OAuth2AuthenticationProcessingException;
import com.benzourry.leap.exception.ResourceNotFoundException;
import com.benzourry.leap.exception.UpstreamServerErrorException;
import com.benzourry.leap.model.*;
import com.benzourry.leap.repository.*;
import com.benzourry.leap.security.UserPrincipal;
import com.benzourry.leap.utility.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.itextpdf.html2pdf.HtmlConverter;
import com.itextpdf.text.Image;
import com.itextpdf.text.Rectangle;
import com.itextpdf.text.pdf.PdfReader;
import com.itextpdf.text.pdf.PdfSignatureAppearance;
import com.itextpdf.text.pdf.PdfStamper;
import com.itextpdf.text.pdf.security.*;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.io.IOUtils;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.graalvm.polyglot.*;
import org.jsoup.Jsoup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.script.ScriptException;
import java.io.*;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Security;
import java.security.cert.Certificate;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
public class LambdaService {

    private static final Logger logger = LoggerFactory.getLogger(LambdaService.class);
    private final LambdaRepository lambdaRepository;
    private final AppRepository appRepository;
    private final EntryService entryService;
    private final LookupService lookupService;
    private final MailService mailService;
    private final EndpointService endpointService;
    private final AccessTokenService accessTokenService;
    private final UserRepository userRepository;
    private final AppUserRepository appUserRepository;
    private final SqlService sqlService;
    private final KryptaService kryptaService;
    private final BucketRepository bucketRepository;
    private final EntryAttachmentRepository entryAttachmentRepository;
    private final SecretRepository secretRepository;
    private final ChatService chatService;
    private final ObjectMapper MAPPER;
    private final LambdaService self;

    //    instance.scheduler.enabled
    @org.springframework.beans.factory.annotation.Value("${instance.scheduler.enabled:true}")
    boolean schedulerEnabled;

    public LambdaService(LambdaRepository lambdaRepository, AppRepository appRepository, EntryService entryService,
                         MailService mailService, EndpointService endpointService, AccessTokenService accessTokenService,
                         LookupService lookupService, UserRepository userRepository, AppUserRepository appUserRepository,
                         EntryAttachmentRepository entryAttachmentRepository,
                         SecretRepository secretRepository,
                         SqlService sqlService, KryptaService kryptaService,
                         BucketRepository bucketRepository,
                         @Lazy ChatService chatService,
                         @Lazy LambdaService lambdaService, ObjectMapper MAPPER,
                         HttpClient HTTP_CLIENT) {
        this.appRepository = appRepository;
        this.lambdaRepository = lambdaRepository;
        this.entryService = entryService;
        this.lookupService = lookupService;
        this.mailService = mailService;
        this.endpointService = endpointService;
        this.accessTokenService = accessTokenService;
        this.userRepository = userRepository;
        this.appUserRepository = appUserRepository;
        this.entryAttachmentRepository = entryAttachmentRepository;
        this.secretRepository = secretRepository;
        this.sqlService = sqlService;
        this.kryptaService = kryptaService;
        this.bucketRepository = bucketRepository;
        this.chatService = chatService;
        this.self = lambdaService;
        this.MAPPER = MAPPER;
        this.HTTP_CLIENT = HTTP_CLIENT;

        this.globalHttpBindings = initHttpBindings();

        this.globalIoBindings = initIoBindings();

        this.globalUtilBindings = initUtilBindings();

        this.globalPdfBindings = initPdfBindings();


    }

    private Map<String, Object> initHttpBindings() {

        Function<String, HttpResponse> _get = (url) -> {
            try {
                var httpGet = HttpRequest.newBuilder()
                        .uri(new URI(url))
                        .GET()
                        .build();

                HttpResponse<String> response = HTTP_CLIENT.send(httpGet, HttpResponse.BodyHandlers.ofString());

                // 4. Handle Errors (Standardized Logic)
                int status = response.statusCode();
                if (status >= 400) {
                    String rawBody = response.body();
                    String clippedBody = (rawBody != null && rawBody.length() > 500) ? rawBody.substring(0, 500) + "..." : rawBody;
                    String detail = String.format("Status %d from [%s]. Body: %s", status, url, clippedBody);

                    if (status == 401 || status == 403) throw new UpstreamServerErrorException("Auth failed: " + detail);
                    if (status >= 500) throw new UpstreamServerErrorException("Server error: " + detail);
                    throw new UpstreamServerErrorException("Request failed: " + detail);
                }

                return response;
            }catch (UpstreamServerErrorException e) {
                throw e;
            } catch (IOException e) {
                throw new RuntimeException("Network error during GET [" + url + "]: " + e.getMessage(), e);
            } catch (URISyntaxException e) {
                throw new RuntimeException("Invalid URL provided: " + url, e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); // Restore interrupt status
                throw new IllegalStateException("Request interrupted for URL: " + url, e);
            } catch (Exception e) {
                // Final fallback for unexpected logic errors (NPE, etc)
                throw new RuntimeException("Unexpected error during GET [" + url + "]: " + e.getMessage(), e);
            }
        };

        BiFunction<String, Map<String, Map<String, Object>>, HttpResponse> _getNew = (url, payload) -> {
            try {
                var httpGet = HttpRequest.newBuilder().uri(new URI(url)).GET();
                Map<String, Object> headers = payload!=null ? payload.get("headers") : null;

//                boolean redirect = Optional.ofNullable(payload)
//                                .map(p -> p.get("options"))
//                                .map(o -> o.get("redirect"))
//                                .map(Boolean.class::cast)
//                                .orElse(false);

                if (headers != null) headers.forEach((k, v) -> httpGet.header(k, v.toString()));

                HttpResponse<String> response = HTTP_CLIENT.send(httpGet.build(), HttpResponse.BodyHandlers.ofString());


                // 4. Handle Errors (Standardized Logic)
                int status = response.statusCode();
                if (status >= 400) {
                    String rawBody = response.body();
                    String clippedBody = (rawBody != null && rawBody.length() > 500) ? rawBody.substring(0, 500) + "..." : rawBody;
                    String detail = String.format("Status %d from [%s]. Body: %s", status, url, clippedBody);

                    if (status == 401 || status == 403) throw new UpstreamServerErrorException("Auth failed: " + detail);
                    if (status >= 500) throw new UpstreamServerErrorException("Server error: " + detail);
                    throw new UpstreamServerErrorException("Request failed: " + detail);
                }

                return response;

            }catch (UpstreamServerErrorException e) {
                throw e;
            } catch (IOException e) {
                throw new RuntimeException("Network error during GET [" + url + "]: " + e.getMessage(), e);
            } catch (URISyntaxException e) {
                throw new RuntimeException("Invalid URL provided: " + url, e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); // Restore interrupt status
                throw new IllegalStateException("Request interrupted for URL: " + url, e);
            } catch (Exception e) {
                // Final fallback for unexpected logic errors (NPE, etc)
                throw new RuntimeException("Unexpected error during GET [" + url + "]: " + e.getMessage(), e);
            }
        };

        TriFunction<String, Map<String, Object>, String, HttpResponse> _post = (url, payload, type) -> {
            try {
                String body = "json".equals(type)
                        ? MAPPER.writeValueAsString(payload)
                        : getFormData(payload);
                String contentType = "json".equals(type)
                        ? "application/json; charset=UTF-8"
                        : "application/x-www-form-urlencoded; charset=UTF-8";
                var httpPost = HttpRequest.newBuilder()
                        .uri(new URI(url))
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .headers("Content-Type", contentType)
                        .build();

                HttpResponse<String> response = HTTP_CLIENT.send(httpPost, HttpResponse.BodyHandlers.ofString());

                // 4. Handle Errors (Standardized Logic)
                int status = response.statusCode();
                if (status >= 400) {
                    String rawBody = response.body();
                    String clippedBody = (rawBody != null && rawBody.length() > 500) ? rawBody.substring(0, 500) + "..." : rawBody;
                    String detail = String.format("Status %d from [%s]. Body: %s", status, url, clippedBody);

                    if (status == 401 || status == 403) throw new UpstreamServerErrorException("Auth failed: " + detail);
                    if (status >= 500) throw new UpstreamServerErrorException("Server error: " + detail);
                    throw new UpstreamServerErrorException("Request failed: " + detail);
                }

                return response;
            }catch (UpstreamServerErrorException e) {
                throw e;
            } catch (IOException e) {
                throw new RuntimeException("Network error during GET [" + url + "]: " + e.getMessage(), e);
            } catch (URISyntaxException e) {
                throw new RuntimeException("Invalid URL provided: " + url, e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); // Restore interrupt status
                throw new IllegalStateException("Request interrupted for URL: " + url, e);
            } catch (Exception e) {
                // Final fallback for unexpected logic errors (NPE, etc)
                throw new RuntimeException("Unexpected error during POST [" + url + "]: " + e.getMessage(), e);
            }
        };

        TriFunction<String, Map<String, Map<String, Object>>, String, HttpResponse> _postNew = (url, payload, type) -> {
            try {
                Map<String, Object> bodyObj = (payload != null) ? payload.getOrDefault("body", Map.of()) : Map.of();
                Map<String, Object> headerObj = (payload != null) ? payload.get("headers") : null;

                String body = "json".equals(type) ? MAPPER.writeValueAsString(bodyObj) : getFormData(bodyObj);
                String contentType = "json".equals(type) ? "application/json; charset=UTF-8" : "application/x-www-form-urlencoded; charset=UTF-8";

                var httpPost = HttpRequest.newBuilder()
                        .uri(new URI(url))
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .headers("Content-Type", contentType);

                if (headerObj != null) {
                    headerObj.forEach((k, v) -> {
                        if (!"Content-Type".equalsIgnoreCase(k)) {
                            httpPost.setHeader(k, v.toString());
                        }
                    });
                }

                HttpResponse<String> response = HTTP_CLIENT.send(httpPost.build(), HttpResponse.BodyHandlers.ofString());

                // 4. Handle Errors (Standardized Logic)
                int status = response.statusCode();
                if (status >= 400) {
                    String rawBody = response.body();
                    String clippedBody = (rawBody != null && rawBody.length() > 500) ? rawBody.substring(0, 500) + "..." : rawBody;
                    String detail = String.format("Status %d from [%s]. Body: %s", status, url, clippedBody);

                    if (status == 401 || status == 403) throw new UpstreamServerErrorException("Auth failed: " + detail);
                    if (status >= 500) throw new UpstreamServerErrorException("Server error: " + detail);
                    throw new UpstreamServerErrorException("Request failed: " + detail);
                }

                return response;


            }catch (UpstreamServerErrorException e) {
                throw e;
            } catch (IOException e) {
                throw new RuntimeException("Network error during GET [" + url + "]: " + e.getMessage(), e);
            } catch (URISyntaxException e) {
                throw new RuntimeException("Invalid URL provided: " + url, e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); // Restore interrupt status
                throw new IllegalStateException("Request interrupted for URL: " + url, e);
            } catch (Exception e) {
                // Final fallback for unexpected logic errors (NPE, etc)
                throw new RuntimeException("Unexpected error during POST [" + url + "]: " + e.getMessage(), e);
            }
        };
        return Map.of("GETo", _get,
                "GET", _getNew,
                "POSTo", _post,
                "POST", _postNew);
    }

    // Optimized IO bindings initialization
    private Map<String, Object> initIoBindings() {
        String destStr = Constant.UPLOAD_ROOT_DIR + "/attachment/";

        Function<String, Path> _path = (filename) -> {
            EntryAttachment entryAttachment = entryAttachmentRepository.findFirstByFileUrl(filename);
            String pathStr = destStr;
            if (entryAttachment != null && entryAttachment.getBucketId() != null) {
                pathStr = destStr + "bucket-" + entryAttachment.getBucketId() + "/";
            }
            return Paths.get(pathStr + filename);
        };

        BiFunction<String, String, Path> _write = (content, filename) -> {
            try {
                Path path = Paths.get(destStr + filename);
                Files.createDirectories(path.getParent());
                return Files.writeString(path, content, StandardCharsets.UTF_8);
            } catch (IOException ex) {
                throw new RuntimeException("Failed to write file: " + ex.getMessage(), ex);
            }
        };

        Function<String, String> _read = (filename) -> {
            try {
                return Files.readString(Paths.get(destStr + filename), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new RuntimeException("Failed to read file: " + e.getMessage(), e);
            }
        };

        Function<Integer, List> _filesFromBucket = (bucketId) ->
                bucketRepository.findPathByBucketId(bucketId.longValue());

        Function<List<String>, String> _zip = (fileList) -> {
            File dir = new File(Constant.UPLOAD_ROOT_DIR + "/tmp/");
            dir.mkdirs();
            String filename = System.currentTimeMillis() + ".zip";
            String zipFile = Constant.UPLOAD_ROOT_DIR + "/tmp/" + filename;

            try (FileOutputStream fos = new FileOutputStream(zipFile);
                 ZipOutputStream zos = new ZipOutputStream(fos)) {

                byte[] buffer = new byte[8192]; // Increased buffer size
                for (String file : fileList) {
                    Path filePath = _path.apply(file);
                    if (filePath == null || !Files.exists(filePath)) {
                        continue;
                    }

                    try (FileInputStream fis = new FileInputStream(filePath.toFile())) {
                        zos.putNextEntry(new ZipEntry(filePath.getFileName().toString()));
                        int length;
                        while ((length = fis.read(buffer)) > 0) {
                            zos.write(buffer, 0, length);
                        }
                        zos.closeEntry();
                    } catch (Exception e) {
                        throw new RuntimeException("Failed to add file to zip: " + e.getMessage(), e);
                    }
                }
            } catch (IOException ioe) {
                throw new RuntimeException("Failed to create zip file: " + ioe.getMessage(), ioe);
            }
            return filename;
        };

        return Map.of(
                "write", _write,
                "read", _read,
                "path", _path,
                "zip", _zip,
                "pathFromBucket", _filesFromBucket
        );
    }

    // Optimized Util bindings initialization
    private Map<String, Object> initUtilBindings() {
        BiFunction<String, String, String> ocr = Helper::ocr;
        BiFunction<String, Map<String, String>, String> replaceMulti = Helper::replaceMulti;

        Function<String, String> btoa = (input) ->
                Base64.getEncoder().encodeToString(input.getBytes(StandardCharsets.UTF_8));

        Function<String, String> atob = (input) ->
                new String(Base64.getDecoder().decode(input), StandardCharsets.UTF_8);

        BiFunction<String, String, String> encode = (input, type) ->
                new DigestUtils(type).digestAsHex(input);

        Function<String, XSSFWorkbook> _readExcel = (filePath) -> {
            try {
                Path path = globalIoBindings.containsKey("path")
                        ? ((Function<String, Path>) globalIoBindings.get("path")).apply(filePath)
                        : Paths.get(Constant.UPLOAD_ROOT_DIR + "/attachment/" + filePath);
                return new XSSFWorkbook(path.toFile());
            } catch (IOException | InvalidFormatException e) {
                throw new RuntimeException("Failed to read Excel file: " + e.getMessage(), e);
            }
        };

        return Map.of(
                "ocr", ocr,
                "replaceMulti", replaceMulti,
                "readExcel", _readExcel,
                "btoa", btoa,
                "atob", atob,
                "hash", encode
        );
    }

    // PDF bindings initialization
    private Map<String, Object> initPdfBindings() {
        Function<String, byte[]> _htmltoPdf = (html) -> {
            try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                HtmlConverter.convertToPdf(html, baos);
                return baos.toByteArray();
            } catch (IOException e) {
                throw new RuntimeException("Failed to convert HTML to PDF: " + e.getMessage(), e);
            }
        };
        return Map.of("fromHtml", _htmltoPdf);
    }

    @Transactional
    public Lambda saveLambda(long appId, Lambda lambda, String email) {
        App app = appRepository.getReferenceById(appId);
        if (lambda.getId() != null) {
            Lambda existing = lambdaRepository.findById(lambda.getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Lambda", "id", lambda.getId()));
            Long existingAppId = existing.getAppId();
            if (existing.getApp() != null) existingAppId = existing.getApp().getId();
            if (!Objects.equals(existingAppId, appId)) {
                throw new IllegalArgumentException("Lambda " + lambda.getId() + " does not belong to app " + appId);
            }
            Set<Long> existingBindingIds = existing.getBinds().stream()
                    .map(LambdaBind::getId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());

            // Only keep existing email if the payload didn't provide a new one
            if (lambda.getEmail() == null || lambda.getEmail().isBlank()) {
                lambda.setEmail(existing.getEmail());
            }

            for (LambdaBind binding : lambda.getBinds()) {
                if (binding.getId() != null && !existingBindingIds.contains(binding.getId())) {
                    throw new IllegalArgumentException(
                            "Lambda binding " + binding.getId() + " does not belong to lambda " + lambda.getId()
                    );
                }
            }
            scriptSourceCache.invalidate(lambda.getId());
        } else {
            lambda.setEmail(email);
        }
        lambda.setApp(app);
        if (lambda.getBinds() != null) {
            lambda.getBinds().forEach(binding -> binding.setLambda(lambda));
        }
        return lambdaRepository.save(lambda);
    }


    public void removeLambda(Long id) {
        scriptSourceCache.invalidate(id);
        lambdaRepository.deleteById(id);
    }

    public Page<Lambda> findByAppId(long appId, Pageable pageable) {
        return lambdaRepository.findByAppId(appId, pageable);
    }

    public Lambda getLambda(long id) {
        return lambdaRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Lambda", "id", id));
    }

    public Lambda getLambdaByCode(String code) {
        return lambdaRepository.findFirstByCode(code)
                .orElseThrow(() -> new ResourceNotFoundException("Lambda", "code", code));
    }

    @Async("asyncExec")
    public CompletableFuture<Map<String, Object>> run(Long id, HttpServletRequest req, HttpServletResponse res, OutputStream out, UserPrincipal userPrincipal) throws ScriptException {
        return CompletableFuture.completedFuture(self.execLambda(id, null, req, res, out, userPrincipal));
    }

    //    @Async("asyncExec")
    public Map<String, Object> stream(Long id, HttpServletRequest req, HttpServletResponse res, OutputStream out, UserPrincipal userPrincipal) throws ScriptException {
        return self.execLambda(id, null, req, res, out, userPrincipal);
    }

    @Async("asyncExec")
    public CompletableFuture<Object> out(Long id, HttpServletRequest req, HttpServletResponse res, UserPrincipal userPrincipal) throws ScriptException {
        Lambda l = lambdaRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Lambda", "id", id));
        String name = userPrincipal == null ? null : userPrincipal.getName();
        boolean isPublic = l.isPublicAccess();
        if (name == null && !isPublic) {
            // access to private lambda from public endpoint is not allowed
            TenantLogger.error(l.getApp().getId(), "lambda", l.getId(), "Private Lambda: Access to private lambda without authentication is not allowed");
            throw new OAuth2AuthenticationProcessingException("Private Lambda: Access to private lambda without authentication is not allowed");
        } else {
            return CompletableFuture.completedFuture(self.execLambda(id, null, req, res, null, userPrincipal).get("out"));
        }
    }

    static final Helper helper = new Helper();
    private Source dayjsSource;

    @PostConstruct
    public void init() {
        try (InputStream is = new ClassPathResource("dayjs.min.js").getInputStream()) {
            String dayjs = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            this.dayjsSource = Source.newBuilder("js", dayjs, "dayjs.js").buildLiteral();
        } catch (IOException e) {
            TenantLogger.error(null, "lambda", null, "Failed to load dayjs.min.js: " + e.getMessage());
            throw new IllegalStateException("Failed to load dayjs.min.js from classpath", e);
        }

        // --- FIXED: WARMUP GRAALVM TO FIX TOMCAT THREAD/SPI ISSUES ---
        logger.info("Warming up GraalVM JS engine...");
        try (Context warmupCtx = Context.newBuilder("js")
                .engine(SHARED_GRAAL_ENGINE)
                .hostClassLoader(this.getClass().getClassLoader())
                // CRITICAL: These rules must EXACTLY match execLambda
                .allowHostClassLookup(name -> name != null && (
                        name.startsWith("java.") ||
                                name.startsWith("com.benzourry.leap.")
                ))
                .allowHostAccess(HOST_ACCESS)
                .allowAllAccess(true)
                .build()) {

            warmupCtx.eval("js", "1+1"); // Forces Truffle initialization immediately
            logger.info("GraalVM JS engine warmed up successfully.");

        } catch (Exception e) {
            logger.error("Failed to warmup GraalVM", e);
        }
        // -----------------------------------------------------------
    }

    @PreDestroy
    public void cleanup() {
        logger.info("Cleaning up LambdaService resources...");

        // Clear caches
        if (scriptSourceCache != null) scriptSourceCache.invalidateAll();

        // Close GraalVM engine
        if (SHARED_GRAAL_ENGINE != null) SHARED_GRAAL_ENGINE.close();

        logger.info("LambdaService cleanup completed");
    }


    private final HttpClient HTTP_CLIENT;
    private final Map<String, Object> globalHttpBindings;
    private final Map<String, Object> globalIoBindings;
    private final Map<String, Object> globalUtilBindings;
    private final Map<String, Object> globalPdfBindings;
    private final Cache<Long, Source> scriptSourceCache = Caffeine.newBuilder()
            .maximumSize(1000)
            .expireAfterAccess(Duration.ofHours(12))
            .build();

    private Source getOrBuildLambdaSource(Lambda lambda) {
        return scriptSourceCache.get(lambda.getId(), id -> {
            String script = lambda.getData().get("f").asText("");
            try {
                return Source.newBuilder("js", script, "lambda-" + id + ".js").build();
            } catch (IOException e) {
                TenantLogger.error(lambda.getAppId(), "lambda", lambda.getId(), "Failed building Source from lambda script " + e.getMessage());
                throw new UncheckedIOException(e);
            }
        });
    }

    // Shared GraalVM Engine for better memory efficiency
    private static final Engine SHARED_GRAAL_ENGINE = Engine.newBuilder()
            .option("engine.WarnInterpreterOnly", "false")
            .build();
    private static final HostAccess HOST_ACCESS = HostAccess.newBuilder(HostAccess.ALL)
            .targetTypeMapping(Value.class, Object.class,
                    Value::hasArrayElements, v -> new LinkedList<>(v.as(List.class)))
//            .allowMapAccess(true)  // ← ADD THIS
//            .allowListAccess(true)  // ← ADD THIS
//            .allowArrayAccess(true) // ← ADD THIS
            .build();

    @Transactional
    public Map<String, Object> execLambda(Long id, Map<String, Object> param, HttpServletRequest req, HttpServletResponse res, OutputStream out, UserPrincipal userPrincipal) {
        Map<String, Object> result = new HashMap<>();
        Map<String, Object> _out = new HashMap<>();

        Lambda lambda = lambdaRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Lambda", "id", id));

        // Outer Try: Manages the Writer resource
        try (Writer writer = out != null ? new OutputStreamWriter(out) : new StringWriter()) {

            String email = userPrincipal != null ? userPrincipal.getEmail() : lambda.getEmail();
            String script = lambda.getData().get("f").asText("");

            // Inner Try: Manages the GraalVM Context resource
            try (Context ctx = Context.newBuilder("js")
                    .engine(SHARED_GRAAL_ENGINE)
                    .hostClassLoader(this.getClass().getClassLoader())
                    .allowHostClassLookup(name -> name != null && (
                            name.startsWith("java.") ||
                                    name.startsWith("com.benzourry.leap.")
                    ))
                    .allowHostAccess(HOST_ACCESS)
                    .allowAllAccess(true)
                    .build()) {

                if (dayjsSource != null && script.contains("dayjs")) {
                    ctx.eval(dayjsSource);
                }

                Value bindings = ctx.getBindings("js");
                bindings.putMember("_out", _out);
                bindings.putMember("_this", lambda);

                if (req != null) bindings.putMember("_request", req);
                if (res != null) bindings.putMember("_response", res);

                if (param == null) param = new HashMap<>();

                if (req != null) {
                    for (Map.Entry<String, String[]> entry : req.getParameterMap().entrySet()) {
                        param.put(entry.getKey(), req.getParameter(entry.getKey()));
                    }

                    if ("POST".equalsIgnoreCase(req.getMethod())) {
                        try {
                            String body = IOUtils.toString(req.getReader());
                            param.put("_body", body);
                        } catch (IOException e) {
                            String errorMsg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                            throw new RuntimeException("Error reading POST request body: " + errorMsg, e);
                        }
                    }
                }

                bindings.putMember("_param", param);

                // Bindings Setup
                lambda.getBinds().forEach(b -> {
                    switch (b.getType()) {
                        case "dataset" -> {
                            Page<EntryDto> datasetEntries = entryService.findListByDataset(
                                    b.getSrcId(), "%", email, new HashMap<>(), null, "AND", null, null,
                                    PageRequest.of(0, Integer.MAX_VALUE), req
                            );
                            bindings.putMember(b.getType() + "_" + b.getSrcId(), datasetEntries);
                        }
                        case "_secret" -> {
                            List<Secret> secrets = secretRepository.findByAppIdAndEnabled(lambda.getApp().getId(), 1);
                            Map<String, String> secretMap = new HashMap<>();
                            secrets.forEach(s -> secretMap.put(s.getKey(), s.getValue()));
                            bindings.putMember("_secret", secretMap);
                        }
                        case "dashboard" -> bindings.putMember(b.getType() + "_" + b.getSrcId(),
                                entryService.getDashboardMapDataNativeNew(b.getSrcId(), new HashMap<>(), email, req));
                        case "lookup" -> {
                            try {
                                Map<String, Object> lookupMap = lookupService.findAllEntry(
                                        b.getSrcId(), null, req, true, PageRequest.of(0, Integer.MAX_VALUE)
                                );
                                bindings.putMember(b.getType() + "_" + b.getSrcId(), lookupMap);
                            } catch (IOException e) {
                                String errorMsg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                                throw new RuntimeException("Error loading Lookup: " + errorMsg, e);
                            }
                        }
                        case "_entry" -> bindings.putMember("_entry", entryService);
                        case "_lookup" -> bindings.putMember("_lookup", lookupService);
                        case "_mail" -> {
                            TriFunction<Integer, Entry, Lambda, String> sendWithTemplate = (templateId, entry, l) -> {
                                mailService.sendWithTemplate(templateId, entry, l, email);
                                return "";
                            };
                            BiFunction<Map<String, String>, Lambda, String> send = (params, l) -> {
                                mailService.send(params, l, email);
                                return "";
                            };
                            bindings.putMember("_mail", Map.of("sendWithTemplate", sendWithTemplate, "send", send));
                        }
//                        case "_endpoint" -> {
//                            QuadFunction<String, Map<String, Object>, Object, Lambda, Object> _run = (code, p, remove, body) -> {
//                                try {
//                                    return endpointService.run(code, p, body, userPrincipal, lambda);
//                                } catch (Exception e) {
//                                    throw new RuntimeException("Error requesting Endpoint: " + e.getMessage(), e);
//                                }
//                            };
//                            bindings.putMember("_endpoint", Map.of("run", _run));
//                        }
                        case "_endpoint" -> {
                            QuadFunction<String, Map<String, Object>, Object, Lambda, Object> _run = (code, p, remove, body) -> {
                                try {
                                    // Extract headers from the current HttpServletRequest if it exists
                                    Map<String, String> headers = new HashMap<>();
                                    if (req != null && req.getHeaderNames() != null) {
                                        java.util.Enumeration<String> headerNames = req.getHeaderNames();
                                        while (headerNames.hasMoreElements()) {
                                            String key = headerNames.nextElement();
                                            headers.put(key, req.getHeader(key));
                                        }
                                    }

                                    // Pass the extracted headers to a new overloaded run method
                                    return endpointService.run(code, lambda.getApp().getId(), p, headers, body, userPrincipal);
                                } catch (Exception e) {
                                    throw new RuntimeException("Error requesting Endpoint: " + e.getMessage(), e);
                                }
                            };
                            bindings.putMember("_endpoint", Map.of("run", _run));
                        }
                        case "_mapper" -> {
                            Function<Object, Map> _toMap = (o) -> MAPPER.convertValue(o, Map.class);
                            Function<Object, Entry> _toEntry = (o) -> MAPPER.convertValue(o, Entry.class);
                            bindings.putMember("_mapper", MAPPER);
                            bindings.putMember("_toMap", _toMap);
                            bindings.putMember("_toEntry", _toEntry);
                        }
                        case "_token" -> bindings.putMember("_token", accessTokenService);
                        case "_user" -> {
                            Map<String, Object> _user = new HashMap<>();
                            if (userPrincipal != null) {
                                userRepository.findById(userPrincipal.getId()).ifPresent(user -> {
                                    _user.putAll(MAPPER.convertValue(user, Map.class));
                                    List<AppUser> groups = appUserRepository.findByUserIdAndStatus(userPrincipal.getId(), "approved");
                                    Map<Long, UserGroup> groupMap = groups.stream()
                                            .collect(Collectors.toMap(x -> x.getGroup().getId(), AppUser::getGroup));
                                    _user.put("groups", groupMap);
                                });
                            }
                            bindings.putMember("_user", _user);
                        }
                        case "_sql" -> bindings.putMember("_sql", sqlService);
                        case "_io" -> bindings.putMember("_io", globalIoBindings);
                        case "_pdf" -> bindings.putMember("_pdf", globalPdfBindings);
                        case "_cogna" -> bindings.putMember("_cogna", chatService);
                        case "_krypta" -> bindings.putMember("_krypta", kryptaService);
                        case "_util" -> bindings.putMember("_util", globalUtilBindings);
                        case "_helper" -> bindings.putMember("_helper", helper);
                        case "_http" -> bindings.putMember("_http", globalHttpBindings);
                        case "_jsoup" -> {
                            Function<String, org.jsoup.nodes.Document> parse = Jsoup::parse;
                            Function<String, org.jsoup.nodes.Document> parseBodyFragment = Jsoup::parseBodyFragment;
                            Function<String, org.jsoup.Connection> connect = Jsoup::connect;
                            bindings.putMember("_jsoup", Map.of("parse", parse, "parseBodyFragment", parseBodyFragment, "connect", connect));
                        }
                        case "_log" -> {
                            Map<String, Consumer<Object>> loggerObj = Map.of(
                                    "info", msg -> TenantLogger.info(lambda.getAppId(), "lambda", lambda.getId(), String.valueOf(msg)),
                                    "error", msg -> TenantLogger.error(lambda.getAppId(), "lambda", lambda.getId(), String.valueOf(msg)),
                                    "success", msg -> TenantLogger.success(lambda.getAppId(), "lambda", lambda.getId(), String.valueOf(msg))
                            );
                            bindings.putMember("_log", loggerObj);
                        }
                        case "_live" -> {
                            BiFunction<List<String>, String, Map<String, HttpResponse>> _pingPublish = (channels, msg) -> {
                                Map<String, HttpResponse> responses = new HashMap<>();
                                for (String c : channels) {
                                    try {
                                        String channelName = "app-" + lambda.getApp().getId() + "-" + c;
                                        var httpPost = HttpRequest.newBuilder()
                                                .uri(new URI(Constant.BROKER_BASE_HTTP + "/pass/" + channelName))
                                                .POST(HttpRequest.BodyPublishers.ofString(
                                                        MAPPER.writeValueAsString(Map.of("content", msg, "channel", c))
                                                ))
                                                .headers("Content-Type", "application/json; charset=UTF-8");
                                        var response = HTTP_CLIENT.send(httpPost.build(), HttpResponse.BodyHandlers.ofString());
                                        responses.put(c, response);
                                    } catch (IOException | InterruptedException | URISyntaxException e) {
                                        if (e instanceof InterruptedException) {
                                            Thread.currentThread().interrupt();
                                        }
                                        String errorMsg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                                        throw new RuntimeException("Live ping failed: " + errorMsg, e);
                                    }
                                }
                                return responses;
                            };
                            bindings.putMember("_live", Map.of("publish", _pingPublish));
                        }
                        default -> logger.warn("Unknown binding type: " + b.getType());
                    }
                });

                String dev = lambda.getApp().isLive() ? "" : "--dev";
                bindings.putMember("_env", Map.of(
                        "IO_BASE_API_URL", Constant.IO_BASE_DOMAIN + "/api",
                        "IO_BASE_URL", Constant.IO_BASE_DOMAIN,
                        "UI_BASE_URL", "https://" + lambda.getApp().getAppPath() + dev + "." + Constant.UI_BASE_DOMAIN + "/#",
                        "UPLOAD_DIR", Constant.UPLOAD_ROOT_DIR + "/attachment/",
                        "TMP_DIR", Constant.UPLOAD_ROOT_DIR + "/tmp/"));

                Consumer<Object> printFn = obj -> {
                    try {
                        writer.write(String.valueOf(obj));
                        writer.write("\n");
                        writer.flush();
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                };

                bindings.putMember("print", printFn);
                bindings.putMember("console", Map.of("log", printFn));

                // Execute script
                Value val = ctx.eval(getOrBuildLambdaSource(lambda));

                result.put("success", true);
                result.put("print", writer.toString().trim());
                result.put("out", MAPPER.convertValue(_out, Map.class));

            } catch (org.graalvm.polyglot.PolyglotException e) {
                // 1. GraalVM / Javascript Execution Errors
                String errorMsg;
                if (e.isSyntaxError()) {
                    errorMsg = "JavaScript Syntax Error: " + e.getMessage();
                } else if (e.isHostException()) {

                    Throwable hostCause = e.asHostException();
                    String rootMessage = hostCause.getMessage() != null ? hostCause.getMessage() : hostCause.getClass().getSimpleName();

                    boolean isJsoupError = java.util.Arrays.stream(hostCause.getStackTrace())
                            .anyMatch(st -> st.getClassName().startsWith("org.jsoup."));

                    boolean isJacksonError = java.util.Arrays.stream(hostCause.getStackTrace())
                            .anyMatch(st -> st.getClassName().startsWith("com.fasterxml.jackson."));

                    boolean isPdfError = java.util.Arrays.stream(hostCause.getStackTrace())
                            .anyMatch(st -> st.getClassName().startsWith("com.itextpdf."));

                    if (isJsoupError) {
                        errorMsg = "_jsoup error : " + rootMessage;
                    } else if (isJacksonError) {
                        errorMsg = "_mapper error : " + rootMessage;
                    } else if (isPdfError) {
                        errorMsg = "_pdf error : " + rootMessage;
                    } else {
                        errorMsg = "Java Interop Error : " + rootMessage;
                    }

//                    errorMsg = "Java Interop Error: " + e.asHostException().getMessage();
                } else {
                    errorMsg = "JavaScript Execution Error: " + e.getMessage();
                }
                logger.error(errorMsg, e);
                throw new RuntimeException(errorMsg, e);

            } catch (org.springframework.dao.DataAccessException e) {
                // 2. Database Errors during environment setup
                String errorMsg = "Database error while preparing lambda data: " + e.getMostSpecificCause().getMessage();
                logger.error(errorMsg, e);
                throw new RuntimeException(errorMsg, e);

            } catch (IllegalArgumentException e) {
                // 3. Mapping / JSON Parsing Errors
                String errorMsg = "Data conversion error in bindings: " + (e.getMessage() != null ? e.getMessage() : "Invalid argument");
                logger.error(errorMsg, e);
                throw new RuntimeException(errorMsg, e);

            } catch (RuntimeException e) {
                // 4. General Runtime Exceptions (NullPointers, etc.)
                String errorMsg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                logger.error("Error setting up lambda bindings: " + errorMsg, e);
                throw e; // Don't wrap a RuntimeException in another RuntimeException
            }

        } catch (Exception e) {
            String errorMsg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            TenantLogger.error(lambda.getAppId(), "lambda", lambda.getId(), "Error executing lambda: "+errorMsg);
            throw (RuntimeException) e;
        } finally {
            // Safe Cleanup
            try {
                if (out != null) out.flush();
            } catch (IOException e) {
                String errorMsg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                TenantLogger.error(lambda.getAppId(), "lambda", lambda.getId(), "Error flushing output stream: " + errorMsg);
            }
        }

        return result;
    }

    // type, moduleId, message, timestamp, userPrincipal

    /**
     * Convert a Graal Value (or nested structures) into pure Java objects (Maps, Lists, Strings, Numbers, Booleans).
     * This must run while Context is still open.
     */
    private Object convertValueToJava(Value v) {
        if (v == null || v.isNull()) return null;

        // primitives
        if (v.isBoolean()) return v.asBoolean();
        if (v.isNumber()) {
            // return the most appropriate numeric type
            Number n = v.as(Number.class);
            return n;
        }
        if (v.isString()) return v.asString();

        // array-like
        if (v.hasArrayElements()) {
            long sizeLong = v.getArraySize();
            int size = sizeLong > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) sizeLong;
            List<Object> list = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                list.add(convertValueToJava(v.getArrayElement(i)));
            }
            return list;
        }

        // object-like (with members)
        if (v.hasMembers()) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (String key : v.getMemberKeys()) {
                try {
                    map.put(key, convertValueToJava(v.getMember(key)));
                } catch (Throwable t) {
                    // safety: some host objects may throw; convert to string fallback
                    try {
                        map.put(key, v.getMember(key).toString());
                    } catch (Throwable ignore) {
                        map.put(key, "[unserializable]");
                    }
                }
            }
            return map;
        }

        // fallback for other kinds (functions, proxies, host objects)
        if (v.canExecute()) {
            return "[Function]";
        }

        // If it's a host object wrapped into Value, unwrap to Java object if possible
        try {
            if (v.isHostObject()) {
                Object host = v.asHostObject();
                return host;
            }
        } catch (Throwable ignored) {
        }

        return v.toString();
    }

    private String getFormData(Map<String, Object> m) {
        StringBuilder sb = new StringBuilder(m.size() * 32);
        boolean first = true;
        for (Map.Entry<String, Object> entry : m.entrySet()) {
            if (!first) sb.append('&');
            sb.append(entry.getKey())
                    .append('=')
                    .append(URLEncoder.encode(String.valueOf(entry.getValue()), StandardCharsets.UTF_8));
            first = false;
        }
        return sb.toString();
    }

    @Scheduled(cron = "0 0/10 * * * ?") //0 */1 * * * *
    public Map<String, Object> runSchedule() {

        if (!schedulerEnabled) {
            logger.info("Scheduler disabled - skipping scheduled lambda execution");
            return null;
        }

        Calendar now = Calendar.getInstance();

        String clock = String.format("%02d%02d", now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE));
        int day = now.get(Calendar.DAY_OF_WEEK); // sun=1, mon=2, tues=3,wed=4,thur=5,fri=6,sat=7
        int date = now.get(Calendar.DAY_OF_MONTH);
        int month = now.get(Calendar.MONTH); // 0-based month, ie: Jan=0, Feb=1, March=2
        logger.info("START Sched Lambda execution:" + clock);

        for (Lambda s : lambdaRepository.findScheduledByClock(clock)) {
            if ("daily".equals(s.getFreq()) ||
                    ("weekly".equals(s.getFreq()) && s.getDayOfWeek() == day) ||
                    ("monthly".equals(s.getFreq()) && s.getDayOfMonth() == date) ||
                    ("yearly".equals(s.getFreq()) && s.getMonthOfYear() == month && s.getDayOfMonth() == date)
            ) {
                logger.info("Running Lambda: " + s.getName());
                User user = userRepository.findFirstByEmailAndAppId(s.getEmail(), s.getApp().getId()).orElse(null);
                try {
                    long start = System.currentTimeMillis();
                    self.run(s.getId(), null, null, null, UserPrincipal.create(user));
                    long end = System.currentTimeMillis();
                    logger.info("Sched Lambda Duration (" + s.getName() + "):" + (end - start));
                } catch (ScriptException e) {
                    logger.error("ERROR executing Lambda:" + s.getName(), e);
                }
            }
        }
        return null;
    }

    @Async("asyncExec")
    public CompletableFuture<Object> action(String action, Long id, HttpServletRequest req, HttpServletResponse res, UserPrincipal userPrincipal) throws ScriptException {
        Lambda l = lambdaRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Lambda", "id", id));
        String name = userPrincipal == null ? null : userPrincipal.getName();
        boolean isPublic = l.isPublicAccess();
        if (name == null && !isPublic) {
            // access to private lambda from public endpoint is not allowed
            throw new OAuth2AuthenticationProcessingException("Private Lambda: Access to private lambda without authentication is not allowed");
        } else {
            return CompletableFuture.completedFuture(self.execLambda(id, null, req, res, null, userPrincipal).get(action));
        }

    }

    public CompletableFuture<Object> actionCode(String code, HttpServletRequest req, HttpServletResponse res, OutputStream out, UserPrincipal userPrincipal, String action) throws ScriptException {
        Lambda l = lambdaRepository.findFirstByCode(code)
                .orElseThrow(() -> new ResourceNotFoundException("Lambda", "code", code));

        String name = userPrincipal == null ? null : userPrincipal.getName();
        boolean isPublic = l.isPublicAccess();
        if (name == null && !isPublic) {
            // access to private lambda from public endpoint is not allowed
            throw new OAuth2AuthenticationProcessingException("Private Lambda: Access to private lambda without authentication is not allowed");
        } else {
            long start = System.currentTimeMillis();
            CompletableFuture<Object> cf = CompletableFuture.completedFuture(self.execLambda(l.getId(), null, req, res, out, userPrincipal).get(action));
            long end = System.currentTimeMillis();
            logger.info("Lambda Duration (" + l.getName() + "):" + (end - start));
            return cf;
        }


    }

    public boolean checkByCode(String code) {
        return lambdaRepository.checkByCode(code) > 0;
    }


    //    @Async("asyncExec")
    public byte[] pdf(Long id, String code, HttpServletRequest req,
                      HttpServletResponse res, UserPrincipal userPrincipal) {

        // Resolve Lambda
        Lambda lambda = (id != null)
                ? lambdaRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Lambda", "id", id))
                : lambdaRepository.findFirstByCode(code)
                .orElseThrow(() -> new ResourceNotFoundException("Lambda", "code", code));

        String username = (userPrincipal != null) ? userPrincipal.getName() : null;

        // Access control
        if (username == null && !lambda.isPublicAccess()) {
            throw new OAuth2AuthenticationProcessingException(
                    "Private Lambda: Access to private lambda without authentication is not allowed"
            );
        }

        // Execute Lambda
        Object printContent = self.execLambda(lambda.getId(), null, req, res, null, userPrincipal).get("print");
        String html = (printContent != null) ? printContent.toString() : "";

        byte[] pdfBytes;
        // Convert HTML to PDF
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            HtmlConverter.convertToPdf(html, baos);
            pdfBytes = baos.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("Failed to generate PDF :"+ e.getMessage(), e);
        }

        if (lambda.getData().at("/digisign").asBoolean(false) && lambda.getSigna() != null) {
            return pdfWithSignature(lambda, pdfBytes);
        } else {
            return pdfBytes;
        }
    }

    public byte[] pdfWithSignature(Lambda lambda, byte[] pdfBytes) {

        if (lambda.getSigna() == null) {
            return pdfBytes;
        }

        Signa signa = lambda.getSigna();

        String keyPath = Constant.UPLOAD_ROOT_DIR + "/attachment/signa-" + signa.getId() + "/" + signa.getKeyPath();

        if (keyPath == null) {
            throw new RuntimeException("Signature key path is not set");
        }

        Path path = Paths.get(keyPath);

        if (!Files.exists(path)) {
            throw new RuntimeException("Signature key file does not exist: " + keyPath);
        }

        if (!Files.isReadable(path)) {
            throw new RuntimeException("Signature key file is not readable: " + keyPath);
        }

        char[] pwd = (signa.getPassword() == null) ? new char[0] : signa.getPassword().toCharArray();

        try {

            KeyStore ks = KeyStore.getInstance(signa.getKeystoreType());
            try (InputStream ksStream = new FileInputStream(Constant.UPLOAD_ROOT_DIR + "/attachment/signa-" + signa.getId() + "/" + signa.getKeyPath())) {
                ks.load(ksStream, pwd);
            }
            String alias = ks.aliases().nextElement();
            PrivateKey pk = (PrivateKey) ks.getKey(alias, pwd);
            Certificate[] chain = ks.getCertificateChain(alias);

            Image image = null;
            if (signa.getImagePath() != null) {
                image = Image.getInstance(Constant.UPLOAD_ROOT_DIR + "/attachment/signa-" + signa.getId() + "/" + signa.getImagePath());
            }

            byte[] signedPdfBytes = signPdf(
                    pdfBytes,
                    signa.getHashAlg(),
                    pk,
                    chain,
                    signa.getReason(),
                    signa.getLocation(),
                    image,
//                   new Rectangle(36, 48, 144, 80),
                    new Rectangle(signa.getStampLlx(), signa.getStampLly(), signa.getStampUrx(), signa.getStampUry()),
                    1,
                    "sigField", Boolean.TRUE.equals(signa.getShowStamp())
            );

            return signedPdfBytes;
        } catch (Exception e) {
            throw new RuntimeException("Failed to sign PDF", e);
        }

    }

    public static byte[] signPdf(byte[] pdfBytes,
                                 String hashAlgo,
                                 PrivateKey pk,
                                 Certificate[] chain,
                                 String reason,
                                 String location,
                                 Image image,
                                 Rectangle rect,
                                 int pageNum,
                                 String fieldName,
                                 boolean showStamp) throws Exception {

        // --- Register BC provider ---
        if (Security.getProvider("BC") == null) {
            Security.addProvider(new org.bouncycastle.jce.provider.BouncyCastleProvider());
        }

        ByteArrayOutputStream signedBaos = new ByteArrayOutputStream();
        PdfReader reader = new PdfReader(new ByteArrayInputStream(pdfBytes));
        PdfStamper stamper = PdfStamper.createSignature(reader, signedBaos, '\0', null, true);

        // Signature appearance
        PdfSignatureAppearance psa = stamper.getSignatureAppearance();
        psa.setReason(reason);
        psa.setLocation(location);

        if (showStamp) {
            if (image != null) {
                psa.setImage(image);
            }
            psa.setVisibleSignature(rect, pageNum, fieldName);
        }

        ExternalDigest digest = new BouncyCastleDigest();
        ExternalSignature signature = new PrivateKeySignature(pk, hashAlgo, "BC");

        MakeSignature.signDetached(
                stamper.getSignatureAppearance(),
                digest,
                signature,
                chain,
                null,
                null,
                null,
                0,
                MakeSignature.CryptoStandard.CADES
        );

        return signedBaos.toByteArray();
    }

}
