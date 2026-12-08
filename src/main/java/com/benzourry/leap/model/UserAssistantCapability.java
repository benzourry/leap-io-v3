package com.benzourry.leap.model;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Catalog entry describing a single user-assistant capability. Rows are seeded from the
 * built-in definitions and can be edited or extended without a code change.
 */
@Entity
@Table(name = "USER_ASSISTANT_CAPABILITY")
@Getter
@Setter
public class UserAssistantCapability {

    @Id
    @Column(name = "CAP_KEY", length = 64, nullable = false)
    private String capKey;

    @Column(name = "GRP", length = 64)
    private String groupLabel;

    @Column(name = "LABEL", length = 200)
    private String label;

    @Column(name = "KIND", length = 32)
    private String kind;

    @Column(name = "SORT_ORDER")
    private Integer sortOrder;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "RESOURCE_TYPES", columnDefinition = "json")
    private JsonNode resourceTypes;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "REQUIRES_CAPS", columnDefinition = "json")
    private JsonNode requires;

    /**
     * Navigation destinations declared by a NAVIGATE capability, for example
     * {@code [{"resourceType":"form","label":"Create a new entry",
     * "template":"/form/{id}/add"}]}. Templates are paths inside the application and are expanded
     * with {@code {id}} and {@code {entryId}}; the runtime prefix is added by the client.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "ROUTES", columnDefinition = "json")
    private JsonNode routes;

    @Column(name = "ENABLED")
    private Boolean enabled;
}
