
package org.techbd.csv.controller;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.techbd.csv.config.AppConfig;
import org.techbd.csv.service.CsvReplayService;
import org.techbd.csv.service.CsvService;
import org.techbd.corelib.config.Configuration;

import com.fasterxml.jackson.databind.node.ObjectNode;

class CsvReplayControllerTest {

    private MockMvc mockMvc;
    private CsvService csvService;
    private CsvReplayService csvReplayService;

    private static final String START_DATE = "2026-09-01";
    private static final String END_DATE = "2026-12-18";
    private static final String TENANT_ID = "test-tenant";
    private static final String INTERACTION_ID = "test-interaction";

    @BeforeEach
    void setUp() {

        csvService = mock(CsvService.class);
        csvReplayService = mock(CsvReplayService.class);

        mockMvc = MockMvcBuilders.standaloneSetup(
                new CsvController(
                        csvService,
                        mock(AppConfig.class),
                        csvReplayService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private ObjectNode replayResponse() {

        ObjectNode response =
                Configuration.objectMapper.createObjectNode();

        response.put("replay_id", "test-replay-id");
        response.put("bundle_count", 0);
        response.putArray("bundles");

        return response;
    }

    @Test
    void replayCsvWithRequiredHeaders() throws Exception {

        when(csvReplayService.executeReplay(
                START_DATE,
                END_DATE,
                null,
                null))
                .thenReturn(replayResponse());

        mockMvc.perform(get("/replay/csv")
                .header("X-TechBD-StartDate", START_DATE)
                .header("X-TechBD-EndDate", END_DATE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.replay_id")
                        .value("test-replay-id"))
                .andExpect(jsonPath("$.bundle_count").value(0))
                .andExpect(jsonPath("$.bundles").isArray())
                .andExpect(header().string(
                        "Cache-Control", "no-store"));

        verify(csvReplayService).executeReplay(
                START_DATE,
                END_DATE,
                null,
                null);

        verifyNoInteractions(csvService);
    }

    @Test
    void replayCsvWithTenantFilter() throws Exception {

        when(csvReplayService.executeReplay(
                START_DATE,
                END_DATE,
                TENANT_ID,
                null))
                .thenReturn(replayResponse());

        mockMvc.perform(get("/replay/csv")
                .header("X-TechBD-StartDate", START_DATE)
                .header("X-TechBD-EndDate", END_DATE)
                .header("X-TechBD-Tenant-ID", TENANT_ID))
                .andExpect(status().isOk());

        verify(csvReplayService).executeReplay(
                START_DATE,
                END_DATE,
                TENANT_ID,
                null);
    }

    @Test
    void replayCsvWithInteractionFilter() throws Exception {

        when(csvReplayService.executeReplay(
                START_DATE,
                END_DATE,
                null,
                INTERACTION_ID))
                .thenReturn(replayResponse());

        mockMvc.perform(get("/replay/csv")
                .header("X-TechBD-StartDate", START_DATE)
                .header("X-TechBD-EndDate", END_DATE)
                .header("X-TechBD-Interaction-ID", INTERACTION_ID))
                .andExpect(status().isOk());

        verify(csvReplayService).executeReplay(
                START_DATE,
                END_DATE,
                null,
                INTERACTION_ID);
    }

    @Test
    void replayCsvWithTrailingSlash() throws Exception {

        when(csvReplayService.executeReplay(
                START_DATE,
                END_DATE,
                null,
                null))
                .thenReturn(replayResponse());

        mockMvc.perform(get("/replay/csv/")
                .header("X-TechBD-StartDate", START_DATE)
                .header("X-TechBD-EndDate", END_DATE))
                .andExpect(status().isOk());

        verify(csvReplayService).executeReplay(
                START_DATE,
                END_DATE,
                null,
                null);
    }

    @Test
    void replayCsvWithFlatfileRouteAndTrailingSlash() throws Exception {

        when(csvReplayService.executeReplay(
                START_DATE,
                END_DATE,
                null,
                null))
                .thenReturn(replayResponse());

        mockMvc.perform(get("/replay/flatfile/csv/")
                .header("X-TechBD-StartDate", START_DATE)
                .header("X-TechBD-EndDate", END_DATE))
                .andExpect(status().isOk());

        verify(csvReplayService).executeReplay(
                START_DATE,
                END_DATE,
                null,
                null);
    }

    @Test
    void replayCsvWithBlankOptionalHeaders() throws Exception {

        when(csvReplayService.executeReplay(
                START_DATE,
                END_DATE,
                null,
                null))
                .thenReturn(replayResponse());

        mockMvc.perform(get("/replay/csv")
                .header("X-TechBD-StartDate", START_DATE)
                .header("X-TechBD-EndDate", END_DATE)
                .header("X-TechBD-Tenant-ID", " ")
                .header("X-TechBD-Interaction-ID", " "))
                .andExpect(status().isOk());

        verify(csvReplayService).executeReplay(
                START_DATE,
                END_DATE,
                null,
                null);
    }

    @Test
    void replayCsvWithoutStartDate() throws Exception {

        mockMvc.perform(get("/replay/csv")
                .header("X-TechBD-EndDate", END_DATE))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(csvReplayService);
    }

    @Test
    void replayCsvWithBlankStartDate() throws Exception {

        mockMvc.perform(get("/replay/csv")
                .header("X-TechBD-StartDate", " ")
                .header("X-TechBD-EndDate", END_DATE))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(csvReplayService);
    }

    @Test
    void replayCsvWithInvalidDate() throws Exception {

        mockMvc.perform(get("/replay/csv")
                .header("X-TechBD-StartDate", "invalid-date")
                .header("X-TechBD-EndDate", END_DATE))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(csvReplayService);
    }

    @Test
    void replayCsvWithoutEndDate() throws Exception {

        mockMvc.perform(get("/replay/csv")
                .header("X-TechBD-StartDate", START_DATE))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(csvReplayService);
    }

    @Test
    void replayCsvWithBothFilters() throws Exception {

        when(csvReplayService.executeReplay(
                START_DATE,
                END_DATE,
                TENANT_ID,
                INTERACTION_ID))
                .thenReturn(replayResponse());

        mockMvc.perform(get("/replay/csv")
                .header("X-TechBD-StartDate", START_DATE)
                .header("X-TechBD-EndDate", END_DATE)
                .header("X-TechBD-Tenant-ID", TENANT_ID)
                .header("X-TechBD-Interaction-ID", INTERACTION_ID))
                .andExpect(status().isOk());

        verify(csvReplayService).executeReplay(
                START_DATE,
                END_DATE,
                TENANT_ID,
                INTERACTION_ID);
    }

    @Test
    void replayCsvReturnsExecutionResults() throws Exception {

        ObjectNode response = replayResponse();

        response.put("bundle_count", 1);

        ObjectNode bundle =
                response.withArray("bundles").addObject();

        bundle.put("hub_interaction_id", INTERACTION_ID);
        bundle.put("group_hub_interaction_id", "test-group-id");
        bundle.put("zip_file_hub_interaction_id", "test-zip-id");
        bundle.put("status", "SUCCESS");
        bundle.put("tracking_status", "SUCCESS");

        bundle.putArray("replayed_natures")
                .add("CSV Validation Result");

        bundle.putArray("already_present");
        bundle.putArray("pending_natures");
        bundle.putObject("failures");

        when(csvReplayService.executeReplay(
                START_DATE,
                END_DATE,
                null,
                INTERACTION_ID))
                .thenReturn(response);

        mockMvc.perform(get("/replay/csv")
                .header("X-TechBD-StartDate", START_DATE)
                .header("X-TechBD-EndDate", END_DATE)
                .header("X-TechBD-Interaction-ID", INTERACTION_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bundle_count").value(1))
                .andExpect(jsonPath("$.bundles[0].status")
                        .value("SUCCESS"))
                .andExpect(jsonPath("$.bundles[0].hub_interaction_id")
                        .value(INTERACTION_ID))
                .andExpect(jsonPath("$.bundles[0].group_hub_interaction_id")
                        .value("test-group-id"))
                .andExpect(jsonPath("$.bundles[0].zip_file_hub_interaction_id")
                        .value("test-zip-id"))
                .andExpect(jsonPath("$.bundles[0].replayed_natures[0]")
                        .value("CSV Validation Result"))
                .andExpect(jsonPath("$.bundles[0].tracking_status")
                        .value("SUCCESS"));

        verify(csvReplayService).executeReplay(
                START_DATE,
                END_DATE,
                null,
                INTERACTION_ID);
    }
}
