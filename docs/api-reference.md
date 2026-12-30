# CCE Insights Service — API Reference

All endpoints are accessed through the **CCE Gateway Service** (not directly by external callers). The Gateway validates OAuth tokens and enforces the `dashboard:read` scope. The Insights Service receives pre-authenticated requests with `user_id`, `facility_id`, `roles` forwarded as HTTP headers.

> **Naming:** This service is referred to as "Analytics Service" in the CCE Solution Design v0.3. Implementation uses **Insights Service** (`cce-insights-service`).

> **CCE 2.0.0 step model.** The 1.x step `state` (PENDING/DUE/OVERDUE/MISSED/COMPLETED/SKIPPED)
> and `completionStatus` (EARLY/ON_TIME/LATE) are gone. A step now carries two statuses:
> `stepStatus` (`NOT_STARTED` | `COMPLETED`, Matcher Service) and `slaStatus` (`OVERDUE` | `MISSED` |
> `MET`, or null = not yet judged, Step SLA Service). `overdue` / `missed` counts are SLA verdicts and
> include steps completed after the threshold; "due" and "pending" are no longer distinguishable
> (both are "outstanding, not yet judged"); early and on-time both became `MET`. Affected responses:
> `stepMetrics` (§1.1, §1.4), step analytics (§3.1), the patient compliance timeline and
> protocol-tracking detail (§2.1, §2.3). See the data dictionary §2.2–2.3 for the full 1.x mapping.

---

## 1. Compliance Summaries

### 1.1 GET `/v1/insights/protocols/{protocolDefinitionId}/compliance-summary`

Aggregate compliance metrics for a specific protocol. With `startDate`/`endDate`, every figure — patients, compliant patients, step metrics, deviations and status breakdown — is counted on the patients **enrolled** within the range (`protocol_instances.enrolled_at`, the clinical time of the enrolling event). Without them, all enrolments are counted.

**Required Scope:** `dashboard:read`

**Path Parameters:**

| Parameter | Type | Description |
|-----------|------|-------------|
| `protocolDefinitionId` | UUID | Protocol definition ID |

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | — | Count patients enrolled on or after this time (`enrolled_at`) |
| `endDate` | ISO 8601 | — | Count patients enrolled on or before this time (`enrolled_at`) |

**Response: `200 OK`**

```json
{
  "data": {
    "protocolDefinitionId": "550e8400-e29b-41d4-a716-446655440000",
    "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
    "totalEnrollments": 248,
    "statusBreakdown": {
      "active": 180,
      "completed": 52,
      "withdrawn": 8,
      "expired": 8
    },
    "complianceRate": 0.72,
    "stepMetrics": {
      "totalSteps": 1240,
      "completed": 680,
      "notStarted": 560,
      "slaMet": 560,
      "overdue": 230,
      "missed": 110,
      "slaUnjudged": 340,
      "completedOnTime": 560,
      "completedLate": 120,
      "optionalRecorded": 410
    },
    "deviationCount": 270,
    "deviationBreakdown": {
      "overdue": 180,
      "missed": 90
    }
  }
}
```

**`stepMetrics` fields.** Every count but `optionalRecorded` is of **mandatory steps only**
(`required_behavior = 'must'`): only they have an SLA and are expected of every patient. An optional
step gets a step instance only when it is recorded, so it would always count as completed and never
judged. `totalEnrollments` still counts every enrolment.

| Field | Definition |
|-------|------------|
| `totalSteps` | Mandatory step instances in scope |
| `completed` | `step_status = COMPLETED` (1.x also counted SKIPPED) |
| `notStarted` | `step_status = NOT_STARTED` — `completed + notStarted = totalSteps` |
| `slaMet` | `sla_status = MET` |
| `overdue` | `sla_status = OVERDUE` — completed late, or still outstanding |
| `missed` | `sla_status = MISSED` — completed after write-off, or still outstanding |
| `slaUnjudged` | `sla_status` not set — no threshold reached yet. `slaMet + overdue + missed + slaUnjudged = totalSteps` |
| `completedOnTime` | `COMPLETED + MET` (replaces 1.x `onTime` + `early`) |
| `completedLate` | `COMPLETED + OVERDUE|MISSED` (replaces 1.x `late`) |
| `optionalRecorded` | Optional steps (`required_behavior` not `must`) recorded, outside the counts above |

Removed in 2.0.0: `onTime`, `early`, `late`, `due`, `pending`.

---

### 1.2 GET `/v1/insights/facilities/{facilityId}/compliance-summary`

Facility-level compliance metrics across all protocols.

**Required Scope:** `dashboard:read`

**Path Parameters:**

| Parameter | Type | Description |
|-----------|------|-------------|
| `facilityId` | String | Facility FOSA ID (e.g., `0002`) |

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `protocolDefinitionId` | UUID | — | Filter by specific protocol |
| `startDate` | ISO 8601 | — | Accepted, not applied: the facility summary is all-time |
| `endDate` | ISO 8601 | — | Accepted, not applied: the facility summary is all-time |

**Response: `200 OK`**

```json
{
  "data": {
    "facilityId": "0002",
    "totalPatients": 156,
    "totalEnrollments": 312,
    "overallComplianceRate": 0.68,
    "protocolBreakdown": [
      {
        "protocolDefinitionId": "550e8400-e29b-41d4-a716-446655440000",
        "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
        "enrollments": 89,
        "complianceRate": 0.74,
        "activeDeviations": 12
      },
      {
        "protocolDefinitionId": "660e8400-e29b-41d4-a716-446655440000",
        "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/child-immunization|1.0",
        "enrollments": 223,
        "complianceRate": 0.65,
        "activeDeviations": 34
      }
    ]
  }
}
```

---

### 1.3 GET `/v1/insights/protocols/{protocolDefinitionId}/patients`

List patients enrolled in a protocol, filterable by compliance status.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `status` | String | — | Filter: `on_track` or `non_compliant`. A filtered page holds `limit` matching patients while more match, and the cursor counts matching patients. |
| `facilityId` | String | — | Filter by facility |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `limit` | Integer | `50` | Page size (max 200) |
| `cursor` | String | — | Pagination cursor |

**Response: `200 OK`**

```json
{
  "data": [
    {
      "patientId": "260225-0002-5501",
      "protocolInstanceId": "660e8400-e29b-41d4-a716-446655440001",
      "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
      "enrolledAt": "2026-01-15T10:00:00Z",
      "status": "active",
      "complianceRate": 0.50,
      "complianceCategory": "non_compliant",
      "stepsCompleted": 3,
      "totalSteps": 6,
      "activeDeviations": 1,
      "facilityId": "0002"
    }
  ],
  "pagination": {
    "limit": 50,
    "nextCursor": "eyJpZCI6MTIzfQ==",
    "hasMore": true
  }
}
```

**Compliance Categories** (per protocol instance; the UI shows `on_track` as "Compliant"):
| Category | Definition |
|---|---|
| `non_compliant` | Has any deviation (overdue, missed or order violation), or a step still outstanding is `OVERDUE` or `MISSED` |
| `on_track` | Otherwise: no deviation and nothing outstanding is late |

This matches the dashboard's Compliant / Non-Compliant Care Journeys tiles, which count a patient with any deviation as non-compliant. A patient who completed a step out of order is therefore `non_compliant` even when every step is done or not yet due.

---

## 2. Patient Compliance

### 2.1 GET `/v1/insights/patients/{patientId}/compliance-timeline`

Full compliance timeline for a patient across all enrolled protocols. Combines event history and step status into a chronological view.

> **`{patientId}` may contain a slash** — ids are taken verbatim from the event subject, and some sources
> send a FHIR reference (e.g. `Group/856237`). Send it URL-encoded (`Group%2F856237`); the same applies to
> every `/patients/{patientId}/…` endpoint. The embedded Tomcat is configured to pass `%2F` through
> (`TomcatConfig`) rather than reject it with a 400.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `startDate` | ISO 8601 | — | Start of date range |
| `endDate` | ISO 8601 | — | End of date range |

**Response: `200 OK`**

```json
{
  "data": {
    "patientId": "260225-0002-5501",
    "protocols": [
      {
        "protocolInstanceId": "660e8400-e29b-41d4-a716-446655440001",
        "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
        "status": "active",
        "complianceRate": 0.50,
        "journey": [
          {
            "actionId": "anc-visit-1",
            "parentActionId": null,
            "stepName": "ANC Visit 1",
            "status": "COMPLETED",
            "completionCount": 1,
            "effectiveDateTime": "2026-01-20T09:00:00Z",
            "dueDate": "2026-01-20T00:00:00Z",
            "stepStatus": "COMPLETED",
            "slaStatus": "MET",
            "source": "ebuzima/kigali-south",
            "practitioner": "Dr. Uwase",
            "facilityId": "0002",
            "facilityName": "Kicukiro Health Center",
            "requiredBehavior": "must",
            "description": null,
            "depth": 0
          },
          {
            "actionId": "anc-visit-2",
            "parentActionId": "anc-visit-1",
            "stepName": "ANC Visit 2",
            "status": "OVERDUE",
            "completionCount": 0,
            "effectiveDateTime": null,
            "dueDate": "2026-02-15T00:00:00Z",
            "stepStatus": "NOT_STARTED",
            "slaStatus": "OVERDUE",
            "source": null,
            "practitioner": null,
            "facilityId": null,
            "facilityName": null,
            "requiredBehavior": "must",
            "description": null,
            "depth": 1
          }
        ],
        "timeline": [
          {
            "timestamp": "2026-01-15T10:00:00Z",
            "type": "enrollment",
            "description": "Enrolled in ANC High-Risk v2.1"
          },
          {
            "timestamp": "2026-01-20T09:30:00Z",
            "type": "step_completed",
            "actionId": "anc-visit-1",
            "state": "COMPLETED",
            "stepStatus": "COMPLETED",
            "slaStatus": "MET",
            "source": "ebuzima/kigali-south"
          },
          {
            "timestamp": "2026-02-20T00:00:00Z",
            "type": "step_overdue",
            "actionId": "anc-visit-2",
            "state": "OVERDUE",
            "stepStatus": "NOT_STARTED",
            "slaStatus": "OVERDUE",
            "daysOverdue": 5
          }
        ]
      }
    ]
  }
}
```

Timeline events and `journey[]` rows carry `stepStatus` and `slaStatus` (null = not yet judged) —
they replace 1.x `completionStatus`. `state` (timeline) and `status` (journey) are a single display
status: `COMPLETED`, else the outstanding step's `OVERDUE` / `MISSED`, else `NOT_STARTED` (1.x
`PENDING` / `DUE` land on `NOT_STARTED`; `SKIPPED` no longer occurs). Step event `type` is
`step_` + that status in lower case (`step_completed`, `step_overdue`, `step_missed`,
`step_not_started`). The timestamp of an outstanding step is its due date.

> **Note:** `journey[].facilityId`/`facilityName` come from the completing event's own `inbound_event_logs.facility_id`/`facility_name` columns (both `MATERIALIZED` from the envelope's `facilityid`/`facilityname` extension attributes at insert time — see `deploy-scripts/data-pipeline/schema/01-create-tables.sql`, read via `MatcherEventLogRepositoryImpl`), falling back to a body-derived extraction (`Encounter.location[].location.display`, `ServiceRequest.locationReference[].display`) only when the envelope carries no `facilityname`. Both are `null` for a step with no completing event yet (`NOT_STARTED`), and independently `null`/empty whenever the underlying FHIR resource type has no organization-equivalent field at all (e.g. `Observation`, `Condition`, `MedicationRequest`).

> **Note:** `effectiveDateTime` (on a `journey[]` row, on each of its `instances[]`, and on a completed step's `timeline[]` event) is when the step was done: the step instance's `completed_at`. The Matcher sets `completed_at` from the completing event's clinical time, the time in the FHIR resource (for example `Condition.recordedDate` or `Consent.verification[0].verificationDate`). The step's SLA and its visit are judged by the same time, whatever the resource type. It is `null` for a step that is not completed. The Insights service does not read the time from the FHIR resource itself.

**Step groups.** A step group is a set of steps that belong together, such as one visit. The
protocol defines it as an action with `groupingBehavior: logical-group`. Each time the group opens
for the patient, the Matcher records a group instance. A group that repeats, such as one visit per
day, has one instance per cycle.

- A group has its own `journey[]` row, with `group: true`. Its steps follow it, one level deeper.
- `groupInstances[]` lists its instances, in the order they opened. Each says how many of its steps
  are done. Steps in a group nested inside it count too.
- An instance's `status` is on the same scale as a step's:
  - `COMPLETED`: the Matcher recorded it as complete, or every step in it so far is done;
  - `OVERDUE` / `MISSED`: the verdict on the group's own deadline;
  - `NOT_STARTED`: it is open, and a step in it is still awaited.
- The row's `status` is that of its best instance, as for a step. `completionCount` counts its
  done instances. A group that never opened is `NOT_STARTED` with `stepStatus: null`.
- A step event in `timeline[]` carries `groupActionId` and `cycleIndex`, saying which group
  instance its step is in. Both are null for a step in no group.
- A step's row merges all its step instances, across every cycle. Its `instances[]` lists them one
  by one, so a client can show one cycle at a time:
  - `groupInstanceId` is the group instance it is in. It is null for a step in no group.
  - Each has its own `status`, `stepStatus`, `slaStatus`, `effectiveDateTime`, `dueDate`, `source`,
    `practitioner`, `facilityId` and `facilityName`, as on the row.
- A completed step's `practitioner` is the practitioner on the event that completed it, found as
  described in [Practitioners](#practitioners). It is their `display` on that event, else a
  `display` they carry on another event (one extra query, only for practitioners the step events
  do not name), else their ID without the `Practitioner/` prefix. For an event with no
  Practitioner reference, it is whoever else the event names (a display or another reference).
  - `description` says what its deviation is. It is null when it has none.
  - It is empty for a step with no step instance yet, and null on a group's row.

```json
{
  "actionId": "visit",
  "stepName": "Visit",
  "group": true,
  "status": "COMPLETED",
  "stepStatus": "COMPLETED",
  "completionCount": 1,
  "depth": 0,
  "groupInstances": [
    { "groupInstanceId": "8d1f…", "parentGroupInstanceId": null, "cycleIndex": 0,
      "status": "COMPLETED", "openedAt": "2026-11-02T09:00:00Z", "dueDate": null,
      "completedAt": "2026-11-02T11:00:00Z", "completedSteps": 2, "totalSteps": 2 },
    { "groupInstanceId": "41c7…", "parentGroupInstanceId": null, "cycleIndex": 1,
      "status": "NOT_STARTED", "openedAt": "2026-11-03T09:00:00Z", "dueDate": null,
      "completedAt": null, "completedSteps": 1, "totalSteps": 2 }
  ]
}
```

A step in that group, done in the first visit and still awaited in the second:

```json
{
  "actionId": "history",
  "stepName": "History",
  "status": "COMPLETED",
  "completionCount": 1,
  "depth": 1,
  "instances": [
    { "stepInstanceId": "c2a9…", "groupInstanceId": "8d1f…", "status": "COMPLETED",
      "stepStatus": "COMPLETED", "slaStatus": "MET", "effectiveDateTime": "2026-11-02T10:00:00Z",
      "source": "ebuzima", "practitioner": "Dr. Uwase", "facilityName": "Kicukiro HC",
      "description": null },
    { "stepInstanceId": "7be0…", "groupInstanceId": "41c7…", "status": "NOT_STARTED",
      "stepStatus": "NOT_STARTED", "slaStatus": null, "dueDate": "2026-11-04T09:00:00Z",
      "description": null }
  ]
}
```

### 2.2 GET `/v1/insights/patients/{patientId}/protocol-tracking`

List all protocol instances for a patient.

**Required Scope:** `dashboard:read`

**Response: `200 OK`**

```json
{
  "data": [
    {
      "protocolInstanceId": "660e8400-e29b-41d4-a716-446655440001",
      "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
      "protocolTitle": "ANC High-Risk Protocol",
      "relatedArtifact": [
        {
          "type": "documentation",
          "label": "Reference Guideline",
          "display": "External clinical guideline",
          "url": "https://example.org/guideline.pdf"
        },
        {
          "type": "thumbnail",
          "label": "Thumbnail Image",
          "display": "Protocol Thumbnail Image",
          "url": "https://example.org/thumbnail.png"
        }
      ],
      "enrolledAt": "2026-01-15T10:00:00Z",
      "status": "active",
      "complianceRate": 0.50,
      "stepsCompleted": 3,
      "totalSteps": 6
    }
  ]
}
```

### 2.3 GET `/v1/insights/patients/{patientId}/protocol-tracking/{protocolInstanceId}`

Detailed tracking for a specific protocol instance with all step instances.

**Required Scope:** `dashboard:read`

**Response: `200 OK`**

```json
{
  "data": {
    "protocolInstanceId": "660e8400-e29b-41d4-a716-446655440001",
    "patientId": "260225-0002-5501",
    "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
    "status": "active",
    "enrolledAt": "2026-01-15T10:00:00Z",
    "complianceRate": 0.50,
    "steps": [
      {
        "stepInstanceId": "770e8400-e29b-41d4-a716-446655440001",
        "actionId": "anc-visit-1",
        "stepStatus": "COMPLETED",
        "slaStatus": "MET",
        "dueDate": "2026-01-20T00:00:00Z",
        "completedAt": "2026-01-20T09:30:00Z",
        "completedBySource": "ebuzima/kigali-south",
        "overdueDate": "2026-01-20T00:00:00Z",
        "missedDate": "2026-01-27T00:00:00Z"
      },
      {
        "stepInstanceId": "770e8400-e29b-41d4-a716-446655440002",
        "actionId": "anc-visit-2",
        "stepStatus": "NOT_STARTED",
        "slaStatus": "OVERDUE",
        "dueDate": "2026-02-15T00:00:00Z",
        "overdueDate": "2026-02-15T00:00:00Z",
        "missedDate": "2026-02-22T00:00:00Z"
      },
      {
        "stepInstanceId": "770e8400-e29b-41d4-a716-446655440003",
        "actionId": "anc-visit-3",
        "stepStatus": "NOT_STARTED",
        "dueDate": "2026-03-10T00:00:00Z"
      }
    ],
    "deviations": [
      {
        "deviationId": "880e8400-e29b-41d4-a716-446655440001",
        "stepInstanceId": "770e8400-e29b-41d4-a716-446655440002",
        "deviationType": "OVERDUE",
        "detectedAt": "2026-02-20T00:00:05Z"
      }
    ]
  }
}
```

Step fields (2.0.0): `stepStatus` always; `slaStatus` only once judged (1.x `state` and
`completionStatus` are gone). `overdueDate` / `missedDate` are the step's scheduled
`DUE_DATE_REACHED` / `MISSED_DATE_REACHED` thresholds from `step_sla_state_transitions`, present for
mandatory steps from creation — not only once the step went overdue — and absent for optional steps.

Each step and each deviation also has a `groupPath` (see below).

`groupPath` says which step group instances the step instance is in, such as which visit. It
lists one entry per level, from the top-level group in, and is empty for a step in no group:

```json
"groupPath": [
  { "groupActionId": "outpatient-visit", "groupName": "Outpatient Visit",
    "groupInstanceId": "8d1f…", "number": 2, "openedAt": "2026-09-06T08:00:00Z" },
  { "groupActionId": "clinical-consultation", "groupName": "Clinical Consultation",
    "groupInstanceId": "41c7…", "number": null, "openedAt": "2026-09-06T09:00:00Z" }
]
```

`number` is its place among its group's instances in the same parent instance, from 1, in the order
they opened. A nested group starts again at 1 in each parent instance. It is null when the group
opened only once there.

---

### 2.4 GET `/v1/insights/patients/{patientId}/events`

Raw clinical events (from `event_log`) for a specific patient, ordered by event time descending. Shows the FHIR events that triggered step completions and protocol matching.

**Required Scope:** `dashboard:read`

**Path Parameters:**

| Parameter | Type | Description |
|-----------|------|-------------|
| `patientId` | String | Patient identifier (e.g., `260225-0002-5501`) |

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `resourceType` | String | — | Filter by FHIR resource type (e.g., `Encounter`) |
| `source` | String | — | Filter by source system |
| `startDate` | ISO 8601 | — | Events after this time |
| `endDate` | ISO 8601 | — | Events before this time |
| `limit` | Integer | `50` | Page size (max 200) |

**Response: `200 OK`**

```json
{
  "data": [
    {
      "eventId": "990e8400-e29b-41d4-a716-446655440001",
      "cloudeventsId": "ce-001",
      "type": "org.openphc.fhir.Encounter.create",
      "eventTime": "2026-01-20T09:30:00Z",
      "source": "ebuzima/kigali-south",
      "resourceType": "Encounter",
      "processingStatus": "MATCHED",
      "facilityId": "0002",
      "protocolInstanceId": "660e8400-e29b-41d4-a716-446655440001",
      "actionId": "anc-visit-1",
      "matchedStepInstanceId": "770e8400-e29b-41d4-a716-446655440001"
    },
    {
      "eventId": "990e8400-e29b-41d4-a716-446655440002",
      "cloudeventsId": "ce-002",
      "type": "org.openphc.fhir.Observation.create",
      "eventTime": "2026-01-20T09:35:00Z",
      "source": "ebuzima/kigali-south",
      "resourceType": "Observation",
      "processingStatus": "MATCHED",
      "facilityId": "0002",
      "protocolInstanceId": "660e8400-e29b-41d4-a716-446655440001",
      "actionId": "anc-visit-1",
      "matchedStepInstanceId": "770e8400-e29b-41d4-a716-446655440001"
    }
  ]
}
```

---

### 2.5 GET `/v1/insights/patients/{patientId}/deviations`

All deviations for a patient across all protocol enrollments, ordered by detection time descending. Provides a cross-protocol deviation history for targeted outreach.

**Required Scope:** `dashboard:read`

**Path Parameters:**

| Parameter | Type | Description |
|-----------|------|-------------|
| `patientId` | String | Patient identifier |

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `deviationType` | String | — | Filter: `overdue`, `missed` |
| `startDate` | ISO 8601 | — | Deviations detected after |
| `endDate` | ISO 8601 | — | Deviations detected before |

**Response: `200 OK`**

```json
{
  "data": [
    {
      "deviationId": "880e8400-e29b-41d4-a716-446655440001",
      "protocolInstanceId": "660e8400-e29b-41d4-a716-446655440002",
      "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
      "stepInstanceId": "770e8400-e29b-41d4-a716-446655440005",
      "deviationType": "OVERDUE",
      "detectedAt": "2026-02-25T00:00:05Z"
    }
  ]
}
```

Each deviation has a `groupPath`: the group instances its step is in, such as which visit. It has
the same shape as in §2.3, and is empty for a step in no group.

---

## 3. Deviations & Intelligence

### 3.1 GET `/v1/insights/deviations`

List deviations with filtering, sorting, and pagination.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `deviationType` | String | — | Filter: `overdue`, `missed` |
| `facilityId` | String | — | Filter by facility |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `protocolDefinitionId` | UUID | — | Filter by protocol |
| `startDate` | ISO 8601 | — | Deviation detected after |
| `endDate` | ISO 8601 | — | Deviation detected before |
| `patientId` | String | — | Part of the patient ID, case ignored |
| `limit` | Integer | `50` | Page size |
| `cursor` | String | — | Offset of the page's first deviation, as `nextCursor` gives it; none for the first page |

Deviations come newest occurrence first; the deviation ID breaks ties, so walking the pages returns each
deviation once. `pagination.total` is how many deviations the filters match, for a "page X of Y" display.
`facilityId` filters by [which facility a patient counts under](#which-facility-a-patient-counts-under):
the deviations of every patient with an event from that facility ID (or, with `county`, from a
facility of that county). Each row's `facilityId` is the patient's latest facility within the filter:
the facility in the filter that sent their last-received event. So a list filtered to one facility ID
names only that ID, even for a patient whose events also came under another ID for the same place.
With no facility or county filter it is the patient's latest facility overall
(`mv_patient_facility_latest`, read with `FINAL` when `CLICKHOUSE_USE_FINAL` is on, so a patient who
moved shows once).

**Response: `200 OK`**

```json
{
  "data": [
    {
      "deviationId": "880e8400-e29b-41d4-a716-446655440001",
      "patientId": "260225-0002-5501",
      "protocolInstanceId": "660e8400-e29b-41d4-a716-446655440001",
      "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
      "stepInstanceId": "770e8400-e29b-41d4-a716-446655440002",
      "actionId": "anc-visit-2",
      "deviationType": "OVERDUE",
      "detectedAt": "2026-02-20T00:00:05Z",
      "facilityId": "0002"
    }
  ],
  "pagination": {
    "limit": 50,
    "nextCursor": "50",
    "hasMore": true,
    "total": 4132
  }
}
```

> `occurredAt` is the clinical occurrence date (when the deviation actually happened,
> derived from the linked step's engine-computed dates); `detectedAt` is when the system
> flagged it (processing time). They usually match but can differ for backfilled data.

Each deviation has a `groupPath`: the group instances its step is in, such as which visit. It has
the same shape as in §2.3, and is empty for a step in no group.

### 3.2 GET `/v1/insights/deviations/trends`

Deviation trends aggregated by time period.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `interval` | String | `weekly` | Aggregation: `daily`, `weekly`, `monthly` |
| `facilityId` | String | — | Filter by facility |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `protocolDefinitionId` | UUID | — | Filter by protocol |
| `startDate` | ISO 8601 | 30 days ago | Trend start date |
| `endDate` | ISO 8601 | now | Trend end date |

**Response: `200 OK`**

```json
{
  "data": {
    "interval": "weekly",
    "trends": [
      {
        "period": "2026-02-17",
        "overdue": 12,
        "missed": 3,
        "total": 15
      },
      {
        "period": "2026-02-24",
        "overdue": 8,
        "missed": 5,
        "total": 13
      },
      {
        "period": "2026-03-03",
        "overdue": 15,
        "missed": 2,
        "total": 17
      }
    ]
  }
}
```

### 3.3 GET `/v1/insights/intelligence/summary`

Intelligence events summary — counts by type and time period. Takes `startDate`, `endDate`, and the [Facility and County filters](#the-global-facility-and-county-filters) (`facilityId`, `county`): the deliveries whose patient was seen at a facility in the scope.

**Required Scope:** `dashboard:read`

> **Note:** In release 1.0.0, this endpoint aggregates deviation records as a proxy for intelligence events. Full intelligence event aggregation will be available when the Compliance Service enables intelligence trigger publishing.

**Response: `200 OK`**

```json
{
  "data": {
    "totalDeviations": 270,
    "byType": {
      "overdue": 180,
      "missed": 90
    },
    "bySeverity": {
      "warning": 180,
      "critical": 90
    },
    "recentActivity": {
      "last24Hours": 8,
      "last7Days": 42,
      "last30Days": 145
    }
  }
}
```

---

## 4. Event Volume & Activity Metrics

Event volume endpoints provide aggregate counts of clinical events received by CCE, discoverable by FHIR `resourceType`, facility (location), practitioner, and source system. These metrics are derived from the Matcher Service's `matcher_event_logs` (joined to `inbound_event_logs`). Duplicate events (`processing_status = 'DUPLICATE'`) are excluded from all counts.

### 4.1 GET `/v1/insights/events/summary`

High-level event volume summary with breakdowns by resource type, facility, and processing status.

`totalEvents` counts the non-duplicate events that have a FHIR resource type. So it equals `matched + zeroMatch`, and the sum of `byResourceType`. `byResourceType` is the same list `/by-resource-type` gives for the same filters. The status percentages are shares of all three statuses.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `source` | String | — | Filter by source system (e.g., `rhie-mediator`) |
| `startDate` | ISO 8601 | 30 days ago | Start of date range |
| `endDate` | ISO 8601 | now | End of date range |

**Response: `200 OK`**

```json
{
  "data": {
    "totalEvents": 12360,
    "processingStatusBreakdown": {
      "matched": { "count": 9820, "percentage": 78.7 },
      "zeroMatch": { "count": 2540, "percentage": 20.4 },
      "duplicate": { "count": 120, "percentage": 1.0 }
    },
    "byResourceType": [
      { "resourceType": "Encounter", "count": 4080, "percentage": 33.0 },
      { "resourceType": "Observation", "count": 3850, "percentage": 31.1 },
      { "resourceType": "Condition", "count": 1600, "percentage": 12.9 },
      { "resourceType": "MedicationRequest", "count": 1200, "percentage": 9.7 },
      { "resourceType": "ServiceRequest", "count": 820, "percentage": 6.6 },
      { "resourceType": "Immunization", "count": 450, "percentage": 3.6 },
      { "resourceType": "Procedure", "count": 360, "percentage": 2.9 }
    ],
    "byFacility": [
      { "facilityId": "0002", "count": 3200 },
      { "facilityId": "0015", "count": 2800 },
      { "facilityId": "0008", "count": 2100 }
    ],
    "bySource": [
      { "source": "rhie-mediator", "count": 8400 },
      { "source": "ebuzima/kigali-south", "count": 4080 }
    ]
  }
}
```

---

### 4.2 GET `/v1/insights/events/trends`

Event volume trends over time, grouped by aggregation interval.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `interval` | String | `weekly` | Aggregation: `daily`, `weekly`, `monthly` |
| `resourceType` | String | — | Filter by FHIR resource type (e.g., `Encounter`) |
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `source` | String | — | Filter by source system |
| `startDate` | ISO 8601 | 30 days ago | Start of date range |
| `endDate` | ISO 8601 | now | End of date range |

**Response: `200 OK`**

```json
{
  "data": {
    "interval": "weekly",
    "trends": [
      {
        "period": "2026-03-10",
        "total": 1840,
        "byResourceType": {
          "Encounter": 620,
          "Observation": 540,
          "Condition": 280,
          "MedicationRequest": 200,
          "ServiceRequest": 120,
          "Immunization": 80
        }
      },
      {
        "period": "2026-03-17",
        "total": 2050,
        "byResourceType": {
          "Encounter": 710,
          "Observation": 580,
          "Condition": 310,
          "MedicationRequest": 230,
          "ServiceRequest": 130,
          "Immunization": 90
        }
      }
    ]
  }
}
```

---

### 4.3 GET `/v1/insights/events/by-resource-type`

Event counts grouped by FHIR `resourceType` with optional facility and date range filtering.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `source` | String | — | Filter by source system |
| `startDate` | ISO 8601 | — | Start of date range |
| `endDate` | ISO 8601 | — | End of date range |

**Response: `200 OK`**

```json
{
  "data": [
    {
      "resourceType": "Encounter",
      "count": 4200,
      "percentage": 33.7
    },
    {
      "resourceType": "Observation",
      "count": 3850,
      "percentage": 30.8
    },
    {
      "resourceType": "Condition",
      "count": 1600,
      "percentage": 12.8
    },
    {
      "resourceType": "MedicationRequest",
      "count": 1200,
      "percentage": 9.6
    },
    {
      "resourceType": "ServiceRequest",
      "count": 820,
      "percentage": 6.6
    },
    {
      "resourceType": "Immunization",
      "count": 450,
      "percentage": 3.6
    },
    {
      "resourceType": "Procedure",
      "count": 360,
      "percentage": 2.9
    }
  ]
}
```

---

### 4.4 GET `/v1/insights/events/by-facility`

Event counts grouped by facility, with resource type breakdown per facility. Each facility carries a `facilityName`, resolved as described in [Facility names](#facility-names).

Results are sorted by `facilityId`. Paging is optional:
- Without `limit` or `cursor`, every facility comes back in one response. `pagination.hasMore` is `false` and `pagination.nextCursor` is `null`.
- With `limit`, you get pages of up to 200 facilities. To get the next page, pass `pagination.nextCursor` as `cursor`. A page never repeats or skips a facility.
- A `cursor` without `limit` gives a page of 50.

`search` keeps the facilities whose name or ID contains it, ignoring case. It narrows the whole list before the paging, so a match is found whatever page it would have been on.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `resourceType` | String | — | Filter by FHIR resource type |
| `startDate` | ISO 8601 | — | Start of date range |
| `endDate` | ISO 8601 | — | End of date range |
| `limit` | Integer | — (every facility) | Page size (max 200). Optional: without it, every facility is returned |
| `cursor` | String | — | Pagination cursor |
| `facilityId` | String | — | Filter by facility (see [Facility and County filters](#the-global-facility-and-county-filters)) |
| `county` | String | — | Filter by county; `facilityId` wins when both are sent |
| `search` | String | — | Keep the facilities whose name or ID contains this, ignoring case; applied before the paging |

**Response: `200 OK`**

```json
{
  "data": [
    {
      "facilityId": "0002",
      "facilityName": "Kicukiro Health Center",
      "totalEvents": 3200,
      "byResourceType": [
        { "resourceType": "Encounter", "count": 1100 },
        { "resourceType": "Observation", "count": 950 },
        { "resourceType": "Condition", "count": 480 },
        { "resourceType": "MedicationRequest", "count": 380 },
        { "resourceType": "ServiceRequest", "count": 290 }
      ]
    },
    {
      "facilityId": "0015",
      "facilityName": "0015",
      "totalEvents": 2800,
      "byResourceType": [
        { "resourceType": "Encounter", "count": 980 },
        { "resourceType": "Observation", "count": 870 },
        { "resourceType": "Condition", "count": 410 },
        { "resourceType": "MedicationRequest", "count": 320 },
        { "resourceType": "ServiceRequest", "count": 220 }
      ]
    }
  ],
  "pagination": {
    "limit": 50,
    "nextCursor": null,
    "hasMore": false
  }
}
```

---

### 4.5 GET `/v1/insights/events/by-practitioner`

Event counts grouped by practitioner, with resource type breakdown. Practitioners are found in each event's resource body as described in [Practitioners](#practitioners).

Each practitioner carries the facility on their first event that has one (`facilityId`, `null` when none of their events carries a facility) and its `facilityName`, resolved as described in [Facility names](#facility-names).

Results are sorted by `practitionerRef`. To get the next page, pass the next cursor from `pagination` as `cursor`. A page never repeats or skips a practitioner.

`search` keeps the practitioners whose display name or reference (`Practitioner/...`) contains it, ignoring case, before the paging.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `resourceType` | String | — | Filter by FHIR resource type |
| `startDate` | ISO 8601 | — | Start of date range |
| `endDate` | ISO 8601 | — | End of date range |
| `limit` | Integer | `50` | Page size (max 200) |
| `cursor` | String | — | Pagination cursor |
| `search` | String | — | Keep the practitioners whose display name or reference contains this, ignoring case; applied before the paging |

**Response: `200 OK`**

```json
{
  "data": [
    {
      "practitionerRef": "Practitioner/HLC-PRAC-2025-00005",
      "practitionerDisplay": "Dr. Aziz Muhammed",
      "facilityId": "0002",
      "facilityName": "Kigali Health Center",
      "totalEvents": 480,
      "byResourceType": [
        { "resourceType": "Encounter", "count": 180 },
        { "resourceType": "Observation", "count": 150 },
        { "resourceType": "Condition", "count": 80 },
        { "resourceType": "MedicationRequest", "count": 70 }
      ]
    },
    {
      "practitionerRef": "Practitioner/f830114a-bc0b-410e-b8c7-79e61c0df653",
      "practitionerDisplay": "Dr. Marie Uwimana",
      "facilityId": "0002",
      "facilityName": "Kigali Health Center",
      "totalEvents": 320,
      "byResourceType": [
        { "resourceType": "Encounter", "count": 120 },
        { "resourceType": "Observation", "count": 95 },
        { "resourceType": "Condition", "count": 55 },
        { "resourceType": "MedicationRequest", "count": 50 }
      ]
    }
  ],
  "pagination": {
    "limit": 50,
    "nextCursor": null,
    "hasMore": false
  }
}
```

> **Note on practitioner extraction:** The `practitionerDisplay` field is the `display` next to the practitioner's reference, when an event carries one. If the source system does not include a display name, this field will be `null`.

> **Note on practitioner JSONB extraction paths:**
> | Resource Type | JSONB Path for Reference | JSONB Path for Display |
> |---|---|---|
> | Encounter | `data->'participant'->0->'individual'->>'reference'` | `data->'participant'->0->'individual'->>'display'` |
> | Observation | `data->'performer'->0->>'reference'` | `data->'performer'->0->>'display'` |
> | Condition | `data->'asserter'->>'reference'` | `data->'asserter'->>'display'` |
> | MedicationRequest | `data->'requester'->>'reference'` | `data->'requester'->>'display'` |
> | MedicationDispense | `data->'performer'->0->'actor'->>'reference'` | `data->'performer'->0->'actor'->>'display'` |
> | MedicationAdministration | `data->'performer'->0->'actor'->>'reference'` | `data->'performer'->0->'actor'->>'display'` |
> | ServiceRequest | `data->'requester'->>'reference'` | `data->'requester'->>'display'` |
> | Procedure | `data->'performer'->0->'actor'->>'reference'` | `data->'performer'->0->'actor'->>'display'` |
> | Immunization | `data->'performer'->0->'actor'->>'reference'` | `data->'performer'->0->'actor'->>'display'` |

---

### 4.6 GET `/v1/insights/events/by-source`

Event counts grouped by source system, based on `inbound_event` table. Shows ALL events received per source (not just compliance-matched) with **status breakdown** (ACCEPTED, REJECTED, DUPLICATE).

**Data Source:** `inbound_event` (Collector Service)

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | — | Start of date range |
| `endDate` | ISO 8601 | — | End of date range |

**Response: `200 OK`**

```json
{
  "data": [
    {
      "source": "rhie-mediator",
      "totalEvents": 9200,
      "byResourceType": [
        { "resourceType": "ACCEPTED", "count": 8400 },
        { "resourceType": "REJECTED", "count": 520 },
        { "resourceType": "DUPLICATE", "count": 280 }
      ]
    },
    {
      "source": "ebuzima/kigali-south",
      "totalEvents": 4350,
      "byResourceType": [
        { "resourceType": "ACCEPTED", "count": 4080 },
        { "resourceType": "REJECTED", "count": 180 },
        { "resourceType": "DUPLICATE", "count": 90 }
      ]
    }
  ]
}
```

> **Note:** The `byResourceType` field reuses the existing DTO structure but contains status categories (ACCEPTED, REJECTED, DUPLICATE) instead of FHIR resource types. For FHIR resource type breakdowns, use `/v1/insights/events/by-resource-type`.

---

### 4.7 GET `/v1/insights/events/source-comparison`

Compare two source systems to identify overlapping (potentially duplicate) events and events unique to each source. Overlap is determined by matching `subject` (patient), CloudEvents `type`, and `event_time` within a configurable time window.

**Data Source:** `inbound_event` (Collector Service) — captures ALL events received, not just compliance-matched.

**Use case:** A client is sending the same clinical events through two different upstream systems (e.g., `rhie-mediator` and `ebuzima/kigali-south`). This endpoint quantifies the overlap and surfaces sample pairs for investigation.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `sourceA` | String | **required** | First source system to compare |
| `sourceB` | String | **required** | Second source system to compare |
| `windowSeconds` | Long | `300` | Time window (seconds) for matching events. Two events for the same patient/resourceType are considered overlapping if their `event_time` differs by ≤ this window. Default: 5 minutes. |
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | — | Events after this time |
| `endDate` | ISO 8601 | — | Events before this time |
| `sampleLimit` | Integer | `20` | Number of sample overlap pairs to return (max 100) |

**Response: `200 OK`**

```json
{
  "data": {
    "sourceA": "rhie-mediator",
    "sourceB": "ebuzima/kigali-south",
    "matchWindowSeconds": 300,
    "sourceASummary": {
      "source": "rhie-mediator",
      "totalEvents": 8400,
      "uniqueEvents": 5200,
      "overlappingEvents": 3200,
      "overlapPercentage": 38.1,
      "uniqueByResourceType": [
        { "resourceType": "Encounter", "count": 1800 },
        { "resourceType": "Observation", "count": 1500 },
        { "resourceType": "Condition", "count": 900 },
        { "resourceType": "MedicationRequest", "count": 600 },
        { "resourceType": "ServiceRequest", "count": 400 }
      ]
    },
    "sourceBSummary": {
      "source": "ebuzima/kigali-south",
      "totalEvents": 4080,
      "uniqueEvents": 880,
      "overlappingEvents": 3200,
      "overlapPercentage": 78.4,
      "uniqueByResourceType": [
        { "resourceType": "Encounter", "count": 300 },
        { "resourceType": "Observation", "count": 250 },
        { "resourceType": "Condition", "count": 180 },
        { "resourceType": "MedicationRequest", "count": 100 },
        { "resourceType": "ServiceRequest", "count": 50 }
      ]
    },
    "overlap": {
      "totalOverlappingEvents": 3200,
      "byResourceType": [
        { "resourceType": "Encounter", "count": 1100 },
        { "resourceType": "Observation", "count": 950 },
        { "resourceType": "Condition", "count": 480 },
        { "resourceType": "MedicationRequest", "count": 380 },
        { "resourceType": "ServiceRequest", "count": 290 }
      ]
    },
    "samples": [
      {
        "eventAId": "990e8400-e29b-41d4-a716-446655440003",
        "eventBId": "990e8400-e29b-41d4-a716-446655440001",
        "subject": "Patient/260225-0002-5501",
        "resourceType": "Encounter",
        "eventTimeA": "2026-01-20T09:30:00Z",
        "eventTimeB": "2026-01-20T09:30:00Z",
        "timeDiffSeconds": 0.0
      }
    ]
  }
}
```

**How matching works:**
- Two events are considered "overlapping" when all three conditions are met:
  1. Same `subject` (patient reference)
  2. Same CloudEvents `type` (matched from `inbound_event.type`)
  3. `|event_time_A - event_time_B|` ≤ `windowSeconds`
- Events with `status = 'DUPLICATE'` (collector-level duplicates) are excluded from both sides.
- `uniqueEvents` = events in that source with no matching counterpart in the other source.
- `overlapPercentage` = `overlappingEvents / totalEvents * 100` for that source.
- ResourceType in the response is extracted from the raw payload FHIR resource, falling back to the CloudEvents `type` if not available.

**Tuning `windowSeconds`:**
| Value | Use case |
|-------|----------|
| `0` | Exact timestamp match only (same event forwarded with identical timestamps) |
| `300` (default) | 5-minute window — accounts for minor processing delays between systems |
| `3600` | 1-hour window — catches events that may have been batched differently |

---

## 5. Exports

### 5.1 GET `/v1/insights/exports/compliance-report`

Export compliance data in CSV or JSON format.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `format` | String | `json` | Export format: `json`, `csv` |
| `protocolDefinitionId` | UUID | — | Filter by protocol |
| `facilityId` | String | — | Filter by facility |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | 30 days ago | Data range start |
| `endDate` | ISO 8601 | now | Data range end |

**Response: `200 OK`**

Content-Type varies by format:
- `application/json` for JSON exports
- `text/csv` for CSV exports

---

## 6. Error Responses

All error responses follow the standard CCE envelope:

```json
{
  "error": {
    "code": "NOT_FOUND",
    "message": "Protocol definition not found: 550e8400-e29b-41d4-a716-446655440000"
  }
}
```

| HTTP Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_ERROR` | Invalid query parameters (bad date format, invalid UUID, etc.) |
| 404 | `NOT_FOUND` | Requested resource does not exist |
| 503 | `SERVICE_UNAVAILABLE` | Database unreachable |
| 500 | `INTERNAL_ERROR` | Unexpected server error |

---

## 7. Actuator Endpoints

| Method | Path | Description |
|--------|------|-------------|
| GET | `/actuator/health` | Aggregate health status |
| GET | `/actuator/health/liveness` | Kubernetes liveness probe |
| GET | `/actuator/health/readiness` | Kubernetes readiness probe |
| GET | `/actuator/prometheus` | Prometheus metrics scrape |

---

## 8. Protocol Analytics

### 8.1 GET `/v1/insights/protocols/{protocolDefinitionId}/step-analytics`

Per-step completion rates, average time-to-complete, and timeliness distribution (`EARLY` / `ON_TIME` / `LATE`) for each protocol action. Identifies which steps in a care pathway are consistently delayed.

**Required Scope:** `dashboard:read`

**Path Parameters:**

| Parameter | Type | Description |
|-----------|------|-------------|
| `protocolDefinitionId` | UUID | Protocol definition ID |

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | — | Count the steps of patients enrolled on or after this time (`enrolled_at`) |
| `endDate` | ISO 8601 | — | Count the steps of patients enrolled on or before this time (`enrolled_at`) |

**Response: `200 OK`**

```json
{
  "data": {
    "protocolDefinitionId": "550e8400-e29b-41d4-a716-446655440000",
    "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
    "steps": [
      {
        "actionId": "anc-visit-1",
        "totalInstances": 248,
        "completedCount": 210,
        "completionRate": 0.85,
        "timelinessDistribution": {
          "completedOnTime": 185,
          "completedLate": 25
        },
        "overdueCount": 38,
        "missedCount": 15,
        "notStartedCount": 38,
        "slaUnjudgedCount": 10,
        "avgDaysToComplete": 1.2,
        "medianDaysToComplete": 0.5
      },
      {
        "actionId": "anc-visit-2",
        "totalInstances": 248,
        "completedCount": 160,
        "completionRate": 0.65,
        "timelinessDistribution": {
          "completedOnTime": 115,
          "completedLate": 45
        },
        "overdueCount": 75,
        "missedCount": 40,
        "notStartedCount": 88,
        "slaUnjudgedCount": 18,
        "avgDaysToComplete": 3.8,
        "medianDaysToComplete": 2.0
      }
    ]
  }
}
```

Per-action counts are distinct patients. `timelinessDistribution` is now `{completedOnTime
(COMPLETED+MET), completedLate (COMPLETED+OVERDUE|MISSED)}` — 1.x `early` / `onTime` / `late` are gone.
`overdueCount` / `missedCount` are SLA verdicts (include steps completed late); `notStartedCount` =
`step_status NOT_STARTED`; `slaUnjudgedCount` = no SLA verdict yet. `skippedCount` and `pendingCount`
were removed.

**Step groups.** A patient counts once in `totalInstances` and `completedCount`, however many visits
they had. So for a step in a group that repeats, such as one visit per day, two more counts are
given per step:
- `stepInstanceCount`: its step instances, one per visit;
- `completedStepInstanceCount`: of those, the completed ones.

`groups[]` has one entry per step group, in protocol order, over the same enrollments:

```json
"groups": [
  { "groupActionId": "outpatient-visit", "title": "Outpatient Visit", "patientCount": 120,
    "instanceCount": 310, "completedInstanceCount": 254, "completionRate": 0.82 }
]
```

- `instanceCount`: its instances, such as visits. A nested group has one per instance of its parent.
- `completedInstanceCount`: those the Matcher recorded as complete, or with every step in them so far
  done, nested groups' steps included, as on the patient's journey.
- It is empty for a protocol without groups.

**Computed fields:**
- `completionRate` = `completedCount / totalInstances`
- `avgDaysToComplete` = AVG of `(completed_at - due_date)` in days, only for completed steps with a `due_date`
- `medianDaysToComplete` = Median of the same set (using PostgreSQL `PERCENTILE_CONT(0.5)`)

---

### 8.2 GET `/v1/insights/protocols/{protocolDefinitionId}/completion-funnel`

Drop-off rates at each sequential step — percentage of enrolled patients who complete each step. Shows where in the care pathway patients are lost.

**Required Scope:** `dashboard:read`

**Path Parameters:**

| Parameter | Type | Description |
|-----------|------|-------------|
| `protocolDefinitionId` | UUID | Protocol definition ID |

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | — | Enrollments after this date |
| `endDate` | ISO 8601 | — | Enrollments before this date |

**Response: `200 OK`**

```json
{
  "data": {
    "protocolDefinitionId": "550e8400-e29b-41d4-a716-446655440000",
    "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
    "totalEnrollments": 248,
    "funnel": [
      {
        "actionId": "enrollment",
        "stepOrder": 1,
        "reachedCount": 248,
        "completedCount": 240,
        "completionRate": 0.97,
        "dropOffRate": 0.03
      },
      {
        "actionId": "anc-visit-1",
        "stepOrder": 2,
        "reachedCount": 240,
        "completedCount": 210,
        "completionRate": 0.88,
        "dropOffRate": 0.12
      },
      {
        "actionId": "anc-visit-2",
        "stepOrder": 3,
        "reachedCount": 210,
        "completedCount": 160,
        "completionRate": 0.76,
        "dropOffRate": 0.24
      },
      {
        "actionId": "anc-visit-3",
        "stepOrder": 4,
        "reachedCount": 160,
        "completedCount": 105,
        "completionRate": 0.66,
        "dropOffRate": 0.34
      }
    ]
  }
}
```

**Computed fields:**
- `reachedCount` = patients with a step instance for this action (any status)
- `completedCount` = patients with `step_status = 'COMPLETED'` for this action
- `completionRate` = `completedCount / reachedCount`
- `dropOffRate` = `1 - (completedCount / reachedCount)` (percentage lost at this step)
- `stepOrder` = derived from `PlanDefinition.action[]` ordering and `relatedAction` dependencies

---

### 8.3 GET `/v1/insights/protocols/{protocolDefinitionId}/outcome-distribution`

Percentage of protocol instances ending in each terminal status. Measures overall program effectiveness.

**Required Scope:** `dashboard:read`

**Path Parameters:**

| Parameter | Type | Description |
|-----------|------|-------------|
| `protocolDefinitionId` | UUID | Protocol definition ID |

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | — | Enrollments after this date |
| `endDate` | ISO 8601 | — | Enrollments before this date |

**Response: `200 OK`**

```json
{
  "data": {
    "protocolDefinitionId": "550e8400-e29b-41d4-a716-446655440000",
    "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
    "totalInstances": 248,
    "distribution": {
      "active": { "count": 180, "percentage": 72.6 },
      "completed": { "count": 52, "percentage": 21.0 },
      "expired": { "count": 8, "percentage": 3.2 },
      "withdrawn": { "count": 8, "percentage": 3.2 }
    }
  }
}
```

---

### 8.4 GET `/v1/insights/protocols/{protocolDefinitionId}/enrollment-trends`

New protocol enrollments over time, with optional facility breakdown. Tracks program adoption and seasonal demand.

**Required Scope:** `dashboard:read`

**Path Parameters:**

| Parameter | Type | Description |
|-----------|------|-------------|
| `protocolDefinitionId` | UUID | Protocol definition ID |

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `interval` | String | `weekly` | Aggregation: `daily`, `weekly`, `monthly` |
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | 90 days ago | Trend start date |
| `endDate` | ISO 8601 | now | Trend end date |

**Response: `200 OK`**

```json
{
  "data": {
    "protocolDefinitionId": "550e8400-e29b-41d4-a716-446655440000",
    "interval": "weekly",
    "trends": [
      { "period": "2026-01-06", "enrollments": 18 },
      { "period": "2026-01-13", "enrollments": 22 },
      { "period": "2026-01-20", "enrollments": 25 },
      { "period": "2026-01-27", "enrollments": 15 },
      { "period": "2026-02-03", "enrollments": 30 }
    ]
  }
}
```

---

## 9. Facility Analytics

### Facility names

Wherever an endpoint returns a `facilityName` for a facility it lists (the facility ranking, the practitioner ranking, `events/by-facility`, `events/by-practitioner`, `patients/at-risk-hotspots` and `lookups/facilities`), the name is resolved the same way, by `FacilityNames` (`service/FacilityNames.java`):

1. The facility table (`MatcherEventLogRepository#findRegisteredFacilities()`), when it has a non-blank name for the ID.
2. Otherwise the name carried on the facility's events (`MatcherEventLogRepository#findFacilityNames()`).
3. Otherwise the facility ID itself.

Only the name is looked up this way: which facilities an endpoint lists, and its counts, come from that endpoint's own query.

### Which facility a patient counts under

A patient counts under every facility ID that sent at least one of their events: every `inbound_event_logs` row with that `subject` and `facility_id`, status past `RECEIVED`, at any time. A patient seen under two facility IDs counts in full under both. A source that sends one facility under two IDs (tibERbu sends some facilities under both an `FID-…` and a `KE-SHRF-…` ID) therefore shows the facility's patients under each ID, and both IDs give the same figures for the patients they share.

Every facility figure follows this rule: the facility ranking and the dashboard's facility rows (§9.1, §15), the `facilityId` filter on the compliance summary, step analytics, group progress, the compliance export and the deviation endpoints, and the at-risk hotspots (§12.1). Built by `AbstractClickHouseRepository#patientFacilities()` (grouped by facility) and `#seenAtFacility()` (one facility).

### The global Facility and County filters

The UI's header holds a County and a Facility filter that apply to every page. Every endpoint that takes `facilityId` also takes `county`; the service turns the two into one facility scope (`FacilityScope`, `domain/repository/FacilityScope.java`):

- neither: every facility;
- `facilityId`: that facility ID. It wins over `county`: the UI only offers the facilities of the chosen county;
- `county` alone: every facility whose `district_name` in the `facility` table is that county, matched trimmed and ignoring case;
- `county=__none__`: every facility with no county: a blank `district_name`, or no row in the `facility` table. The UI offers it as "No county".

A query scoped to a county keeps the rows of those facilities through a sub-select on the `facility` table (`AbstractClickHouseRepository#atFacility()`); patient figures keep the patients seen at any of them, as [Which facility a patient counts under](#which-facility-a-patient-counts-under) describes, so a patient seen at two of the county's facilities counts once. Lists the service builds in memory — the facility ranking (§9.1) and the at-risk hotspots (§12.1) — are narrowed after they are cached, before the search and the paging, so each facility keeps its rank. The facility ranking lists every facility that has sent events, even one with none in the chosen protocol or range (inactive, unranked), so a Facility filter always finds its row. `/lookups/counties` (§14.6) lists the counties and `/lookups/facilities` (§14.2) gives each facility's county.

Beyond the endpoints whose tables list `facilityId`, the scope also applies to `/intelligence/summary` (§3.3; the deliveries for the scope's patients), and to `/dashboard/compliance-summary` (§15.2). On `/dashboard/overview` it also narrows the active-facility count and the top and bottom facilities.

### 9.1 GET `/v1/insights/facilities/ranking`

Facility leaderboard ranked by step compliance, deviation count, or event volume. Enables management oversight and targeted interventions.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `protocolDefinitionId` | UUID | — | Filter by protocol (ranks within that protocol) |
| `rankBy` | String | `complianceRate` | Ranking metric: `complianceRate`, `deviationCount`, or `facilityName` (name order: `asc` A to Z, `desc` Z to A) |
| `order` | String | `desc` | `asc` (worst first) or `desc` (best first) |
| `startDate` | ISO 8601 | — | Date range start |
| `endDate` | ISO 8601 | — | Date range end |
| `limit` | Integer | `50` | Page size (at least 1) |
| `cursor` | String | — | The offset of the page's first facility, as the previous page's `nextCursor` gave it; none for the first page. One that isn't a whole number starts at the top |
| `search` | String | — | Only facilities whose name or ID contains it, ignoring case. Each keeps the rank it has in the whole ranking |
| `facilityId` | String | — | Only that facility, which keeps its rank (see [Facility and County filters](#the-global-facility-and-county-filters)) |
| `county` | String | — | Only the facilities of that county, each keeping its rank; applied before `search`. `facilityId` wins when both are sent |

Each facility's figures cover the patients [counted under it](#which-facility-a-patient-counts-under), enrolled within `startDate`/`endDate`:

| Field | Meaning |
|---|---|
| `totalEnrollments` | Protocol instances of those patients |
| `complianceRate` | Step compliance: steps `COMPLETED` with no deviation (not overdue, missed or out of order), out of all steps of those enrolments, as a percentage. `null` when the facility has no steps: a facility with nothing to score has no score, not 100% |
| `activeDeviations` | Distinct deviations on those enrolments |
| `totalEvents` | Distinct events carrying the facility ID, duplicates left out |

The service ranks every known facility (active ones by `rankBy`, then inactive ones, unranked, by name; ties by `facilityId`), caches that list, and serves the page asked for, so pages never overlap or skip a facility. `pagination.total` is how many facilities the list holds after the search, for "page X of Y". Ranked by `complianceRate`, an active facility with no score comes after the scored ones and before the inactive ones, unranked (`rank` 0), by name.

With `rankBy=facilityName` every facility, inactive ones too, is listed in name order (case-blind; the same name by `facilityId`), so facilities that share a name sit together. Each keeps its compliance `rank` (best first), and `rank` is 0 for those with none.

`nameShared` is `true` when another facility carries the same name (trimmed, case ignored), over every known facility, so a client can show the ID beside the name; one page alone can't tell.

**Response: `200 OK`**

```json
{
  "data": [
    {
      "rank": 1,
      "facilityId": "0015",
      "nameShared": false,
      "totalEnrollments": 89,
      "complianceRate": 0.82,
      "activeDeviations": 5,
      "totalEvents": 2800
    },
    {
      "rank": 2,
      "facilityId": "0002",
      "totalEnrollments": 156,
      "complianceRate": 0.74,
      "activeDeviations": 12,
      "totalEvents": 3200
    },
    {
      "rank": 3,
      "facilityId": "0008",
      "totalEnrollments": 62,
      "complianceRate": 0.58,
      "activeDeviations": 22,
      "totalEvents": 2100
    }
  ],
  "pagination": {
    "limit": 50,
    "nextCursor": null,
    "hasMore": false,
    "total": 3
  }
}
```

---

## 10. Deviation Analytics

### 10.1 GET `/v1/insights/deviations/by-action`

Most commonly deviated-from protocol steps, grouped by `actionId`. Identifies systemic bottlenecks in care delivery.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `protocolDefinitionId` | UUID | — | Filter by protocol |
| `deviationType` | String | — | Filter: `overdue`, `missed` |
| `facilityId` | String | — | Filter by facility |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | — | Deviations detected after |
| `endDate` | ISO 8601 | — | Deviations detected before |
| `limit` | Integer | `20` | Page size (max 100) |

**Response: `200 OK`**

```json
{
  "data": [
    {
      "actionId": "lab-result-review",
      "protocolDefinitionId": "550e8400-e29b-41d4-a716-446655440000",
      "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
      "totalDeviations": 85,
      "overdueCount": 62,
      "missedCount": 23,
      "affectedPatients": 72
    },
    {
      "actionId": "anc-visit-3",
      "protocolDefinitionId": "550e8400-e29b-41d4-a716-446655440000",
      "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
      "totalDeviations": 58,
      "overdueCount": 40,
      "missedCount": 18,
      "affectedPatients": 55
    }
  ]
}
```

---

### 10.2 GET `/v1/insights/deviations/resolution-rate`

Percentage of `OVERDUE` steps that eventually reach `COMPLETED` (recovered) vs. those that progress to `MISSED` (unrecoverable). Measures the system's ability to recover from compliance delays.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `protocolDefinitionId` | UUID | — | Filter by protocol |
| `facilityId` | String | — | Filter by facility |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | — | Deviations detected after |
| `endDate` | ISO 8601 | — | Deviations detected before |

**Response: `200 OK`**

```json
{
  "data": {
    "totalOverdueDeviations": 180,
    "resolved": {
      "count": 120,
      "percentage": 66.7,
      "avgDaysToResolve": 4.2
    },
    "escalatedToMissed": {
      "count": 60,
      "percentage": 33.3
    },
    "byProtocol": [
      {
        "protocolDefinitionId": "550e8400-e29b-41d4-a716-446655440000",
        "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
        "totalOverdue": 95,
        "resolvedCount": 68,
        "resolutionRate": 0.72,
        "escalatedCount": 27
      }
    ]
  }
}
```

**How resolution is determined:**
- A step instance that had `deviation_type = 'OVERDUE'` and is now `step_status = 'COMPLETED'` is **resolved**.
- A step instance that had `deviation_type = 'OVERDUE'` and is still `NOT_STARTED` with `sla_status = 'MISSED'` is **escalated**.
- `avgDaysToResolve` = AVG of `(completed_at - deviation.detected_at)` in days for resolved overdue steps.

---

## 11. Event Processing & Integration Health

### 11.1 GET `/v1/insights/events/processing-quality`

`MATCHED` / `ZERO_MATCH` / `DUPLICATE` ratios per source system. Monitors integration health — a high `ZERO_MATCH` rate signals misconfigured emitters or protocols that don't cover the incoming event types.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `source` | String | — | Filter by source system |
| `facilityId` | String | — | Filter by facility |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | 30 days ago | Start of date range |
| `endDate` | ISO 8601 | now | End of date range |

**Response: `200 OK`**

```json
{
  "data": {
    "totalEvents": 12480,
    "overall": {
      "matched": { "count": 9820, "percentage": 78.7 },
      "zeroMatch": { "count": 2540, "percentage": 20.4 },
      "duplicate": { "count": 120, "percentage": 0.9 }
    },
    "bySource": [
      {
        "source": "rhie-mediator",
        "totalEvents": 8400,
        "matched": { "count": 7200, "percentage": 85.7 },
        "zeroMatch": { "count": 1140, "percentage": 13.6 },
        "duplicate": { "count": 60, "percentage": 0.7 }
      },
      {
        "source": "ebuzima/kigali-south",
        "totalEvents": 4080,
        "matched": { "count": 2620, "percentage": 64.2 },
        "zeroMatch": { "count": 1400, "percentage": 34.3 },
        "duplicate": { "count": 60, "percentage": 1.5 }
      }
    ]
  }
}
```

---

## 12. Patient Risk Analytics

### 12.1 GET `/v1/insights/patients/at-risk-hotspots`

Concentration of `at_risk` and `non_compliant` patients by facility. Directs field supervision and outreach resources to the facilities that need them most.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `protocolDefinitionId` | UUID | — (every protocol) | Only that protocol's enrolments: a patient is counted from their steps in it |
| `startDate` | ISO 8601 | — | Date range start |
| `endDate` | ISO 8601 | — | Date range end |
| `limit` | Integer | — | Page size (at least 1). Paging only when asked: with neither `limit` nor `cursor` the whole list comes back as one page |
| `cursor` | String | — | The offset of the page's first facility, as the previous page's `nextCursor` gave it. With no `limit`, pages of 50 |
| `search` | String | — | Only facilities whose name or ID contains it, ignoring case |
| `facilityId` | String | — | Only that facility (see [Facility and County filters](#the-global-facility-and-county-filters)) |
| `county` | String | — | Only the facilities of that county, applied before `search`; a facility with no county is left out. `facilityId` wins when both are sent |

**Response: `200 OK`** — one row per facility that has at least one tracked patient ([counted under every facility ID that sent their events](#which-facility-a-patient-counts-under)), worst first: the most patients at risk or non-compliant, then the lowest on-track percentage, then `facilityId`. `pagination.total` is how many facilities the list holds after the search. `nameShared` is as in the facility ranking (§9.1).

```json
{
  "data": [
    {
      "facilityId": "0008",
      "facilityName": "Kaliganj UHC",
      "districtName": "Embu County",
      "nameShared": false,
      "totalPatients": 62,
      "onTrack": { "count": 18, "percentage": 29.0 },
      "atRisk": { "count": 24, "percentage": 38.7 },
      "nonCompliant": { "count": 20, "percentage": 32.3 }
    },
    {
      "facilityId": "0002",
      "facilityName": "0002",
      "districtName": null,
      "totalPatients": 156,
      "onTrack": { "count": 95, "percentage": 60.9 },
      "atRisk": { "count": 38, "percentage": 24.4 },
      "nonCompliant": { "count": 23, "percentage": 14.7 }
    }
  ],
  "pagination": { "limit": 2, "nextCursor": "2", "hasMore": true, "total": 41 }
}
```

`facilityName` is resolved as described in [Facility names](#facility-names): the facility table first, then the name on the facility's events, then `facilityId`.

`districtName` is the facility's county/district from the facility table, as the facility ranking gives it; `null` when the facility has no facility-table row or its district is blank.

**Compliance categories per patient** (computed):
| Category | Condition |
|---|---|
| `on_track` | No `OVERDUE` or `MISSED` step instances across all active protocol enrollments |
| `at_risk` | At least one `OVERDUE` step instance, no `MISSED` |
| `non_compliant` | At least one `MISSED` step instance |

> **Note:** A patient's compliance category is determined across **all active protocol instances** at the facility. If a patient is enrolled in two protocols and has a `MISSED` step in one, they are classified as `non_compliant` at that facility.

**Implementation note (query scaling):** this endpoint used to build its result in Java — `ProtocolInstanceRepository.findAll()` (every protocol instance in the system) followed by `StepInstanceRepository.findByProtocolInstanceIdIn(ids)`, one `?` placeholder per instance. On dev, once the instance count grew large enough, that `IN (...)` clause made ClickHouse reject the request outright at the HTTP transport layer (`Code: 62, transport error: 400`), which the generic `DataAccessException` handler turned into a misleading `503 Service unavailable — database may be down`. It's now a single aggregated query — `StepInstanceRepository#findAtRiskHotspotCounts()` — that joins `step_instances` → `protocol_instances` → the patient's facilities (`patientFacilities()`) and computes per-facility `on_track`/`at_risk`/`non_compliant` counts with `countIf`/`maxIf` entirely in ClickHouse, so it scales with data volume instead of instance count in Java.

---

### 12.2 GET `/v1/insights/patients/repeat-deviations`

Patients with deviations across multiple protocols or multiple steps within the same protocol. Identifies patients who need targeted outreach.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `minDeviations` | Integer | `3` | Minimum deviation count to include |
| `facilityId` | String | — | Filter by facility |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `protocolDefinitionId` | UUID | — | Filter by protocol |
| `startDate` | ISO 8601 | — | Deviations detected after |
| `endDate` | ISO 8601 | — | Deviations detected before |
| `limit` | Integer | `50` | Page size (max 200) |
| `cursor` | String | — | Pagination cursor |

**Response: `200 OK`**

```json
{
  "data": [
    {
      "patientId": "260225-0002-5501",
      "totalDeviations": 7,
      "overdueCount": 4,
      "missedCount": 3,
      "affectedProtocols": 2,
      "affectedSteps": 5,
      "facilityId": "0002",
      "deviations": [
        {
          "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
          "actionId": "anc-visit-2",
          "deviationType": "OVERDUE",
          "detectedAt": "2026-02-20T00:00:05Z"
        },
        {
          "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
          "actionId": "anc-visit-3",
          "deviationType": "MISSED",
          "detectedAt": "2026-03-15T00:00:05Z"
        }
      ]
    }
  ],
  "pagination": {
    "limit": 50,
    "nextCursor": null,
    "hasMore": false
  }
}
```

---

## 13. Ingestion Analytics

Metrics derived from the `inbound_event` table (owned by the Collector Service). These endpoints provide visibility into the full ingestion pipeline — from HTTP receipt to Kafka publication — including rejected events, duplicates, and pipeline loss that are invisible to compliance-level metrics.

> **Data Source:** `inbound_event` table (Collector Service). Unlike sections 4 and 11 which use `event_log` (compliance-matched events only), these endpoints see **every event received** by the platform.

### 13.1 GET `/v1/insights/ingestion/funnel`

Ingestion pipeline status breakdown. Shows how many events were received, accepted, rejected, and deduplicated, with optional time-series trends.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `source` | String | — | Filter by source system |
| `startDate` | ISO 8601 | — | Filter by `received_at` start |
| `endDate` | ISO 8601 | — | Filter by `received_at` end |
| `interval` | String | — | If provided, includes time-series trends. Values: `daily`, `weekly`, `monthly` |

**Response: `200 OK`**

```json
{
  "data": {
    "totalReceived": 15000,
    "accepted": 13200,
    "rejected": 1200,
    "duplicate": 600,
    "acceptanceRate": 88.0,
    "rejectionRate": 8.0,
    "duplicateRate": 4.0,
    "breakdown": [
      { "status": "ACCEPTED", "count": 13200, "percentage": 88.0 },
      { "status": "REJECTED", "count": 1200, "percentage": 8.0 },
      { "status": "DUPLICATE", "count": 600, "percentage": 4.0 }
    ],
    "trends": [
      { "period": "2026-03-01", "byStatus": { "ACCEPTED": 4200, "REJECTED": 380, "DUPLICATE": 190 }, "total": 4770 },
      { "period": "2026-03-08", "byStatus": { "ACCEPTED": 4500, "REJECTED": 410, "DUPLICATE": 205 }, "total": 5115 }
    ]
  }
}
```

---

### 13.2 GET `/v1/insights/ingestion/rejections`

Rejection reason analytics — breakdown by `rejection_reason` (from `RejectionReason` enum) with per-source detail.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `source` | String | — | Filter by source system |
| `startDate` | ISO 8601 | — | Filter by `received_at` start |
| `endDate` | ISO 8601 | — | Filter by `received_at` end |

**Response: `200 OK`**

```json
{
  "data": {
    "totalRejected": 1200,
    "byReason": [
      { "reason": "INVALID_FHIR", "count": 480, "percentage": 40.0 },
      { "reason": "MISSING_SUBJECT", "count": 300, "percentage": 25.0 },
      { "reason": "INVALID_ENVELOPE", "count": 180, "percentage": 15.0 },
      { "reason": "PAYLOAD_TOO_LARGE", "count": 120, "percentage": 10.0 },
      { "reason": "DESERIALIZATION_ERROR", "count": 72, "percentage": 6.0 },
      { "reason": "UNSUPPORTED_CONTENT_TYPE", "count": 48, "percentage": 4.0 }
    ],
    "bySource": [
      {
        "source": "rhie-mediator",
        "totalEvents": 9200,
        "rejectedEvents": 520,
        "rejectionRate": 5.7,
        "topReasons": [
          { "reason": "INVALID_FHIR", "count": 210, "percentage": 40.4 },
          { "reason": "MISSING_SUBJECT", "count": 150, "percentage": 28.8 }
        ]
      },
      {
        "source": "ebuzima/kigali-south",
        "totalEvents": 4350,
        "rejectedEvents": 680,
        "rejectionRate": 15.6,
        "topReasons": [
          { "reason": "INVALID_FHIR", "count": 270, "percentage": 39.7 },
          { "reason": "INVALID_ENVELOPE", "count": 165, "percentage": 24.3 }
        ]
      }
    ]
  }
}
```

**Rejection Reasons (from Collector `RejectionReason` enum):**

| Reason | Description |
|--------|-------------|
| `INVALID_ENVELOPE` | Missing or invalid CloudEvents required fields |
| `INVALID_FHIR` | FHIR R4 payload failed structural validation |
| `INVALID_JSON` | Non-FHIR JSON payload is not valid JSON or is empty |
| `UNSUPPORTED_CONTENT_TYPE` | `datacontenttype` is not `application/fhir+json` or `application/json` |
| `DUPLICATE` | Duplicate `(id, source)` detected within lookback window |
| `MISSING_SUBJECT` | `subject` field missing (required by CCE for patient routing) |
| `PAYLOAD_TOO_LARGE` | Request body exceeds max-payload-size |
| `DESERIALIZATION_ERROR` | Request body could not be parsed as JSON |
| `KAFKA_PUBLISH_FAILURE` | Kafka broker unavailable or publish timed out |
| `INTERNAL_ERROR` | Unexpected failure during post-persist processing |

---

### 13.3 GET `/v1/insights/ingestion/source-quality`

Source data quality scorecard — per-source acceptance, rejection, and duplicate rates. Ranks sources by reliability.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | — | Filter by `received_at` start |
| `endDate` | ISO 8601 | — | Filter by `received_at` end |

**Response: `200 OK`**

```json
{
  "data": {
    "sources": [
      {
        "source": "rhie-mediator",
        "totalEvents": 9200,
        "accepted": 8400,
        "rejected": 520,
        "duplicate": 280,
        "acceptanceRate": 91.3,
        "rejectionRate": 5.7,
        "duplicateRate": 3.0
      },
      {
        "source": "ebuzima/kigali-south",
        "totalEvents": 4350,
        "accepted": 4080,
        "rejected": 180,
        "duplicate": 90,
        "acceptanceRate": 93.8,
        "rejectionRate": 4.1,
        "duplicateRate": 2.1
      }
    ]
  }
}
```

---

### 13.4 GET `/v1/insights/ingestion/pipeline-loss`

Detects events that were ACCEPTED by the Collector (published to Kafka) but never appeared in the Matcher Service's `matcher_event_logs`. Indicates events lost in Kafka transit or dropped during matcher processing.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `facilityId` | String | — | Filter by facility FOSA ID |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | — | Filter by `received_at` start |
| `endDate` | ISO 8601 | — | Filter by `received_at` end |

**Response: `200 OK`**

```json
{
  "data": {
    "totalAcceptedByCollector": 12480,
    "totalInComplianceEventLog": 12450,
    "lostEvents": 30,
    "lossRate": 0.2,
    "bySource": [
      { "source": "rhie-mediator", "lostEvents": 18 },
      { "source": "ebuzima/kigali-south", "lostEvents": 12 }
    ]
  }
}
```

`totalInComplianceEventLog` keeps its 1.x name for compatibility; since 2.0.0 it counts events that
reached `matcher_event_logs` (the renamed `compliance_event_logs`).

**How it works:** Joins `inbound_event` (where `status = 'ACCEPTED'`) with `event_log` on `(cloudevents_id, source)`. Events in the first table with no match in the second are considered "lost" in the pipeline. A non-zero `lossRate` warrants investigation of Kafka consumer lag, matcher service errors, or dead-letter queues.

---

## 14. Lookup Endpoints

Lookup endpoints provide dropdown/filter data for the Analytics UI dashboard. All responses are cached with the `lookups` cache tier (60-minute default TTL).

---

### 14.1 GET `/v1/insights/lookups/protocols`

Returns all protocol definitions for use in dropdown filters.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `status` | String | — | Filter by protocol status (e.g., `active`) |

**Response: `200 OK`**

```json
{
  "data": [
    {
      "id": "550e8400-e29b-41d4-a716-446655440001",
      "url": "https://fhir.openphc.org/PlanDefinition/anc-contact-schedule",
      "version": "1.0.0",
      "name": "ANC Contact Schedule",
      "status": "active"
    }
  ]
}
```

---

### 14.2 GET `/v1/insights/lookups/facilities`

Returns the facilities seen in event data, each with its ID, name and `county`, for the header's Facility filter (narrowed to the chosen county) and for labelling facility IDs (the Deviations pages). The name is resolved as described in [Facility names](#facility-names); `county` is the facility's `district_name` in the `facility` table, trimmed, and is absent when it has none. The list is sorted by name (case-insensitive), then by ID.

**Required Scope:** `dashboard:read`

**Response: `200 OK`**

```json
{
  "data": [
    { "id": "FAC-HYE-003", "name": "FAC-HYE-003" },
    { "id": "FAC-KGL-002", "name": "Kacyiru District Hospital", "county": "Gasabo" },
    { "id": "FAC-KGL-001", "name": "Kicukiro Health Center", "county": "Kicukiro" }
  ]
}
```

---

### 14.3 GET `/v1/insights/lookups/practitioners`

Returns distinct practitioner references from event data.

**Required Scope:** `dashboard:read`

**Response: `200 OK`**

```json
{
  "data": [
    "Practitioner/HLC-PRAC-2025-00005",
    "Practitioner/HLC-PRAC-2025-00012"
  ]
}
```

---

### 14.4 GET `/v1/insights/lookups/sources`

Returns distinct source system identifiers from inbound event data.

**Required Scope:** `dashboard:read`

**Response: `200 OK`**

```json
{
  "data": [
    "rhie-mediator",
    "ebuzima/kigali-south"
  ]
}
```

---

### 14.5 GET `/v1/insights/lookups/patients`

Returns distinct patient IDs from protocol instances.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `protocolDefinitionId` | UUID | — | Filter patients enrolled in a specific protocol |

**Response: `200 OK`**

```json
{
  "data": [
    "Patient/260225-0002-5501",
    "Patient/260225-0003-6612"
  ]
}
```

---

### 14.6 GET `/v1/insights/lookups/counties`

Returns the counties of the header's County filter: every distinct, non-blank `district_name` in the `facility` table, trimmed, sorted A to Z (case-insensitive). Filtering by one is described in [Facility and County filters](#the-global-facility-and-county-filters).

**Required Scope:** `dashboard:read`

**Response: `200 OK`**

```json
{
  "data": ["Garissa County", "Wajir County"]
}
```

---

## 15. Dashboard

### 15.1 GET `/v1/insights/dashboard/overview`

HIE transmission KPIs, deviation summary, and top/bottom 3 facilities by compliance rate — the top section of the main Dashboard page.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `facilityId` | String | — | Filter by facility |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | — | Start of date range |
| `endDate` | ISO 8601 | — | End of date range |

**Response: `200 OK`**

```json
{
  "data": {
    "totalPatientsEBuzima": 340,
    "patientsReceivedHIE": 298,
    "transmissionRate": 87.6,
    "activeFacilities": 5,
    "activeDeviations": 62,
    "newDeviations24h": 4,
    "hieEventCount": 1204,
    "topFacilities": [
      {
        "rank": 1,
        "facilityId": "KE-SHRF-D601602F-C9AC-4CC5-9347",
        "facilityName": "Aditmari UHC",
        "totalEnrollments": 1,
        "complianceRate": 100.0,
        "activeDeviations": 0,
        "totalEvents": 31,
        "outboundEvents": 0,
        "inboundEvents": 0,
        "patientsFromHIE": 1
      }
    ],
    "bottomFacilities": [
      {
        "rank": 1,
        "facilityId": "NCD Upazila",
        "facilityName": "NCD Upazila",
        "totalEnrollments": 2,
        "complianceRate": 39.3,
        "activeDeviations": 4,
        "totalEvents": 33,
        "outboundEvents": 0,
        "inboundEvents": 0,
        "patientsFromHIE": 0
      }
    ]
  }
}
```

`topFacilities`/`bottomFacilities` are each the top 3 / bottom 3 facilities by `complianceRate`, out of the facilities with a score (a facility with no steps is in neither) — same shape as `/v1/insights/facilities/ranking` (§9.1), unscoped by protocol (`protocolDefinitionId=null`).

### 15.2 GET `/v1/insights/dashboard/compliance-summary`

Patient/facility/practitioner compliance rollups for the Dashboard's metric-card rows, for the patients enrolled within `startDate`/`endDate`. The [Facility and County filters](#the-global-facility-and-county-filters) (`facilityId`, `county`) narrow it: the patients seen at a facility in the scope, the scope's facilities (as in the facility ranking) and its practitioners.

**Required Scope:** `dashboard:read`

**Response: `200 OK`**

```json
{
  "data": {
    "patients": {
      "trackedPatients": 17,
      "compliantPatients": 12,
      "nonCompliantPatients": 5,
      "complianceRate": 70.6
    },
    "facilities": {
      "trackedFacilities": 5,
      "scoredFacilities": 5,
      "above90": 3,
      "between75And90": 0,
      "below75": 2
    },
    "practitioners": {
      "trackedPractitioners": 4,
      "scoredPractitioners": 4,
      "above90": 2,
      "between75And90": 1,
      "below75": 1
    }
  }
}
```

`patients.compliantPatients`/`nonCompliantPatients` split on presence of any `deviation` row, same definition as everywhere else in this service (see [data-dictionary.md](data-dictionary.md) — deviation-based, not match-based).

`facilities`/`practitioners` bucket every facility/practitioner with a step compliance score (§9.1, §17.1) into `above90` (>90%), `between75And90` (75–90% inclusive), or `below75` (<75%). The three buckets are disjoint and sum to `scoredFacilities`/`scoredPractitioners`. `trackedFacilities`/`trackedPractitioners` also count those with no steps, which have no score and sit in no bucket.

### 15.3 GET `/v1/insights/dashboard/handoffs`

Deviations per hand-off: the protocol steps, configured in `cce.insights.handoffs.items`, that hand a patient on to the next team or facility, each a mandatory step with a time limit. Backs the Dashboard's **Referral Hand-off Deviations** row. **Not cached**: the counts change as events arrive, and the UI polls it (see `VITE_HANDOFF_POLLING_INTERVAL`).

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Required | Description |
|-----------|------|----------|-------------|
| `startDate` | ISO 8601 date-time | No | Hand-offs whose deadline (`due_date`) is on or after this time |
| `endDate` | ISO 8601 date-time | No | Hand-offs whose deadline is on or before this time |
| `facilityId` | String | No | Only the hand-offs of patients seen at that facility (see [Facility and County filters](#the-global-facility-and-county-filters)) |
| `county` | String | No | Only the hand-offs of patients seen at a facility of that county; `facilityId` wins when both are sent |

**Response: `200 OK`**: one entry per configured hand-off, in configuration order (zeros when it has none in the range).

```json
{
  "data": [
    {
      "key": "ecg-reviewed",
      "actionId": "ecg-review",
      "total": 14,
      "completed": 14,
      "onTime": 10,
      "completedLate": 4,
      "overdueOpen": 0,
      "pending": 0,
      "deviations": 4,
      "deviationRate": 28.6,
      "medianMinutes": 3.9
    }
  ]
}
```

| Field | Meaning |
|-------|---------|
| `key` | The hand-off's stable id from the configuration. The UI names and describes the card by it, like its other dashboard cards; the service returns no display text |
| `total` | Step instances of `actionId` with a deadline in the range |
| `onTime` / `completedLate` | Completed, with `sla_status` `MET` / `OVERDUE` or `MISSED` |
| `overdueOpen` | Not completed and already past the deadline |
| `pending` | Not completed, deadline not reached yet (not judged) |
| `deviations` | `completedLate + overdueOpen` |
| `deviationRate` | `deviations / (total - pending) * 100`, one decimal; `0` when nothing is judged yet |
| `medianMinutes` | Median time from the `fromActionId` step's completion to this step's completion, in the same step group; `null` when none can be measured |

Counts are hand-offs (step instances), not patients. A completed step with no SLA judgement (a step that had no deadline) is excluded.

**Configuration** (`application.yml`):

```yaml
cce:
  insights:
    handoffs:
      items:
        - key: ecg-reviewed              # stable id; the UI's name for the card is keyed by it
          actionId: ecg-review           # the step that completes the hand-off (must have a deadline in the protocol)
          fromActionId: ecg-confirmation # the step it starts from (for medianMinutes)
```

A hand-off is only counted when its step is `requiredBehavior: must` with a `relatedAction.offsetDuration` in the protocol; optional steps get no deadline and so never deviate.

---

## 16. All Protocols Compliance Summary

### 16.1 GET `/v1/insights/protocols/compliance-summary`

Returns compliance summary aggregated across all protocols in a single call. With `startDate`/`endDate`, only patients **enrolled** within the range (`protocol_instances.enrolled_at`) are counted, as in §1.1.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `facilityId` | String | — | Filter by facility |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |
| `startDate` | ISO 8601 | — | Count patients enrolled on or after this time (`enrolled_at`) |
| `endDate` | ISO 8601 | — | Count patients enrolled on or before this time (`enrolled_at`) |

**Response: `200 OK`**

```json
{
  "data": {
    "protocols": [
      {
        "protocolDefinitionId": "550e8400-...",
        "protocolCanonical": "http://openphc.org/fhir/PlanDefinition/anc-high-risk|2.1",
        "totalEnrollments": 248,
        "complianceRate": 0.72,
        "complianceCategory": "MODERATE"
      }
    ]
  }
}
```

---

## 17. Practitioner Rankings

### Practitioners

The practitioner ranking, `events/by-practitioner` and the patient timeline find a practitioner in an event the same way, by `PractitionerExtractor` (`service/PractitionerExtractor.java`). It reads the event's resource body and takes the first `Practitioner/...` reference in:

1. `participant[].individual` (Encounter);
2. `performer[]`, a Reference or one under `actor` (Observation, Consent, ServiceRequest, DiagnosticReport, Procedure, MedicationDispense, Immunization);
3. `requester` (MedicationRequest, ServiceRequest);
4. `asserter`, then `recorder` (Condition, AllergyIntolerance, Procedure);
5. `author`, an array or a single Reference (Composition, CarePlan).

The ranking and `events/by-practitioner` read the events of those resource types only: Encounter, Observation, Condition, AllergyIntolerance, Consent, ServiceRequest, MedicationRequest, MedicationDispense, Procedure, DiagnosticReport, Immunization, Composition and CarePlan. A practitioner's name is the `display` next to their reference, on any of their events; with none, clients show the ID without the `Practitioner/` prefix.

### 17.1 GET `/v1/insights/practitioners/ranking`

Rank practitioners by step compliance, patients served or event volume, or list them by name.

`complianceRate` is step compliance: steps `COMPLETED` with no deviation, out of all steps of the patients the practitioner saw, for their enrolments within `startDate`/`endDate`, as a percentage. It is `null` when there are no such steps. Ranked by `complianceRate`, practitioners with no score come after the scored ones, by name, with `rank` 0. With `rankBy=practitionerName` every practitioner is listed in name order (case-blind; the same name by `practitionerRef`) and keeps their compliance `rank`; `limit` applies after that order.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `rankBy` | String | `complianceRate` | Ranking criterion: `complianceRate`, `totalPatients`, `totalEvents`, or `practitionerName` (name order: `asc` A to Z, `desc` Z to A) |
| `order` | String | `desc` | Sort direction: `asc` or `desc` |
| `limit` | Integer | `50` | Page size |
| `startDate` | ISO 8601 | — | Start of date range |
| `endDate` | ISO 8601 | — | End of date range |
| `facilityId` | String | — | Filter by facility |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |

**Response: `200 OK`**

```json
{
  "data": [
    {
      "practitionerRef": "Practitioner/HLC-PRAC-2025-00005",
      "practitionerName": "Dr. Kwizera Emmanuel",
      "facilityId": "FAC-KGL-001",
      "facilityName": "Kicukiro Health Center",
      "complianceRate": 0.89,
      "deviationCount": 3,
      "totalPatients": 42,
      "complianceCategory": "COMPLIANT"
    }
  ]
}
```

`facilityId` is the facility on the practitioner's first event, `null` when their events carry none. `facilityName` is resolved as described in [Facility names](#facility-names).

---

## 18. Protocol Action Order

### 18.1 GET `/v1/insights/protocols/{protocolDefinitionId}/action-order`

Returns the ordered list of actions defined in the protocol PlanDefinition, with type and title extracted from the JSONB definition.

**Required Scope:** `dashboard:read`

**Path Parameters:**

| Parameter | Type | Description |
|-----------|------|-------------|
| `protocolDefinitionId` | UUID | Protocol definition ID |

**Response: `200 OK`**

```json
{
  "data": [
    {
      "actionId": "registration",
      "parentActionId": null,
      "stepOrder": 1,
      "requiredBehavior": "must",
      "type": null,
      "title": "Registration",
      "group": false
    },
    {
      "actionId": "visit",
      "parentActionId": null,
      "type": "step",
      "title": "Visit",
      "group": true
    },
    {
      "actionId": "anc-visit-1-referral-escalation",
      "parentActionId": "anc-visit-1-referral",
      "stepOrder": 8,
      "requiredBehavior": "could",
      "type": "fire-event",
      "title": "ANC Visit 1 Referral Escalation Notification",
      "group": false
    }
  ]
}
```

> **Note:** There is no `stepOrder` or `requiredBehavior` field — the response is exactly
> `actionId`, `parentActionId`, `type`, `title`, `group`, in the order actions appear in the
> `PlanDefinition.action[]` array. `group` is true for a step group (`groupingBehavior:
> logical-group`), such as a visit. A group has no step data of its own. Its steps name it as
> their `parentActionId`. `type` is extracted from `action.type.coding[0].code`
> in the protocol definition JSONB; actions with `type = "fire-event"` are intelligence
> actions (notifications/escalations). `title` is from `action.title`.

---

## 19. Deviation Intelligence Summary

### 19.1 GET `/v1/insights/deviations/intelligence-summary`

Returns intelligence delivery summary including total deviations, active intelligence actions, and delivery statistics.

**Required Scope:** `dashboard:read`

**Query Parameters:**

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `startDate` | ISO 8601 | — | Start of date range |
| `endDate` | ISO 8601 | — | End of date range |
| `facilityId` | String | — | Filter by facility |
| `county` | String | — | Filter by county: every facility whose county this is (see [Facility and County filters](#the-global-facility-and-county-filters)); `facilityId` wins when both are sent |

**Response: `200 OK`**

```json
{
  "data": {
    "totalDeviations": 145,
    "activeDeviations": 34,
    "resolvedDeviations": 111,
    "intelligenceActions": {
      "totalDeliveries": 89,
      "successfulDeliveries": 82,
      "failedDeliveries": 7
    }
  }
}
```
