# CCE Insights Service

**Read-only compliance analytics API** for the Clinical Care Engine (CCE) platform. Provides 37 REST endpoints serving protocol adherence metrics, deviation analytics, event volume trends, ingestion pipeline monitoring, patient risk analysis, intelligence delivery tracking, and lookup/filter data for dashboards.

## Architecture

```
Analytics UI → CCE Gateway (OAuth) → CCE Insights Service → PostgreSQL (cce_collector)
```

| Component | Technology |
|-----------|------------|
| Language | Java 21 |
| Framework | Spring Boot 4.0.10 |
| Build | Gradle 9.9.3 |
| Database | PostgreSQL 16 (shared, read-only) |
| Caching | Caffeine (3-tier: lookups/analytics/metrics) |
| Observability | Micrometer + Prometheus |
| Testing | JUnit 6 + Testcontainers |

## Quick Start

```bash
# Build
./gradlew build -x test

# Run (requires PostgreSQL with cce_collector schema)
./gradlew bootRun

# Docker
docker compose up -d
```

## API Endpoints (37)

| Group | Endpoints | Path Prefix |
|-------|-----------|-------------|
| Compliance Summaries | 4 | `/v1/insights/protocols/`, `/v1/insights/facilities/` |
| Dashboard | 2 | `/v1/insights/dashboard/` |
| Patient Compliance | 5 | `/v1/insights/patients/` |
| Deviations | 4 | `/v1/insights/deviations/` |
| Intelligence | 1 | `/v1/insights/intelligence/` |
| Event Volume | 7 | `/v1/insights/events/` |
| Protocol Analytics | 5 | `/v1/insights/protocols/{id}/` |
| Facility Analytics | 1 | `/v1/insights/facilities/ranking` |
| Practitioner Analytics | 1 | `/v1/insights/practitioners/ranking` |
| Processing Quality | 1 | `/v1/insights/events/processing-quality` |
| Patient Risk | 2 | `/v1/insights/patients/` |
| Ingestion Analytics | 4 | `/v1/insights/ingestion/` |
| Lookups | 5 | `/v1/insights/lookups/` |
| Export | 1 | `/v1/insights/exports/` |

See [docs/api-reference.md](docs/api-reference.md) for full request/response schemas.

## Database Tables (Read-Only)

| Table | Owner |
|-------|-------|
| `protocol_definition` | Protocol Service |
| `protocol_instance` | Matcher Service |
| `step_instance` | Matcher Service (`step_status`) / Step SLA Service (`sla_status`) |
| `step_sla_state_transition` | Matcher Service (inserts) / Step SLA Service (processes) |
| `deviation` | Step SLA Service (`OVERDUE`, `MISSED`) / Matcher Service (`ORDER_VIOLATION`) |
| `matcher_event_log` (1.x `event_log` / `compliance_event_log`) | Matcher Service |
| `inbound_event` | Collector Service |
| `intelligence_delivery` | Intelligence Service |
| `receiver_adaptor` | Intelligence Service |
| `destination_adaptor_mapping` | Intelligence Service |

All of these are read from their ClickHouse copies in `cce_analytics` (Debezium CDC from PostgreSQL
`ccedb`; schema in `cce-data-pipeline/schema`). The 1.x Compliance Service was split into the
Protocol, Matcher and Step SLA services in CCE 2.0.0; see [docs/data-dictionary.md](docs/data-dictionary.md)
for the 2.0.0 `step_status` × `sla_status` step model.

## Documentation

| Document | Description |
|----------|-------------|
| [Architecture Overview](docs/architecture-overview.md) | System context, package structure, data access patterns |
| [API Reference](docs/api-reference.md) | All 37 endpoints with request/response schemas |
| [Data Dictionary](docs/data-dictionary.md) | Table schemas, enums, aggregation formulas |
| [Developer Setup](docs/developer-setup.md) | Prerequisites, configuration, testing |
| [Flow Diagrams](docs/flow-diagrams.md) | Mermaid sequence/flow diagrams for all subsystems |
| [Deployment Guide](docs/deployment-guide.md) | Docker, Kubernetes, bare-metal deployment |
| [Release Notes](RELEASE_NOTES.md) | Version history and changelog |

## Configuration

| Variable | Default | Description |
|----------|---------|-------------|
| `SERVER_PORT` | `8084` | HTTP port |
| `DB_HOST` | `localhost` | PostgreSQL host |
| `DB_PORT` | `5432` | PostgreSQL port |
| `DB_NAME` | `cce_collector` | Shared database |
| `DB_USERNAME` | `cce_user` | Database user |
| `DB_PASSWORD` | `cce_pass` | Database password |
| `DB_POOL_SIZE` | `10` | HikariCP pool size |
| `CACHE_TTL_LOOKUPS` | `60` | Lookup cache TTL (minutes) |
| `CACHE_TTL_ANALYTICS` | `30` | Analytics cache TTL (minutes) |
| `CACHE_TTL_METRICS` | `15` | Metrics cache TTL (minutes) |

## Testing

```bash
./gradlew test                  # Unit tests
./gradlew integrationTest       # Integration tests (Testcontainers)
./gradlew test jacocoTestReport # Coverage report
```

## Project Structure

```
src/main/java/org/openphc/cce/insights/
├── InsightsServiceApplication.java
├── config/           # CacheConfig, JpaConfig, MetricsConfig, ObservabilityConfig
├── domain/
│   ├── entity/       # 9 @Immutable JPA entities
│   ├── enums/        # 5 enums
│   └── repository/   # 9 repositories (ReadOnlyRepository base)
├── health/           # DatabaseHealthIndicator
├── service/          # 12 services + DateUtil utility
└── web/
    ├── controller/   # 14 REST controllers
    ├── dto/          # ~35 DTOs + ApiResponse
    └── GlobalExceptionHandler.java
```