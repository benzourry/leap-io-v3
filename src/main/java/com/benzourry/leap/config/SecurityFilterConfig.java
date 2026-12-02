package com.benzourry.leap.config;

import com.benzourry.leap.model.DynamicOauth2Provider;
import com.benzourry.leap.repository.DynamicOauth2ProviderRepository;
import com.benzourry.leap.security.*;
import com.benzourry.leap.security.oauth2.CustomOAuth2UserService;
import com.benzourry.leap.security.oauth2.HttpCookieOAuth2AuthorizationRequestRepository;
import com.benzourry.leap.security.oauth2.OAuth2AuthenticationFailureHandler;
import com.benzourry.leap.security.oauth2.OAuth2AuthenticationSuccessHandler;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.DefaultMapOAuth2AccessTokenResponseConverter;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.logout.LogoutFilter;
import org.springframework.web.client.RestClient;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.HtmlUtils;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity(
        securedEnabled = true,
        jsr250Enabled = true
)
public class SecurityFilterConfig {

    private final CustomUserDetailsService customUserDetailsService;
    private final CustomOAuth2UserService customOAuth2UserService;
    private final ClientRegistrationRepository clientRegistrationRepository;
    private final OAuth2AuthenticationSuccessHandler oAuth2AuthenticationSuccessHandler;
    private final OAuth2AuthenticationFailureHandler oAuth2AuthenticationFailureHandler;
    private final ApiKeyAuthFilter authFilter;

    private final ImpersonationFilter impersonationFilter;

    private final DynamicOauth2ProviderRepository dynamicOauth2ProviderRepository;
    private final OriginValidationFilter originValidationFilter;

    private static final String AUTHORIZE_PATH = "/oauth2/authorize/";

    public SecurityFilterConfig(CustomUserDetailsService customUserDetailsService,
                                CustomOAuth2UserService customOAuth2UserService,
                                ClientRegistrationRepository clientRegistrationRepository,
                                OAuth2AuthenticationSuccessHandler oAuth2AuthenticationSuccessHandler,
                                OAuth2AuthenticationFailureHandler oAuth2AuthenticationFailureHandler,
                                ApiKeyAuthFilter authFilter,
                                ImpersonationFilter impersonationFilter,
                                DynamicOauth2ProviderRepository dynamicOauth2ProviderRepository,
                                OriginValidationFilter originValidationFilter) {
        this.customUserDetailsService = customUserDetailsService;
        this.customOAuth2UserService = customOAuth2UserService;
        this.clientRegistrationRepository = clientRegistrationRepository;
        this.oAuth2AuthenticationSuccessHandler = oAuth2AuthenticationSuccessHandler;
        this.oAuth2AuthenticationFailureHandler = oAuth2AuthenticationFailureHandler;
        this.authFilter = authFilter;
        this.impersonationFilter = impersonationFilter;
        this.dynamicOauth2ProviderRepository = dynamicOauth2ProviderRepository;
        this.originValidationFilter = originValidationFilter;
    }

    @Bean
    public TokenAuthenticationFilter tokenAuthenticationFilter() {
        return new TokenAuthenticationFilter(customUserDetailsService);
    }

    @Bean
    public HttpCookieOAuth2AuthorizationRequestRepository cookieAuthorizationRequestRepository() {
        return new HttpCookieOAuth2AuthorizationRequestRepository();
    }

    @Bean
    public FilterRegistrationBean<OriginValidationFilter> originValidationFilterRegistration() {
        FilterRegistrationBean<OriginValidationFilter> registration =
                new FilterRegistrationBean<>(originValidationFilter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {

        CustomAuthorizationRequestResolver resolver = new CustomAuthorizationRequestResolver(this.clientRegistrationRepository);
        HttpCookieOAuth2AuthorizationRequestRepository cookieRepo = cookieAuthorizationRequestRepository();

        // Renders a POST form instead of redirecting for providers flagged with authorizationMethod=POST
        PostAuthorizationRequestFilter postAuthorizationFilter = new PostAuthorizationRequestFilter(
                resolver, cookieRepo, dynamicOauth2ProviderRepository);

        http
                .cors(Customizer.withDefaults())
                .securityMatcher("/**")
                .sessionManagement(handler-> handler.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers( headers ->{
                    headers
                            .cacheControl(Customizer.withDefaults())
                            .frameOptions( fo-> fo.disable());
                })
                .csrf(csrf->csrf.disable())
                .formLogin(fl->fl.disable())
                .httpBasic(hb->hb.disable())
                .exceptionHandling(handler-> handler.authenticationEntryPoint(new RestAuthenticationEntryPoint()))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/",
                                "/error",
                                "/favicon.ico",
                                "/**.png", "/*/*.png",
                                "/**.gif","/*/*.gif",
                                "/**.svg","/*/*.svg",
                                "/**.jpg","/*/*.jpg",
                                "/**.html","/*/*.html",
                                "/**.css","/*/*.css",
                                "/**.js","/*/*.js",
                                "/auth/**", "/oauth2/**", "/logout",
                                "/api/public/**", "/api/entry/file/**",
                                "/api/cogna/*/file/**",
                                "/api/signa/*/file/**",
                                "/api/form/qr",
                                "/api/cogna/*/ingested-file/**",
                                "/api/app/path/**",
                                "/api/run/app/path/**",
                                "/api/app/logo/**", "/api/app/*/logo/**", "/api/app/*/manifest.json",
                                "/api/app/check-code-key",
                                "/api/app/check-by-key",
                                "/api/app/*/export",
                                "/api/push/**",
                                "/api/app/time",
                                "/api/cogna/export-log-csv",
                                "/api/cogna/*/export-log-csv",
                                "/api/krypta/*/verify-hash",
                                "/error",
                                "/api/at/clear-token",
                                "/api/lambda/*/out", "/~/**", "/$/**","/~cogna/**",
                                "/api/lambda/*/print",
                                "/user/*/photo/*",
                                "/api/bucket/zip-download/**",
                                "/api/bucket/oauth/**",
                                "/report/**", "/token/get", "/px/**",
                                "/ws/**", "/ws-sockjs/**", "/live/**").permitAll()
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .anyRequest().authenticated()
                )
                .oauth2Login(oauth2Login->{
                    oauth2Login
                            .tokenEndpoint(token -> token.accessTokenResponseClient(bearerTokenResponseClient()))
                            .authorizationEndpoint(authEp->authEp
                                    .baseUri("/oauth2/authorize")
                                    .authorizationRequestResolver(resolver)
                                    .authorizationRequestRepository(cookieRepo)
                            )
                            .userInfoEndpoint(uie->uie.userService(customOAuth2UserService))
                            .successHandler(oAuth2AuthenticationSuccessHandler)
                            .failureHandler(oAuth2AuthenticationFailureHandler);
                })
                .logout(logout-> logout
                        .logoutUrl("/oauth2/logout")
                        .clearAuthentication(true)
                        .invalidateHttpSession(true)
                        .deleteCookies("JSESSIONID")
                        .permitAll()
                        .logoutSuccessHandler(new LogoutSuccessHandler(HttpStatus.OK))
                );

        // Must run before Spring's redirect filter, which would otherwise issue a 302 for providers we handle
        http.addFilterBefore(postAuthorizationFilter, OAuth2AuthorizationRequestRedirectFilter.class);

        http.addFilterBefore(originValidationFilter, LogoutFilter.class);
        http.addFilterBefore(tokenAuthenticationFilter(), UsernamePasswordAuthenticationFilter.class);
        http.addFilterBefore(authFilter, UsernamePasswordAuthenticationFilter.class);
        // Intercepts the fully authenticated user and swaps the context if impersonation headers exist
        http.addFilterAfter(impersonationFilter, TokenAuthenticationFilter.class);

        return http.build();
    }


    public static OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> bearerTokenResponseClient() {
        Converter<Map<String, Object>, OAuth2AccessTokenResponse> linkedinMapConverter = tokenResponse -> {
            var withTokenType = new HashMap<>(tokenResponse);
            withTokenType.put(OAuth2ParameterNames.TOKEN_TYPE, OAuth2AccessToken.TokenType.BEARER.getValue());
            return new DefaultMapOAuth2AccessTokenResponseConverter().convert(withTokenType);
        };

        RestClientAuthorizationCodeTokenResponseClient client = new RestClientAuthorizationCodeTokenResponseClient();
        RestClient restClient = RestClient.builder()
                .messageConverters(converters -> {
                    converters.clear();
                    converters.add(new FormHttpMessageConverter());
                    var tokenConverter = new OAuth2AccessTokenResponseHttpMessageConverter();
                    tokenConverter.setAccessTokenResponseConverter(linkedinMapConverter);
                    converters.add(tokenConverter);
                })
                .build();

        client.setRestClient(restClient);
        return client;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration authenticationConfiguration) throws Exception {
        return authenticationConfiguration.getAuthenticationManager();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * Extracts the registration id from {@code /oauth2/authorize/{registrationId}}, ignoring the
     * context path and anything deeper (e.g. derived API paths that merely end with a provider name).
     */
    private static String resolveRegistrationId(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        if (!path.startsWith(AUTHORIZE_PATH)) {
            return null;
        }
        String registrationId = path.substring(AUTHORIZE_PATH.length());
        return registrationId.isEmpty() || registrationId.contains("/") ? null : registrationId;
    }

    private static String buildAutoPostFormHtml(String authorizationRequestUri, String providerName) {
        int queryIndex = authorizationRequestUri.indexOf('?');
        String actionUrl = queryIndex > -1 ? authorizationRequestUri.substring(0, queryIndex) : authorizationRequestUri;
        String query = queryIndex > -1 ? authorizationRequestUri.substring(queryIndex + 1) : "";

        StringBuilder inputs = new StringBuilder();
        for (String param : query.split("&")) {
            if (param.isBlank()) {
                continue;
            }
            int eqIndex = param.indexOf('=');
            String key = eqIndex > -1 ? param.substring(0, eqIndex) : param;
            String value = eqIndex > -1 ? param.substring(eqIndex + 1) : "";

            inputs.append("         <input type=\"hidden\" name=\"")
                    .append(HtmlUtils.htmlEscape(decodeQueryComponent(key)))
                    .append("\" value=\"")
                    .append(HtmlUtils.htmlEscape(decodeQueryComponent(value)))
                    .append("\" />\n");
        }

        return "<html>\n"
                + "   <body onload=\"document.forms[0].submit()\">\n"
                + "      <p>Redirecting to " + HtmlUtils.htmlEscape(providerName) + "...</p>\n"
                + "      <form method=\"POST\" action=\"" + HtmlUtils.htmlEscape(actionUrl) + "\">\n"
                + inputs
                + "      </form>\n"
                + "   </body>\n"
                + "</html>";
    }

    // UriUtils.decode keeps '+' intact (unlike URLDecoder) and tolerates malformed input
    private static String decodeQueryComponent(String encoded) {
        try {
            return UriUtils.decode(encoded, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return encoded;
        }
    }

    /**
     * Renders an auto-submitting form instead of Spring's default redirect when the provider
     * requires the authorization request to be POSTed (database flag, or the legacy sarawakid provider).
     */
    private static final class PostAuthorizationRequestFilter extends OncePerRequestFilter {

        private final OAuth2AuthorizationRequestResolver authorizationRequestResolver;
        private final HttpCookieOAuth2AuthorizationRequestRepository authorizationRequestRepository;
        private final DynamicOauth2ProviderRepository providerRepository;

        private PostAuthorizationRequestFilter(OAuth2AuthorizationRequestResolver authorizationRequestResolver,
                                               HttpCookieOAuth2AuthorizationRequestRepository authorizationRequestRepository,
                                               DynamicOauth2ProviderRepository providerRepository) {
            this.authorizationRequestResolver = authorizationRequestResolver;
            this.authorizationRequestRepository = authorizationRequestRepository;
            this.providerRepository = providerRepository;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
                throws ServletException, IOException {

            String registrationId = resolveRegistrationId(request);
            if (registrationId == null) {
                filterChain.doFilter(request, response);
                return;
            }

            // sarawakid is configured via application properties, so it is not in the provider table
            Optional<DynamicOauth2Provider> provider = providerRepository.findByRegistrationId(registrationId);
            boolean requiresPost = "sarawakid".equalsIgnoreCase(registrationId)
                    || provider.map(p -> "POST".equalsIgnoreCase(p.getAuthorizationMethod())).orElse(false);
            if (!requiresPost) {
                filterChain.doFilter(request, response);
                return;
            }

            OAuth2AuthorizationRequest authorizationRequest = authorizationRequestResolver.resolve(request);
            if (authorizationRequest == null) {
                filterChain.doFilter(request, response);
                return;
            }

            // Save the request in the cookie (crucial for OAuth2 state validation)
            authorizationRequestRepository.saveAuthorizationRequest(authorizationRequest, request, response);

            String providerName = provider
                    .map(DynamicOauth2Provider::getClientName)
                    .filter(name -> name != null && !name.isBlank())
                    .orElse(registrationId);

            response.setContentType("text/html;charset=UTF-8");
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(buildAutoPostFormHtml(
                    authorizationRequest.getAuthorizationRequestUri(), providerName));
        }
    }
}
