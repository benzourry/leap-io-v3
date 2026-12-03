package com.benzourry.leap.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "USER_ASSISTANT_CONFIG")
@Getter
@Setter
public class UserAssistantConfig {
    @Id
    @Column(name = "APP_ID")
    private Long appId;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "APP_ID", insertable = false, updatable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private App app;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "CONFIG", columnDefinition = "json", nullable = false)
    private JsonNode config;

    @JsonIgnore
    @Column(name = "API_KEY", columnDefinition = "text")
    private String encryptedApiKey;
}
