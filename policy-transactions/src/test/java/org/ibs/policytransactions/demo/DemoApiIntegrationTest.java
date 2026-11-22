package org.ibs.policytransactions.demo;

import org.junit.jupiter.api.BeforeEach;
import org.ibs.policytransactions.application.BusinessCalendar;
import org.ibs.policytransactions.application.PolicyActor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.when;

@ActiveProfiles({"local", "demo"})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DemoApiIntegrationTest {

    @LocalServerPort
    private int port;

    @MockitoBean
    private JwtDecoder decoder;

    @Autowired
    private JsonMapper json;

    @Autowired
    private BusinessCalendar calendar;

    @BeforeEach
    void configureCaller() {
        when(decoder.decode("demo-token")).thenReturn(Jwt.withTokenValue("demo-token")
                .header("alg", "RS256")
                .issuer("https://demo.issuer.test").subject("demo-client")
                .audience(List.of("policy-transactions"))
                .claim("realm_access", Map.of("roles", List.of("policy.issue", "policy.read")))
                .build());
    }

    @Test
    void advancesBusinessDatesWhileKeepingRealAcceptanceTimestamps() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> date = client.send(request("PUT", "/demo/business-date",
                    "{\"date\":\"2027-01-01\"}"), HttpResponse.BodyHandlers.ofString());
            assertEquals(204, date.statusCode(), date.body());
            assertEquals(LocalDate.of(2027, 1, 1), calendar.today(new PolicyActor("https://demo.issuer.test", "demo-client")));

            Instant before = Instant.now();
            HttpResponse<String> issued = client.send(request("POST", "/policies", """
                    {"effectiveDate":"2027-01-01",
                     "vehicles":[{"itemId":"%s","sumInsured":"7300000.00"}]}
                    """.formatted(UUID.randomUUID())), HttpResponse.BodyHandlers.ofString());
            Instant after = Instant.now();
            assertEquals(202, issued.statusCode(), issued.body());
            var receipt = json.readTree(issued.body());
            assertEquals("365000.00", receipt.path("adjustment").asText());
            Instant acceptedAt = Instant.parse(receipt.path("acceptedAt").asText());
            assertFalse(acceptedAt.isBefore(before.minusSeconds(1)));
            assertFalse(acceptedAt.isAfter(after));

            assertEquals(204, client.send(request("PUT", "/demo/business-date",
                    "{\"date\":\"2027-07-20\"}"), HttpResponse.BodyHandlers.ofString()).statusCode());
            assertEquals(LocalDate.of(2027, 7, 20), calendar.today(new PolicyActor("https://demo.issuer.test", "demo-client")));
        }
    }

    @Test
    void demoDatesBelongToTheIssuerAndSubject() throws Exception {
        PolicyActor first = new PolicyActor("https://demo.issuer.test", UUID.randomUUID().toString());
        PolicyActor second = new PolicyActor("https://demo.issuer.test", UUID.randomUUID().toString());
        calendar.setDemoDate(first, LocalDate.parse("2027-04-11"));
        calendar.setDemoDate(second, LocalDate.parse("2027-07-20"));
        assertEquals(LocalDate.parse("2027-04-11"), calendar.today(first));
        assertEquals(LocalDate.parse("2027-07-20"), calendar.today(second));
        assertEquals(LocalDate.parse("2027-01-01"), calendar.today(
                new PolicyActor("https://other.issuer.test", first.subject())));
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> response = client.send(request("GET", "/demo/business-date", ""),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
        }
    }

    private HttpRequest request(String method, String path, String body) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", "Bearer demo-token")
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
    }
}
