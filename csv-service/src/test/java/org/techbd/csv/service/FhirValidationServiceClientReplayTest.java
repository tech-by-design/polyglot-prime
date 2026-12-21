package org.techbd.csv.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class FhirValidationServiceClientReplayTest {
    private static final String START = "2026-09-01";
    private static final String END = "2026-12-18";
    private static final String TENANT = "test-tenant";
    private static final String INTERACTION = "test-interaction";
    private static final String REPLAY = "test-replay";

    private HttpServer server;
    private FhirValidationServiceClient client;
    private int responseStatus;
    private final AtomicReference<Request> received = new AtomicReference<>();

    private record Request(String method, String uri, Map<String, String> headers, byte[] body) {}

    @BeforeEach
    void setUp() throws IOException {
        responseStatus = 200;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                var headers = new java.util.HashMap<String, String>();
                for (String name : expectedHeaders().keySet()) {
                    headers.put(name, exchange.getRequestHeaders().getFirst(name));
                }
                received.set(new Request(exchange.getRequestMethod(),
                    exchange.getRequestURI().toString(), headers,
                    exchange.getRequestBody().readAllBytes()));
                exchange.sendResponseHeaders(responseStatus, -1);
            } finally {
                exchange.close();
            }
        });
        server.start();
        client = new FhirValidationServiceClient("http://127.0.0.1:" + server.getAddress().getPort(),
            1048576, 1000, 5, 5, 5);
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.stop(0);
    }

    private static Map<String, String> expectedHeaders() {
        return Map.of("X-TechBD-StartDate", START, "X-TechBD-EndDate", END,
            "X-TechBD-Tenant-ID", TENANT, "X-TechBD-Source-Type", "CSV",
            "X-TechBD-Interaction-ID", INTERACTION, "X-TechBD-Replay-ID", REPLAY);
    }

    private void submit() {
        client.replayFhir(START, END, TENANT, INTERACTION, REPLAY);
    }

    @Test
    void sendsBodylessPostWithAllSixHeadersAndAcceptsEmpty200() {
        assertDoesNotThrow(this::submit);
        Request request = received.get();
        assertNotNull(request);
        assertEquals("POST", request.method());
        assertEquals("/replay/fhir", request.uri());
        assertEquals(expectedHeaders(), request.headers());
        assertEquals(0, request.body().length);
    }

    @Test
    void acceptsEmpty202() {
        responseStatus = 202;
        assertDoesNotThrow(this::submit);
        assertNotNull(received.get());
    }

    @Test
    void rejects400() { assertRejected(400); }

    @Test
    void rejects500() { assertRejected(500); }

    @Test
    void rejects302() { assertRejected(302); }

    private void assertRejected(int status) {
        responseStatus = status;
        var exception = assertThrows(FhirValidationServiceClient.FhirValidationException.class, this::submit);
        assertTrue(exception.getMessage().contains(Integer.toString(status)));
        assertNotNull(received.get());
    }

    @Test
    void rejectsBlankReplayIdBeforeSendingRequest() {
        assertThrows(IllegalArgumentException.class,
            () -> client.replayFhir(START, END, TENANT, INTERACTION, " "));
        assertNull(received.get());
    }
}