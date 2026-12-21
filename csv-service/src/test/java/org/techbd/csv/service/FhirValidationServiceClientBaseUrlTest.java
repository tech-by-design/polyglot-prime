
package org.techbd.csv.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class FhirValidationServiceClientBaseUrlTest {

    private static final String BASE_URL = System.getenv().getOrDefault("TECHBD_BL_BASEURL", "http://localhost:9003");

    private FhirValidationServiceClient client() {
        return new FhirValidationServiceClient(
                BASE_URL, 1024, 1000, 10, 10, 10);
    }

    private FhirValidationServiceClient.ValidationRequest request(
            String requestUri, String headerBaseUrl) {

        return FhirValidationServiceClient.ValidationRequest.builder()
                .bundle("{}")
                .interactionId("i")
                .tenantId("t")
                .requestUri(requestUri)
                .techbdBlBaseUrl(headerBaseUrl)
                .build();
    }

    @Test
    void uploadRequestUsesDefaultBaseUrl() {
        assertEquals(BASE_URL,
                client().resolveBaseUrl(
                        request("/flatfile/csv/Bundle", null)));
    }

    @Test
    void uploadRequestStillHonoursHeaderOverride() {
        assertEquals("http://override:1",
                client().resolveBaseUrl(
                        request("/flatfile/csv/Bundle",
                                "http://override:1")));
    }

    @Test
    void replayRequestUsesDefaultBaseUrl() {
        assertEquals(BASE_URL,
                client().resolveBaseUrl(
                        request("/replay/csv", null)));
    }

    @Test
    void replayRequestIgnoresHeaderBaseUrlOverride() {
        assertEquals(BASE_URL,
                client().resolveBaseUrl(
                        request("/replay/csv",
                                "http://override:1")));
    }

    @Test
    void replayRequestWithTrailingSlashUsesDefaultBaseUrl() {
        assertEquals(BASE_URL,
                client().resolveBaseUrl(
                        request("/replay/csv/",
                                "http://override:1")));
    }

    @Test
    void uploadRequestUsesBundleEndpoint() {
        assertEquals("/Bundle/",
                client().resolveEndpointPath(
                        request("/flatfile/csv/Bundle", null)));
    }

    @Test
    void replayRequestUsesReplayFhirEndpoint() {
        assertEquals("/replay/fhir",
                client().resolveEndpointPath(
                        request("/replay/csv", null)));
    }

    @Test
    void replayRequestWithTrailingSlashUsesReplayFhirEndpoint() {
        assertEquals("/replay/fhir",
                client().resolveEndpointPath(
                        request("/replay/csv/", null)));
    }
}
