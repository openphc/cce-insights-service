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

### Events page source filter; events paired on id and source

Needs the cce-data-pipeline change that adds `source` to `mv_daily_event_kpis` (re-apply
schema/07). Deploy the pipeline first.

- `/events/summary` with `source`: `totalEvents`, `processingStatusBreakdown` and
  `pipelineLossCount` now count that source only. They counted every source before; only the
  breakdowns did. Without `source` the numbers are as before (the query does not read the new
  column, so it also runs on the old schema; with `source` it needs the new one).
- Sources reuse CloudEvents ids. The "matched by a protocol" cohort (Dashboard tracked patients,
  Compliance page and drill-downs, Deviations cohort, step analytics) and the per-patient
  referral list now pair an inbound event with its matcher row on (`cloudevents_id`, `source`),
  like the pipeline's views. On the id alone, another source's matched event with the same id
  put a patient in the cohort, or counted as their referral.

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
- Deviation occurrence date (Deviations page, compliance deviation cards, facility ranking) reads the
  breached threshold from `step_sla_state_transitions`, matching the pipeline's `mv_daily_deviation_kpis`.

### Deviations by Facility and Type (RI-34)

- **New endpoint `GET /v1/insights/deviations/by-facility`** — backs the Deviations page's
  "Deviations by Facility and Type" chart. Facilities ranked by deviation count, broken down into
  overdue/missed/order-violation, cursor-paginated, scoped by `facilityId`/`district`/
  `protocolDefinitionId`/date range, and re-rankable by a single type via `deviationType`
  (defaults to ranking by total).
- `DeviationRepository.findDeviationsByFacilityAndType` follows the same raw-`deviations`-table
  attribution as the existing `countDeviationsByFacility` (via `mv_patient_facility_latest`),
  **not** `mv_daily_deviation_kpis` — summing that daily snapshot table across a date range
  double-counts deviations that stay `OVERDUE` across multiple days (same pitfall already
  documented for `countByTypeFiltered`).
- Sort column is whitelisted server-side (`SORT_COLUMNS` in `DeviationRepositoryImpl`) — the
  `deviationType` query param is never interpolated directly into `ORDER BY`.

### Global Facility Filter Parity + Ingestion District Support (RI-56)

- **District filtering added to the Ingestion Analytics pipeline** — previously the only page
  with no district support at all. `district` param added to `InboundEventRepository`/`Impl`
  (`countByStatus`, `countByRejectionReason`, `countBySourceAndStatus`,
  `findPipelineLossBySource`, `countPipelineLoss`, `countAcceptedByReceivedAt`), threaded through
  `IngestionAnalyticsService.getIngestionFunnel/getRejectionAnalytics/getSourceDataQuality/getPipelineLoss/getLastIngestedEvent`,
  and exposed on `IngestionAnalyticsController` (`/funnel`, `/rejections`, `/source-quality`,
  `/pipeline-loss`, `/last-event`). Uses the same `districtScope(facilityColumn, district)`
  helper already used across the rest of the codebase.
- **Bug fix — `@Cacheable` keys missing `district`/`interval`:** the four cached Ingestion
  service methods had their `district` (and `getIngestionFunnel`'s `interval`) parameter added
  to the method signature, but the `@Cacheable` SpEL key expressions weren't updated to include
  it — so Spring's cache returned the same result regardless of which district/interval was
  requested. Fixed all 4 key expressions.
- **Bug fix — `findLastReceivedAt` returning epoch instead of `null` for empty scopes:**
  ClickHouse's `max()` over zero matching rows returns the column type's zero-value
  (`1970-01-01T00:00:00Z`), not SQL `NULL`, since `received_at` is a non-nullable `DateTime64`.
  A district/facility combination with genuinely no events showed "Jan 1, 1970" instead of "—".
  Fixed by selecting `count()` alongside `max()` and returning `null` explicitly when the count
  is zero.
- **Bug fix — `FacilityActivityController.getActivitySummary` branch-order bug:** `district` was
  checked before `facilityId`, so a combined `facilityId=X&district=Y` request silently dropped
  the facility filter and returned district-only totals. Reordered so `facilityId` (the more
  specific filter) is checked first, and added explicit handling for a self-contradictory
  combination (facility doesn't belong to the given district) — returns an all-zero summary
  rather than either filter silently winning. New regression coverage:
  `FacilityActivityControllerIT`.

### Facility Active/Inactive Derivation (RI-62)

- **Active/Inactive facility status is accepted-only again** — reverted the requirement that
  an inbound event also be protocol-matched (`compliance_event_logs.processing_status='MATCHED'`)
  to count as "active". A facility is now active if it has ≥1 `ACCEPTED` inbound event in the
  period, same definition as eBuzima Adoption's actual-visits count. This fixes a case where a
  facility with real recorded activity showed "Inactive" purely because the compliance-matching
  pipeline hadn't (or couldn't) match those events to a protocol step — connectivity/activity and
  protocol-tracking are different concepts and shouldn't share one flag. Affects
  `GET /v1/insights/facilities/activity-summary` and `/activity-detail`
  (`DailyKpiRepositoryImpl.getFacilityActivitySummary`, `getFacilityActivitySummaryByDateRange`,
  `getFacilityActivityDetail`); cascades to the Dashboard "Total Facilities" tile and the Facility
  Ranking Status column. See `docs/data-dictionary.md` §3.13a for the updated formula and the
  full history of this derivation.
- **Facility Ranking table gets an "Events" column** — surfaces `FacilityRankingDto.totalEvents`
  (already computed, accepted-only, previously fetched but not rendered on this table).

### Referrals KPI (new)

- **`GET /v1/insights/dashboard/referrals`** — new dashboard endpoint returning
  `ReferralsKpiDto` (`totalReferralsReceived` + `byFacility[]` of
  `{ facilityId, facilityName, count }`). Counts **ACCEPTED** inbound events (scoped by
  clinical `event_time`) that completed a *Referral Initiated* step, backed by the new
  `mv_daily_referral_kpis` materialized view (event_time day × facility; `referral_count`).
  Accepts `facilityId`, `startDate`, `endDate` (`OffsetDateTime`).

### Metric Time Semantics

- Documented the two-clock rule now applied consistently across pages: **functional**
  (clinical/business) KPIs — adoption, compliance, deviations, event volume, referrals,
  patient cohorts — are measured on clinical `event_time`, so ingestion lag never shifts
  the numbers; **technical/operational** metrics (the Ingestion page) are measured on
  processing `received_at`. Every page is clinical EXCEPT Ingestion. Compliance/Patients
  cohorts date-filter on `enrolled_at`, which the compliance-service now sets to clinical
  time (pre-existing rows remain processing-time until re-snapshot/replay).

### Materialized View Inventory

- **Added** `mv_daily_referral_kpis` (schema/07, event_time-keyed) backing the Referrals KPI.
- **Removed** `mv_daily_facility_kpis` and `mv_daily_facility_activity_summary`. The
  Facilities ranking is now computed live from the enrolled-patient cohort joined to
  `inbound_event_logs`, and the active-facility tiles read `mv_event_volume_hourly`
  (event_time-keyed). The daily-summary MVs read by this service are now
  `mv_daily_compliance_kpis`, `mv_daily_event_kpis`, `mv_daily_deviation_kpis`,
  `mv_daily_adoption_kpis`, and `mv_daily_referral_kpis`.

### Soft-Delete Phantom Row Fix

- **`_is_deleted = 0` filter** added to all 14 query methods in `ProtocolInstanceRepositoryImpl`. ClickHouse `ReplacingMergeTree(_version, _is_deleted)` tables receive Debezium CDC tombstone rows (`_is_deleted=1`) when a patient enrollment is deleted in Postgres. Without explicit filtering, these phantom rows appear in compliance counts, patient lists, and enrollment trends until background merges run. The fix is a `notDeleted()` helper that appends `_is_deleted = 0` as the first WHERE condition on every query against `protocol_instances`, independently of whether the `FINAL` clause is enabled.

### Patient Compliance — Date Filter Mode

- **`dateFilterMode` query parameter** added to `GET /v1/insights/protocols/{protocolDefinitionId}/patients`. Accepts `enrollment` (default) or `activity`.
  - `enrollment` (unchanged behaviour) — cohort = patients whose `enrolled_at` falls within `[startDate, endDate]`.
  - `activity` — cohort = patients with at least one step instance whose `updated_at` falls within `[startDate, endDate]`, regardless of enrollment date. Powered by a new `findByProtocolDefinitionIdWithActivityBetween` repository method that uses an IN subquery on `step_instances.updated_at`.
- **Cache key** for `getProtocolPatients` updated to include `dateFilterMode` so toggling modes invalidates the cached page.
- **UI toggle** — Patient Compliance page (`PatientList.tsx`) shows radio buttons "Enrollment Date" / "Activity Date". The subtitle under the page header updates dynamically to describe which cohort is being shown.

### Protocol Journey Sub-Step Visibility Fix

- **Bug fixed:** on Patient Detail, a root step that was `NOT_STARTED` and filtered out could still have its sub-steps rendered. For example, "Lab Order" (root, `NOT_STARTED`, not yet triggered) was hidden but "Laboratory Results" (its sub-step) still appeared.
- **Root cause:** the inline `.filter()` only checked the sub-step's own status, not whether its parent root step was visible.
- **Fix:** `PatientDetail.tsx` Protocol Journey section now uses a two-pass algorithm — first pass pre-computes a `visibleRootIdx` set for all root steps; second pass filters each step using parent visibility inheritance so sub-steps of hidden roots are also hidden.

### jOOQ Regeneration

- Regenerated jOOQ sources from live ClickHouse schema (`./gradlew generateJooq`). Four columns removed from generated history tables (`ProtocolInstanceHistory`, `StepInstanceHistory`) matching schema changes made upstream — these columns are genuinely absent from the ClickHouse schema and no application code referenced them.

### Metric Definitions — Fundamental Fixes

A workspace-wide audit found 14 places where two screens computed the "same" KPI from
different sources, where a global filter was silently dropped, or where snapshot rows
were summed across days. The following changes align everything to a single set of
definitions; see `docs/data-dictionary.md` for the canonical formulas.

- **Active / Inactive Facilities** — counted from `inbound_event_logs` (status =
  `ACCEPTED`) intersected with the facility reference list, matching the requirement
  that *any successful HIE submission qualifies*. Previously sourced from
  `mv_daily_facility_kpis.event_count`, which excluded accepted-but-unmatched events.
- **Facility Ranking `totalEvents`** — now sourced from `inbound_event_logs` for the
  same reason; the "Events (period)" column aligns with the Events → By Facility table
  and the Active Facilities tile.
- **Deviation header KPIs** — counted from the `deviations` base table by
  `detected_at`, not by summing `mv_daily_deviation_kpis` snapshot rows (which
  inflated totals by counting still-open deviations every day they appeared).
- **e-Buzima Adoption period columns** — `actualVisitsPerDay` and `reportingGapPerDay`
  are now daily averages over the calendar range (matching the column labels), not
  period totals.
- **Dashboard vs Compliance Overview Tracked Patients** — both surfaces now count
  *distinct patients enrolled in the selected period* (Compliance Overview previously
  reported active-as-of-snapshot, which made the two pages disagree).

### Filter Wiring (previously silently dropped)

- **Global facility filter** — `facilityId` is now applied through
  `/dashboard/compliance-summary`, `/facilities/ranking`,
  `/protocols/{id}/patients`, `/deviations/kpis`, deviation `intelligence-summary`
  recent-activity windows, `/events/summary`, `/events/by-resource-type`,
  `/events/by-facility`, `/facilities/activity-summary` (single-facility tile),
  `/facilities/adoption`, `/protocols/{id}/outcome-distribution`,
  `/protocols/{id}/enrollment-trends`, and `/patients/repeat-deviations`.
- **Date range filter** — `/facilities/{facilityId}/compliance-summary`,
  `/protocols/{id}/step-analytics`, `/protocols/{id}/completion-funnel`,
  `/patients/{id}/compliance-timeline`, and `/patients/at-risk-hotspots` now respect
  `startDate` / `endDate` instead of always returning all-time numbers. Step
  analytics, completion funnel, and practitioner step-completion narrow to
  enrollments enrolled in the selected period; patient timeline filters timeline
  events by `timestamp` within the range (Protocol Journey remains a full step list
  by design).
- **Protocol filter** — `/intelligence/summary`, `/practitioners/ranking`,
  `/patients/at-risk-hotspots`, and `/patients/repeat-deviations` now accept
  `protocolDefinitionId`; protocol-analytics endpoints
  (`completion-funnel`, `outcome-distribution`) narrow to enrollments in the
  selected period.
- **Cache keys** — `dev-action`, `dev-resolution`, `step-analytics`, `funnel`,
  `outcome`, `practitioner-rankings`, `compliance-all`, `compliance-{protocol}`,
  `facility-{id}`, `dev-trends`, `enrollment`, `risk-hotspots`, `repeat-deviations`,
  and `facility-activity-single` cache keys all include date range / facility /
  protocol where applicable so changing filters no longer returns stale results.
- **Event Volume header KPIs** — Total Events, Matched Rate, Zero Match Rate, and
  Duplicates now come from `/events/summary` (date-range aware) instead of the
  cumulative `/events/kpis` MV. Pipeline Loss intentionally remains cumulative as a
  pipeline-health indicator and is labelled accordingly in the UI.

### Naming

- `PatientList` description, Practitioner Analytics tiles, and ranking column relabeled
  to **"Step Completion"** to make explicit that the metric differs from the
  deviation-based patient compliance shown on the Dashboard.
- `e-Buzima Adoption` columns renamed to **Expected Visits / Day**, **Actual Visits /
  Day**, **Reporting Gap / Day**, **Adoption Rate** (column order also swapped).

### UI changes

- **Patient Detail → Deviations** card: removed the `skipDateFilter` bypass so it now
  follows the global date range like every other surface.
- **Event Volume → By Facility** table: facility ids replaced with names (resolved
  via `/lookups/facilities`); facilities with zero events are still listed (sorted by
  Total Events desc); pagination switched to the standard "1-N of M" range control.

### API Field Renames (breaking)

- `AdoptionKpi.expectedPatientsPerDay` → `expectedVisitsPerDay`
- `AdoptionKpi.actualPatients` → `actualVisitsPerDay`
- `AdoptionKpi.reportingGap` → `reportingGapPerDay`
- `FacilityReference.expectedPatientsPerDay` → `expectedVisitsPerDay`

UI and service must be deployed together.

### Removed

- **`GET /v1/insights/events/source-comparison`** — Removed source comparison endpoint, `SourceComparisonDto`, overlap/unique repository queries, and related integration tests.
- **`GET /v1/insights/events/by-practitioner`**, **`GET /v1/insights/events/by-source`**, **`GET /v1/insights/events/processing-quality`** — Removed practitioner/source/processing-quality event endpoints, services, DTOs, repository queries, and tests.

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
- **14 controllers** (up from 11) with **36 GET endpoints**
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

- **33 REST endpoints** across 14 controllers
- **9 database tables** queried (read-only) from the shared `cce_collector` PostgreSQL database
- **Zero write operations** — fully read-only JPA entities with `@Immutable` annotations
- **Caffeine caching** — 3-tier in-memory cache (lookups/analytics/metrics) with configurable TTLs
- **Docker-ready** — multi-stage Dockerfile, docker-compose.yml
- **Comprehensive observability** — Prometheus metrics, structured JSON logging, custom health indicators
- **Integration tested** — Testcontainers-based tests covering all endpoint groups

---

### API Endpoints (33 total)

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

#### Event Volume & Activity Metrics (5 endpoints) — S7
| # | Endpoint |
|---|----------|
| 14 | `GET /v1/insights/events/kpis` |
| 15 | `GET /v1/insights/events/summary` |
| 16 | `GET /v1/insights/events/trends` |
| 17 | `GET /v1/insights/events/by-resource-type` |
| 18 | `GET /v1/insights/events/by-facility` |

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
