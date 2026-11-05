package org.ibs.policytransactions;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

@ActiveProfiles("local")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.address=127.0.0.1"
)
class PolicyIssuanceIntegrationTest {

    private static final String ISSUER = "https://issuer.ipeca.test/realms/ipeca";
    private static final String AUDIENCE = "policy-transactions";
    private static final RSAKey SIGNING_KEY = signingKey();
    private static final HttpServer KEYS = keyServer();

    @DynamicPropertySource
    static void tokenValidationProperties(DynamicPropertyRegistry registry) {
        String jwt = "spring.security.oauth2.resourceserver.jwt.";
        registry.add(jwt + "issuer-uri", () -> ISSUER);
        registry.add(jwt + "audiences[0]", () -> AUDIENCE);
        registry.add(jwt + "jwk-set-uri", () ->
                "http://127.0.0.1:" + KEYS.getAddress().getPort() + "/keys");
    }

    @AfterAll
    static void stopKeyServer() {
        KEYS.stop(0);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JsonMapper json;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void concurrentRetriesReturnOnePendingOperationAndPersistItsEvidence() throws Exception {
        String key = UUID.randomUUID().toString();
        UUID vehicle = UUID.randomUUID();
        LocalDate effectiveDate = LocalDate.now(ZoneId.of("Africa/Lagos"));
        String caller = policyToken("first-caller");

        try (HttpClient client = HttpClient.newHttpClient()) {
            CompletableFuture<HttpResponse<String>> first = client.sendAsync(
                    issuance(key, effectiveDate, vehicle, "7300000", caller),
                    HttpResponse.BodyHandlers.ofString());
            CompletableFuture<HttpResponse<String>> second = client.sendAsync(
                    issuance(key, effectiveDate, vehicle, "7300000.00", caller),
                    HttpResponse.BodyHandlers.ofString());

            HttpResponse<String> accepted = first.get(15, TimeUnit.SECONDS);
            HttpResponse<String> replay = second.get(15, TimeUnit.SECONDS);
            assertEquals(202, accepted.statusCode(), accepted.body());
            assertEquals(202, replay.statusCode(), replay.body());
            JsonNode receipt = json.readTree(accepted.body());
            assertEquals(receipt, json.readTree(replay.body()));
            assertEquals("PENDING_ACCOUNTING", receipt.path("status").asText());
            assertEquals("365000.00", receipt.path("adjustment").asText());
            assertEquals("NGN", receipt.path("currency").asText());

            String location = accepted.headers().firstValue("Location").orElseThrow();
            HttpResponse<String> status = client.send(
                    operation(location, caller),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, status.statusCode());
            assertEquals(receipt, json.readTree(status.body()));

            HttpResponse<String> conflict = client.send(
                    issuance(key, effectiveDate, vehicle, "8000000.00", caller),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(409, conflict.statusCode());

            UUID policyId = UUID.fromString(receipt.path("policyId").asText());
            assertEquals(1L, jdbc.sql("""
                    SELECT count(*)
                    FROM policy_transactions.policy_operations o
                    JOIN policy_transactions.policies p USING (policy_id)
                    JOIN policy_transactions.policy_snapshots s
                      ON s.policy_id = o.policy_id AND s.version = o.candidate_version
                    WHERE p.policy_id = :policyId
                      AND o.actor_subject = 'first-caller'
                      AND o.actor_issuer = :issuer
                      AND p.authoritative_version IS NULL
                      AND s.version = 1
                      AND o.calculation_evidence ->> 'calculationVersion' = 'timeline-v1'
                      AND o.calculation_evidence #>> '{proposed,segments,0,snapshot,ratingRule,version}'
                          = 'MOTOR-V1'
                    """)
                    .param("policyId", policyId)
                    .param("issuer", ISSUER)
                    .query(Long.class).single());
        }
    }

    @Test
    void rejectedIssuanceRollsBackItsKeyClaim() throws Exception {
        String key = UUID.randomUUID().toString();
        UUID vehicle = UUID.randomUUID();
        LocalDate today = LocalDate.now(ZoneId.of("Africa/Lagos"));
        String caller = policyToken("first-caller");

        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> rejected = client.send(
                    issuance(key, today.minusDays(1), vehicle, "7300000", caller),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, rejected.statusCode());
            assertEquals(0L, jdbc.sql("""
                    SELECT count(*) FROM policy_transactions.issuance_idempotency
                    WHERE request_key = :key
                    """).param("key", key).query(Long.class).single());

            HttpResponse<String> corrected = client.send(
                    issuance(key, today, vehicle, "7300000", caller),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, corrected.statusCode(), corrected.body());
        }
    }

    @Test
    void callerCanReuseAnotherCallersKeyWithoutSeeingTheirOperation() throws Exception {
        String key = UUID.randomUUID().toString();
        UUID vehicle = UUID.randomUUID();
        LocalDate today = LocalDate.now(ZoneId.of("Africa/Lagos"));
        String firstCaller = policyToken("first-caller");
        String secondCaller = policyToken("second-caller");

        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> first = client.send(
                    issuance(key, today, vehicle, "7300000", firstCaller),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, first.statusCode(), first.body());

            String firstLocation = first.headers().firstValue("Location").orElseThrow();
            HttpResponse<String> hidden = client.send(
                    operation(firstLocation, secondCaller), HttpResponse.BodyHandlers.ofString());
            assertEquals(404, hidden.statusCode());

            HttpResponse<String> second = client.send(
                    issuance(key, today, vehicle, "8000000", secondCaller),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, second.statusCode(), second.body());
            assertNotEquals(firstLocation, second.headers().firstValue("Location").orElseThrow());
        }
    }

    @Test
    void rejectsMissingTokensAndChecksEachEndpointsRole() throws Exception {
        String key = UUID.randomUUID().toString();
        UUID vehicle = UUID.randomUUID();
        LocalDate today = LocalDate.now(ZoneId.of("Africa/Lagos"));
        String reader = token(SIGNING_KEY, ISSUER, AUDIENCE, "caller", List.of("policy.read"));
        String issuer = token(SIGNING_KEY, ISSUER, AUDIENCE, "caller", List.of("policy.issue"));

        try (HttpClient client = HttpClient.newHttpClient()) {
            assertEquals(401, client.send(
                    issuance(key, today, vehicle, "7300000", null),
                    HttpResponse.BodyHandlers.ofString()).statusCode());
            assertEquals(403, client.send(
                    issuance(key, today, vehicle, "7300000", reader),
                    HttpResponse.BodyHandlers.ofString()).statusCode());

            HttpResponse<String> accepted = client.send(
                    issuance(key, today, vehicle, "7300000", issuer),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, accepted.statusCode(), accepted.body());
            String location = accepted.headers().firstValue("Location").orElseThrow();
            assertEquals(403, client.send(operation(location, issuer),
                    HttpResponse.BodyHandlers.ofString()).statusCode());
            assertEquals(200, client.send(operation(location, reader),
                    HttpResponse.BodyHandlers.ofString()).statusCode());
        }
    }

    @Test
    void rejectsWrongIssuerAudienceOrSignature() throws Exception {
        String path = "/operations/" + UUID.randomUUID();
        List<String> roles = List.of("policy.read");
        List<String> invalidTokens = List.of(
                token(SIGNING_KEY, ISSUER, "account", "caller", roles),
                token(SIGNING_KEY, "https://other-issuer.test", AUDIENCE, "caller", roles),
                token(signingKey(), ISSUER, AUDIENCE, "caller", roles)
        );

        try (HttpClient client = HttpClient.newHttpClient()) {
            for (String invalid : invalidTokens) {
                assertEquals(401, client.send(operation(path, invalid),
                        HttpResponse.BodyHandlers.ofString()).statusCode());
            }
        }
    }

    private HttpRequest operation(String path, String token) {
        return HttpRequest.newBuilder(uri(path))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token)
                .GET().build();
    }

    private HttpRequest issuance(String key, LocalDate date, UUID itemId, String amount, String token) {
        String body = """
                {
                  "effectiveDate": "%s",
                  "vehicles": [{"itemId": "%s", "sumInsured": "%s"}]
                }
                """.formatted(date, itemId, amount);
        HttpRequest.Builder request = HttpRequest.newBuilder(uri("/policies"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", key);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return request.POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private static String policyToken(String subject) throws JOSEException {
        return token(SIGNING_KEY, ISSUER, AUDIENCE, subject, List.of("policy.issue", "policy.read"));
    }

    private static String token(RSAKey key, String issuer, String audience, String subject, List<String> roles)
            throws JOSEException {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .audience(audience)
                .subject(subject)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(120)))
                .claim("realm_access", Map.of("roles", roles))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID(key.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static RSAKey signingKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("ipeca-test").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not create the test signing key", e);
        }
    }

    private static HttpServer keyServer() {
        try {
            byte[] jwks = new JWKSet(SIGNING_KEY.toPublicJWK()).toString()
                    .getBytes(StandardCharsets.UTF_8);
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/keys", exchange -> {
                try (exchange) {
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, jwks.length);
                    exchange.getResponseBody().write(jwks);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException("Could not start the test JWKS endpoint", e);
        }
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
