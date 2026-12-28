package org.openphc.cce.insights.domain.repository;

import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.openphc.cce.insights.domain.entity.Deviation;
import org.openphc.cce.insights.domain.enums.DeviationType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.openphc.cce.insights.jooq.Tables.DEVIATIONS;
import static org.openphc.cce.insights.jooq.Tables.INBOUND_EVENT_LOGS;
import static org.openphc.cce.insights.jooq.Tables.PROTOCOL_INSTANCES;
import static org.openphc.cce.insights.jooq.Tables.STEP_INSTANCES;

@Repository
public class DeviationRepositoryImpl
        extends AbstractClickHouseRepository<Deviation, UUID>
        implements DeviationRepository {

    /** protocol_instance_id is no longer on deviations in 2.0.0 — {@link #deviationsWithInstance}
     *  derives it from the step, under the step table's column name. */
    private static final String DEV_PROTOCOL_INSTANCE_ID = STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName();

    public DeviationRepositoryImpl(DSLContext dsl) {
        super(dsl);
    }

    @Override
    protected String getTableName() {
        return DEVIATIONS.getName();
    }

    @Override
    protected Deviation fromRecord(Record r) {
        return toDeviation(r);
    }

    /** Global date filter on a {@link #deviationsWithOccurrence} alias {@code d}: its clinical occurred_at. */
    private static Condition occurredWithin(OffsetDateTime startDate, OffsetDateTime endDate) {
        return clinicalTimeWithin("d." + DEVIATION_OCCURRED_AT, startDate, endDate);
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // Result mappers
    // ══════════════════════════════════════════════════════════════════════════════

    private Deviation toDeviation(Record r) {
        DeviationType dt = null;
        try {
            String s = r.get(DEVIATIONS.DEVIATION_TYPE.getName(), String.class);
            if (s != null) dt = DeviationType.valueOf(s);
        } catch (Exception ignored) {}
        return Deviation.builder()
                .id(r.get(DEVIATIONS.ID.getName(), UUID.class))
                .protocolInstanceId(r.get(DEV_PROTOCOL_INSTANCE_ID, UUID.class))
                .stepInstanceId(r.get(DEVIATIONS.STEP_INSTANCE_ID.getName(), UUID.class))
                .deviationType(dt)
                .detectedAt(recordDateTime(r, DEVIATIONS.DETECTED_AT.getName()))
                .occurredAt(r.field(DEVIATION_OCCURRED_AT) != null ? recordDateTime(r, DEVIATION_OCCURRED_AT) : null)
                .metadata(r.get(DEVIATIONS.METADATA.getName(), String.class))
                .intelligenceEventId(parseUUID(r.get(DEVIATIONS.INTELLIGENCE_EVENT_ID.getName(), String.class)))
                .build();
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // Repository methods — full jOOQ DSL
    // ══════════════════════════════════════════════════════════════════════════════

    @Override
    public List<Deviation> findByProtocolInstanceId(UUID protocolInstanceId) {
        var d = deviationsWithInstance("d");
        return dsl.select(DSL.asterisk())
                  .from(d)
                  .where(DSL.condition(
                          "d." + DEV_PROTOCOL_INSTANCE_ID + " = toUUID(?)",
                          protocolInstanceId.toString()))
                  .fetch()
                  .map(this::toDeviation);
    }

    @Override
    public List<Deviation> findByProtocolInstanceIdIn(List<UUID> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        List<String> idStrings = ids.stream().map(UUID::toString).collect(java.util.stream.Collectors.toList());
        var d = deviationsWithOccurrence("d");
        List<Deviation> result = new java.util.ArrayList<>();
        for (List<String> chunk : chunkIds(idStrings)) {
            result.addAll(dsl.select(DSL.asterisk())
                    .from(d)
                    .where(DSL.field("d." + DEV_PROTOCOL_INSTANCE_ID).in(chunk))
                    .fetch()
                    .map(this::toDeviation));
        }
        return result;
    }

    @Override
    public List<Object[]> countDeviationsByProtocolInstanceIdIn(List<UUID> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        List<String> idStrings = ids.stream().map(UUID::toString).collect(java.util.stream.Collectors.toList());
        var d = deviationsWithInstance("d");
        // Grouped by the id the list filters on, so every group lies within one chunk.
        List<Object[]> result = new java.util.ArrayList<>();
        for (List<String> chunk : chunkIds(idStrings)) {
            result.addAll(dsl.select(
                        DSL.field("d." + DEV_PROTOCOL_INSTANCE_ID),
                        DSL.field("count()", Long.class).as("cnt")
                    )
                    .from(d)
                    .where(DSL.field("d." + DEV_PROTOCOL_INSTANCE_ID).in(chunk))
                    .groupBy(DSL.field("d." + DEV_PROTOCOL_INSTANCE_ID))
                    .fetch()
                    .map(r -> new Object[]{r.get(0, UUID.class), r.get(1, Long.class)}));
        }
        return result;
    }

    @Override
    public List<Object[]> findDeviationCountsByFacilityGroupedByProtocol(String facilityId, OffsetDateTime startDate, OffsetDateTime endDate) {
        var d  = deviationsWithInstance("d");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        var pf = finalAs(DSL.table("mv_patient_facility_latest"), "pf");   // one row per patient, as the MV intends
        String zeroUuid = "toUUID('00000000-0000-0000-0000-000000000000')";

        return dsl.select(
                    DSL.field("pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName()),
                    DSL.field("countIf(d.id != " + zeroUuid + ")", Long.class).as("deviation_count")
                )
                .from(pi)
                .join(pf).on(DSL.condition(
                        "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .leftJoin(d).on(DSL.condition(
                        "d." + DEV_PROTOCOL_INSTANCE_ID + " = pi.id"))
                .where(DSL.field("pf.facility_id").eq(facilityId))
                .and(enrolledWithin(startDate, endDate))
                .groupBy(DSL.field("pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName()))
                .fetch()
                .map(r -> new Object[]{r.get(0, String.class), r.get(1, Long.class)});
    }

    @Override
    public Page<Deviation> findByDeviationType(DeviationType type, Pageable pageable) {
        var d = deviationsWithInstance("d");
        var condition = DSL.field("d." + DEVIATIONS.DEVIATION_TYPE.getName()).eq(type.name());
        List<Deviation> content = dsl.select(DSL.asterisk())
                .from(d)
                .where(condition)
                .orderBy(DSL.field("d." + DEVIATIONS.DETECTED_AT.getName()).desc())
                .limit(pageable.getPageSize())
                .offset(pageable.getOffset())
                .fetch()
                .map(this::toDeviation);
        Long total = dsl.select(DSL.field("count()", Long.class))
                .from(d)
                .where(condition)
                .fetchOne(0, Long.class);
        return new PageImpl<>(content, pageable, total != null ? total : 0L);
    }

    @Override
    public List<Object[]> findFilteredDeviations(String deviationType, String facilityId,
                                                  UUID protocolDefinitionId, String patientId,
                                                  OffsetDateTime startDate, OffsetDateTime endDate,
                                                  int lim, int offset) {
        return dsl.select(
                    DSL.field("d." + DEVIATIONS.ID.getName()),
                    DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()),
                    DSL.field("d." + DEV_PROTOCOL_INSTANCE_ID),
                    DSL.field("pi." + "protocol_canonical"),
                    DSL.field("d." + DEVIATIONS.STEP_INSTANCE_ID.getName()),
                    DSL.field("si." + STEP_INSTANCES.ACTION_ID.getName()),
                    DSL.field("d." + DEVIATIONS.DEVIATION_TYPE.getName()),
                    DSL.field("d." + DEVIATIONS.DETECTED_AT.getName()).as(DEVIATIONS.DETECTED_AT.getName()),
                    DSL.field("pf.facility_id"),
                    DSL.field("d." + DEVIATION_OCCURRED_AT).as(DEVIATION_OCCURRED_AT))
                  .from(filteredDeviationsSource())
                  .where(filteredDeviationsCondition(deviationType, facilityId, protocolDefinitionId,
                          patientId, startDate, endDate))
                  // The id breaks occurred_at ties, so offset paging sees one fixed order and no
                  // deviation shows on two pages or none.
                  .orderBy(DSL.field("d." + DEVIATION_OCCURRED_AT).desc(),
                           DSL.field("d." + DEVIATIONS.ID.getName()).asc())
                  .limit(lim)
                  .offset(Math.max(offset, 0))
                  .fetch()
                  .map(r -> new Object[]{
                          r.get(0, String.class), r.get(1, String.class), r.get(2, String.class),
                          r.get(3, String.class), r.get(4, String.class), r.get(5, String.class),
                          r.get(6, String.class),
                          recordDateTime(r, DEVIATIONS.DETECTED_AT.getName()),
                          r.get(8, String.class),
                          recordDateTime(r, DEVIATION_OCCURRED_AT)});
    }

    @Override
    public long countFilteredDeviations(String deviationType, String facilityId,
                                        UUID protocolDefinitionId, String patientId,
                                        OffsetDateTime startDate, OffsetDateTime endDate) {
        Long total = dsl.select(DSL.field("count()", Long.class))
                .from(filteredDeviationsSource())
                .where(filteredDeviationsCondition(deviationType, facilityId, protocolDefinitionId,
                        patientId, startDate, endDate))
                .fetchOne(0, Long.class);
        return total != null ? total : 0L;
    }

    /** Deviations with their enrolment, step and the patient's latest facility: the deviations list's rows. */
    private Table<?> filteredDeviationsSource() {
        var d  = deviationsWithOccurrence("d");
        var pi = protocolInstancesWithCanonical("pi");
        var si = finalAs(STEP_INSTANCES, "si");
        var pf = finalAs(DSL.table("mv_patient_facility_latest"), "pf");   // one row per patient, as the MV intends
        return d.join(pi).on(DSL.condition("d." + DEV_PROTOCOL_INSTANCE_ID + " = pi.id"))
                .join(si).on(DSL.condition("d." + DEVIATIONS.STEP_INSTANCE_ID.getName() + " = si.id"))
                .leftJoin(pf).on(DSL.condition(
                        "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()));
    }

    /** The deviations list's filters; a blank filter matches every row. patientId matches part of the ID, case ignored. */
    private Condition filteredDeviationsCondition(String deviationType, String facilityId,
                                                  UUID protocolDefinitionId, String patientId,
                                                  OffsetDateTime startDate, OffsetDateTime endDate) {
        String dtype = str(deviationType);
        String fid   = str(facilityId);
        String pdid  = uuid(protocolDefinitionId);
        String pid   = str(patientId).trim();
        return DSL.condition("? = '' OR d." + DEVIATIONS.DEVIATION_TYPE.getName() + " = ?", dtype, dtype)
                  .and(DSL.condition("? = '' OR pf.facility_id = ?", fid, fid))
                  .and(DSL.condition(
                          "toUUIDOrNull(?) IS NULL OR pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() +
                          " = toUUIDOrNull(?)", pdid, pdid))
                  .and(DSL.condition(
                          "? = '' OR positionCaseInsensitiveUTF8(pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName() +
                          ", ?) > 0", pid, pid))
                  .and(occurredWithin(startDate, endDate));
    }

    @Override
    public List<Object[]> findDeviationTrends(String interval, OffsetDateTime startDate,
                                               OffsetDateTime endDate, String facilityId,
                                               String actionId) {
        String fid = str(facilityId);
        String aid = str(actionId);
        String periodExpr = dateTruncExpr(interval, "d." + DEVIATION_OCCURRED_AT);
        var d  = deviationsWithOccurrence("d");
        var si = finalAs(STEP_INSTANCES, "si");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        var pf = finalAs(DSL.table("mv_patient_facility_latest"), "pf");   // one row per patient, as the MV intends

        return dsl.select(
                    DSL.field(DSL.sql(periodExpr)).as("period"),
                    DSL.field("d." + DEVIATIONS.DEVIATION_TYPE.getName()),
                    DSL.field("count()", Long.class).as("cnt"))
                  .from(d)
                  .join(si).on(DSL.condition(
                          "d." + DEVIATIONS.STEP_INSTANCE_ID.getName() + " = si.id"))
                  .leftJoin(pi).on(DSL.condition(
                          "d." + DEV_PROTOCOL_INSTANCE_ID + " = pi.id"))
                  .leftJoin(pf).on(DSL.condition(
                          "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .where(occurredWithin(startDate, endDate))
                  .and(DSL.condition("? = '' OR pf.facility_id = ?", fid, fid))
                  .and(DSL.condition(
                          "? = '' OR si." + STEP_INSTANCES.ACTION_ID.getName() + " = ?", aid, aid))
                  .groupBy(
                          DSL.field(DSL.sql("period")),
                          DSL.field("d." + DEVIATIONS.DEVIATION_TYPE.getName()))
                  .orderBy(DSL.field(DSL.sql("period")))
                  .fetch()
                  .map(r -> new Object[]{r.value1(), r.get(1, String.class), r.value3()});
    }

    @Override
    public List<Object[]> findDeviationsByAction(UUID protocolDefId, OffsetDateTime startDate,
                                                  OffsetDateTime endDate) {
        String pid = uuid(protocolDefId);
        var d  = deviationsWithOccurrence("d");
        var si = finalAs(STEP_INSTANCES, "si");
        var pi = protocolInstancesWithCanonical("pi");

        return dsl.select(
                    DSL.field("si." + STEP_INSTANCES.ACTION_ID.getName()),
                    DSL.field("pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName()),
                    DSL.field("pi." + "protocol_canonical"),
                    DSL.field("count()", Long.class).as("total_deviations"),
                    DSL.field("countIf(d." + DEVIATIONS.DEVIATION_TYPE.getName() + " = 'OVERDUE')", Long.class).as("overdue_count"),
                    DSL.field("countIf(d." + DEVIATIONS.DEVIATION_TYPE.getName() + " = 'MISSED')", Long.class).as("missed_count"),
                    DSL.field("countIf(d." + DEVIATIONS.DEVIATION_TYPE.getName() + " = 'ORDER_VIOLATION')", Long.class).as("order_violation_count"),
                    DSL.field("uniq(pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName() + ")", Long.class).as("affected_patients"))
                  .from(d)
                  .join(si).on(DSL.condition(
                          "d." + DEVIATIONS.STEP_INSTANCE_ID.getName() + " = si.id"))
                  .join(pi).on(DSL.condition(
                          "d." + DEV_PROTOCOL_INSTANCE_ID + " = pi.id"))
                  .where(DSL.condition(
                          "toUUIDOrNull(?) IS NULL OR pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() +
                          " = toUUIDOrNull(?)", pid, pid))
                  .and(occurredWithin(startDate, endDate))
                  .groupBy(
                          DSL.field("si." + STEP_INSTANCES.ACTION_ID.getName()),
                          DSL.field("pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName()),
                          DSL.field("pi." + "protocol_canonical"))
                  .orderBy(DSL.field("total_deviations").desc())
                  .fetch()
                  .map(r -> new Object[]{
                          r.get(0, String.class), r.get(1, String.class), r.get(2, String.class),
                          r.get(3, Long.class), r.get(4, Long.class), r.get(5, Long.class),
                          r.get(6, Long.class), r.get(7, Long.class)});
    }

    @Override
    public List<Object[]> findResolutionRate(UUID protocolDefId, OffsetDateTime startDate,
                                             OffsetDateTime endDate) {
        String pid = uuid(protocolDefId);
        var d  = deviationsWithOccurrence("d");
        var si = finalAs(STEP_INSTANCES, "si");

        // Subquery: resolve IN clause against protocol_instances with FINAL if enabled.
        var piSubquery = dsl.select(DSL.field("id"))
                            .from(DSL.table(DSL.sql(PROTOCOL_INSTANCES.getName() + finalClause())))
                            .where(DSL.condition(
                                    PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUIDOrNull(?)", pid));

        return dsl.select(
                    DSL.field("countIf(si." + STEP_INSTANCES.STEP_STATUS.getName() + " = 'COMPLETED')", Long.class).as("resolved_count"),
                    // escalated = still outstanding and written off as MISSED (1.x: state MISSED)
                    DSL.field("countIf(si." + STEP_INSTANCES.STEP_STATUS.getName() + " = 'NOT_STARTED' AND si." +
                              STEP_INSTANCES.SLA_STATUS.getName() + " = 'MISSED')", Long.class).as("escalated_count"),
                    DSL.field("count()", Long.class).as("total_overdue"),
                    // clinical occurrence → completion (detected_at lags the clinical clock, so it can go negative)
                    DSL.field("avgIf(dateDiff('second', d." + DEVIATION_OCCURRED_AT +
                              ", si." + STEP_INSTANCES.COMPLETED_AT.getName() + ") / 86400.0" +
                              ", si." + STEP_INSTANCES.STEP_STATUS.getName() + " = 'COMPLETED')", Double.class).as("avg_days_to_resolve"))
                  .from(d)
                  .join(si).on(DSL.condition(
                          "d." + DEVIATIONS.STEP_INSTANCE_ID.getName() + " = si.id"))
                  .where(DSL.field("d." + DEVIATIONS.DEVIATION_TYPE.getName()).eq("OVERDUE"))
                  .and(DSL.condition("toUUIDOrNull(?) IS NULL", pid)
                      .or(DSL.field("d." + DEV_PROTOCOL_INSTANCE_ID).in(piSubquery)))
                  .and(occurredWithin(startDate, endDate))
                  .fetch()
                  .map(r -> new Object[]{r.value1(), r.value2(), r.value3(), r.value4()});
    }

    @Override
    public List<Object[]> countByTypeSince(OffsetDateTime since) {
        var d = deviationsWithOccurrence("d");
        return dsl.select(
                    DSL.field("d." + DEVIATIONS.DEVIATION_TYPE.getName()),
                    DSL.field("count()", Long.class))
                  .from(d)
                  .where(occurredWithin(since, null))
                  .groupBy(DSL.field("d." + DEVIATIONS.DEVIATION_TYPE.getName()))
                  .fetch()
                  .map(r -> new Object[]{r.get(0, String.class), r.get(1, Long.class)});
    }

    @Override
    public List<Object[]> countByTypeInRange(OffsetDateTime startDate, OffsetDateTime endDate,
                                             String facilityId) {
        String fid = str(facilityId);
        var d  = deviationsWithOccurrence("d");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        var pf = finalAs(DSL.table("mv_patient_facility_latest"), "pf");   // one row per patient, as the MV intends

        return dsl.select(
                    DSL.field("d." + DEVIATIONS.DEVIATION_TYPE.getName()),
                    DSL.field("count()", Long.class))
                  .from(d)
                  .join(pi).on(DSL.condition(
                          "d." + DEV_PROTOCOL_INSTANCE_ID + " = pi.id"))
                  .leftJoin(pf).on(DSL.condition(
                          "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .where(occurredWithin(startDate, endDate))
                  .and(DSL.condition("? = '' OR pf.facility_id = ?", fid, fid))
                  .groupBy(DSL.field("d." + DEVIATIONS.DEVIATION_TYPE.getName()))
                  .fetch()
                  .map(r -> new Object[]{r.get(0, String.class), r.get(1, Long.class)});
    }

    @Override
    public List<Object[]> findRepeatDeviationPatients(int minDeviations, String facilityId,
                                                       OffsetDateTime startDate,
                                                       OffsetDateTime endDate) {
        String fid = str(facilityId);
        var d  = deviationsWithOccurrence("d");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        var pf = finalAs(DSL.table("mv_patient_facility_latest"), "pf");   // one row per patient, as the MV intends

        return dsl.select(
                    DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()),
                    DSL.field("count()", Long.class).as("total_deviations"),
                    DSL.field("countIf(d." + DEVIATIONS.DEVIATION_TYPE.getName() + " = 'OVERDUE')", Long.class).as("overdue_count"),
                    DSL.field("countIf(d." + DEVIATIONS.DEVIATION_TYPE.getName() + " = 'MISSED')", Long.class).as("missed_count"),
                    DSL.field("countIf(d." + DEVIATIONS.DEVIATION_TYPE.getName() + " = 'ORDER_VIOLATION')", Long.class).as("order_violation_count"),
                    DSL.field("uniq(pi.id)", Long.class).as("affected_protocols"),
                    DSL.field("uniq(d." + DEVIATIONS.STEP_INSTANCE_ID.getName() + ")", Long.class).as("affected_steps"))
                  .from(d)
                  .join(pi).on(DSL.condition(
                          "d." + DEV_PROTOCOL_INSTANCE_ID + " = pi.id"))
                  .leftJoin(pf).on(DSL.condition(
                          "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .where(DSL.condition("? = '' OR pf.facility_id = ?", fid, fid))
                  .and(occurredWithin(startDate, endDate))
                  .groupBy(DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .having(DSL.field("count()", Long.class).ge((long) minDeviations))
                  .orderBy(DSL.field("total_deviations").desc())
                  .fetch()
                  .map(r -> new Object[]{
                          r.get(0, String.class), r.get(1, Long.class), r.get(2, Long.class),
                          r.get(3, Long.class), r.get(4, Long.class), r.get(5, Long.class),
                          r.get(6, Long.class)});
    }

    @Override
    public List<Object[]> countDeviationsByFacility(UUID protocolDefinitionId,
                                                    OffsetDateTime startDate, OffsetDateTime endDate) {
        String pid = protocolDefinitionId != null ? protocolDefinitionId.toString() : "";
        var d   = deviationsWithOccurrence("d");
        var pi  = finalAs(PROTOCOL_INSTANCES, "pi");
        var iel = finalAs(INBOUND_EVENT_LOGS, "iel");

        return dsl.select(
                    DSL.field("iel." + INBOUND_EVENT_LOGS.FACILITY_ID.getName()),
                    DSL.field("uniq(d." + DEVIATIONS.ID.getName() + ")", Long.class).as("deviation_count"))
                  .from(d)
                  .join(pi).on(DSL.condition(
                          "d." + DEV_PROTOCOL_INSTANCE_ID + " = pi.id"))
                  .join(iel).on(DSL.condition(
                          "iel." + INBOUND_EVENT_LOGS.SUBJECT.getName() + " = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .where(DSL.field("iel." + INBOUND_EVENT_LOGS.FACILITY_ID.getName()).ne(""))
                  .and(DSL.condition(
                          "toUUIDOrNull(?) IS NULL OR pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() +
                          " = toUUIDOrNull(?)", pid, pid))
                  .and(occurredWithin(startDate, endDate))
                  .groupBy(DSL.field("iel." + INBOUND_EVENT_LOGS.FACILITY_ID.getName()))
                  .fetch()
                  .map(r -> new Object[]{r.get(0, String.class), r.get(1, Long.class)});
    }

    @Override
    public long countDistinctPatientsWithDeviations(OffsetDateTime startDate, OffsetDateTime endDate) {
        var d  = deviationsWithInstance("d");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");

        // Exact, and over the same enrolled-within cohort as
        // ProtocolInstanceRepository#countDistinctPatientsEnrolledWithin — the caller subtracts the two.
        Long r = dsl.select(
                        DSL.field("uniqExact(pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName() + ")", Long.class))
                    .from(d)
                    .join(pi).on(DSL.condition(
                            "d." + DEV_PROTOCOL_INSTANCE_ID + " = pi.id"))
                    .where(enrolledWithin(startDate, endDate))
                    .fetchOne(0, Long.class);
        return r != null ? r : 0L;
    }

    @Override
    public Object[] aggregateDeviationMetrics(UUID protocolDefinitionId, OffsetDateTime startDate, OffsetDateTime endDate) {
        var d  = deviationsWithInstance("d");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        String devType  = "d." + DEVIATIONS.DEVIATION_TYPE.getName();
        String zeroUuid = "toUUID('00000000-0000-0000-0000-000000000000')";

        Table<?> perInstance = dsl.select(
                    DSL.field("pi.id"),
                    DSL.field("countIf(" + devType + " = 'OVERDUE')",         Long.class).as("overdue_devs"),
                    DSL.field("countIf(" + devType + " = 'MISSED')",          Long.class).as("missed_devs"),
                    DSL.field("countIf(" + devType + " = 'ORDER_VIOLATION')", Long.class).as("order_devs"),
                    DSL.field("countIf(d.id != " + zeroUuid + ")",            Long.class).as("total_devs")
                )
                .from(pi)
                .leftJoin(d).on(DSL.condition(
                        "d." + DEV_PROTOCOL_INSTANCE_ID + " = pi.id"))
                .where(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefinitionId.toString()))
                .and(enrolledWithin(startDate, endDate))
                .groupBy(DSL.field("pi.id"))
                .asTable("t");

        org.jooq.Record r = dsl.select(
                    DSL.field("countIf(t.total_devs = 0)", Long.class).as("compliant_patients"),
                    DSL.field("sum(t.total_devs)",          Long.class).as("total_deviations"),
                    DSL.field("sum(t.overdue_devs)",        Long.class).as("overdue_deviations"),
                    DSL.field("sum(t.missed_devs)",         Long.class).as("missed_deviations"),
                    DSL.field("sum(t.order_devs)",          Long.class).as("order_violation_deviations")
                )
                .from(perInstance)
                .fetchOne();
        return r != null ? r.intoArray() : new Object[]{0L, 0L, 0L, 0L, 0L};
    }

    @Override
    public Object[] aggregateDeviationMetricsByFacility(String facilityId, OffsetDateTime startDate, OffsetDateTime endDate) {
        var d  = deviationsWithInstance("d");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        var pf = finalAs(DSL.table("mv_patient_facility_latest"), "pf");   // one row per patient, as the MV intends
        String devType  = "d." + DEVIATIONS.DEVIATION_TYPE.getName();
        String zeroUuid = "toUUID('00000000-0000-0000-0000-000000000000')";

        Table<?> perInstance = dsl.select(
                    DSL.field("pi.id"),
                    DSL.field("countIf(" + devType + " = 'OVERDUE')",         Long.class).as("overdue_devs"),
                    DSL.field("countIf(" + devType + " = 'MISSED')",          Long.class).as("missed_devs"),
                    DSL.field("countIf(" + devType + " = 'ORDER_VIOLATION')", Long.class).as("order_devs"),
                    DSL.field("countIf(d.id != " + zeroUuid + ")",            Long.class).as("total_devs")
                )
                .from(pi)
                .join(pf).on(DSL.condition(
                        "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .leftJoin(d).on(DSL.condition(
                        "d." + DEV_PROTOCOL_INSTANCE_ID + " = pi.id"))
                .where(DSL.field("pf.facility_id").eq(facilityId))
                .and(enrolledWithin(startDate, endDate))
                .groupBy(DSL.field("pi.id"))
                .asTable("t");

        org.jooq.Record r = dsl.select(
                    DSL.field("countIf(t.total_devs = 0)", Long.class).as("compliant_patients"),
                    DSL.field("sum(t.total_devs)",          Long.class).as("total_deviations"),
                    DSL.field("sum(t.overdue_devs)",        Long.class).as("overdue_deviations"),
                    DSL.field("sum(t.missed_devs)",         Long.class).as("missed_deviations"),
                    DSL.field("sum(t.order_devs)",          Long.class).as("order_violation_deviations")
                )
                .from(perInstance)
                .fetchOne();
        return r != null ? r.intoArray() : new Object[]{0L, 0L, 0L, 0L, 0L};
    }

    @Override
    public Object[] aggregateDeviationMetricsByProtocolAndFacility(UUID protocolDefinitionId, String facilityId,
                                                                   OffsetDateTime startDate, OffsetDateTime endDate) {
        var d  = deviationsWithInstance("d");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        var pf = finalAs(DSL.table("mv_patient_facility_latest"), "pf");   // one row per patient, as the MV intends
        String devType  = "d." + DEVIATIONS.DEVIATION_TYPE.getName();
        String zeroUuid = "toUUID('00000000-0000-0000-0000-000000000000')";

        Table<?> perInstance = dsl.select(
                    DSL.field("pi.id"),
                    DSL.field("countIf(" + devType + " = 'OVERDUE')",         Long.class).as("overdue_devs"),
                    DSL.field("countIf(" + devType + " = 'MISSED')",          Long.class).as("missed_devs"),
                    DSL.field("countIf(" + devType + " = 'ORDER_VIOLATION')", Long.class).as("order_devs"),
                    DSL.field("countIf(d.id != " + zeroUuid + ")",            Long.class).as("total_devs")
                )
                .from(pi)
                .join(pf).on(DSL.condition(
                        "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .leftJoin(d).on(DSL.condition(
                        "d." + DEV_PROTOCOL_INSTANCE_ID + " = pi.id"))
                .where(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefinitionId.toString()))
                .and(DSL.field("pf.facility_id").eq(facilityId))
                .and(enrolledWithin(startDate, endDate))
                .groupBy(DSL.field("pi.id"))
                .asTable("t");

        org.jooq.Record r = dsl.select(
                    DSL.field("countIf(t.total_devs = 0)", Long.class).as("compliant_patients"),
                    DSL.field("sum(t.total_devs)",          Long.class).as("total_deviations"),
                    DSL.field("sum(t.overdue_devs)",        Long.class).as("overdue_deviations"),
                    DSL.field("sum(t.missed_devs)",         Long.class).as("missed_deviations"),
                    DSL.field("sum(t.order_devs)",          Long.class).as("order_violation_deviations")
                )
                .from(perInstance)
                .fetchOne();
        return r != null ? r.intoArray() : new Object[]{0L, 0L, 0L, 0L, 0L};
    }

    @Override
    public Object[] aggregateDeviationMetricsAll(OffsetDateTime startDate, OffsetDateTime endDate) {
        var d  = deviationsWithInstance("d");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        String devType  = "d." + DEVIATIONS.DEVIATION_TYPE.getName();
        String zeroUuid = "toUUID('00000000-0000-0000-0000-000000000000')";

        Table<?> perInstance = dsl.select(
                    DSL.field("pi.id"),
                    DSL.field("countIf(" + devType + " = 'OVERDUE')",         Long.class).as("overdue_devs"),
                    DSL.field("countIf(" + devType + " = 'MISSED')",          Long.class).as("missed_devs"),
                    DSL.field("countIf(" + devType + " = 'ORDER_VIOLATION')", Long.class).as("order_devs"),
                    DSL.field("countIf(d.id != " + zeroUuid + ")",            Long.class).as("total_devs")
                )
                .from(pi)
                .leftJoin(d).on(DSL.condition(
                        "d." + DEV_PROTOCOL_INSTANCE_ID + " = pi.id"))
                .where(enrolledWithin(startDate, endDate))
                .groupBy(DSL.field("pi.id"))
                .asTable("t");

        org.jooq.Record r = dsl.select(
                    DSL.field("countIf(t.total_devs = 0)", Long.class).as("compliant_patients"),
                    DSL.field("sum(t.total_devs)",          Long.class).as("total_deviations"),
                    DSL.field("sum(t.overdue_devs)",        Long.class).as("overdue_deviations"),
                    DSL.field("sum(t.missed_devs)",         Long.class).as("missed_deviations"),
                    DSL.field("sum(t.order_devs)",          Long.class).as("order_violation_deviations")
                )
                .from(perInstance)
                .fetchOne();
        return r != null ? r.intoArray() : new Object[]{0L, 0L, 0L, 0L, 0L};
    }
}
