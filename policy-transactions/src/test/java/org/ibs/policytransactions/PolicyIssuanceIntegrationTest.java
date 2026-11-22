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
import org.ibs.policytransactions.observability.DeliveryMetrics;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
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
import static org.mockito.Mockito.when;

@ActiveProfiles("local")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.address=127.0.0.1"
)
class PolicyIssuanceIntegrationTest {

    private static final LocalDate INCEPTION = LocalDate.of(2027, 1, 1);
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

    @Autowired
    private DeliveryMetrics deliveryMetrics;

    @MockitoBean
    private Clock clock;

    @Value("${spring.flyway.url:${spring.datasource.url}}")
    private String migrationUrl;

    @Value("${spring.flyway.user}")
    private String migrationUser;

    @Value("${spring.flyway.password}")
    private String migrationPassword;

    @BeforeEach
    void startAtInception() {
        businessDate(INCEPTION);
    }

    @Test
    void concurrentRetriesReturnOnePendingOperationAndPersistItsEvidence() throws Exception {
        String key = UUID.randomUUID().toString();
        UUID vehicle = UUID.randomUUID();
        LocalDate effectiveDate = INCEPTION;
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
            assertAccountingRequest(receipt);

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
        LocalDate today = INCEPTION;
        String caller = policyToken("first-caller");

        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> rejected = client.send(
                    issuance(key, today.minusDays(1), vehicle, "7300000", caller),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, rejected.statusCode());
            assertEquals(0L, jdbc.sql("""
                    SELECT count(*) FROM policy_transactions.policy_request_keys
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
        LocalDate today = INCEPTION;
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
    void policyListIsScopedToTheIssuerAndSubjectAndIncludesPendingWork() throws Exception {
        String owner = policyToken(UUID.randomUUID().toString());
        String other = policyToken(UUID.randomUUID().toString());
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode issued = sendAccepted(client, issuance(
                    UUID.randomUUID().toString(), INCEPTION, UUID.randomUUID(), "7300000", owner));
            HttpResponse<String> own = client.send(operation("/policies", owner), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, own.statusCode(), own.body());
            JsonNode items = json.readTree(own.body());
            assertEquals(1, items.size());
            assertEquals(issued.path("operationId"), items.get(0).path("operationId"));
            assertEquals("PENDING_ACCOUNTING", items.get(0).path("status").asText());
            HttpResponse<String> hidden = client.send(operation("/policies", other), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, hidden.statusCode());
            assertEquals(0, json.readTree(hidden.body()).size());
            assertEquals(400, client.send(operation("/policies?limit=101", owner),
                    HttpResponse.BodyHandlers.ofString()).statusCode());
        }
    }

    @Test
    void rejectsMissingTokensAndChecksEachEndpointsRole() throws Exception {
        String key = UUID.randomUUID().toString();
        UUID vehicle = UUID.randomUUID();
        LocalDate today = INCEPTION;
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

    @Test
    void onlyOneChangeCanReserveTheSameAuthoritativeVersion() throws Exception {
        String caller = policyToken("competing-changes");
        UUID item = UUID.randomUUID();
        LocalDate april = LocalDate.of(2027, 4, 11);

        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode issued = sendAccepted(client, issuance(
                    UUID.randomUUID().toString(), INCEPTION, item, "7300000", caller));
            finalizeForTest(issued);
            String policy = "/policies/" + issued.path("policyId").asText();
            businessDate(april);

            assertEquals(409, client.send(
                    endorsement(policy, UUID.randomUUID().toString(), 2, april, item, caller),
                    HttpResponse.BodyHandlers.ofString()).statusCode());

            CompletableFuture<HttpResponse<String>> first = client.sendAsync(
                    endorsement(policy, UUID.randomUUID().toString(), 1, april, item, caller),
                    HttpResponse.BodyHandlers.ofString());
            CompletableFuture<HttpResponse<String>> second = client.sendAsync(
                    cancellation(policy, 1, april, caller), HttpResponse.BodyHandlers.ofString());

            List<Integer> statuses = List.of(
                    first.get(15, TimeUnit.SECONDS).statusCode(),
                    second.get(15, TimeUnit.SECONDS).statusCode()
            ).stream().sorted().toList();
            assertEquals(List.of(202, 409), statuses);

            JsonNode history = json.readTree(client.send(
                    operation(policy, caller), HttpResponse.BodyHandlers.ofString()).body());
            assertEquals(1, history.path("authoritativeVersion").asInt());
            assertEquals(1, history.path("versions").size());
            assertEquals(true, history.path("pending").asBoolean());
        }
    }

    @Test
    void pricesCancellationFromPersistedHistoryAndRejectsFurtherChanges() throws Exception {
        String caller = policyToken("lifecycle-caller");
        UUID item = UUID.randomUUID();
        LocalDate april = LocalDate.of(2027, 4, 11);
        LocalDate july = LocalDate.of(2027, 7, 20);
        String endorsementKey = UUID.randomUUID().toString();

        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode issued = sendAccepted(client, issuance(
                    UUID.randomUUID().toString(), INCEPTION, item, "7300000", caller));
            String policy = "/policies/" + issued.path("policyId").asText();
            businessDate(april);
            assertEquals(409, client.send(endorsement(policy, endorsementKey, 1, april, item, caller),
                    HttpResponse.BodyHandlers.ofString()).statusCode());
            finalizeForTest(issued);

            JsonNode endorsed = sendAccepted(client, endorsement(policy, endorsementKey, 1, april, item, caller));
            assertEquals("132500.00", endorsed.path("adjustment").asText());
            assertAccountingRequest(endorsed);
            finalizeForTest(endorsed);

            businessDate(july);
            JsonNode replay = sendAccepted(client, endorsement(policy, endorsementKey, 1, april, item, caller));
            assertEquals(endorsed.path("operationId"), replay.path("operationId"));

            JsonNode cancelled = sendAccepted(client, cancellation(policy, 2, july, caller));
            assertEquals("-247500.00", cancelled.path("adjustment").asText());
            assertAccountingRequest(cancelled);
            finalizeForTest(cancelled);

            businessDate(july.plusDays(1));
            assertEquals(409, client.send(endorsement(
                    policy, UUID.randomUUID().toString(), 3, july.plusDays(1), item, caller),
                    HttpResponse.BodyHandlers.ofString()).statusCode());

            JsonNode history = json.readTree(client.send(
                    operation(policy, caller), HttpResponse.BodyHandlers.ofString()).body());
            assertEquals(3, history.path("authoritativeVersion").asInt());
            assertEquals("CANCEL", history.path("versions").get(2).path("operationType").asText());
            assertEquals("2028-01-01", history.path("versions").get(2).path("originalExpiry").asText());
        }
    }

    @Test
    void probesArePublicAndBacklogMetricsRequireReadPermission() throws Exception {
        String caller = policyToken("metrics-caller");

        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode receipt = sendAccepted(client, issuance(
                    UUID.randomUUID().toString(), INCEPTION, UUID.randomUUID(), "7300000", caller));
            assertAccountingRequest(receipt);
            deliveryMetrics.refresh();

            for (String path : List.of("/actuator/health/liveness", "/actuator/health/readiness")) {
                HttpResponse<String> response = client.send(operation(path, null),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, response.statusCode(), response.body());
                assertEquals(json.readTree("{\"status\":\"UP\"}"), json.readTree(response.body()));
            }

            String metric = "/actuator/metrics/ipeca.outbox.pending";
            assertEquals(401, client.send(operation(metric, null),
                    HttpResponse.BodyHandlers.ofString()).statusCode());
            String writer = token(SIGNING_KEY, ISSUER, AUDIENCE, "writer", List.of("policy.issue"));
            assertEquals(403, client.send(operation(metric, writer),
                    HttpResponse.BodyHandlers.ofString()).statusCode());
            HttpResponse<String> response = client.send(operation(metric, caller),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode(), response.body());
            double expected = jdbc.sql("""
                    SELECT count(*) FROM policy_transactions.accounting_outbox WHERE published_at IS NULL
                    """).query(Double.class).single();
            assertEquals(expected, json.readTree(response.body())
                    .path("measurements").get(0).path("value").asDouble());
        }
    }

    @Test
    void businessDateControlIsAbsentOutsideTheDemoProfile() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri("/demo/business-date"))
                .header("Authorization", "Bearer " + policyToken("local-caller"))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString("{\"date\":\"2027-01-01\"}"))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertEquals(404, client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
        }
    }

    private void assertAccountingRequest(JsonNode receipt) {
        UUID operationId = UUID.fromString(receipt.path("operationId").asText());
        JsonNode event = json.readTree(jdbc.sql("""
                SELECT payload::text
                FROM policy_transactions.accounting_outbox
                WHERE operation_id = :id AND published_at IS NULL
                """).param("id", operationId).query(String.class).single());
        assertEquals("AccountingPostingRequested", event.path("type").asText());
        assertEquals(1, event.path("schemaVersion").asInt());
        assertEquals(receipt.path("operationId"), event.path("operationId"));
        assertEquals(receipt.path("operationId"), event.path("correlationId"));
        assertEquals(receipt.path("operationId"), event.path("calculationReference"));
        assertEquals(receipt.path("policyId"), event.path("policyId"));
        assertEquals(receipt.path("candidateVersion").asLong(), event.path("policyVersion").asLong());
        assertEquals(receipt.path("effectiveDate"), event.path("effectiveDate"));
        assertEquals(receipt.path("adjustment"), event.path("adjustment"));
        assertEquals("NGN", event.path("currency").asText());
    }

    private JsonNode sendAccepted(HttpClient client, HttpRequest request) throws Exception {
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(202, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    private void finalizeForTest(JsonNode operation) {
        JdbcClient migrator = JdbcClient.create(
                new DriverManagerDataSource(migrationUrl, migrationUser, migrationPassword));
        assertEquals(1, migrator.sql("""
                WITH finalized AS (
                    UPDATE policy_transactions.policy_operations SET status = 'FINALIZED'
                    WHERE operation_id = :id AND status = 'PENDING_ACCOUNTING'
                    RETURNING policy_id, candidate_version
                )
                UPDATE policy_transactions.policies p
                SET authoritative_version = finalized.candidate_version
                FROM finalized WHERE p.policy_id = finalized.policy_id
                """).param("id", UUID.fromString(operation.path("operationId").asText())).update());
    }

    private void businessDate(LocalDate date) {
        when(clock.instant()).thenReturn(date.atStartOfDay(ZoneId.of("Africa/Lagos")).toInstant());
    }

    private HttpRequest endorsement(String policy, String key, int version, LocalDate date, UUID item, String token) {
        return post(policy + "/endorsements", key, token, """
                {"type":"CHANGE_SUM_INSURED","expectedVersion":%d,"effectiveDate":"%s",
                 "itemId":"%s","sumInsured":"10950000"}
                """.formatted(version, date, item));
    }

    private HttpRequest cancellation(String policy, int version, LocalDate date, String token) {
        return post(policy + "/cancellations", UUID.randomUUID().toString(), token,
                """
                {"expectedVersion":%d,"effectiveDate":"%s"}
                """.formatted(version, date));
    }

    private HttpRequest post(String path, String key, String token, String body) {
        return HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", key)
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private HttpRequest operation(String path, String token) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path))
                .timeout(Duration.ofSeconds(10));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return request.GET().build();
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
        return token(SIGNING_KEY, ISSUER, AUDIENCE, subject, List.of("policy.issue", "policy.read", "policy.endorse", "policy.cancel"));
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
