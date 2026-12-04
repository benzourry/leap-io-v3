package com.benzourry.leap.config;

import com.benzourry.leap.security.AuthCookieUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@Component
public class CustomAuthorizationRequestResolver implements OAuth2AuthorizationRequestResolver {
    private static final Set<String> REAUTHENTICATION_PROVIDERS =
            Set.of("unimasid", "icatsid", "mydigitalid", "ssone", "azuread");
    private final OAuth2AuthorizationRequestResolver defaultAuthorizationRequestResolver;

    public CustomAuthorizationRequestResolver(
            ClientRegistrationRepository clientRegistrationRepository) {

        this.defaultAuthorizationRequestResolver =
                new DefaultOAuth2AuthorizationRequestResolver(
                        clientRegistrationRepository, "/oauth2/authorize");
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
        OAuth2AuthorizationRequest authorizationRequest =
                this.defaultAuthorizationRequestResolver.resolve(request);

        return authorizationRequest != null ?
                customAuthorizationRequest(authorizationRequest, request) :
                null;
    }

    @Override
    public OAuth2AuthorizationRequest resolve(
            HttpServletRequest request, String clientRegistrationId) {

        OAuth2AuthorizationRequest authorizationRequest =
                this.defaultAuthorizationRequestResolver.resolve(
                        request, clientRegistrationId);

        return authorizationRequest != null ?
                customAuthorizationRequest(authorizationRequest, request) :
                null;
    }

    private OAuth2AuthorizationRequest customAuthorizationRequest(OAuth2AuthorizationRequest authorizationRequest, HttpServletRequest request) {

        String registrationId = authorizationRequest.getAttribute("registration_id");
        if (!REAUTHENTICATION_PROVIDERS.contains(registrationId)) {
            return authorizationRequest;
        }
        String context = request.getParameter(AuthCookieUtils.CLIENT_CONTEXT_PARAMETER);
        return AuthCookieUtils.getReauthentication(request, context)
                .map(marker -> {
                    Map<String, Object> additionalParameters = new LinkedHashMap<>(authorizationRequest.getAdditionalParameters());
                    additionalParameters.put("prompt", "login");
                    Map<String, Object> attributes = new LinkedHashMap<>(authorizationRequest.getAttributes());
                    attributes.put(AuthCookieUtils.REAUTHENTICATION_ATTRIBUTE, marker);
                    return OAuth2AuthorizationRequest.from(authorizationRequest)
                            .additionalParameters(additionalParameters)
                            .attributes(attributes)
                            .build();
                })
                .orElse(authorizationRequest);
    }
}