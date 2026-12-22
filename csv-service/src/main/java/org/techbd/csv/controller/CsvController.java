package org.techbd.csv.controller;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.techbd.corelib.config.Configuration;
import org.techbd.corelib.util.CoreFHIRUtil;
import org.techbd.corelib.util.UuidUtil;
import org.techbd.csv.config.AppConfig;
import org.techbd.csv.config.Constants;
import org.techbd.csv.service.CsvService;
import org.techbd.csv.service.CsvReplayService;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@RestController
@Tag(name = "Tech by Design Hub CSV Endpoints", description = "Tech by Design Hub CSV Endpoints")
public class CsvController {
  private static final Logger log = LoggerFactory.getLogger(CsvController.class);
  private final CsvService csvService;
  private final AppConfig appConfig;
  private final CsvReplayService csvReplayService;

  public CsvController(CsvService csvService, AppConfig appConfig, CsvReplayService csvReplayService) {
    this.csvService = csvService;
    this.appConfig = appConfig;
    this.csvReplayService = csvReplayService;
  }

  private void validateFile(MultipartFile file) {
    if (file == null || file.isEmpty() || file.getOriginalFilename() == null
        || file.getOriginalFilename().trim().isEmpty()) {
      throw new IllegalArgumentException(" Uploaded file is missing or empty.");
    }

    String originalFilename = file.getOriginalFilename();
    if (!originalFilename.toLowerCase().endsWith(".zip")) {
      throw new IllegalArgumentException(" Uploaded file must have a .zip extension.");
    }
  }

  private void validateTenantId(String tenantId) {
    if (tenantId == null || tenantId.trim().isEmpty()) {
      throw new IllegalArgumentException("Tenant ID must be provided.");
    }
  }

  @PostMapping(value = { "/flatfile/csv/Bundle/$validate",
      "/flatfile/csv/Bundle/$validate/" }, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseBody
  public Object handleCsvUpload(
      @Parameter(description = "ZIP file containing CSV data. Must not be null.", required = true) @RequestPart("file") @Nonnull MultipartFile file,
      @Parameter(description = "Tenant ID, a mandatory parameter.", required = true) @RequestHeader(value = Configuration.Servlet.HeaderName.Request.TENANT_ID) String tenantId,
      @Parameter(hidden = true, description = "Parameter to specify origin of the request.", required = false) @RequestParam(value = "origin", required = false,defaultValue = "HTTP") String origin,
      @Parameter(hidden = true, description = "Parameter to specify sftp session id.", required = false) @RequestParam(value = "sftp-session-id", required = false) String sftpSessionId,
      @Parameter(hidden = false, description = "Optional parameter to decide whether response should be synchronous or asynchronous. " +
          "Default: `immediate=true` → request is processed synchronously. " +
          "Optional: `immediate=false` → request is processed asynchronously. " +
          "When using `immediate=false`, an interim response is returned containing a zipFileInteractionId. " +
          "The full operation outcome can be retrieved from Hub UI → Interactions → CSV via HTTP(s) tab using the provided zipFileInteractionId. " +
          "This option is useful for large ZIP files that may otherwise result in timeout issues.", required = false) @RequestParam(value = "immediate", required = false,defaultValue = "true") boolean isSync,
       @Parameter(description = "Optional header to specify master interaction ID.", required = false) @RequestHeader(value = "X-TechBD-Interaction-ID", required = false) String masterInteractionId,
      HttpServletRequest request,
      HttpServletResponse response)
      throws Exception {

    validateFile(file);
    validateTenantId(tenantId);
    Map <String,Object> requestDetailsMap = CoreFHIRUtil.extractRequestDetails(request);
    Map<String, Object> headerParameters = CoreFHIRUtil.buildHeaderParametersMap(tenantId, null,
        null, null, null, null,
        null,null);   
    CoreFHIRUtil.buildRequestParametersMap(requestDetailsMap,null,
        null, null, null, null, request.getRequestURI());
    requestDetailsMap.put(
    Constants.MASTER_INTERACTION_ID,
    (masterInteractionId == null || masterInteractionId.trim().isEmpty())
      ? UuidUtil.generateUuid()
      : masterInteractionId
    );
    requestDetailsMap.put(Constants.IMMEDIATE, isSync);
    requestDetailsMap.put(Constants.OBSERVABILITY_METRIC_INTERACTION_START_TIME, Instant.now().toString());
    Map<String, Object> responseParameters = new HashMap<>();
    requestDetailsMap.putAll(headerParameters);
    final var result  = csvService.validateCsvFile(file, requestDetailsMap, responseParameters);
    CoreFHIRUtil.addCookieAndHeadersToResponse(response, responseParameters, requestDetailsMap);
    return result;
  }

  @PostMapping(value = { "/flatfile/csv/Bundle", "/flatfile/csv/Bundle/" }, consumes = {
      MediaType.MULTIPART_FORM_DATA_VALUE })
  @ResponseBody
  public ResponseEntity<Object> handleCsvUploadAndConversion(
      @Parameter(description = "ZIP file containing CSV data. Must not be null.", required = true) @RequestPart("file") @Nonnull MultipartFile file,
      @Parameter(description = "Parameter to specify the Tenant ID. This is a <b>mandatory</b> parameter.", required = true) @RequestHeader(value = Configuration.Servlet.HeaderName.Request.TENANT_ID, required = true) String tenantId,
      @Parameter(description = "Optional header to specify the Datalake API URL. If not specified, the default URL mentioned in the application configuration will be used.", required = false) @RequestHeader(value = Constants.DATALAKE_API_URL, required = false) String customDataLakeApi,
      @Parameter(description = "Optional header to specify the base FHIR URL. If provided, it will be used in the generated FHIR; otherwise, the default value will be used.", required = false) @RequestHeader(value = "X-TechBD-Base-FHIR-URL", required = false) String baseFHIRURL,
      @Parameter(description = "Optional header to override TECHBD_BL_BASEURL. If not provided, uses environment variable.", required = false) @RequestHeader(value = Constants.TECHBD_BL_BASEURL, required = false) String techbdBlBaseUrl,
      @Parameter(hidden = true, description = "Parameter to specify origin of the request.", required = false) @RequestParam(value = "origin", required = false,defaultValue = "HTTP") String origin,
      @Parameter(hidden = true, description = "Parameter to specify sftp session id.", required = false) @RequestParam(value = "sftp-session-id", required = false) String sftpSessionId,
      @Parameter(hidden = true, description = "Optional parameter to decide whether response should be synchronous or asynchronous.", required = false) @RequestParam(value = "immediate", required = false,defaultValue = "true") boolean isSync,
      @Parameter(description = "Optional header to set validation severity level (`information`, `warning`, `error`, `fatal`).", required = false) @RequestHeader(value = "X-TechBD-Validation-Severity-Level", required = false) String validationSeverityLevel,
      @Parameter(description = "Optional header to specify master interaction ID.", required = false) @RequestHeader(value = "X-TechBD-Interaction-ID", required = false) String masterInteractionId,
      @RequestHeader(value = "X-TechBD-Data-Ledger-Tracking", required = false, defaultValue = "false")
      boolean dataLedgerTracking,
      @RequestHeader(value = "X-TechBD-Data-Ledger-diagnostics", required = false, defaultValue = "false")
      boolean dataLedgerDiagnostics,
      HttpServletRequest request,
      HttpServletResponse response) throws Exception {
        
    validateFile(file);
    validateTenantId(tenantId);
    // FHIRUtil.validateBaseFHIRProfileUrl(appConfig.getIgPackages(), baseFHIRURL); //TODO CHECK IF VALID IG PACKAGE
    Map <String,Object> requestDetailsMap = CoreFHIRUtil.extractRequestDetails(request);
    Map<String, Object> headerParameters = CoreFHIRUtil.buildHeaderParametersMap(tenantId, customDataLakeApi,
        null, validationSeverityLevel, null, null,
        null,null);    
    CoreFHIRUtil.buildRequestParametersMap(requestDetailsMap,null,
        null, null, null, null, request.getRequestURI());
    requestDetailsMap.put(
    Constants.MASTER_INTERACTION_ID,
    (masterInteractionId == null || masterInteractionId.trim().isEmpty())
        ? UuidUtil.generateUuid()
        : masterInteractionId
    );
    requestDetailsMap.put(Constants.OBSERVABILITY_METRIC_INTERACTION_START_TIME, Instant.now().toString());
    requestDetailsMap.put(Constants.IMMEDIATE, isSync);
    requestDetailsMap.put(Constants.DATA_LEDGER_TRACKING, dataLedgerTracking);
    requestDetailsMap.put(Constants.DATA_LEDGER_DIAGNOSTICS, dataLedgerDiagnostics);
    if (validationSeverityLevel != null) {
      requestDetailsMap.put(Constants.VALIDATION_SEVERITY_LEVEL, validationSeverityLevel);
    }
    
    headerParameters.put(Constants.BASE_FHIR_URL, baseFHIRURL);
    requestDetailsMap.put(Constants.DATALAKE_API_URL, customDataLakeApi);
    if (techbdBlBaseUrl != null && !techbdBlBaseUrl.trim().isEmpty()) {
      requestDetailsMap.put(Constants.TECHBD_BL_BASEURL, techbdBlBaseUrl);
    }
    
log.info("TECHBD_BL_BASEURL in requestDetailsMap before putAll: {}", 
    requestDetailsMap.get(Constants.TECHBD_BL_BASEURL));
    requestDetailsMap.putAll(headerParameters);
    Map<String, Object> responseParameters = new HashMap<>();
    List<Object> processedFiles = csvService.processZipFile(file, requestDetailsMap, responseParameters);
    CoreFHIRUtil.addCookieAndHeadersToResponse(response, responseParameters, requestDetailsMap);
    return ResponseEntity.ok(processedFiles);
  }

  /**
  * Retrieves bundles with missing natures and executes CSV replay
  * using the original hub, group and ZIP interaction IDs.
  */
  @GetMapping(value = {
      "/replay/csv", "/replay/csv/",
      "/replay/flatfile/csv", "/replay/flatfile/csv/"
  }, produces = MediaType.APPLICATION_JSON_VALUE)
  @ResponseBody
  public ResponseEntity<JsonNode> replayCsv(

      @Parameter(description = "Start date (yyyy-MM-dd or ISO-8601 timestamp with offset). Mandatory.", required = true) @RequestHeader(value = "X-TechBD-StartDate") String startDate,

      @Parameter(description = "End date (yyyy-MM-dd or ISO-8601 timestamp with offset). Mandatory.", required = true) @RequestHeader(value = "X-TechBD-EndDate") String endDate,

      @Parameter(description = "Optional tenant ID filter.", required = false) @RequestHeader(value = Configuration.Servlet.HeaderName.Request.TENANT_ID, required = false) String tenantId,

      @Parameter(description = "Optional interaction ID filter.", required = false) @RequestHeader(value = "X-TechBD-Interaction-ID", required = false) String interactionId)
      throws Exception {

    final String start = validateReplayDate(startDate, "X-TechBD-StartDate");

    final String end = validateReplayDate(endDate, "X-TechBD-EndDate");

    final JsonNode result = csvReplayService.executeReplay(
        start,
        end,
        StringUtils.trimToNull(tenantId),
        StringUtils.trimToNull(interactionId));

    final int totalBundles = result.path("bundle_count").asInt();

    final ObjectNode response = Configuration.objectMapper.createObjectNode();

    response.put("replay_id", result.path("replay_id").asText());
    response.put("total_bundles", totalBundles);

    response.put(
        "message",
        totalBundles > 0
            ? "Replay started. Please refer to the Hub UI Interactions > FHIR Data tab for detailed status updates."
            : "No bundles to replay during this period.");

    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(response);
  }

  private String validateReplayDate(String value, String headerName) {

    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(
          headerName + " header must be provided.");
    }

    final String trimmed = value.trim();

    try {
      LocalDate.parse(trimmed);
    } catch (DateTimeParseException e) {
      try {
        OffsetDateTime.parse(trimmed);
      } catch (DateTimeParseException ex) {
        throw new IllegalArgumentException(
            headerName
                + " must be yyyy-MM-dd or an ISO-8601 timestamp with offset.");
      }
    }

    return trimmed;
  }
}