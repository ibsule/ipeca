package org.ibs.policyaccounting;

import com.sun.net.httpserver.HttpServer;
import org.ibs.policyaccounting.security.PolicyAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Exercises ownership verification over HTTP, including denial and malformed responses. */
class PolicyAccessTest {

    private HttpServer server;
    private PolicyAccess access;
    private final UUID policyId = UUID.randomUUID();
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();

    @BeforeEach
    void startOwnerApi() throws Exception {
        body.set("{\"policyId\":\"" + policyId + "\",\"versions\":[]}");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/policies/", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        access = new PolicyAccess("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stopOwnerApi() {
        server.stop(0);
    }

    @Test
    void forwardsTheCallersTokenAndRequiresTheRequestedPolicy() {
        access.requireRead(actor("accounting.own.read"), policyId);
        assertEquals("Bearer browser-token", authorization.get());
        body.set("{\"policyId\":\"" + UUID.randomUUID() + "\"}");
        assertEquals(503, assertThrows(ResponseStatusException.class,
                () -> access.requireRead(actor("accounting.own.read"), policyId)).getStatusCode().value());
    }

    @Test
    void deniesUnknownPoliciesAndFailsClosedOnOwnerApiFailure() {
        status.set(404);
        assertEquals(404, assertThrows(ResponseStatusException.class,
                () -> access.requireRead(actor("accounting.own.read"), policyId)).getStatusCode().value());
        status.set(503);
        assertEquals(503, assertThrows(ResponseStatusException.class,
                () -> access.requireRead(actor("accounting.own.read"), policyId)).getStatusCode().value());
        status.set(200);
        body.set("<html>unrelated application</html>");
        assertEquals(503, assertThrows(ResponseStatusException.class,
                () -> access.requireRead(actor("accounting.own.read"), policyId)).getStatusCode().value());
    }

    @Test
    void financeReadRemainsIndependentOfThePolicyApi() {
        status.set(503);
        access.requireRead(actor("accounting.read"), policyId);
        assertEquals(null, authorization.get());
    }

    private static Jwt actor(String role) {
        return Jwt.withTokenValue("browser-token").header("alg", "RS256")
                .issuer("https://issuer.ipeca.test").subject("owner")
                .claim("realm_access", Map.of("roles", List.of(role))).build();
    }
}
