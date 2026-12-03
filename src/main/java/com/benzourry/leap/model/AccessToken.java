package com.benzourry.leap.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

@Setter
@Getter
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
@Entity
@Table(name="ACCESS_TOKEN")
@ToString
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AccessToken {
    @Id
    @Column(name = "PAIR", length = 700)
    String pair;
    @Column(name = "ACCESS_TOKEN", length = 6000, columnDefinition = "text")
    String access_token;
    @Column(name = "TOKEN_TYPE")
    String token_type;
    @Column(name = "SCOPE")
    String scope;
    @Column(name = "EXPIRES_IN")
    Long expires_in;
    @Column(name = "EXPIRY_TIME")
    Long expiry_time;
}
