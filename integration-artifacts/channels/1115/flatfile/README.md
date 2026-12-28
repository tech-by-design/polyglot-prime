# BridgeLink Channels: FlatFileCsvBundle & FlatFileCsvBundleValidate

This repository contains two BridgeLink channels for handling and validating zipped CSV files containing FHIR data. These channels process flat files (CSV format) and convert them into FHIR Bundles.

The `FlatFileCsvBundle` channel also supports replaying incomplete CSV submissions by recovering missing CSV natures and initiating FHIR replay when required.

---

## =� Channels Overview

### 1. **FlatFileCsvBundle**

- **Channel Name**: `FlatFileCsvBundle`
- **Purpose**: Accept and process CSV files (within ZIP archives), convert them into FHIR Bundles, and support replay of incomplete CSV submissions.
- **Endpoint**: `POST /flatfile/csv/Bundle` or `POST /flatfile/csv/Bundle/`
- **Replay Endpoint**: `POST /replay/flatfile/csv` or `POST /replay/flatfile/csv/`
- **Port**: `9004`
- **Host**: `0.0.0.0`
- **Expected Input**: `multipart/form-data` with ZIP file containing CSV files.
- **Required Headers**:
  - `X-TechBD-Tenant-ID` - Tenant identifier (mandatory)
  - `Content-Type` - Must be `multipart/form-data` with boundary
- **Optional Headers**:
  - `X-TechBD-DataLake-API-URL` - Override DataLake API URL
  - `X-TechBD-BL-BaseURL` - BridgeLink base URL for dynamic resolution
  - `X-TechBD-Base-FHIR-URL` - Custom base FHIR URL
  - `X-TechBD-Validation-Severity-Level` - Validation severity (default: "error")
  - `User-Agent` - Client user agent
- **Key Features**:
  - Supports dynamic BridgeLink base URL resolution via `X-TechBD-BL-BaseURL` header
  - Validates ZIP file must contain at least one CSV file
  - Validates empty ZIP files are rejected
  - Retrieves CSV service API URL from lookup/secrets manager
  - Supports `immediate` query parameter (default: true)
  - Supports replay of incomplete CSV submissions
  - Separates normal CSV submission and replay processing
  - Root endpoint (`/`) returns channel info
  - Health check endpoint: `/healthcheck`
- **Validation Steps**:
  1. Validates required headers (X-TechBD-Tenant-ID, Content-Type)
  2. Checks multipart form data format
  3. Validates file is present and not empty
  4. Validates ZIP file contains at least one CSV file
  5. Extracts and forwards to CSV service API
- **Response**: JSON with FHIR Bundle or error details
- **Response Variable**: `fhirResponse`

#### CSV Replay Support

- **Purpose**: Replay incomplete CSV submissions and recover missing processing natures without requiring the original ZIP file to be uploaded again.
- **Endpoint**: `POST /replay/flatfile/csv` or `POST /replay/flatfile/csv/`
- **Port**: `9004`
- **Expected Input**: HTTP headers only. No request body, Content-Type header or multipart file upload is required.
- **Required Headers**:
  - `X-TechBD-StartDate` - Start date for replay (YYYY-MM-DD)
  - `X-TechBD-EndDate` - End date for replay (YYYY-MM-DD)
- **Optional Headers**:
  - `X-TechBD-Tenant-ID` - Tenant ID (database tenant UUID)
  - `X-TechBD-Interaction-ID` - FHIR hub interaction ID to restrict replay to a specific bundle
- **Key Features**:
  - Supports date range-based replay of incomplete CSV submissions
  - Supports optional tenant and interaction ID filtering
  - Validates required replay headers and date range
  - Separates normal CSV submission and replay destination processing
  - Bypasses multipart file validation for replay requests
  - Reuses the existing CSV service API URL (`TECHBD_CSV_SERVICE_API_URL`) from Lookup Manager for replay requests
  - Forwards replay requests to the Java CSV service
  - Preserves original interaction IDs and relationships
  - Prevents duplicate creation of existing CSV natures
  - Tracks replay results using a unique replay ID
  - Returns the Java CSV replay service response and HTTP status

#### CSV Replay Workflow

1. The BridgeLink channel receives the replay request and validates the required headers and date range.
2. The request is routed to the CSV replay destination, bypassing normal CSV upload processing.
3. The Java CSV replay service retrieves bundles with missing natures from the database based on the supplied filters.
4. The Java service retrieves the original ZIP archive, extracts the required CSV files and restores missing `Original Flat File CSV` and `CSV Validation Result` records.
5. The Java service preserves the original interaction IDs and relationships, prevents duplicate records and tracks the replay results.
6. After CSV recovery, the Java service refreshes the missing-nature list from the database.
7. If FHIR-related natures remain missing, the Java service invokes the FHIR replay API using the corresponding FHIR interaction ID and the same replay ID.
8. The BridgeLink channel returns the replay result from the Java CSV service.

#### Replay Nature Recovery

| Nature | Recovery Responsibility |
|--------|-------------------------|
| Original CSV Zip Archive | Required source for CSV recovery; not recreated by replay |
| Original Flat File CSV | Java CSV replay service |
| CSV Validation Result | Java CSV replay service |
| Converted to FHIR | FHIR replay workflow |
| Original FHIR Payload | FHIR replay workflow |
| techByDesignDisposition | FHIR replay workflow |
| Forward HTTP Request | FHIR replay workflow |
| Forwarded HTTP Response / Forwarded HTTP Response Error | FHIR replay workflow |

#### Replay Response

The replay API returns a JSON response containing:

- `replay_id` - Unique identifier for the replay execution
- `bundle_count` - Number of bundles identified for replay
- `bundles` - Individual bundle replay results
- `replayed_natures` - Successfully restored natures
- `already_present_natures` - Natures that are already available, represented by the `already_present` response field
- `pending_natures` - Natures requiring further processing
- `failures` - Details of replay failures
- `status` - Bundle-level replay status
- `fhir_handoff_status` - FHIR replay submission status, when applicable
- `tracking_status` - Replay tracking status

**Response Variable**: `fhirResponse`

**Notes**:

- The original ZIP archive must be available for CSV file recovery.
- FHIR-related nature recovery is delegated to the FHIR replay service.
- Successful FHIR handoff indicates submission of the replay request, not completion of FHIR recovery.
- Interaction-specific FHIR recovery depends on the FHIR replay channel supporting interaction ID filtering.
- Requests without optional filters may replay multiple incomplete submissions within the specified date range.

---

### 2. **FlatFileCsvBundleValidate**

- **Channel Name**: `FlatFileCsvBundleValidate`
- **Purpose**: Validates the CSV ZIP file format and content without processing or submitting to downstream systems.
- **Endpoint**: `POST /flatfile/csv/Bundle/$validate` or `POST /flatfile/csv/Bundle/$validate/`
- **Port**: `9005`
- **Host**: `0.0.0.0`
- **Expected Input**: `multipart/form-data` with ZIP file containing CSV files.
- **Required Headers**:
  - `X-TechBD-Tenant-ID` - Tenant identifier (mandatory)
  - `Content-Type` - Must be `multipart/form-data` with boundary
- **Optional Headers**:
  - `X-TechBD-Validation-Severity-Level` - Validation severity level (default: "error")
  - `User-Agent` - Client user agent
- **Key Features**:
  - Fixed blank 200 OK response issue when invalid URL, port, or method was provided
  - Fixed blank response when empty ZIP file is selected
  - Validates ZIP file must contain at least one CSV file
  - Validation only - no bundle creation or submission
  - Forwards to validation service: `https://nexus.csv.sandbox.techbd.org/flatfile/csv/Bundle/$validate`
  - Root endpoint (`/`) returns channel info
  - Health check endpoint: `/healthcheck`
- **Validation Steps**:
  1. Validates required headers (X-TechBD-Tenant-ID, Content-Type)
  2. Checks multipart form data format
  3. Validates file is present and not empty
  4. Validates file extension is `.zip`
  5. Validates ZIP file is not corrupted
  6. Validates ZIP contains at least one file (empty folders rejected)
  7. Validates at least one CSV file exists in ZIP
  8. Forwards to validation service endpoint
- **Response**: JSON validation result
- **Response Variable**: `fhirResponse`

---

## =' Common Features & Comparison

| Feature | FlatFileCsvBundle | FlatFileCsvBundleValidate |
|--------|--------------------|----------------------------|
| **Channel Name** | FlatFileCsvBundle | FlatFileCsvBundleValidate |
| **Port** | 9004 | 9005 |
| **HTTP Method** | POST (Submission), POST (Replay) | POST |
| **Context Paths** | `/`, `/healthcheck`, `/flatfile/csv/Bundle`, `/replay/flatfile/csv` | `/`, `/healthcheck`, `/flatfile/csv/Bundle/$validate` |
| **Required Headers** | Submission: X-TechBD-Tenant-ID, Content-Type; Replay: X-TechBD-StartDate, X-TechBD-EndDate | X-TechBD-Tenant-ID, Content-Type |
| **Optional Headers** | Submission: X-TechBD-DataLake-API-URL, X-TechBD-BL-BaseURL, X-TechBD-Base-FHIR-URL, X-TechBD-Validation-Severity-Level; Replay: X-TechBD-Tenant-ID, X-TechBD-Interaction-ID | X-TechBD-Validation-Severity-Level |
| **Zip File Validation** | Must contain e1 CSV file for normal submission | Must contain e1 CSV file |
| **Empty ZIP Handling** | Rejected with error | Rejected with error (fixed in 0.8.5) |
| **Channel Type** | Processing, Submission & Replay | Validation Only |
| **Multipart Parsing** | Enabled for submission; bypassed for replay | Enabled |
| **Replay Support** | Supported | Not Supported |
| **Replay Filtering** | Date range, optional tenant ID and interaction ID | Not Applicable |
| **Binary MIME Types** | `application/.*(?<!json\|xml)$\|image/.*\|video/.*\|audio/.*\|application/zip` | `application/.*(?<!json\|xml)$\|image/.*\|video/.*\|audio/.*\|application/zip` |
| **Response Content Type** | application/json | application/json |
| **Response Variable** | fhirResponse | fhirResponse |
| **Destination URL** | Dynamic (from lookup/secrets) | `https://nexus.csv.sandbox.techbd.org/flatfile/csv/Bundle/$validate` |

---

## =� Security Notes

- **SSL/TLS**: HTTP listener (SSL/TLS not configured in these channels)
- **Authentication**: None (`authType=NONE`)
- **CORS Headers**:
  - `Access-Control-Allow-Origin`: `https://hub.dev.techbd.org`
  - `Access-Control-Allow-Methods`: `GET, POST, OPTIONS`
  - `Access-Control-Allow-Headers`: Includes Content-Type, Authorization, X-TechBD-Base-FHIR-URL, X-TechBD-Tenant-ID, User-Agent, X-TechBD-REMOTE-IP, X-TechBD-Override-Request-URI, X-Correlation-ID, accept, X-TechBD-DataLake-API-URL, DataLake-API-Content-Type, X-TechBD-HealthCheck, X-TechBD-Validation-Severity-Level, X-SHIN-NY-IG-Version
  - `Access-Control-Allow-Credentials`: `true`
  - `Access-Control-Expose-Headers`: Location, X-TechBD-Tenant-ID, User-Agent, X-TechBD-REMOTE-IP, X-TechBD-Override-Request-URI, X-Correlation-ID, X-TechBD-HealthCheck

### Replay Security Considerations

- The CSV replay endpoint performs recovery operations that may modify database records using the POST method.
- Access to the replay endpoint should be restricted to authorized users or services.
- Requests without tenant or interaction ID filters may process multiple incomplete submissions within the supplied date range.
- Replay requests should not be cached, prefetched or automatically retried by clients or intermediaries.
- Browser-based replay requests may require additional CORS configuration to allow `X-TechBD-StartDate`, `X-TechBD-EndDate` and `X-TechBD-Interaction-ID` headers.

---

## =� Deployment Notes

- **BridgeLink Version**: 4.6.1
- **Channels Start State**: Configured to deploy (check channel deployment settings)
- **Processing Threads**: 1 per channel
- **Queue Buffer Size**: 1000 messages
- **Response Handling**: `respondAfterProcessing=true`
- **Metadata Processing**: Excluded (`includeMetadata=false`)
- **Batch Processing**: Disabled (`processBatch=false`)

### CSV Replay Deployment Requirements

- The `FlatFileCsvBundle` channel must be deployed and running.
- The Java CSV service must be deployed with CSV replay API support.
- The existing `TECHBD_CSV_SERVICE_API_URL` lookup value must be configured for both normal CSV submission and replay.
- The required PostgreSQL replay functions must be available in the database.
- The original CSV ZIP archive must be available for CSV nature recovery.
- The `FhirBundleSubmission` channel must be deployed and running when FHIR replay is required.
- The FHIR replay channel must support interaction ID filtering for interaction-specific FHIR recovery.

---

## =� Error Handling

Both channels implement comprehensive error handling.

### Common Error Responses (400 Bad Request)

- Missing required header: `X-TechBD-Tenant-ID`
- Invalid `Content-Type` (must be `multipart/form-data`)
- No file provided in request
- Uploaded file is empty or missing
- Invalid file extension (must be `.zip`)
- Invalid or corrupted ZIP file
- ZIP contains no files (empty folders not allowed)
- ZIP must contain at least one CSV file

### CSV Replay Error Handling

- Missing required header: `X-TechBD-StartDate`
- Missing required header: `X-TechBD-EndDate`
- Invalid replay date format
- End date earlier than start date
- CSV replay service invocation failure
- Missing or unavailable original ZIP archive
- Missing or ambiguous CSV file groups
- CSV nature recovery failure
- FHIR replay handoff failure
- Replay tracking failure

Replay processing results are returned in JSON format with bundle-level status and failure details.

An HTTP 200 response does not necessarily indicate that all missing natures have been restored. The replay response must be checked for pending natures and failures.

### HTTP Status Codes

- `200 OK` - Successful processing, validation or replay API execution
- `400 Bad Request` - Validation errors
- `404 Not Found` - Invalid endpoint
- `405 Method Not Allowed` - Invalid HTTP method
- `502 Bad Gateway` - CSV replay service communication failure
- Response status code: `${status}` (dynamic based on processing result)

---

## =
 Channel Endpoints

### FlatFileCsvBundle Endpoints

- **Root (`/`)**: Returns channel information and available endpoints
- **Health Check (`/healthcheck`)**: Returns service health status
- **Main Endpoint (`/flatfile/csv/Bundle`)**: Processes CSV bundles using the POST method
- **Replay Endpoint (`/replay/flatfile/csv`)**: Replays incomplete CSV submissions using the POST method with a date range and optional tenant and interaction ID filters

### FlatFileCsvBundleValidate Endpoints

- **Root (`/`)**: Returns channel information and available endpoints
- **Health Check (`/healthcheck`)**: Returns service health status
- **Validation Endpoint (`/flatfile/csv/Bundle/$validate`)**: Validates CSV bundles

---

## =� Lookup Manager Integration

**FlatFileCsvBundle** uses Lookup Manager for:

- `TECHBD_CSV_SERVICE_API_URL` - Shared Java CSV service base URL for normal CSV submission and replay
- `MC_VALID_FHIR_URLS` - Comma-separated list of valid FHIR URLs
- Lookup cache TTL: 20 days (480 hours)

The CSV service base URL must be configured for the corresponding deployment environment.

Normal CSV submission and CSV replay use the same base URL with their respective endpoint paths:

- Normal CSV submission: `/flatfile/csv/Bundle`
- CSV replay: `/replay/flatfile/csv`

No separate Lookup Manager configuration is required for CSV replay.

---

## � Query Parameters

**FlatFileCsvBundle** supports the following query parameters for normal CSV submission:

- `source` - Set to "CSV" (automatically added)
- `immediate` - Process immediately (default: "true")

**FlatFileCsvBundleValidate** supports:

- `source` - Set to "CSV" (automatically added)

CSV replay uses HTTP headers for date range, tenant ID and interaction ID filtering. No query parameters are required.

---

## =� Usage Examples

### FlatFileCsvBundle - Submit CSV Bundle

```bash
curl -X POST http://localhost:9004/flatfile/csv/Bundle \
  -H "Content-Type: multipart/form-data" \
  -H "X-TechBD-Tenant-ID: my-tenant-id" \
  -H "X-TechBD-DataLake-API-URL: https://datalake.example.com/api" \
  -H "X-TechBD-BL-BaseURL: https://bridgelink.example.com" \
  -H "X-TechBD-Validation-Severity-Level: warning" \
  -F "file=@/path/to/your/csvfiles.zip"
```

### FlatFileCsvBundleValidate - Validate CSV Bundle

```bash
curl -X POST http://localhost:9005/flatfile/csv/Bundle/\$validate \
  -H "Content-Type: multipart/form-data" \
  -H "X-TechBD-Tenant-ID: my-tenant-id" \
  -H "X-TechBD-Validation-Severity-Level: error" \
  -F "file=@/path/to/your/csvfiles.zip"
```

### FlatFileCsvBundle - Replay CSV Submissions by Date Range

Replay incomplete CSV submissions within the specified date range.

```bash
curl -X POST http://localhost:9004/replay/flatfile/csv \
  -H "X-TechBD-StartDate: 2026-12-01" \
  -H "X-TechBD-EndDate: 2026-12-21"
```

### FlatFileCsvBundle - Replay CSV Submissions for a Tenant

Replay incomplete CSV submissions for a specific tenant within the specified date range.

```bash
curl -X POST http://localhost:9004/replay/flatfile/csv \
  -H "X-TechBD-StartDate: 2026-12-01" \
  -H "X-TechBD-EndDate: 2026-12-21" \
  -H "X-TechBD-Tenant-ID: <tenant-uuid>"
```

### FlatFileCsvBundle - Replay a Specific Interaction

Replay an individual incomplete bundle using its FHIR hub interaction ID.

```bash
curl -X POST http://localhost:9004/replay/flatfile/csv \
  -H "X-TechBD-StartDate: 2026-12-01" \
  -H "X-TechBD-EndDate: 2026-12-21" \
  -H "X-TechBD-Tenant-ID: <tenant-uuid>" \
  -H "X-TechBD-Interaction-ID: <fhir-hub-interaction-id>"
```

**Note**: The replay endpoint does not require a ZIP file, Content-Type header or request body. Replace the example dates, tenant UUID and FHIR hub interaction ID with the appropriate values before executing the replay request.

### Health Check

```bash
# FlatFileCsvBundle
curl -X GET http://localhost:9004/healthcheck

# FlatFileCsvBundleValidate
curl -X GET http://localhost:9005/healthcheck
```

---

## Requirements

- **BridgeLink**: Version 4.6.1 or higher
- **Java Runtime**: Compatible with BridgeLink 4.6.1
- **Dependencies**: Apache HttpClient libraries (included with BridgeLink)
- **Environment**: Nexus Sandbox or compatible environment
- **Lookup Manager**: Configured with required lookup values (for FlatFileCsvBundle)
- **CSV Replay Service**: Java CSV service with replay API support
- **Database**: PostgreSQL with required replay functions and access to original CSV ZIP archives
- **FHIR Replay Service**: Running FHIR replay channel for recovery of FHIR-related natures

---

## = Related Documentation

- [1115 Waiver Channels](../README.md)
- [RouterChannel](../../router/README.md)
- [Code Templates](../../../code-templates/README.md)
- [Lookup Manager](../../../lookup-manager/README.md)
- [Integration Artifacts Index](../../../README.md)
- 