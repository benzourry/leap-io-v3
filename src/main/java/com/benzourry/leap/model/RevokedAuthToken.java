package com.benzourry.leap.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

@Entity
@Table(name = "revoked_auth_token", indexes = @Index(name = "idx_revoked_auth_token_expiry", columnList = "expires_at"))
public class RevokedAuthToken {
    @Id
    @Column(name = "token_hash", length = 64, nullable = false)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private long expiresAt;

    protected RevokedAuthToken() {
    }
}
