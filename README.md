# Case Management Service

A Spring Boot 3.2 microservice for managing case records with full lifecycle tracking, multi-cluster scheduler safety, and structured observability.

---

## Table of Contents

1. [Overview](#overview)
2. [Architecture](#architecture)
3. [Technology Stack](#technology-stack)
4. [Database Schema](#database-schema)
5. [Getting Started](#getting-started)
6. [Configuration](#configuration)
7. [API Reference](#api-reference)
8. [Idempotency & Concurrency](#idempotency--concurrency)
9. [Observability](#observability)
10. [Project Structure](#project-structure)
11. [Design Decisions](#design-decisions)

---

## Overview

This service manages the full lifecycle of case records — from creation through processing, repair, and completion. It is designed to run safely across multiple scheduler cluster nodes without duplicate processing, and exposes structured logs, distributed traces, and Prometheus metrics out of the box.

**Core capabilities:**

- Create cases with idempotent, replay-safe creation
- Update case status (`SUCCESS`, `REPAIR`, `REJECTED`) with optimistic locking
- Accumulate multiple repair reasons per case across its lifetime
- Scheduler claim endpoint using `FOR UPDATE SKIP LOCKED` to prevent duplicate processing across cluster nodes
- Full append-only status history via DB trigger — no app code can bypass the audit trail
- Structured JSON logs with correlation IDs, trace IDs, and per-request MDC fields
- Prometheus metrics with p50/p95/p99 latency percentiles per operation

---

## Architecture

```
┌─────────────────────────────────────────────────────────────────┐
│                        Client / Scheduler                        │
└──────────────────────────────┬──────────────────────────────────┘
                               │ HTTP
                               ▼
┌─────────────────────────────────────────────────────────────────┐
│  CorrelationFilter  (MDC: correlationId, caseId, customerId)    │
├─────────────────────────────────────────────────────────────────┤
│  CaseController     (REST layer, input validation)              │
├─────────────────────────────────────────────────────────────────┤
│  LoggingAspect      (AOP: entry/exit/latency/error logging)     │
├─────────────────────────────────────────────────────────────────┤
│  CaseServiceImpl    (business logic, metrics recording)         │
├─────────────────────────────────────────────────────────────────┤
│  CaseRepository     (JPA + native FOR UPDATE SKIP LOCKED)       │
└──────────────────────────────┬──────────────────────────────────┘
                               │ JDBC (virtual threads)
                               ▼
┌─────────────────────────────────────────────────────────────────┐
│  PostgreSQL                                                      │
│  ┌─────────────┐  ┌──────────────────────┐  ┌───────────────┐  │
│  │   cases     │  │ case_repair_reasons  │  │case_status_   │  │
│  │             │◄─┤                      │  │history        │  │
│  │             │  └──────────────────────┘  │(auto trigger) │  │
│  │             │                            └───────────────┘  │
│  │             │  ┌──────────────────────┐                     │
│  │             │◄─┤ case_replay_history  │                     │
│  └─────────────┘  └──────────────────────┘                     │
└─────────────────────────────────────────────────────────────────┘
```

### Case Status Lifecycle

```
                    ┌─────────┐
                    │ CREATED │
                    └────┬────┘
                         │ scheduler claims
                         ▼
                  ┌─────────────┐
           ┌──────│ IN_PROGRESS │──────┐
           │      └─────────────┘      │
        success                     failure
           │                           │
           ▼                           ▼
      ┌─────────┐               ┌──────────────┐
      │ SUCCESS │               │    REPAIR    │◄──┐
      └─────────┘               └──────┬───────┘   │
                                       │            │ still failing
                  ┌────────────┐       │ scheduler  │ after replay
                  │  REJECTED  │◄──────┘ reclaims   │
                  └────────────┘       │            │
                  (permanent)          └────────────┘
```

---

## Technology Stack

| Layer | Choice | Reason |
|---|---|---|
| Runtime | OpenJDK 21 | Virtual threads (Project Loom) for high concurrency without reactive complexity |
| Framework | Spring Boot 3.2 | Native virtual thread support, Micrometer Tracing integration |
| Concurrency | Spring MVC + Virtual Threads | Same throughput as WebFlux; keeps JPA, `@Transactional`, and imperative code |
| Persistence | Spring Data JPA + Hibernate 6 | Full ORM, optimistic locking, cascade saves |
| Database | PostgreSQL | `FOR UPDATE SKIP LOCKED`, JSONB, partial indexes, triggers |
| Metrics | Micrometer + Prometheus | p50/p95/p99 timers, domain counters |
| Tracing | Micrometer Tracing + OpenTelemetry | Trace IDs auto-injected into MDC and logs |
| Logging | Logback + Logstash JSON encoder | Structured JSON, async appender, MDC fields |
| Validation | Jakarta Bean Validation | Declarative input guards on all DTOs |

---

## Database Schema

### Tables

| Table | Purpose |
|---|---|
| `cases` | Primary record: one row per case, current state |
| `case_repair_reasons` | Append-only; one row per repair reason per attempt |
| `case_status_history` | Append-only audit log; populated by DB trigger, not app code |
| `case_replay_history` | One row per scheduler claim attempt |

### Key Constraints

```sql
-- Only valid statuses accepted at DB level
CONSTRAINT chk_case_status CHECK (
    status IN ('CREATED','IN_PROGRESS','REPAIR','SUCCESS','REJECTED')
)

-- Composite unique: one attempt number per case
CONSTRAINT uq_replay_attempt UNIQUE (case_id, attempt_number)

-- Idempotency key uniqueness (for duplicate creation prevention)
CONSTRAINT uq_idempotency_key UNIQUE (idempotency_key)
```

### Indexes

```sql
-- Partial index: scheduler scan is fast even on large tables
CREATE INDEX idx_cases_status_replayable
    ON cases (status, updated_at)
    WHERE status = 'REPAIR';

-- Customer lookup
CREATE INDEX idx_cases_customer_id ON cases (customer_id);
```

### Auto-triggers

| Trigger | Fires | Action |
|---|---|---|
| `trg_set_updated_at` | `BEFORE UPDATE` on `cases` | Sets `updated_at = now()` |
| `trg_log_status_change` | `AFTER UPDATE` on `cases` | Inserts into `case_status_history` when status changes |

---

## Getting Started

### Prerequisites

- Java 21+
- Maven 3.9+
- PostgreSQL 14+ running locally (or Docker)
- _(Optional)_ Jaeger or Grafana Tempo for traces
- _(Optional)_ Prometheus + Grafana for metrics

### 1 — Start PostgreSQL

```bash
docker run -d \
  --name case-mgmt-pg \
  -e POSTGRES_DB=case_management_db \
  -e POSTGRES_USER=postgres \
  -e POSTGRES_PASSWORD=postgres \
  -p 5432:5432 \
  postgres:16-alpine
```

### 2 — Build

```bash
mvn clean package -DskipTests
```

### 3 — Run

```bash
java -jar target/case-management-1.0.0.jar
```

Or with environment overrides:

```bash
DB_USERNAME=myuser \
DB_PASSWORD=mypass \
APP_ENV=staging \
OTEL_EXPORTER_OTLP_ENDPOINT=http://localhost:4318/v1/traces \
java -jar target/case-management-1.0.0.jar
```

### 4 — Verify

```bash
curl http://localhost:8080/api/actuator/health
# → {"status":"UP", ...}
```

---

## Configuration

All configuration is in `src/main/resources/application.yml`. Key properties:

| Property | Default | Description |
|---|---|---|
| `spring.threads.virtual.enabled` | `true` | Enables Java 21 virtual threads on Tomcat |
| `spring.datasource.hikari.maximum-pool-size` | `50` | DB connection pool ceiling |
| `case.scheduler.claim-batch-size` | `50` | Max cases claimed per scheduler run |
| `management.tracing.sampling.probability` | `1.0` | Trace sampling rate (lower in prod) |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | `http://localhost:4318/v1/traces` | OTLP trace collector |
| `DB_USERNAME` / `DB_PASSWORD` | `postgres` | Database credentials via env vars |
| `APP_ENV` | `local` | Environment label on all log lines and metrics |

---

## API Reference

**Base path:** `http://localhost:8080/api/v1`

---

### Create Case

```
POST /cases
```

**Headers**

| Header | Required | Description |
|---|---|---|
| `Content-Type` | Yes | `application/json` |
| `X-Idempotency-Key` | Recommended | Unique key per request. Repeated calls with the same key return the original case (HTTP 201) instead of creating a duplicate |

**Request body**

```json
{
  "customerId":   "CUST-001",
  "journeyName":  "LOAN_APPLICATION",
  "caseRequest": {
    "loanAmount": 50000,
    "currency":   "GBP",
    "applicant":  "Jane Smith"
  },
  "metadata": {
    "sourceSystem": "PORTAL",
    "priority":     "HIGH"
  }
}
```

**Response — 201 Created**

```json
{
  "success": true,
  "message": "Case created successfully",
  "data": {
    "caseId":      1,
    "caseNumber":  "CASE-3F9A1B2C",
    "customerId":  "CUST-001",
    "journeyName": "LOAN_APPLICATION",
    "status":      "CREATED",
    "retryCount":  0,
    "version":     1,
    "repairReasons": [],
    "createdAt":   "2024-06-01T10:00:00Z",
    "updatedAt":   "2024-06-01T10:00:00Z"
  },
  "timestamp": "2024-06-01T10:00:00Z"
}
```

---

### Update Case Status

```
PATCH /cases/{caseId}/status
```

Moves a case to `SUCCESS`, `REPAIR`, or `REJECTED`. `failureReason` is mandatory when setting `REPAIR`.

**Request body — mark as REPAIR**

```json
{
  "customerId":    "CUST-001",
  "journeyName":   "LOAN_APPLICATION",
  "status":        "REPAIR",
  "failureReason": "DOWNSTREAM_TIMEOUT",
  "repairNotes":   "Credit bureau service timed out after 30s",
  "retryCount":    0
}
```

**Request body — mark as SUCCESS**

```json
{
  "customerId":  "CUST-001",
  "journeyName": "LOAN_APPLICATION",
  "status":      "SUCCESS",
  "retryCount":  1
}
```

**Response — 200 OK**

```json
{
  "success": true,
  "message": "Case status updated",
  "data": {
    "caseId":      1,
    "status":      "REPAIR",
    "retryCount":  1,
    "version":     2,
    "repairReasons": [
      {
        "reasonId":    1,
        "reasonCode":  "DOWNSTREAM_TIMEOUT",
        "repairNotes": "Credit bureau service timed out after 30s",
        "createdAt":   "2024-06-01T10:05:00Z"
      }
    ]
  }
}
```

---

### Scheduler — Claim Cases

```
POST /cases/claim?limit=50
```

Called by scheduler nodes to atomically claim `REPAIR` cases for processing. Uses `FOR UPDATE SKIP LOCKED` — multiple nodes calling this simultaneously will each receive a **disjoint** batch.

**Headers**

| Header | Required | Description |
|---|---|---|
| `X-Scheduler-Node-Id` | Recommended | Identifies the calling node; recorded in `case_replay_history.triggered_by` |

**Response — 200 OK**

```json
{
  "success": true,
  "message": "Claimed 3 cases for processing",
  "data": [
    { "caseId": 4, "status": "IN_PROGRESS", "retryCount": 1, ... },
    { "caseId": 7, "status": "IN_PROGRESS", "retryCount": 2, ... }
  ]
}
```

---

### Get Case

```
GET /cases/{caseId}
```

**Response — 200 OK** — returns the full case including all repair reasons.

---

### List Cases by Customer

```
GET /cases?customerId=CUST-001&status=REPAIR
```

`status` is optional. Omit to return all cases for the customer.

---

### Error Responses

All errors follow the same envelope:

```json
{
  "success":   false,
  "message":   "Case not found with id: 99",
  "timestamp": "2024-06-01T10:00:00Z"
}
```

| HTTP Status | Scenario |
|---|---|
| `400 Bad Request` | Missing required fields, invalid enum value, `failureReason` absent on REPAIR |
| `403 Forbidden` | `customerId` in request does not match the stored case |
| `404 Not Found` | `caseId` does not exist |
| `409 Conflict` | Invalid status transition, or optimistic lock lost to a concurrent update |
| `500 Internal Server Error` | Unexpected error — check logs with the `correlationId` from the response header |

---

## Idempotency & Concurrency

### Creation idempotency

Supply `X-Idempotency-Key` on `POST /cases`. The key is stored in the `idempotency_key` column. A second call with the same key returns the original case rather than inserting a new row. Without a key the service auto-generates one internally, so each call creates a new case.

### Status update idempotency

Two guards run on every `PATCH /cases/{caseId}/status`:

1. **Same status check** — if the case is already in the requested status, the call returns `200` with no DB write.
2. **Stale retry count** — if `retryCount` in the request is lower than what is already recorded in the DB, the request is a late/duplicate delivery and is silently ignored.

### Scheduler concurrency (multi-cluster safety)

```
Node A                         Node B
  │                              │
  ├─ SELECT ... SKIP LOCKED ─►  rows 1,2,3
  │                              ├─ SELECT ... SKIP LOCKED ─► rows 4,5,6
  │                              │     (rows 1,2,3 already locked — skipped)
  ├─ compareAndSetStatus(1, IN_PROGRESS, REPAIR, version=2)
  │    → 1 row updated ✓
  ├─ compareAndSetStatus(2, ...)   ✓
  ├─ compareAndSetStatus(3, ...)   ✓
```

`FOR UPDATE SKIP LOCKED` ensures nodes claim disjoint sets. `compareAndSetStatus` adds a second CAS guard for any narrow race within the same transaction window. The `@Version` column on `CaseEntity` then gives Hibernate optimistic locking as a third layer.

---

## Observability

### Logs

Every log line is a JSON object written to stdout. Example:

```json
{
  "timestamp":     "2024-06-01T10:05:00.123Z",
  "level":         "INFO",
  "logger":        "c.c.service.impl.CaseServiceImpl",
  "message":       "Case status updated to REPAIR",
  "app":           "case-management",
  "env":           "staging",
  "correlationId": "b3c4d5e6-f7a8-...",
  "caseId":        "42",
  "customerId":    "CUST-001",
  "httpMethod":    "PATCH",
  "requestUri":    "/api/v1/cases/42/status",
  "traceId":       "4bf92f3577b34da6a3ce929d0e0e4736",
  "spanId":        "00f067aa0ba902b7",
  "serviceMethod": "CaseServiceImpl.updateCaseStatus",
  "serviceElapsedMs": "14"
}
```

Key MDC fields always present:

| Field | Source | Description |
|---|---|---|
| `correlationId` | `X-Correlation-ID` header or auto-generated | Echoed back in response header; use to find all logs for one request |
| `caseId` | URI path | Populated when `/cases/{caseId}/` is in the path |
| `customerId` | `X-Customer-ID` header | Optional; set by caller |
| `traceId` / `spanId` | Micrometer Tracing | Auto-injected; links logs to Jaeger/Tempo trace |
| `serviceMethod` | `LoggingAspect` | Which service method handled the request |
| `serviceElapsedMs` | `LoggingAspect` | Wall-clock time inside the service method |
| `httpStatus` | `CorrelationFilter` | Final HTTP status code |
| `elapsedMs` | `CorrelationFilter` | Total request duration |

### Metrics

Prometheus endpoint: `GET /api/actuator/prometheus`

| Metric | Type | Tags | Description |
|---|---|---|---|
| `case_created_total` | Counter | — | New cases created |
| `case_status_update_total` | Counter | `status=SUCCESS\|REPAIR\|REJECTED` | Status transitions |
| `case_scheduler_claimed_total` | Counter | — | Cases claimed for replay |
| `case_scheduler_skipped_total` | Counter | — | Cases skipped due to race condition |
| `case_idempotent_hit_total` | Counter | — | Duplicate creation attempts caught |
| `case_service_duration_seconds` | Timer | `operation=create\|updateStatus\|claim` | p50/p95/p99 latency per operation |
| `hikaricp_connections_active` | Gauge | `pool=CaseManagementPool` | Live DB connections |
| `jvm_threads_live_threads` | Gauge | — | Virtual thread count under load |

### Distributed Tracing

Configure the OTLP endpoint to point at Jaeger, Grafana Tempo, or any OpenTelemetry collector:

```bash
OTEL_EXPORTER_OTLP_ENDPOINT=http://your-collector:4318/v1/traces
```

The `traceId` in every log line matches the trace in the UI — click from a log line straight to the full request trace.

### Health Check

```
GET /api/actuator/health
```

```json
{
  "status": "UP",
  "components": {
    "db": { "status": "UP", "details": { "database": "PostgreSQL" } },
    "diskSpace": { "status": "UP" },
    "ping": { "status": "UP" }
  }
}
```

---

## Project Structure

```
src/main/java/com/casemanagement/
│
├── CaseManagementApplication.java       Entry point
│
├── filter/
│   └── CorrelationFilter.java           MDC setup per request (correlationId, caseId, etc.)
│
├── aspect/
│   └── LoggingAspect.java               AOP: entry/exit/latency/error logging for all services
│
├── config/
│   ├── JacksonConfig.java               OffsetDateTime → ISO-8601 serialisation
│   └── ObservabilityConfig.java         Micrometer counters and timers
│
├── controller/
│   └── CaseController.java              REST endpoints
│
├── service/
│   ├── CaseService.java                 Interface (contract)
│   └── impl/
│       └── CaseServiceImpl.java         Business logic + metrics recording
│
├── repository/
│   ├── CaseRepository.java              JPA + native SKIP LOCKED + compareAndSet queries
│   ├── CaseRepairReasonRepository.java
│   └── CaseReplayHistoryRepository.java
│
├── entity/
│   ├── CaseEntity.java                  @Version optimistic lock, @PrePersist/@PreUpdate
│   ├── CaseRepairReason.java            Many per case; append-only
│   ├── CaseStatusHistory.java           Read-only from app; written by DB trigger
│   └── CaseReplayHistory.java           One row per scheduler attempt
│
├── dto/
│   ├── request/
│   │   ├── CreateCaseRequest.java       Java record with @NotBlank validation
│   │   └── UpdateCaseStatusRequest.java
│   └── response/
│       ├── CaseResponse.java
│       └── ApiResponse.java             Generic success/error envelope
│
├── enums/
│   ├── CaseStatus.java                  Includes isValidTransition() guard
│   └── ReplayOutcome.java
│
└── exception/
    ├── CaseNotFoundException.java
    ├── DuplicateCaseException.java
    ├── InvalidStatusTransitionException.java
    └── GlobalExceptionHandler.java      Maps exceptions → HTTP status codes

src/main/resources/
├── application.yml                      All config including virtual threads switch
├── logback-spring.xml                   Structured JSON logging, async appender
└── schema.sql                           DDL: tables, indexes, triggers
```

---

## Design Decisions

**Why Spring MVC + Virtual Threads instead of WebFlux?**
WebFlux is compelling for streaming or API gateway use cases, but here it would have forced a switch from JPA to R2DBC (losing Hibernate, cascade saves, and entity lifecycle), made `FOR UPDATE SKIP LOCKED` significantly more complex inside reactive transaction chains, and imposed a steep learning curve for no meaningful throughput gain. Virtual threads give equivalent concurrency with a single configuration property and no code changes.

**Why optimistic locking *and* `FOR UPDATE SKIP LOCKED`?**
They guard different races. `SKIP LOCKED` prevents two scheduler nodes from claiming the same case at query time. `@Version` / `compareAndSetStatus` prevents a race in the narrow window between the lock being acquired and the row being updated within the same transaction. Both are needed for a fully safe multi-cluster deploy.

**Why multiple repair reasons per case instead of a single field?**
A case goes through several repair-retry cycles over its life. Each cycle may fail for a different reason. Storing them all as rows in `case_repair_reasons` preserves the full history for debugging and reporting without overwriting previous failure information.

**Why DB triggers for `case_status_history`?**
Application-level inserts can be accidentally omitted — a future developer adds a status update path and forgets the audit insert. A `AFTER UPDATE` trigger fires unconditionally for every status change regardless of which code path caused it, making the audit trail tamper-proof.

**Why `idempotency_key` stored in the DB rather than Redis?**
This keeps the stack simple (one fewer dependency) and makes the idempotency check transactional — the uniqueness constraint and the case insert happen in a single atomic operation, so there is no window for a duplicate to slip through under concurrent requests.
