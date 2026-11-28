package com.firesafety.auth;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

@Component
public class BusinessSessions {
    private final RestTemplate client;
    private final String identityUrl;

    public BusinessSessions(RestTemplateBuilder builder,
                            @Value("${firesafety.auth-origin:http://127.0.0.1:18000}") String origin,
                            @Value("${FIRESAFETY_AUTH_READ_TIMEOUT_SECONDS:4}") long readTimeoutSeconds) {
        this.client = builder.setConnectTimeout(Duration.ofSeconds(2))
                .setReadTimeout(Duration.ofSeconds(readTimeoutSeconds)).build();
        this.identityUrl = origin.replaceFirst("/+$", "") + "/auth/me";
    }

    BusinessActor resolve(String cookie) {
        if (cookie == null || cookie.isBlank()) {
            return null;
        }
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.COOKIE, cookie);
        try {
            Identity identity = client.exchange(identityUrl, HttpMethod.GET, new HttpEntity<>(headers),
                    Identity.class).getBody();
            if (identity == null || identity.userId() == null) {
                return null;
            }
            return new BusinessActor(identity.businessUserId(), identity.role());
        } catch (HttpClientErrorException.Unauthorized ignored) {
            return null;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Identity(@JsonProperty("user_id") String userId,
                    @JsonProperty("business_user_id") Long businessUserId,
                    String role) {
    }
}
