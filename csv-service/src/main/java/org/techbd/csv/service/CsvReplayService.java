package org.techbd.csv.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.jooq.Record;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.techbd.corelib.config.Configuration;
import org.techbd.csv.model.FileDetail;
import org.techbd.csv.model.FileType;
import org.techbd.csv.service.engine.CsvOrchestrationEngine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

@Service
public class CsvReplayService {

    private static final Logger LOG = LoggerFactory.getLogger(CsvReplayService.class);

    private static final String ORIGINAL_CSV =
        CsvReplayRepository.ORIGINAL_CSV;

    private static final String VALIDATION_RESULT =
        CsvReplayRepository.VALIDATION_RESULT;

    private static final String CONVERTED_TO_FHIR = CsvReplayRepository.CONVERTED_TO_FHIR;

    // Temporary safety limit. Align with deployment limits.
    private static final int MAX_FILE_BYTES =
        50 * 1024 * 1024;

    private static final long MAX_EXPANDED_BYTES = 256L * 1024 * 1024;
    private static final int MAX_ZIP_ENTRIES = 10000;

    private static final Set<String> FHIR_NATURES = Set.of(
        "Original FHIR Payload", "techByDesignDisposition",
        "Forward HTTP Request", "Forwarded HTTP Response", "Forwarded HTTP Response Error",
        "Forwarded HTTP Response / Forwarded HTTP Response Error");

    private final FhirValidationServiceClient fhirClient;
    private final CsvService csvService;
    private final CsvReplayRepository repository;
    private final CsvOrchestrationEngine orchestrationEngine;

    public CsvReplayService(
            CsvService csvService,
            CsvReplayRepository repository,
            CsvOrchestrationEngine orchestrationEngine,
            FhirValidationServiceClient fhirClient) {

        this.fhirClient = fhirClient;
        this.csvService = csvService;
        this.repository = repository;
        this.orchestrationEngine = orchestrationEngine;
    }

    public JsonNode executeReplay(
            String startDate,
            String endDate,
            String tenantId,
            String interactionId) throws Exception {

        validateDate(startDate);
        validateDate(endDate);

        if (toDate(startDate).isAfter(toDate(endDate))) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Start date must not be after end date"
            );
        }

        String replayId = UUID.randomUUID().toString();

        JsonNode retrievalResult =
            csvService.getBundlesWithMissingNatures(
                startDate,
                endDate,
                tenantId,
                interactionId
            );

        ObjectNode response =
            Configuration.objectMapper.createObjectNode();

        response.put("replay_id", replayId);

        ArrayNode results = response.putArray("bundles");

        for (JsonNode bundle :
                retrievalResult.path("bundles")) {

            results.add(
                replayBundle(replayId, bundle, startDate, endDate)
            );
        }

        response.put("bundle_count", results.size());

        return response;
    }

    private ObjectNode replayBundle(
            String replayId,
            JsonNode bundle,
            String startDate,
            String endDate) {

        ObjectNode result =
            Configuration.objectMapper.createObjectNode();

        result.set(
            "hub_interaction_id",
            bundle.path("hub_interaction_id")
        );

        result.set(
            "group_hub_interaction_id",
            bundle.path("group_hub_interaction_id")
        );

        result.set(
            "zip_file_hub_interaction_id",
            bundle.path("zip_file_hub_interaction_id")
        );

        List<String> replayedNatures = new ArrayList<>();
        List<String> alreadyPresent = new ArrayList<>();
        List<String> pendingNatures = new ArrayList<>();
        Map<String, String> failures = new LinkedHashMap<>();

        Set<String> missingNatures = new HashSet<>();

        bundle.path("missing_natures").forEach(
            nature -> missingNatures.add(nature.asText())
        );

        Path workingDirectory = null;

        try {

            String zipId = required(
                bundle, "zip_file_hub_interaction_id"
            );

            String groupId = required(
                bundle, "group_hub_interaction_id"
            );

            String tenantId = required(
                bundle, "tenant_id"
            );

            String tenantName = required(
                bundle, "tenant_name"
            );

            Record zipRecord =
                repository.getOriginalZipArchive(
                    zipId, tenantId
                );

            byte[] zipContent = zipRecord == null
                ? null
                : zipRecord.get(
                    "csv_zip_file_content",
                    byte[].class
                );

            if (zipContent == null ||
                    zipContent.length == 0) {

                result.put("status", "NON_REPLAYABLE");

                result.put(
                    "message",
                    "Original CSV Zip Archive is missing or empty"
                );

                pendingNatures.addAll(missingNatures);

            } else {

                Record group =
                    repository.getCsvGroupDetails(
                        groupId, tenantId
                    );

                if (group == null) {
                    throw new IllegalStateException(
                        "Original CSV group metadata is unavailable"
                    );
                }

                if (!Objects.equals(zipId, group.get("zip_file_hub_interaction_id", String.class))
                        || !Objects.equals(tenantName, group.get("tenant_name", String.class))
                        || !Objects.equals(tenantName, zipRecord.get("tenant_name", String.class))) {
                    throw new IllegalStateException("CSV group, ZIP or tenant mismatch");
                }

                List<FileDetail> files = List.of();

                boolean requiresCsvReplay =
                    missingNatures.contains(ORIGINAL_CSV)
                    || missingNatures.contains(
                        VALIDATION_RESULT
                    );

                if (requiresCsvReplay) {

                    workingDirectory =
                        Files.createTempDirectory(
                            "csv-replay-"
                        );

                    files = extractCsvGroupFromZip(
                        bundle,
                        zipContent,
                        workingDirectory
                    );
                }

                // Restore Original Flat File CSV.
                if (missingNatures.contains(ORIGINAL_CSV)) {

                    try {

                        boolean inserted =
                            repository.insertOriginalFlatFileCsv(
                                bundle,
                                group,
                                files
                            );

                        if (inserted) {
                            replayedNatures.add(ORIGINAL_CSV);
                        } else {
                            alreadyPresent.add(ORIGINAL_CSV);
                        }

                    } catch (Exception e) {
                        LOG.error("CSV replay step failed: replayId={}, groupId={}, errorType={}",
                            replayId, groupId, e.getClass().getSimpleName());
                        failures.put(
                            ORIGINAL_CSV,
                            "Original CSV registration failed"
                        );
                    }
                }

                // Restore CSV Validation Result.
                if (missingNatures.contains(
                        VALIDATION_RESULT)) {

                    try {

                        if (repository.isNaturePresentWithState(
                                groupId, tenantId, VALIDATION_RESULT,
                                "VALIDATION_SUCCESS")) {

                            alreadyPresent.add(
                                VALIDATION_RESULT
                            );

                        } else if (repository.isNaturePresent(
                                groupId, tenantId, VALIDATION_RESULT)) {
                            failures.put(VALIDATION_RESULT,
                                "Existing CSV validation is not successful");
                        } else if (!repository.isNaturePresentWithState(
                                groupId, tenantId, ORIGINAL_CSV, "CSV_ACCEPT")) {

                            failures.put(
                                VALIDATION_RESULT,
                                "Original CSV prerequisite is missing"
                            );

                        } else {

                            String zipFileName = zipRecord.get(
                                "csv_zip_file_name",
                                String.class
                            );

                            var validation =
                                orchestrationEngine
                                    .validateCsvForReplay(
                                        zipId,
                                        groupId,
                                        tenantName,
                                        zipFileName,
                                        group.get(
                                            "uri", String.class
                                        ),
                                        zipContent.length,
                                        files
                                    );

                            boolean inserted =
                                repository
                                    .insertCsvValidationResult(
                                        bundle,
                                        group,
                                        validation.operationOutcome(),
                                        validation.valid()
                                    );

                            if (inserted) {

                                replayedNatures.add(
                                    VALIDATION_RESULT
                                );

                                result.put(
                                    "validation_status",
                                    validation.valid()
                                        ? "VALIDATION_SUCCESS"
                                        : "VALIDATION_FAILED"
                                );
                                if (!validation.valid()) {
                                    failures.put(VALIDATION_RESULT,
                                        "CSV validation completed but data is invalid");
                                }

                            } else {

                                if (repository.isNaturePresentWithState(groupId, tenantId,
                                        VALIDATION_RESULT, "VALIDATION_SUCCESS")) {
                                    alreadyPresent.add(VALIDATION_RESULT);
                                } else {
                                    failures.put(VALIDATION_RESULT, "Existing CSV validation is not successful");
                                }
                            }
                        }

                    } catch (Exception e) {
                        LOG.error("CSV replay step failed: replayId={}, groupId={}, errorType={}",
                            replayId, groupId, e.getClass().getSimpleName());
                        failures.put(
                            VALIDATION_RESULT,
                            "CSV validation or registration failed"
                        );
                    }
                }

                result.put("requires_missing_natures_refresh",
                    replayedNatures.contains(ORIGINAL_CSV)
                        || replayedNatures.contains(VALIDATION_RESULT));
                // Refresh by original FHIR interaction, without the historical date window.
                if (failures.isEmpty()) {
                    try {
                        JsonNode current = refreshBundle(bundle, tenantId);
                        // Conversion may only become eligible after CSV validation is restored.
                        if (missingNatures.contains(CONVERTED_TO_FHIR)
                                || (current != null && containsNature(current, CONVERTED_TO_FHIR))) {
                            try {
                                if (repository.restoreConvertedToFhir(bundle, group)) {
                                    replayedNatures.add(CONVERTED_TO_FHIR);
                                    result.put("requires_missing_natures_refresh", true);
                                } else {
                                    alreadyPresent.add(CONVERTED_TO_FHIR);
                                }
                                current = refreshBundle(bundle, tenantId);
                            } catch (Exception e) {
                                LOG.warn("Conversion recovery failed: replayId={}, errorType={}",
                                    replayId, e.getClass().getSimpleName());
                                failures.put(CONVERTED_TO_FHIR, "Conversion payload recovery failed");
                                pendingNatures.add(CONVERTED_TO_FHIR);
                            }
                        }
                        if (current != null) {
                            current.path("missing_natures").forEach(n -> {
                                if (!pendingNatures.contains(n.asText())) {
                                    pendingNatures.add(n.asText());
                                }
                            });
                        }
                        if (failures.isEmpty() && !pendingNatures.isEmpty()
                                && FHIR_NATURES.containsAll(pendingNatures)) {
                            handoffToFhir(replayId, bundle, tenantName, result, startDate, endDate);
                        }
                    } catch (Exception e) {
                        LOG.warn("Replay refresh or FHIR handoff failed: replayId={}, errorType={}",
                            replayId, e.getClass().getSimpleName());
                        failures.put("FHIR_HANDOFF", "Refresh or FHIR handoff failed");
                        result.put("fhir_handoff_status", "FAILED_OR_UNCONFIRMED");
                    }
                }
                if (!failures.isEmpty()) {
                    for (String nature : missingNatures) {
                        if (!replayedNatures.contains(nature) && !alreadyPresent.contains(nature)
                                && !pendingNatures.contains(nature)) {
                            pendingNatures.add(nature);
                        }
                    }
                }

                if (!failures.isEmpty()) {

                    result.put(
                        "status",
                        replayedNatures.isEmpty()
                            ? "FAILED"
                            : "PARTIAL_SUCCESS"
                    );

                } else if (!pendingNatures.isEmpty()) {

                    result.put(
                        "status",
                        "SUBMITTED".equals(result.path("fhir_handoff_status").asText())
                            ? "FHIR_HANDOFF_SUBMITTED" : "PENDING_FHIR_REPLAY"
                    );

                } else {

                    result.put("status", "SUCCESS");
                }
            }

        } catch (Exception e) {
            LOG.error("CSV replay failed: replayId={}, errorType={}",
                replayId, e.getClass().getSimpleName());
            result.put("status", "NON_REPLAYABLE");

            result.put(
                "message",
                "Required replay data could not be processed"
            );

            for (String nature : missingNatures) {

                if (!replayedNatures.contains(nature)
                    && !alreadyPresent.contains(nature)
                    && !pendingNatures.contains(nature)) {

                    pendingNatures.add(nature);
                }
            }

        } finally {

            deleteWorkingDirectory(workingDirectory);
        }

        result.set(
            "replayed_natures",
            Configuration.objectMapper.valueToTree(
                replayedNatures
            )
        );

        result.set(
            "already_present",
            Configuration.objectMapper.valueToTree(
                alreadyPresent
            )
        );

        result.set(
            "pending_natures",
            Configuration.objectMapper.valueToTree(
                pendingNatures
            )
        );

        result.set(
            "failures",
            Configuration.objectMapper.valueToTree(
                failures
            )
        );

        // Track only verified insertions.
        try {

            String savedReplayId = repository.saveReplayDetails(
                replayId,
                bundle,
                replayedNatures
            );

            if (!replayId.equals(savedReplayId)) {
                throw new IllegalStateException("Unexpected replay tracking ID");
            }
            result.put("tracking_status", "SUCCESS");

        } catch (Exception e) {
            LOG.error("CSV replay failed: replayId={}, errorType={}",
                replayId, e.getClass().getSimpleName());
            result.put("tracking_status", "FAILED");
        }

        return result;
    }

    private boolean containsNature(JsonNode bundle, String nature) {
        for (JsonNode missing : bundle.path("missing_natures")) {
            if (nature.equals(missing.asText())) {
                return true;
            }
        }
        return false;
    }

    private JsonNode refreshBundle(JsonNode bundle, String tenantId) throws Exception {
        JsonNode refreshed = csvService.getBundlesWithMissingNatures(
            null, null, tenantId, required(bundle, "hub_interaction_id"));
        JsonNode matches = refreshed.path("bundles");
        if (!matches.isArray() || matches.size() > 1) {
            throw new IllegalStateException("Ambiguous replay refresh");
        }
        if (matches.isEmpty()) {
            return null;
        }
        JsonNode current = matches.get(0);
        for (String key : List.of("hub_interaction_id", "group_hub_interaction_id",
                "zip_file_hub_interaction_id", "tenant_id")) {
            if (!required(bundle, key).equals(required(current, key))) {
                throw new IllegalStateException("Replay refresh identity mismatch");
            }
        }
        return current;
    }

    private void handoffToFhir(String replayId, JsonNode bundle, String tenantName,
            ObjectNode result, String startDate, String endDate) {

        String fhirResponse = fhirClient.replayFhir(
            startDate,
            endDate,
            tenantName,
            required(bundle, "hub_interaction_id"),
            replayId
        );

        result.put("fhir_handoff_status", "SUBMITTED");

        if (fhirResponse != null && !fhirResponse.isBlank()) {
            try {
                JsonNode responseJson =
                    Configuration.objectMapper.readTree(fhirResponse);

                result.set("fhir_replay_response", responseJson);

            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                LOG.warn("FHIR replay response is not valid JSON: replayId={}",
                    replayId);

                result.put("fhir_replay_response", fhirResponse);
            }
        } else {
            result.putNull("fhir_replay_response");
        }
    }

    private List<FileDetail> extractCsvGroupFromZip(
            JsonNode bundle,
            byte[] zipContent,
            Path workingDirectory) throws IOException {

        Map<FileType, String> knownFiles = new LinkedHashMap<>();
        knownFiles.put(FileType.SDOH_PtInfo,
            bundle.path("demographic_data_file_name").asText(""));
        knownFiles.put(FileType.SDOH_QEadmin,
            bundle.path("qe_admin_data_file_name").asText(""));
        knownFiles.put(FileType.SDOH_ScreeningProf,
            bundle.path("screening_profile_data_file_name").asText(""));
        knownFiles.put(FileType.SDOH_ScreeningObs,
            bundle.path("screening_observation_data_file_name").asText(""));

        boolean recoverFilenames = knownFiles.values().stream()
            .anyMatch(String::isBlank);

        Map<String, FileType> expectedFiles = new LinkedHashMap<>();
        for (var known : knownFiles.entrySet()) {
            if (!known.getValue().isBlank()
                    && expectedFiles.put(known.getValue(), known.getKey()) != null) {
                throw new IOException("Ambiguous CSV group filenames");
            }
        }

        Map<FileType, String> recoveredFiles = new LinkedHashMap<>();
        String recoveredGroupSuffix = null;

        Map<String, FileDetail> extracted =
            new HashMap<>();

        try (ZipInputStream zipStream =
                new ZipInputStream(
                    new ByteArrayInputStream(zipContent)
                )) {

            ZipEntry entry;
            long expandedBytes = 0;
            int entryCount = 0;

            while ((entry = zipStream.getNextEntry())
                    != null) {

                if (++entryCount > MAX_ZIP_ENTRIES) {
                    throw new IOException("Too many ZIP entries");
                }
                String fileName = Path.of(entry.getName().replace('\\', '/'))
                    .getFileName().toString();
                FileType fileType = expectedFiles.get(fileName);
                if (recoverFilenames && !entry.isDirectory()) {
                    fileType = null;
                    for (FileType candidate : FileType.values()) {
                        String prefix = candidate.name() + "_";
                        if (fileName.regionMatches(true, 0, prefix, 0, prefix.length())
                                && fileName.length() > prefix.length()
                                && fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".csv")) {
                            fileType = candidate;
                            String suffix = fileName.substring(prefix.length());
                            if (recoveredGroupSuffix != null
                                    && !recoveredGroupSuffix.equals(suffix)) {
                                throw new IOException("Multiple CSV groups in ZIP; cannot safely recover filenames");
                            }
                            recoveredGroupSuffix = suffix;
                            String knownName = knownFiles.get(candidate);
                            if (!knownName.isBlank() && !knownName.equals(fileName)) {
                                throw new IOException("ZIP filename does not match known CSV metadata");
                            }
                            if (recoveredFiles.putIfAbsent(candidate, fileName) != null) {
                                throw new IOException("Ambiguous duplicate CSV file type in ZIP");
                            }
                            break;
                        }
                    }
                }
                boolean wanted = !entry.isDirectory() && fileType != null;
                if (wanted && extracted.containsKey(fileName)) {
                    throw new IOException("Ambiguous duplicate ZIP filename");
                }
                var output = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = zipStream.read(buffer)) != -1) {
                    expandedBytes += count;
                    if (expandedBytes > MAX_EXPANDED_BYTES) {
                        throw new IOException("ZIP expansion limit exceeded");
                    }
                    if (wanted) {
                        if ((long) output.size() + count > MAX_FILE_BYTES) {
                            throw new IOException("CSV file exceeds replay size limit");
                        }
                        output.write(buffer, 0, count);
                    }
                }
                if (!wanted) {
                    zipStream.closeEntry();
                    continue;
                }
                byte[] content = output.toByteArray();

                Path destination = workingDirectory
                    .resolve(fileName)
                    .normalize();

                if (!destination.getParent()
                        .equals(workingDirectory)) {

                    throw new IOException(
                        "Invalid CSV file path"
                    );
                }

                String csvContent =
                    StandardCharsets.UTF_8
                        .newDecoder()
                        .decode(
                            java.nio.ByteBuffer.wrap(content)
                        )
                        .toString();

                Files.write(destination, content);

                extracted.put(
                    fileName,
                    new FileDetail(
                        fileName,
                        fileType,
                        csvContent,
                        destination.toString(),
                        true,
                        null
                    )
                );

                zipStream.closeEntry();
            }
        }

        if (recoverFilenames) {
            if (recoveredFiles.size() != knownFiles.size()) {
                throw new IOException("Required CSV group files are missing from ZIP");
            }
            expectedFiles.clear();
            for (FileType type : knownFiles.keySet()) {
                expectedFiles.put(recoveredFiles.get(type), type);
            }
        }

        if (extracted.size() != expectedFiles.size()) {

            throw new IOException(
                "Required CSV group files are missing from ZIP"
            );
        }

        List<FileDetail> files = new ArrayList<>();

        for (String fileName : expectedFiles.keySet()) {
            files.add(extracted.get(fileName));
        }

        return files;
    }

    private static String required(
            JsonNode bundle,
            String fieldName) {

        String value = bundle.path(fieldName).asText("");

        if (value.isBlank()) {

            throw new IllegalArgumentException(
                "Missing replay field: " + fieldName
            );
        }

        return value;
    }

    private static void validateDate(String value) {

        try {
            toDate(value);
        } catch (Exception e) {

            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Invalid replay date"
            );
        }
    }

    private static LocalDate toDate(String value) {

        if (value == null || value.isBlank()) {

            throw new IllegalArgumentException(
                "Replay date is required"
            );
        }

        try {
            return LocalDate.parse(value);
        } catch (Exception e) {

            return OffsetDateTime.parse(value)
                .toLocalDate();
        }
    }

    private void deleteWorkingDirectory(Path directory) {

        if (directory == null) {
            return;
        }

        try (var paths = Files.walk(directory)) {

            for (Path path : paths
                    .sorted(Comparator.reverseOrder())
                    .toList()) {

                Files.deleteIfExists(path);
            }

        } catch (IOException e) {
            LOG.warn("CSV replay temporary directory cleanup failed: {}",
                e.getClass().getSimpleName());
        }
    }
}