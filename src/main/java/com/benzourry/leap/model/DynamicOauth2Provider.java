package com.benzourry.leap.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Setter
@Getter
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
@Entity
public class DynamicOauth2Provider {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true)
    private String registrationId; // e.g. "custom-okta"
    private String clientName;
    private String clientId;
    private String clientSecret;

    // Comma-separated scopes e.g., "openid,profile,email"
    private String scopes;
    private String icon;

    private String authorizationUri;

    // How the browser should be sent to authorizationUri: "GET" (redirect) or "POST" (auto-submitting form)
    private String authorizationMethod = "GET";

    private String tokenUri;
    private String userInfoUri;
    private String jwkSetUri;
    private String userNameAttributeName; // e.g. "sub", "email", or "id"
    private Long appId;

    // Getters and Setters...
}