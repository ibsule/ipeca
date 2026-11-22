package org.ibs.policyaccounting;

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
import org.ibs.policyaccounting.application.PolicyAccounting;
import org.ibs.policyaccounting.observability.DeliveryMetrics;
import org.ibs.policyaccounting.domain.PostingRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ActiveProfiles("local")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AccountingApiIntegrationTest {

    private static final String ISSUER = "https://issuer.ipeca.test/realms/ipeca";
    private static final String AUDIENCE = "policy-accounting";
    private static final RSAKey SIGNING_KEY = signingKey();
    private static final AtomicReference<UUID> READABLE_POLICY = new AtomicReference<>();
    private static final HttpServer KEYS = keyServer();

    @LocalServerPort
    private int port;

    @Autowired
    private PolicyAccounting accounting;

    @Autowired
    private JsonMapper json;

    @Autowired
    private DeliveryMetrics deliveryMetrics;

    @DynamicPropertySource
    static void issuerProperties(DynamicPropertyRegistry registry) {
        registry.add("ipeca.policy-base-url", () -> "http://127.0.0.1:" + KEYS.getAddress().getPort());
        String jwt = "spring.security.oauth2.resourceserver.jwt.";
        registry.add(jwt + "issuer-uri", () -> ISSUER);
        registry.add(jwt + "audiences[0]", () -> AUDIENCE);
        registry.add(jwt + "jwk-set-uri", () -> "http://127.0.0.1:" + KEYS.getAddress().getPort() + "/keys");
    }

    @AfterAll
    static void stopKeyServer() {
        KEYS.stop(0);
    }

    @Test
    void correctionIsLinkedToTheOriginalJournalAndAudited() throws Exception {
        UUID policyId = UUID.randomUUID();
        UUID originalId = UUID.randomUUID();
        UUID correctionId = UUID.randomUUID();
        accounting.post(PostingRequest.premium(
                originalId, policyId, LocalDate.parse("2027-01-01"), new BigDecimal("1000.00")));
        String statementPath = "/policies/" + policyId + "/statement";
        String correctionPath = "/policies/" + policyId + "/corrections";
        String reader = token(AUDIENCE, "accounting.read");
        String corrector = token(AUDIENCE, "accounting.correct");
        String correction = """
                {"operationId":"%s","originalOperationId":"%s","effectiveDate":"2027-01-02",
                 "adjustment":"-100.00","reason":"Corrected the premium charge"}
                """.formatted(correctionId, originalId);

        try (HttpClient client = HttpClient.newHttpClient()) {
            assertEquals(403, send(client, correctionPath, reader, correction).statusCode());
            assertEquals(403, send(client, statementPath, corrector, null).statusCode());

            HttpResponse<String> accepted = send(client, correctionPath, corrector, correction);
            assertEquals(201, accepted.statusCode(), accepted.body());
            JsonNode receipt = json.readTree(accepted.body());
            assertEquals("finance-caller", receipt.path("correction").path("subject").asText());
            assertEquals(ISSUER, receipt.path("correction").path("issuer").asText());
            assertEquals(originalId.toString(), receipt.path("correction").path("originalOperationId").asText());

            HttpResponse<String> replay = send(client, correctionPath, corrector, correction);
            assertEquals(201, replay.statusCode(), replay.body());
            assertEquals(receipt, json.readTree(replay.body()));
            assertEquals(409, send(client, correctionPath, corrector,
                    correction.replace("-100.00", "-200.00")).statusCode());

            HttpResponse<String> statement = send(client, statementPath, reader, null);
            assertEquals(200, statement.statusCode(), statement.body());
            JsonNode balance = json.readTree(statement.body());
            assertEquals("900.00", balance.path("balance").asText());
            assertEquals(2, balance.path("entries").size());

            String journal = accepted.headers().firstValue("Location").orElseThrow();
            HttpResponse<String> journalResponse = send(client, journal, reader, null);
            assertEquals(200, journalResponse.statusCode(), journalResponse.body());
            assertEquals(2, json.readTree(journalResponse.body()).path("lines").size());
        }
    }

    @Test
    void requiresAccountingTokensAndDistinguishesMissingAndZeroReceipts() throws Exception {
        UUID id = UUID.randomUUID();
        String journal = "/journals/" + id;
        String reader = token(AUDIENCE, "accounting.read");

        try (HttpClient client = HttpClient.newHttpClient()) {
            assertEquals(401, send(client, journal, null, null).statusCode());
            assertEquals(401, send(client, journal, token("policy-transactions", "accounting.read"), null)
                    .statusCode());
            assertEquals(404, send(client, journal, reader, null).statusCode());

            accounting.post(PostingRequest.premium(
                    id, UUID.randomUUID(), LocalDate.parse("2027-01-01"), new BigDecimal("0.00")));
            HttpResponse<String> zero = send(client, journal, reader, null);
            assertEquals(200, zero.statusCode());
            assertEquals(0, json.readTree(zero.body()).path("lines").size());
        }
    }

    @Test
    void ownerReadersCanOnlyReadStatementsAndJournalsVerifiedByThePolicyApi() throws Exception {
        UUID owned = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID ownOperation = UUID.randomUUID();
        UUID otherOperation = UUID.randomUUID();
        accounting.post(PostingRequest.premium(ownOperation, owned, LocalDate.parse("2027-01-01"), new BigDecimal("1000.00")));
        accounting.post(PostingRequest.premium(otherOperation, other, LocalDate.parse("2027-01-01"), new BigDecimal("2000.00")));
        READABLE_POLICY.set(owned);
        String reader = token(AUDIENCE, "accounting.own.read");
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertEquals(200, send(client, "/policies/" + owned + "/statement", reader, null).statusCode());
            assertEquals(404, send(client, "/policies/" + other + "/statement", reader, null).statusCode());
            assertEquals(200, send(client, "/journals/" + ownOperation, reader, null).statusCode());
            assertEquals(404, send(client, "/journals/" + otherOperation, reader, null).statusCode());
            assertEquals(403, send(client, "/policies/" + owned + "/corrections", reader, "{}").statusCode());
            assertEquals(403, send(client, "/actuator/metrics", reader, null).statusCode());
        } finally {
            READABLE_POLICY.set(null);
        }
    }

    @Test
    void probesArePublicAndDeliveryMetricsRequireReadPermission() throws Exception {
        deliveryMetrics.refresh();
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (String path : List.of("/actuator/health/liveness", "/actuator/health/readiness")) {
                HttpResponse<String> response = send(client, path, null, null);
                assertEquals(200, response.statusCode(), response.body());
                assertEquals(json.readTree("{\"status\":\"UP\"}"), json.readTree(response.body()));
            }

            String metric = "/actuator/metrics/ipeca.outbox.pending";
            assertEquals(401, send(client, metric, null, null).statusCode());
            assertEquals(403, send(client, metric, token(AUDIENCE, "accounting.correct"), null).statusCode());
            HttpResponse<String> response = send(client, metric, token(AUDIENCE, "accounting.read"), null);
            assertEquals(200, response.statusCode(), response.body());
            assertEquals(0.0, json.readTree(response.body())
                    .path("measurements").get(0).path("value").asDouble());
        }
    }

    private HttpResponse<String> send(HttpClient client, String path, String token, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        } else {
            request.GET();
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String token(String audience, String role) throws JOSEException {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER).audience(audience).subject("finance-caller")
                .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(120)))
                .claim("realm_access", Map.of("roles", List.of(role)))
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(SIGNING_KEY.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(SIGNING_KEY));
        return jwt.serialize();
    }

    private static RSAKey signingKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("accounting-test").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not create the test signing key", e);
        }
    }

    private static HttpServer keyServer() {
        try {
            byte[] jwks = new JWKSet(SIGNING_KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/keys", exchange -> {
                try (exchange) {
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, jwks.length);
                    exchange.getResponseBody().write(jwks);
                }
            });
            server.createContext("/policies/", exchange -> {
                UUID readable = READABLE_POLICY.get();
                boolean allowed = readable != null && exchange.getRequestURI().getPath().equals("/policies/" + readable)
                        && exchange.getRequestHeaders().getFirst("Authorization") != null;
                byte[] body = (allowed ? "{\"policyId\":\"" + readable + "\"}" : "{}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(allowed ? 200 : 404, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException("Could not start the test JWKS endpoint", e);
        }
    }
}
