package org.techbd.csv.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record1;
import org.jooq.Result;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskExecutor;
import org.techbd.corelib.service.dataledger.DataLedgerApiClient;
import org.techbd.corelib.util.AppLogger;
import org.techbd.corelib.util.TemplateLogger;
import org.techbd.csv.config.AppConfig;
import org.techbd.csv.service.engine.CsvOrchestrationEngine;

import com.fasterxml.jackson.databind.JsonNode;

class CsvServiceReplayTest {

    private final List<String> executedSql = new ArrayList<>();
    private final List<Object[]> executedBindings = new ArrayList<>();
    private JSONB dbResult;
    private CsvService csvService;

    @BeforeEach
    void setUp() {
        executedSql.clear();
        executedBindings.clear();
        final DSLContext dsl = DSL.using(new MockConnection(ctx -> {
            executedSql.add(ctx.sql());
            executedBindings.add(ctx.bindings());
            final DSLContext create = DSL.using(SQLDialect.POSTGRES);
            final Result<Record1<JSONB>> result = create.newResult(DSL.field("result", SQLDataType.JSONB));
            final Record1<JSONB> row = create.newRecord(DSL.field("result", SQLDataType.JSONB));
            row.set(DSL.field("result", SQLDataType.JSONB), dbResult);
            result.add(row);
            return new MockResult[] { new MockResult(1, result) };
        }), SQLDialect.POSTGRES);

        final AppLogger appLogger = mock(AppLogger.class);
        when(appLogger.getLogger(CsvService.class)).thenReturn(mock(TemplateLogger.class));
        csvService = new CsvService(mock(CsvOrchestrationEngine.class), mock(CsvBundleProcessorService.class),
                mock(DataLedgerApiClient.class), dsl, mock(TaskExecutor.class), mock(AppConfig.class), appLogger);
    }

    @Test
    void returnsDatabaseJsonAsObjectAndBindsSixParametersInOrder() throws Exception {
        dbResult = JSONB.valueOf("{\"bundle_count\":1,\"bundles\":[{\"bundle_id\":\"b1\",\"missing_natures\":[\"Forward HTTP Request\"]}]}");

        final JsonNode result = csvService.getBundlesWithMissingNatures("2026-01-01", "2026-01-31", "tenant1", "int-1");

        assertTrue(result.isObject());
        assertEquals(1, result.get("bundle_count").asInt());
        assertEquals("Forward HTTP Request", result.at("/bundles/0/missing_natures/0").asText());
        assertTrue(executedSql.get(0).contains("replay_get_bundles_with_missing_natures"));
        assertEquals(6, executedBindings.get(0).length);
        assertEquals("CSV", executedBindings.get(0)[0]);
        assertEquals("2026-01-01", executedBindings.get(0)[1]);
        assertEquals("2026-01-31", executedBindings.get(0)[2]);
        assertEquals("tenant1", executedBindings.get(0)[3]);
        assertEquals(null, executedBindings.get(0)[4]);
        assertEquals("int-1", executedBindings.get(0)[5]);
    }

    @Test
    void nullOptionalFiltersAreBoundAsNull() throws Exception {
        dbResult = JSONB.valueOf("{\"bundle_count\":0,\"bundles\":[]}");

        csvService.getBundlesWithMissingNatures("2026-01-01", "2026-01-31", null, null);

        assertEquals(null, executedBindings.get(0)[3]);
        assertEquals(null, executedBindings.get(0)[5]);
    }

    @Test
    void nullDatabaseResultReturnsEmptyResponse() throws Exception {
        dbResult = null;

        final JsonNode result = csvService.getBundlesWithMissingNatures("2026-01-01", "2026-01-31", null, null);

        assertEquals(0, result.get("bundle_count").asInt());
        assertTrue(result.get("bundles").isArray());
        assertEquals(0, result.get("bundles").size());
    }
}
