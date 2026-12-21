package org.techbd.csv.service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;
import org.techbd.corelib.config.Configuration;
import org.techbd.corelib.config.CoreAppConfig;
import org.techbd.csv.model.FileDetail;
import org.techbd.udi.auto.jooq.ingress.routines.RegisterInteractionCsvRequest;

import com.fasterxml.jackson.databind.JsonNode;

@Repository
public class CsvReplayRepository {

    public static final String ORIGINAL_CSV =
            "Original Flat File CSV";

    public static final String VALIDATION_RESULT =
            "CSV Validation Result";

    public static final String CONVERTED_TO_FHIR = "Converted to FHIR";

    private final DSLContext primaryDslContext;
    private final CoreAppConfig appConfig;

    public CsvReplayRepository(
            @Qualifier("primaryDslContext")
            DSLContext primaryDslContext,
            CoreAppConfig appConfig) {

        this.primaryDslContext = primaryDslContext;
        this.appConfig = appConfig;
    }

    public Record getOriginalZipArchive(
            String zipInteractionId,
            String tenantId) {

        return primaryDslContext.fetchOne("""
            SELECT *
            FROM techbd_udi_ingress.sat_interaction_zip_file_request
            WHERE hub_interaction_id = ?
              AND tenant_id = ?
              AND nature = 'Original CSV Zip Archive'
            ORDER BY created_at DESC
            LIMIT 1
            """,
            zipInteractionId,
            tenantId);
    }

    public boolean isNaturePresentWithState(
            String groupInteractionId,
            String tenantId,
            String nature,
            String state) {

        return isNaturePresentWithState(
                primaryDslContext,
                groupInteractionId,
                tenantId,
                nature,
                state);
    }

    private boolean isNaturePresentWithState(
            DSLContext dsl,
            String groupInteractionId,
            String tenantId,
            String nature,
            String state) {

        return Boolean.TRUE.equals(
                dsl.fetchOne("""
                        SELECT EXISTS (
                            SELECT 1
                            FROM techbd_udi_ingress.sat_interaction_flat_file_csv_request
                            WHERE hub_interaction_id = ?
                              AND tenant_id = ?
                              AND nature = ?
                              AND to_state = ?
                        )
                        """,
                        groupInteractionId,
                        tenantId,
                        nature,
                        state).get(0, Boolean.class));
    }

    public Record getCsvGroupDetails(
            String groupInteractionId,
            String tenantId) {

        return primaryDslContext.fetchOne("""
            SELECT *
            FROM techbd_udi_ingress.sat_interaction_flat_file_csv_request
            WHERE hub_interaction_id = ?
              AND tenant_id = ?
            ORDER BY
                CASE nature
                    WHEN 'Original Flat File CSV' THEN 1
                    WHEN 'CSV Validation Result' THEN 2
                    WHEN 'Converted to FHIR' THEN 3
                    ELSE 4
                END,
                created_at
            LIMIT 1
            """,
            groupInteractionId,
            tenantId);
    }

    public boolean isNaturePresent(
            String groupInteractionId,
            String tenantId,
            String nature) {

        return isNaturePresent(
            primaryDslContext,
            groupInteractionId,
            tenantId,
            nature
        );
    }

    private boolean isNaturePresent(
            DSLContext dsl,
            String groupInteractionId,
            String tenantId,
            String nature) {

        return Boolean.TRUE.equals(
            dsl.fetchOne("""
                SELECT EXISTS (
                    SELECT 1
                    FROM techbd_udi_ingress.sat_interaction_flat_file_csv_request
                    WHERE hub_interaction_id = ?
                      AND tenant_id = ?
                      AND nature = ?
                )
                """,
                groupInteractionId,
                tenantId,
                nature
            ).get(0, Boolean.class)
        );
    }

    private RegisterInteractionCsvRequest
            createRegistration(
                JsonNode bundle,
                Record group,
                String nature) {

        String groupId = bundle
                .path("group_hub_interaction_id")
                .asText();

        String zipId = bundle
                .path("zip_file_hub_interaction_id")
                .asText();

        String tenantName = bundle
                .path("tenant_name")
                .asText();

        String originalUri =
                group.get("uri", String.class);

        if (originalUri == null ||
                !List.of(
                        "/flatfile/csv/Bundle",
                        "/flatfile/csv/Bundle/",
                        "/flatfile/csv/Bundle/$validate",
                        "/flatfile/csv/Bundle/$validate/").contains(originalUri)) {

            throw new IllegalStateException(
                    "Invalid original CSV interaction URI");
        }

        var request = new RegisterInteractionCsvRequest();

        request.setPInteractionId(groupId);
        request.setPGroupHubInteractionId(groupId);
        request.setPSourceHubInteractionId(zipId);
        request.setPInteractionKey(originalUri);

        request.setPNature(
                (JsonNode) Configuration.objectMapper.valueToTree(
                        Map.of(
                                "nature", nature,
                                "tenant_id", tenantName)));

        request.setPContentType("application/json");
        request.setPHubUpsertBehavior(true);

        request.setPClientIpAddress(
                group.get("client_ip_address", String.class));

        request.setPUserAgent(
                group.get("user_agent", String.class));
        request.setPCreatedAt(OffsetDateTime.now());
        request.setPCreatedBy(
            CsvReplayRepository.class.getName()
        );

        request.setPProvenance(
            CsvReplayRepository.class.getName()
                + "." + nature
        );

        String csvGroupId =
            group.get("group_id", String.class);

        request.setPCsvGroupId(
            csvGroupId != null ? csvGroupId : zipId
        );

        String originalVersion = group.get(
                "techbd_version_number",
                String.class);

        request.setPTechbdVersionNumber(
                originalVersion != null
                        ? originalVersion
                        : appConfig.getVersion());

        return request;
    }

    public boolean insertOriginalFlatFileCsv(
            JsonNode bundle,
            Record group,
            List<FileDetail> files) {

        var request = createRegistration(
            bundle,
            group,
            ORIGINAL_CSV
        );

        request.setPFromState("NONE");
        request.setPToState("CSV_ACCEPT");

        request.setPCsvZipFileName(
            bundle.path("csv_zip_file_name").asText()
        );

        for (FileDetail file : files) {

            switch (file.fileType()) {

                case SDOH_PtInfo -> {
                    request.setPCsvDemographicDataFileName(
                        file.filename()
                    );
                    request.setPCsvDemographicDataPayloadText(
                        file.content()
                    );
                }

                case SDOH_QEadmin -> {
                    request.setPCsvQeAdminDataFileName(
                        file.filename()
                    );
                    request.setPCsvQeAdminDataPayloadText(
                        file.content()
                    );
                }

                case SDOH_ScreeningProf -> {
                    request.setPCsvScreeningProfileDataFileName(
                        file.filename()
                    );
                    request.setPCsvScreeningProfileDataPayloadText(
                        file.content()
                    );
                }

                case SDOH_ScreeningObs -> {
                    request.setPCsvScreeningObservationDataFileName(
                        file.filename()
                    );
                    request.setPCsvScreeningObservationDataPayloadText(
                        file.content()
                    );
                }
            }
        }

        return registerIfMissing(
            bundle,
            ORIGINAL_CSV,
            "CSV_ACCEPT",
            request
        );
    }

    public boolean insertCsvValidationResult(
            JsonNode bundle,
            Record group,
            Map<String, Object> operationOutcome,
            boolean valid) {

        var request = createRegistration(
            bundle,
            group,
            VALIDATION_RESULT
        );

        request.setPPayload(
                (JsonNode) Configuration.objectMapper.valueToTree(
                        operationOutcome));

        request.setPFromState("CSV_ACCEPT");

        request.setPToState(
            valid
                ? "VALIDATION_SUCCESS"
                : "VALIDATION_FAILED"
        );

        return registerIfMissing(
            bundle,
            VALIDATION_RESULT,
            valid ? "VALIDATION_SUCCESS" : "VALIDATION_FAILED",
            request
        );
    }

    
    /** Recover a previously converted bundle from its surviving original FHIR payload.
     *  Do not regenerate IDs or submit the bundle again. Single-bundle groups only.
     */
    public boolean restoreConvertedToFhir(JsonNode bundle, Record group) throws Exception {
        String groupId = bundle.path("group_hub_interaction_id").asText();
        String zipId = bundle.path("zip_file_hub_interaction_id").asText();
        String tenantId = bundle.path("tenant_id").asText();
        String hubId = bundle.path("hub_interaction_id").asText();

        if (!isNaturePresentWithState(groupId, tenantId, VALIDATION_RESULT,
                "VALIDATION_SUCCESS")) {
            throw new IllegalStateException("Successful CSV validation is required");
        }
        if (isNaturePresentWithState(groupId, tenantId, CONVERTED_TO_FHIR,
                "CONVERTED_TO_FHIR")) {
            return false;
        }

        // The current group-level registration cannot safely recover multiple bundles.
        var hubs = primaryDslContext.fetch("""
            SELECT DISTINCT hub_interaction_id
            FROM techbd_udi_ingress.sat_interaction_fhir_request
            WHERE group_hub_interaction_id = ?
              AND source_hub_interaction_id = ? AND tenant_id = ?
            """, groupId, zipId, tenantId);
        if (hubs.size() != 1 || !hubId.equals(hubs.get(0).get(0, String.class))) {
            throw new IllegalStateException("Ambiguous FHIR bundle identity");
        }

        var originals = primaryDslContext.fetch("""
            SELECT payload::text AS payload_json
            FROM techbd_udi_ingress.sat_interaction_fhir_request
            WHERE hub_interaction_id = ? AND group_hub_interaction_id = ?
              AND source_hub_interaction_id = ? AND tenant_id = ?
              AND nature = 'Original FHIR Payload'
              AND to_state = 'ACCEPT_FHIR_BUNDLE'
            """, hubId, groupId, zipId, tenantId);
        if (originals.size() != 1) {
            throw new IllegalStateException("Original FHIR payload missing or ambiguous");
        }
        String payloadText = originals.get(0).get("payload_json", String.class);
        JsonNode payload = payloadText == null ? null
                : Configuration.objectMapper.readTree(payloadText);
        if (payload == null || !payload.isObject()
                || !"Bundle".equals(payload.path("resourceType").asText())
                || !payload.path("entry").isArray()) {
            throw new IllegalStateException("Original FHIR payload is not a Bundle");
        }

        var request = createRegistration(bundle, group, CONVERTED_TO_FHIR);
        request.setPCsvGroupId(groupId);
        request.setPFromState("VALIDATION_SUCCESS");
        request.setPToState("CONVERTED_TO_FHIR");
        request.setPPayload(payload);
        return registerIfMissing(bundle, CONVERTED_TO_FHIR, "CONVERTED_TO_FHIR", request);
    }

    private boolean registerIfMissing(
            JsonNode bundle,
            String nature,
            String expectedState,
            RegisterInteractionCsvRequest request) {

        String groupId = bundle
                .path("group_hub_interaction_id").asText();

        String tenantId = bundle
                .path("tenant_id").asText();

        return primaryDslContext.transactionResult(config -> {

            DSLContext tx = config.dsl();

            tx.fetch("""
                    SELECT pg_advisory_xact_lock(
                        hashtextextended(?, 0)
                    )
                    """,
                    tenantId + ":" + groupId);

            if (isNaturePresentWithState(
                    tx,
                    groupId,
                    tenantId,
                    nature,
                    expectedState)) {

                return false;
            }

            if (isNaturePresent(
                    tx, groupId, tenantId, nature)) {

                throw new IllegalStateException(
                        "CSV nature already exists with an unexpected state: "
                                + nature);
            }

            request.execute(config);

            JsonNode response = request.getReturnValue();

            if (response == null ||
                    response.isNull() ||
                    response.hasNonNull("error")) {

                throw new IllegalStateException(
                        "CSV registration failed for " + nature);
            }

            if (!isNaturePresentWithState(
                    tx,
                    groupId,
                    tenantId,
                    nature,
                    expectedState)) {

                throw new IllegalStateException(
                        "CSV nature was not persisted with expected state: "
                                + nature);
            }

            return true;
        });
    }
    public String saveReplayDetails(
            String replayId,
            JsonNode bundle,
            List<String> replayedNatures) {

        JsonNode replayedNaturesJson =
            Configuration.objectMapper.valueToTree(
                replayedNatures
            );

        return primaryDslContext.fetchOne("""
            SELECT techbd_udi_ingress.replay_save_missing_nature_details(
                ?::text,
                ?::jsonb,
                ?::jsonb
            )
            """,
            replayId,
            bundle.toString(),
            replayedNaturesJson.toString()
        ).get(0, String.class);
    }
}