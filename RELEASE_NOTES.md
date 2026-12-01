# Release Notes

## Unreleased

### Spring Boot 4 upgrade

The service now runs on Spring Boot 4.2.0. The REST API keeps the same endpoints, field names
and values. Only the order of the fields in the JSON changes (see Jackson 3 below).

- Spring Boot 4.2.0 (Spring Framework 7.1). Gradle 9.9.3. JUnit 6.
- Jackson 3, with Jackson 3's own defaults. What you can see:
  - The fields of each JSON object now come in A-Z order, not in the order of the Java class.
    Example: a deviation was `{"deviationId":…,"patientId":…,"protocolInstanceId":…}` and is now
    `{"actionId":…,"detectedAt":…,"deviationId":…}`.
  - Dates look the same as before (for example `2026-07-01T10:20:30.123Z`).
  - Keys of a map keep their order. Examples: `statusBreakdown`, the `/v1/insights/lookups/*`
    lists, and the patient `protocol-tracking`, `events` and `deviations` responses.
  - Reading JSON is stricter: a `null` for a number or true/false field is rejected, and extra
    content after the JSON is rejected. The API takes no JSON request bodies, so callers see no
    change. For JSON the service reads from ClickHouse (protocol definitions, event data,
    deviation metadata), a stored value with extra content after the JSON is now treated as
    unreadable, like any other broken JSON.
- JSON logs (docker profile) now come from Spring Boot's own structured logging (format
  `logstash`). The Logstash Logback Encoder library is removed.
  - Each log line keeps the same fields, with the same names: `@timestamp`, `@version`,
    `message`, `logger_name`, `thread_name`, `level`, `level_value`, `stack_trace`, the MDC keys
    and `service`.
  - Only the order of the fields changes.
- The `jakarta.persistence-api` library is removed. The service uses jOOQ, not JPA. It used the
  library only for one exception class.
  - A record that does not exist now throws the service's own `NotFoundException`.
  - The answer does not change: HTTP 404 with
    `{"error":{"code":"NOT_FOUND","message":"Protocol definition not found: …"}}`.
- jOOQ 3.21 at run time (Spring Boot 4.2 needs 3.20 or newer); jOOQ Gradle plugin 10.2.1. The code
  generator stays on jOOQ 3.19, because 3.21 finds no tables in ClickHouse with this setup. The
  generated code in `src/generated/jooq` is unchanged and runs on 3.21.
- Renamed starters: `spring-boot-starter-web` is now `spring-boot-starter-webmvc`. The
  `@WebMvcTest` tests use the new `spring-boot-starter-webmvc-test`.

### Global date filter uses clinical time (all pages except Ingestion)

`startDate` / `endDate` now select data by when it clinically happened, not when the system
received or flagged it. Ingestion endpoints (`/ingestion/*`) stay on `received_at`.

- **Events** (dashboard overview, event volume, source comparison, processing quality,
  practitioner ranking): `inbound_event_logs.event_time` (was `received_at` / matcher
  `received_at`); trend buckets follow. `/events/by-source` no longer shares the ingestion query.
- **Deviations** (list, trends, by-action, resolution rate, intelligence summary, repeat
  deviations, facility ranking, patient deviations): clinical `occurred_at` — the SLA threshold
  breached (OVERDUE → due, MISSED → missed, ORDER_VIOLATION → completion), else `due_date`, else
  `detected_at`; same derivation as `mv_daily_deviation_kpis`. Was `detected_at`. Resolution
  `avgDaysToResolve` is measured from `occurred_at`. The deviation list (`/deviations`) and patient
  deviations gain `occurredAt` beside `detectedAt`. The
  last-24h / 7d / 30d counters (and the dashboard `newDeviations24h`) count `occurred_at`, relative
  to now.
- **Enrolment cohort** (`enrolled_at`, as CCE-147): now also completion funnel, outcome
  distribution, at-risk hotspots, facility compliance summary, dashboard compliance summary and
  the protocol patient list (`/protocols/{id}/patients`, now accepting `startDate` / `endDate`),
  which previously ignored the range. Facility-ranking referral counts use the step's clinical
  `completed_at`.
- `/dashboard/compliance-summary` accepts `startDate` / `endDate`.
- Cache keys of every date-filtered endpoint include the range (several returned the first
  cached range for any range).
- Intelligence deliveries stay on `created_at` (no clinical clock on that table).

### Step groups (CCE-135)

Reads step groups, which Matcher V8 adds. A step group is a set of steps that belong together, such
as one visit. Needs the cce-data-pipeline change that captures `step_group_instance`.

- **Patient Protocol Journey** (`/patients/{id}/compliance-timeline`): a group's `journey[]` row now
  has `group: true` and `groupInstances[]`. Each instance has its cycle, when it opened, its status
  and how many of its steps are done. Before, a group showed as a step that never started.
- Timeline step events gain `groupActionId` and `cycleIndex`.
- A step's `journey[]` row gains `instances[]`: its step instances one by one, each with the group
  instance it is in. A client can then show one cycle of a group at a time, such as one visit.
- **Which visit:** a step instance's `groupPath` names the group instances it is in, such as
  "Outpatient Visit #2". It is on the steps and deviations of
  `/patients/{id}/protocol-tracking/{protocolInstanceId}`, on `/patients/{id}/deviations` and on
  `/deviations`.
- **Step analytics** (`/protocols/{id}/step-analytics`): each step gains `stepInstanceCount` and
  `completedStepInstanceCount`, which count visits where the other counts are patients. New
  `groups[]`: per step group, its patients, its instances and how many are completed.
- **Action order** (`/protocols/{id}/action-order`): new `group` flag.
- **Patient deviations** (`/patients/{id}/deviations`): a step inside a group, or inside any nested
  action, now gets its title. Before, only top-level actions did.
- **Deviations:** every deviation read is per step. A group's own deviations, once the Matcher
  writes them, are left out, as in the pipeline's step-level views.
- jOOQ classes regenerated from the pipeline's step-group schema.

### CCE 2.0.0 ClickHouse schema (breaking API changes)

Reads the 2.0.0 `cce_analytics` schema (Protocol / Matcher / Step SLA services replace the 1.x
Compliance Service). ClickHouse is rebuilt from PostgreSQL for 2.0.0 — no 1.x data compatibility.

- **Schema:** `compliance_event_logs` → `matcher_event_logs`; `step_instances.state` /
  `completion_status` → `step_status` (NOT_STARTED | COMPLETED) + `sla_status` ('' | OVERDUE |
  MISSED | MET); `completed_by_event_id` → `matched_event_id`; `overdue_date` / `missed_date` →
  `step_sla_state_transitions.process_by`; `protocol_instances.protocol_canonical` and
  `deviations.protocol_instance_id` dropped (rebuilt by joining `protocol_definitions` /
  `step_instances`); `mv_daily_compliance_kpis` step columns replaced. jOOQ classes regenerated.
- **`stepMetrics`** (`/protocols[/{id}]/compliance-summary`): removed `onTime`, `early`, `late`,
  `due`, `pending`; added `notStarted`, `slaMet`, `slaUnjudged`, `completedOnTime`, `completedLate`.
  `completed` no longer includes SKIPPED; `overdue` / `missed` are SLA verdicts that now include
  steps completed after the threshold.
- **Step analytics** (`/protocols/{id}/step-analytics`): `timelinessDistribution` is
  `{completedOnTime, completedLate}` (was `{early, onTime, late}`); removed `skippedCount`,
  `pendingCount`; added `notStartedCount`, `slaUnjudgedCount`; `overdueCount` / `missedCount` are SLA
  verdicts.
- **Patient compliance timeline:** journey rows and timeline events gain `stepStatus` + `slaStatus`
  and lose `completionStatus`; `status` / `state` values are now COMPLETED | OVERDUE | MISSED |
  NOT_STARTED (no PENDING / DUE / SKIPPED), and event `type` follows (`step_not_started`).
- **Protocol-tracking detail:** steps carry `stepStatus` + `slaStatus` instead of `state` +
  `completionStatus`; `overdueDate` / `missedDate` are the scheduled SLA thresholds.
- **Exports:** `overdue_steps` / `missed_steps` count SLA verdicts (include late completions).

## v1.1.0 — Demo Intelligence Release

**Release Date:** June 2025  
**Branch:** `demo-intelligence`  

---

### Overview

Major feature release adding intelligence analytics, protocol action introspection, dashboard endpoints, and practitioner ranking. Also includes significant data corrections for demo environment and expanded filtering across all analytics endpoints.

---

### New Features

- **Protocol Title & Related Artifacts** — `GET /patients/{id}/protocol-tracking` now returns `protocolTitle` (human-readable name) and `relatedArtifact` array (documentation URLs, thumbnail images) extracted from the protocol definition JSONB
- **Step Analytics Facility Filter** — `GET /protocols/{id}/step-analytics` now correctly filters by `facilityId`, using protocol-instance-level facility association so steps without individual facility-tagged events are still included
- **Dashboard Controller** — 2 new endpoints (`/dashboard/overview`, `/dashboard/compliance-summary`) providing aggregated KPI data
- **Practitioner Ranking Controller** — New endpoint for ranking practitioners by compliance rate, deviation count, or event volume
- **Protocol Action Order** — `GET /protocols/{id}/action-order` returns ordered list of protocol actions with `type` and `title` fields, enabling the UI to show only `fire-event` type intelligence actions
- **Intelligence Summary** — Respects date range and facility filters for dynamic analytics
- **All Protocols Compliance Summary** — `GET /protocols/compliance-summary` returns compliance summary across all protocols in one call
- **Due Date in Patient Timeline** — `PatientTimelineDto` now includes `dueDate` field for step tracking
- **Compliance Categorization** — Facilities and practitioners are categorized by compliance rate bands

---

### Improvements

- **Date range filters** — All analytics endpoints now accept `startDate` and `endDate` query parameters
- **Facility filter** — Protocol compliance summary endpoints respect `facilityId` filter
- **Intelligence delivery entities** — Added `IntelligenceDelivery`, `ReceiverAdaptor`, `DestinationAdaptorMapping` entities (9 total, up from 6)
- **14 controllers** (up from 11) with **37 GET endpoints** (revised from 38 after deduplication)
- **ActionOrderEntryDto** — Now includes `type` (from `action.type.coding[0].code`) and `title` (from `action.title`) fields extracted from the protocol definition JSONB

---

### Demo Data Corrections

- **Protocol relatedArtifact** — RMNCH protocol definition now includes `relatedArtifact` array with WHO guideline documentation link and thumbnail image
- **Practitioner roles** — Nurse/CHW assigned to non-consultation steps, Doctor only for consultation and referral-ack steps
- **Source attribution** — `event_log.source` and `step_instance.completed_by_source` set to `openMRS` for consultation events
- **Step renames** — "ANC Visit # Referral" → "ANC Visit # Referral Initiated", "ANC Visit # Referral Ack" → "ANC Visit # Referral Closure"
- **Fix scripts** — `04-fix-demo-data.sql` provides migration script for applying corrections to live databases

---

### Bug Fixes

- **Fixed:** Step analytics (Service Workflow Compliance) showed inflated percentages (e.g., 1000%) when facility filter was active — step counts were unfiltered while denominator was facility-filtered
- **Fixed:** `AT_RISK` compliance category removed — only `COMPLIANT`, `MODERATE`, `NON_COMPLIANT` remain
- **Fixed:** Intelligence summary counted only last 30 days — now counts all deviations
- **Fixed:** Facility filter ignored on protocol compliance summary endpoints
- **Fixed:** Compliance rate formula now uses step-based calculation

---

## v1.0.0 — Initial Release

**Release Date:** 2025  
**Sprint Target:** Release 1.0.0  

---

### Overview

First production release of the **CCE Insights Service** — a read-only analytics API providing compliance dashboards, deviation analytics, event volume metrics, ingestion monitoring, and patient risk analysis for the CCE platform.

---

### Highlights

- **37 REST endpoints** across 14 controllers
- **9 database tables** queried (read-only) from the shared `cce_collector` PostgreSQL database
- **Zero write operations** — fully read-only JPA entities with `@Immutable` annotations
- **Caffeine caching** — 3-tier in-memory cache (lookups/analytics/metrics) with configurable TTLs
- **Docker-ready** — multi-stage Dockerfile, docker-compose.yml
- **Comprehensive observability** — Prometheus metrics, structured JSON logging, custom health indicators
- **Integration tested** — Testcontainers-based tests covering all endpoint groups

---

### API Endpoints (38 total)

#### Compliance Summaries (3 endpoints) — S4
| # | Endpoint |
|---|----------|
| 1 | `GET /v1/insights/protocols/{id}/compliance-summary` |
| 2 | `GET /v1/insights/facilities/{id}/compliance-summary` |
| 3 | `GET /v1/insights/protocols/{id}/patients` |

#### Patient Compliance (5 endpoints) — S5
| # | Endpoint |
|---|----------|
| 4 | `GET /v1/insights/patients/{id}/compliance-timeline` |
| 5 | `GET /v1/insights/patients/{id}/protocol-tracking` |
| 6 | `GET /v1/insights/patients/{id}/protocol-tracking/{piId}` |
| 7 | `GET /v1/insights/patients/{id}/events` |
| 8 | `GET /v1/insights/patients/{id}/deviations` |

#### Deviations & Intelligence (5 endpoints) — S6, S9
| # | Endpoint |
|---|----------|
| 9 | `GET /v1/insights/deviations` |
| 10 | `GET /v1/insights/deviations/trends` |
| 11 | `GET /v1/insights/intelligence/summary` |
| 12 | `GET /v1/insights/deviations/by-action` |
| 13 | `GET /v1/insights/deviations/resolution-rate` |

#### Event Volume & Activity Metrics (7 endpoints) — S7
| # | Endpoint |
|---|----------|
| 14 | `GET /v1/insights/events/summary` |
| 15 | `GET /v1/insights/events/trends` |
| 16 | `GET /v1/insights/events/by-resource-type` |
| 17 | `GET /v1/insights/events/by-facility` |
| 18 | `GET /v1/insights/events/by-practitioner` |
| 19 | `GET /v1/insights/events/by-source` |
| 20 | `GET /v1/insights/events/source-comparison` |

#### Protocol Analytics (4 endpoints) — S8
| # | Endpoint |
|---|----------|
| 21 | `GET /v1/insights/protocols/{id}/step-analytics` |
| 22 | `GET /v1/insights/protocols/{id}/completion-funnel` |
| 23 | `GET /v1/insights/protocols/{id}/outcome-distribution` |
| 24 | `GET /v1/insights/protocols/{id}/enrollment-trends` |

#### Facility Analytics (1 endpoint) — S9
| # | Endpoint |
|---|----------|
| 25 | `GET /v1/insights/facilities/ranking` |

#### Event Processing Quality (1 endpoint) — S10
| # | Endpoint |
|---|----------|
| 26 | `GET /v1/insights/events/processing-quality` |

#### Patient Risk Analytics (2 endpoints) — S10
| # | Endpoint |
|---|----------|
| 27 | `GET /v1/insights/patients/at-risk-hotspots` |
| 28 | `GET /v1/insights/patients/repeat-deviations` |

#### Ingestion Analytics (4 endpoints) — S14
| # | Endpoint |
|---|----------|
| 29 | `GET /v1/insights/ingestion/funnel` |
| 30 | `GET /v1/insights/ingestion/rejections` |
| 31 | `GET /v1/insights/ingestion/source-quality` |
| 32 | `GET /v1/insights/ingestion/pipeline-loss` |

#### Export (1 endpoint) — S11
| # | Endpoint |
|---|----------|
| 33 | `GET /v1/insights/exports/compliance-report` |

#### Lookup Endpoints (5 endpoints) — S16
| # | Endpoint |
|---|----------|
| 34 | `GET /v1/insights/lookups/protocols` |
| 35 | `GET /v1/insights/lookups/facilities` |
| 36 | `GET /v1/insights/lookups/practitioners` |
| 37 | `GET /v1/insights/lookups/sources` |
| 38 | `GET /v1/insights/lookups/patients` |

---

### Architecture

| Component | Details |
|-----------|---------|
| **Framework** | Spring Boot 3.x, Java 21 |
| **Build** | Gradle 8.12 with JaCoCo |
| **Database** | ClickHouse (analytics backend, read-only via jOOQ 3.19) |
| **Entities** | 9: ProtocolDefinition, ProtocolInstance, StepInstance, Deviation, ComplianceEventLog, InboundEventLog, IntelligenceDelivery, ReceiverAdaptor, DestinationAdaptorMapping |
| **Repositories** | 9 (jOOQ DSL implementations extending AbstractClickHouseRepository) |
| **Services** | 12 + DateUtil utility |
| **Controllers** | 14 |
| **DTOs** | ~35 |
| **Configs** | 5 (CacheConfig, JooqConfig, MetricsConfig, ObservabilityConfig, DatabaseHealthIndicator) |
| **Integration Tests** | 10 IT classes with MockMvc / @WebMvcTest |

---

### Tables Queried

| Table | Owner | Purpose |
|-------|-------|---------|
| `protocol_definitions` | Compliance Service | Protocol metadata |
| `protocol_instances` | Compliance Service | Patient enrollments |
| `step_instances` | Compliance Service | Step states & timing |
| `deviations` | Compliance Service | Deviation records |
| `compliance_event_logs` | Compliance Service | Event history & volume |
| `inbound_event_logs` | Collector Service | Ingestion pipeline analytics & facility names |
| `intelligence_deliveries` | Intelligence Service | Intelligence delivery tracking |
| `receiver_adaptors` | Intelligence Service | Adaptor registry |
| `destination_adaptor_mappings` | Intelligence Service | Destination routing |
| `mv_patient_facility_latest` | Collector Service | Materialized view — patient→facility mapping |

---

### Bug Fixes in This Release

- **Fixed:** `FacilityRankingService.deviationCountMap` was never populated — compliance rate always returned 100%. Now queries deviation counts per facility.
- **Fixed:** `FacilityRankingService` compliance rate formula — changed from `1 - deviations/events` to step-based `(completedSteps + skippedSteps) / totalSteps`. Uses `findStepComplianceByFacility()` query.
- **Fixed:** `FacilityRankingService` rankBy switch-case — now matches UI values (`complianceRate`, `deviationCount`, `eventVolume`). Added `order` parameter (asc/desc) support.
- **Fixed:** `PatientRiskService.getAtRiskHotspots()` — was computing compliance categories globally instead of per-facility. Added `findFacilityPatientMapping()` query to scope patients per facility.
- **Fixed:** `ComplianceSummaryService.getFacilityComplianceSummary()` — was ignoring `facilityId` filter. Added `findPatientsByFacility()` query to restrict results to the requested facility.
- **Fixed:** `EventVolumeService.getTrends()` — source parameter was not being passed from controller to service. Wired the parameter through.
- **Fixed:** `EventVolumeService.getSummary()` — `processingStatusBreakdown` was always `null`. Now populates with `{matched: {count, percentage}, zeroMatch: {count, percentage}, duplicate: {count, percentage}}` using `countByProcessingStatus()` query.
- **Fixed:** Missing `logstash-logback-encoder` dependency — JSON logging (docker profile) would fail at runtime.
- **Fixed:** PostgreSQL nullable parameter CAST issue — native queries with nullable parameters now use `CAST(:param AS type)` across all 4 repository files.
- **Fixed:** `EventVolumeService.getSummary()` indexing bug — `countByFacility()` returns 3 columns but code indexed wrong column as count.
- **Fixed:** `java.time.Instant` casting — PostgreSQL returns `Instant` for `timestamptz` columns in native queries, not `Timestamp`. Added `DateUtil.toOffsetDateTime()` utility.
- **Fixed:** CSV export `HttpMessageNotWritableException` — `StreamingResponseBody` in `ResponseEntity` fails content negotiation. Rewritten to use `HttpServletResponse` directly.
- **Fixed:** `GlobalExceptionHandler` was silently swallowing exceptions — added `@Slf4j` and `log.error()` calls.

### Code Quality Improvements

- Extracted `DateUtil` utility — eliminated 4x duplicated `mapInterval()` and `extractDate()` methods across services.
- Added `DateUtil.toOffsetDateTime()` helper — handles `Instant`, `OffsetDateTime`, and `Timestamp` type conversion from native query results.
- Added `.dockerignore` for optimized Docker builds.
- Added `.env.example` for environment variable documentation.
- Implemented Caffeine caching with `@Cacheable` annotations on 25 service methods across 9 classes.

---

### Known Limitations

- **PatientController** accesses repositories directly — business logic should be delegated to services in a future refactor.
- **No pagination** on some list endpoints — cursor pagination to be added where missing.
- **Per-instance caching** — Caffeine caches are not shared across instances. Phase 2 will introduce Redis for distributed caching.

---

### Dependencies

| Dependency | Version |
|------------|---------|
| Spring Boot | 3.x |
| jOOQ | 3.19 |
| ClickHouse JDBC | 0.8.3 |
| Caffeine | (managed) |
| Micrometer Prometheus | (managed) |
| Logstash Logback Encoder | 7.4 |
| Lombok | (managed) |
| JUnit 5 | (managed) |
