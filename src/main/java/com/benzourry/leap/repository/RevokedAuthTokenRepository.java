package com.benzourry.leap.repository;

import com.benzourry.leap.model.RevokedAuthToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface RevokedAuthTokenRepository extends JpaRepository<RevokedAuthToken, String> {
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO revoked_auth_token (token_hash, expires_at) VALUES (:hash, :expiresAt) "
            + "ON DUPLICATE KEY UPDATE expires_at = VALUES(expires_at)", nativeQuery = true)
    void revoke(@Param("hash") String hash, @Param("expiresAt") long expiresAt);

    @Modifying
    @Transactional
    @Query("DELETE FROM RevokedAuthToken token WHERE token.expiresAt <= :now")
    void deleteExpired(@Param("now") long now);
}
