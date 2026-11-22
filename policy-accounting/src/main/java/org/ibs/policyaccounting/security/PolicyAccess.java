package org.ibs.policyaccounting.security;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Authorizes browser readers through the policy owner's API using their own token.
 * Finance-wide readers retain access to the complete subledger. An unavailable
 * ownership service blocks the read while independent posting can continue.
 */
@Component
@ConditionalOnProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri")
public class PolicyAccess {

    private final RestClient policies;

    public PolicyAccess(@Value("${ipeca.policy-base-url:http://127.0.0.1:9080}") String baseUrl) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        requests.setReadTimeout(Duration.ofSeconds(3));
        policies = RestClient.builder().baseUrl(baseUrl).requestFactory(requests).build();
    }

    /** Hides policies outside the caller's view and fails closed when ownership cannot be verified. */
    public void requireRead(Jwt actor, UUID policyId) {
        if (actor.getClaims().get("realm_access") instanceof Map<?, ?> realm
                && realm.get("roles") instanceof Collection<?> roles && roles.contains("accounting.read")) {
            return;
        }
        try {
            PolicyView policy = policies.get().uri("/policies/{id}", policyId)
                    .headers(headers -> headers.setBearerAuth(actor.getTokenValue()))
                    .retrieve().body(PolicyView.class);
            if (policy == null || !policyId.equals(policy.policyId())) {
                throw new IllegalStateException("Unexpected policy ownership response");
            }
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 401 || exception.getStatusCode().value() == 403
                    || exception.getStatusCode().value() == 404) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Policy not found");
            }
            throw unavailable();
        } catch (RuntimeException exception) {
            throw unavailable();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Policy access could not be verified. Try again shortly.");
    }

    /** Reads only the identifier needed to verify the ownership response. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record PolicyView(UUID policyId) {
    }
}
