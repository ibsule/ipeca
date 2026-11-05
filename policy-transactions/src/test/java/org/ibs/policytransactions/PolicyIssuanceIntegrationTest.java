package org.ibs.policytransactions;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ActiveProfiles("local")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.address=127.0.0.1"
)
class PolicyIssuanceIntegrationTest {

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

        try (HttpClient client = HttpClient.newHttpClient()) {
            CompletableFuture<HttpResponse<String>> first = client.sendAsync(
                    issuance(key, effectiveDate, vehicle, "7300000"),
                    HttpResponse.BodyHandlers.ofString());
            CompletableFuture<HttpResponse<String>> second = client.sendAsync(
                    issuance(key, effectiveDate, vehicle, "7300000.00"),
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
                    HttpRequest.newBuilder(uri(location)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, status.statusCode());
            assertEquals(receipt, json.readTree(status.body()));

            HttpResponse<String> conflict = client.send(
                    issuance(key, effectiveDate, vehicle, "8000000.00"),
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
                      AND p.authoritative_version IS NULL
                      AND s.version = 1
                      AND o.calculation_evidence ->> 'calculationVersion' = 'timeline-v1'
                      AND o.calculation_evidence #>> '{proposed,segments,0,snapshot,ratingRule,version}'
                          = 'MOTOR-V1'
                    """)
                    .param("policyId", policyId)
                    .query(Long.class).single());
        }
    }

    @Test
    void rejectedIssuanceRollsBackItsKeyClaim() throws Exception {
        String key = UUID.randomUUID().toString();
        UUID vehicle = UUID.randomUUID();
        LocalDate today = LocalDate.now(ZoneId.of("Africa/Lagos"));

        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> rejected = client.send(
                    issuance(key, today.minusDays(1), vehicle, "7300000"),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, rejected.statusCode());
            assertEquals(0L, jdbc.sql("""
                    SELECT count(*) FROM policy_transactions.issuance_idempotency
                    WHERE request_key = :key
                    """).param("key", key).query(Long.class).single());

            HttpResponse<String> corrected = client.send(
                    issuance(key, today, vehicle, "7300000"),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, corrected.statusCode(), corrected.body());
        }
    }

    private HttpRequest issuance(String key, LocalDate date, UUID itemId, String amount) {
        String body = """
                {
                  "effectiveDate": "%s",
                  "vehicles": [{"itemId": "%s", "sumInsured": "%s"}]
                }
                """.formatted(date, itemId, amount);
        return HttpRequest.newBuilder(uri("/policies"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", key)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
