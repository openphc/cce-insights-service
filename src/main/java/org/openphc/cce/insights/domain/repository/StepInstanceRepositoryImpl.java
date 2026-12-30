package org.openphc.cce.insights.domain.repository;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.openphc.cce.insights.domain.entity.StepInstance;
import org.openphc.cce.insights.domain.enums.SlaStatus;
import org.openphc.cce.insights.domain.enums.StepStatus;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.openphc.cce.insights.jooq.Tables.DEVIATIONS;
import static org.openphc.cce.insights.jooq.Tables.INBOUND_EVENT_LOGS;
import static org.openphc.cce.insights.jooq.Tables.PROTOCOL_INSTANCES;
import static org.openphc.cce.insights.jooq.Tables.STEP_GROUP_INSTANCES;
import static org.openphc.cce.insights.jooq.Tables.STEP_INSTANCES;

@Repository
public class StepInstanceRepositoryImpl
        extends AbstractClickHouseRepository<StepInstance, UUID>
        implements StepInstanceRepository {

    public StepInstanceRepositoryImpl(DSLContext dsl) {
        super(dsl);
    }

    @Override
    protected String getTableName() {
        return STEP_INSTANCES.getName();
    }

    @Override
    protected StepInstance fromRecord(Record r) {
        return toStepInstance(r);
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // ClickHouse aggregate function helpers
    // ══════════════════════════════════════════════════════════════════════════════

    private static Field<Long> uniq(String columnExpr) {
        return DSL.field("uniq(" + columnExpr + ")", Long.class);
    }

    private static Field<Long> uniqIf(String columnExpr, String condition) {
        return DSL.field("uniqIf(" + columnExpr + ", " + condition + ")", Long.class);
    }

    private static Field<Double> avgIf(String expression, String condition) {
        return DSL.field("avgIf(" + expression + ", " + condition + ")", Double.class);
    }

    private static Field<Double> medianIf(String expression, String condition) {
        return DSL.field("medianIf(" + expression + ", " + condition + ")", Double.class);
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // Reusable sub-query builders
    // ══════════════════════════════════════════════════════════════════════════════

    /**
     * Derives the "completed_steps" aggregate field — steps with step_status COMPLETED
     * that have no deviation record (1.x also counted SKIPPED, which 2.0.0 dropped). Uses a LEFT
     * JOIN on deviations (alias "d") rather than a subquery inside the aggregate, because
     * ClickHouse does not support subqueries inside aggregate function conditions (Code 62 syntax error).
     * The caller must add: LEFT JOIN finalAs(DEVIATIONS, "d") ON d.step_instance_id = si.id
     */
    private Field<Long> completedStepsAggregate(String stepAlias) {
        // ClickHouse LEFT JOIN on non-Nullable UUID columns returns the zero UUID (not NULL)
        // for unmatched rows, so isNull(d.id) is always false. Compare against zero UUID instead.
        return DSL.field(
                "uniqIf(" + stepAlias + ".id, " + stepAlias + "." + STEP_INSTANCES.STEP_STATUS.getName() +
                " = 'COMPLETED' AND d.id = toUUID('00000000-0000-0000-0000-000000000000'))",
                Long.class
        ).as("completed_steps");
    }

    /**
     * Subquery that returns distinct (subject, practitioner_ref) pairs from
     * inbound_event_logs — joined onto protocol instances to resolve practitioner info.
     */
    private Table<?> practitionerPairsSubquery() {
        var inboundEventLogs = finalAs(INBOUND_EVENT_LOGS, "iel");
        return dsl.select(
                    DSL.field("iel." + INBOUND_EVENT_LOGS.SUBJECT.getName()),
                    DSL.field("iel." + INBOUND_EVENT_LOGS.PRACTITIONER_REF.getName()))
                .from(inboundEventLogs)
                .where(DSL.field("iel." + INBOUND_EVENT_LOGS.PRACTITIONER_REF.getName()).ne(""))
                .groupBy(
                    DSL.field("iel." + INBOUND_EVENT_LOGS.SUBJECT.getName()),
                    DSL.field("iel." + INBOUND_EVENT_LOGS.PRACTITIONER_REF.getName()))
                .asTable("iel");
    }

    /**
     * Same as practitionerPairsSubquery() but with date-range and facility filters applied.
     * All filter values are passed as bind parameters — jOOQ handles parameterisation safely.
     */
    private Table<?> practitionerPairsSubqueryFiltered(OffsetDateTime startDate,
                                                        OffsetDateTime endDate,
                                                        String facilityId) {
        var inboundEventLogs = finalAs(INBOUND_EVENT_LOGS, "iel");
        return dsl.select(
                    DSL.field("iel." + INBOUND_EVENT_LOGS.SUBJECT.getName()),
                    DSL.field("iel." + INBOUND_EVENT_LOGS.PRACTITIONER_REF.getName()))
                .from(inboundEventLogs)
                .where(DSL.field("iel." + INBOUND_EVENT_LOGS.PRACTITIONER_REF.getName()).ne(""))
                .and(eventTimeWithin("iel", startDate, endDate))
                .and(atFacility("iel." + INBOUND_EVENT_LOGS.FACILITY_ID.getName(), facilityId))
                .groupBy(
                    DSL.field("iel." + INBOUND_EVENT_LOGS.SUBJECT.getName()),
                    DSL.field("iel." + INBOUND_EVENT_LOGS.PRACTITIONER_REF.getName()))
                .asTable("iel");
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // Result mappers
    // ══════════════════════════════════════════════════════════════════════════════

    /**
     * Maps a jOOQ Record to StepInstance.
     * Column names come directly from generated field metadata — no intermediate constants.
     * If a column is renamed in ClickHouse and generateJooq is re-run, the .getName()
     * call here breaks at compile time, surfacing the mismatch immediately.
     */
    private StepInstance toStepInstance(Record r) {
        StepStatus stepStatus = null;
        try { stepStatus = StepStatus.valueOf(r.get(STEP_INSTANCES.STEP_STATUS.getName(), String.class)); }
        catch (Exception ignored) {}

        // sla_status is '' until the Step SLA Service reaches a verdict — kept as null here.
        SlaStatus slaStatus = null;
        try {
            String slaStr = r.get(STEP_INSTANCES.SLA_STATUS.getName(), String.class);
            if (slaStr != null && !slaStr.isEmpty()) slaStatus = SlaStatus.valueOf(slaStr);
        } catch (Exception ignored) {}

        Integer repeatIdx = r.get(STEP_INSTANCES.REPEAT_INDEX.getName(), Integer.class);
        return StepInstance.builder()
                .id(r.get(STEP_INSTANCES.ID.getName(), UUID.class))
                .protocolInstanceId(r.get(STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName(), UUID.class))
                .actionId(r.get(STEP_INSTANCES.ACTION_ID.getName(), String.class))
                .stepGroupInstanceId(parseUUID(r.get(STEP_INSTANCES.STEP_GROUP_INSTANCE_ID.getName(), String.class)))
                .repeatIndex(repeatIdx != null ? repeatIdx : 0)
                .stepStatus(stepStatus)
                .slaStatus(slaStatus)
                .dueDate(recordDateTime(r, STEP_INSTANCES.DUE_DATE.getName()))
                .completedAt(recordDateTime(r, STEP_INSTANCES.COMPLETED_AT.getName()))
                .completedBySource(r.get(STEP_INSTANCES.COMPLETED_BY_SOURCE.getName(), String.class))
                .matchedEventId(parseUUID(r.get(STEP_INSTANCES.MATCHED_EVENT_ID.getName(), String.class)))
                .requiredBehavior(r.get(STEP_INSTANCES.REQUIRED_BEHAVIOR.getName(), String.class))
                .build();
    }

    /** Maps a step-analytics Record (11 columns) to Object[]. */
    private static Object[] toStepAnalyticsRow(Record r) {
        return new Object[]{
                r.get(STEP_INSTANCES.ACTION_ID.getName(), String.class),
                r.get("total_instances",         Long.class),
                r.get("completed_count",         Long.class),
                r.get("completed_on_time_count", Long.class),
                r.get("completed_late_count",    Long.class),
                r.get("overdue_count",           Long.class),
                r.get("missed_count",            Long.class),
                r.get("not_started_count",       Long.class),
                r.get("sla_unjudged_count",      Long.class),
                r.get("avg_days_to_complete",    Double.class),
                r.get("median_days_to_complete", Double.class),
                r.get("step_instance_count",     Long.class),
                r.get("completed_step_instance_count", Long.class)
        };
    }

    /**
     * Per-action patient counts shared by the two step-analytics queries (aliases si, pi).
     * 2.0.0 two-status model: step_status says whether the step was recorded, sla_status whether it
     * was on time. overdue/missed are SLA verdicts, so they include steps completed after the
     * threshold; completed_on_time = COMPLETED+MET, completed_late = COMPLETED+OVERDUE|MISSED.
     */
    private static List<Field<?>> stepAnalyticsFields() {
        String patient = "pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName();
        String status  = "si." + STEP_INSTANCES.STEP_STATUS.getName();
        String sla     = "si." + STEP_INSTANCES.SLA_STATUS.getName();
        String daysToComplete = "dateDiff('second', si.due_date, si.completed_at) / 86400.0";
        String wasCompleted   = status + " = 'COMPLETED' AND isNotNull(si.due_date)";
        return List.of(
                DSL.field("si." + STEP_INSTANCES.ACTION_ID.getName())
                   .as(STEP_INSTANCES.ACTION_ID.getName()),
                uniq(patient).as("total_instances"),
                uniqIf(patient, status + " = 'COMPLETED'").as("completed_count"),
                uniqIf(patient, status + " = 'COMPLETED' AND " + sla + " = 'MET'").as("completed_on_time_count"),
                uniqIf(patient, status + " = 'COMPLETED' AND " + sla + " IN ('OVERDUE','MISSED')").as("completed_late_count"),
                uniqIf(patient, sla + " = 'OVERDUE'").as("overdue_count"),
                uniqIf(patient, sla + " = 'MISSED'").as("missed_count"),
                uniqIf(patient, status + " = 'NOT_STARTED'").as("not_started_count"),
                uniqIf(patient, sla + " = ''").as("sla_unjudged_count"),
                avgIf(daysToComplete, wasCompleted).as("avg_days_to_complete"),
                medianIf(daysToComplete, wasCompleted).as("median_days_to_complete"),
                // Step instances rather than patients: a step in a group that repeats, such as one
                // visit per day, has one per visit.
                DSL.field("count()", Long.class).as("step_instance_count"),
                DSL.field("countIf(" + status + " = 'COMPLETED')", Long.class).as("completed_step_instance_count"));
    }

    /**
     * Step-metric aggregate shared by the aggregateStepMetrics* methods (aliases si, pi; si is
     * LEFT-joined, so a pi with no steps yields one row with step_status '' — every count below
     * excludes it). Column order = {@link StepInstanceRepository#aggregateStepMetrics}: the step_*
     * columns of mv_daily_compliance_kpis, then optional_recorded.
     *
     * <p>Only mandatory steps (required_behavior = 'must') are counted: they alone have an SLA and
     * are expected of every patient. An optional step gets a step instance only when it is recorded,
     * so it would always read completed and never judged; it is counted apart, in optional_recorded.
     * The enrolments count every enrolment, with mandatory steps or not.
     */
    private static List<Field<?>> stepMetricsFields() {
        String must   = "si." + STEP_INSTANCES.REQUIRED_BEHAVIOR.getName() + " = 'must' AND ";
        String status = "si." + STEP_INSTANCES.STEP_STATUS.getName();
        String sla    = "si." + STEP_INSTANCES.SLA_STATUS.getName();
        return List.of(
                DSL.field("countIf(" + must + status + " = 'COMPLETED')",                         Long.class).as("completed"),
                DSL.field("countIf(" + must + status + " = 'NOT_STARTED')",                       Long.class).as("not_started"),
                DSL.field("countIf(" + must + sla + " = 'MET')",                                  Long.class).as("sla_met"),
                DSL.field("countIf(" + must + sla + " = 'OVERDUE')",                              Long.class).as("sla_overdue"),
                DSL.field("countIf(" + must + sla + " = 'MISSED')",                               Long.class).as("sla_missed"),
                DSL.field("countIf(" + must + status + " != '' AND " + sla + " = '')",           Long.class).as("sla_unjudged"),
                DSL.field("countIf(" + must + status + " = 'COMPLETED' AND " + sla + " = 'MET')", Long.class).as("completed_on_time"),
                DSL.field("countIf(" + must + status + " = 'COMPLETED' AND " + sla + " IN ('OVERDUE','MISSED'))",
                                                                                                  Long.class).as("completed_late"),
                DSL.field("countIf(" + must + status + " != '')",                                 Long.class).as("total_steps"),
                DSL.field("uniq(pi.id)",                                                          Long.class).as("total_enrollments"),
                DSL.field("countIf(si." + STEP_INSTANCES.REQUIRED_BEHAVIOR.getName() + " != 'must' AND "
                        + status + " = 'COMPLETED')",                                             Long.class).as("optional_recorded"));
    }

    /** Maps a compliance Record (groupBy column, total_steps, completed_steps) to Object[]. */
    private static Object[] toComplianceRow(Record r, String groupByCol) {
        return new Object[]{
                r.get(groupByCol,        String.class),
                r.get("total_steps",     Long.class),
                r.get("completed_steps", Long.class)
        };
    }

    /** Maps a completion-funnel Record (action_id, reached, completed) to Object[]. */
    private static Object[] toFunnelRow(Record r) {
        return new Object[]{
                r.get(STEP_INSTANCES.ACTION_ID.getName(), String.class),
                r.get("reached_count",   Long.class),
                r.get("completed_count", Long.class)
        };
    }

    /** Maps a referral-event Record (facility_id, outbound, inbound) to Object[]. */
    private static Object[] toReferralRow(Record r) {
        return new Object[]{
                r.get("facility_id",     String.class),
                r.get("outbound_events", Long.class),
                r.get("inbound_events",  Long.class)
        };
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // Repository methods — full jOOQ DSL
    // ══════════════════════════════════════════════════════════════════════════════

    @Override
    public List<StepInstance> findByProtocolInstanceId(UUID protocolInstanceId) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        return dsl.select(DSL.asterisk())
                  .from(stepInstances)
                  .where(DSL.condition(
                          "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = toUUID(?)",
                          protocolInstanceId.toString()))
                  .fetch()
                  .map(this::toStepInstance);
    }

    @Override
    public List<StepInstance> findByProtocolInstanceIdIn(List<UUID> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        List<String> idStrings = ids.stream().map(UUID::toString).collect(java.util.stream.Collectors.toList());
        var si = finalAs(STEP_INSTANCES, "si");
        // One query per chunk: the compliance export passes every enrolment, and a single IN list of
        // thousands of UUIDs exceeds ClickHouse's max_query_size (the export answered 503).
        List<StepInstance> result = new java.util.ArrayList<>();
        for (List<String> chunk : chunkIds(idStrings)) {
            result.addAll(dsl.select(DSL.asterisk())
                    .from(si)
                    .where(DSL.field("si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName()).in(chunk))
                    .fetch()
                    .map(this::toStepInstance));
        }
        return result;
    }

    @Override
    public List<StepInstance> findForComplianceExport(UUID protocolDefinitionId, String facilityId,
                                                      OffsetDateTime startDate, OffsetDateTime endDate) {
        // One query with a sub-select, not one per chunk of enrolment ids: step_instances is sorted
        // by id, so each query on protocol_instance_id reads the whole table.
        var si = finalAs(STEP_INSTANCES, "si");
        var exportedEnrolments = dsl.select(DSL.field("pi." + PROTOCOL_INSTANCES.ID.getName()))
                .from(finalAs(PROTOCOL_INSTANCES, "pi"))
                .where(inComplianceExport(protocolDefinitionId, facilityId, startDate, endDate));
        return dsl.select(DSL.asterisk())
                  .from(si)
                  .where(DSL.field("si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName()).in(exportedEnrolments))
                  .fetch()
                  .map(this::toStepInstance);
    }

    @Override
    public List<Object[]> findProtocolStepMetricsByFacility(String facilityId, OffsetDateTime startDate, OffsetDateTime endDate) {
        var si = finalAs(STEP_INSTANCES, "si");
        var pi = protocolInstancesWithCanonical("pi");
        String status = "si." + STEP_INSTANCES.STEP_STATUS.getName();

        return dsl.select(
                    DSL.field("pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName()),
                    DSL.field("any(pi.protocol_canonical)").as("protocol_canonical"),
                    DSL.field("uniq(pi.id)", Long.class).as("enrollments"),
                    DSL.field("countIf(" + status + " != '')", Long.class).as("total_steps"),
                    DSL.field("countIf(" + status + " = 'COMPLETED')", Long.class).as("completed_steps")
                )
                .from(pi)
                .leftJoin(si).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .where(seenAtFacility("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(), facilityId))
                .and(enrolledWithin(startDate, endDate))
                .groupBy(DSL.field("pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName()))
                .fetch()
                .map(r -> new Object[]{
                        r.get(0, String.class),
                        r.get(1, String.class),
                        r.get(2, Long.class),
                        r.get(3, Long.class),
                        r.get(4, Long.class)
                });
    }

    @Override
    public List<StepInstance> findByProtocolInstanceIdOrderByDueDateAsc(UUID protocolInstanceId) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        return dsl.select(DSL.asterisk())
                  .from(stepInstances)
                  .where(DSL.condition(
                          "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = toUUID(?)",
                          protocolInstanceId.toString()))
                  .orderBy(DSL.field("si." + STEP_INSTANCES.DUE_DATE.getName()).asc())
                  .fetch()
                  .map(this::toStepInstance);
    }

    @Override
    public List<Object[]> countByProtocolInstanceIdGroupByStatus(UUID protocolInstanceId) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        return dsl.select(
                    DSL.field("si." + STEP_INSTANCES.STEP_STATUS.getName()),
                    DSL.field("si." + STEP_INSTANCES.SLA_STATUS.getName()),
                    DSL.count())
                  .from(stepInstances)
                  .where(DSL.condition(
                          "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = toUUID(?)",
                          protocolInstanceId.toString()))
                  .groupBy(
                          DSL.field("si." + STEP_INSTANCES.STEP_STATUS.getName()),
                          DSL.field("si." + STEP_INSTANCES.SLA_STATUS.getName()))
                  .fetch()
                  .map(r -> new Object[]{r.value1(), r.value2(), r.value3()});
    }

    @Override
    public List<Object[]> findSlaThresholdsByStepInstanceIdIn(List<UUID> stepInstanceIds) {
        if (stepInstanceIds == null || stepInstanceIds.isEmpty()) return List.of();
        List<String> idStrings = stepInstanceIds.stream().map(UUID::toString).collect(java.util.stream.Collectors.toList());
        List<Object[]> result = new java.util.ArrayList<>();
        for (List<String> chunk : chunkIds(idStrings)) {
            result.addAll(dsl.select(
                        DSL.field("sla.step_instance_id"),
                        DSL.field("sla.due_threshold").as("due_threshold"),
                        DSL.field("sla.missed_threshold").as("missed_threshold"))
                    .from(slaThresholds())
                    .where(DSL.field("sla.step_instance_id").in(chunk))
                    .fetch()
                    .map(r -> new Object[]{
                            parseUUID(r.get(0, String.class)),
                            recordDateTime(r, "due_threshold"),
                            recordDateTime(r, "missed_threshold")}));
        }
        return result;
    }

    @Override
    public List<Object[]> findStepAnalytics(UUID protocolDefId, OffsetDateTime startDate, OffsetDateTime endDate) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");

        return dsl.select(stepAnalyticsFields())
                .from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .where(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefId.toString()))
                .and(enrolledWithin(startDate, endDate))
                .groupBy(DSL.field("si." + STEP_INSTANCES.ACTION_ID.getName()))
                .fetch()
                .map(StepInstanceRepositoryImpl::toStepAnalyticsRow);
    }

    @Override
    public List<Object[]> findStepAnalyticsByFacility(UUID protocolDefId, String facilityId,
                                                      OffsetDateTime startDate, OffsetDateTime endDate) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");

        return dsl.select(stepAnalyticsFields())
                .from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .where(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefId.toString()))
                .and(seenAtFacility("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(), facilityId))
                .and(enrolledWithin(startDate, endDate))
                .groupBy(DSL.field("si." + STEP_INSTANCES.ACTION_ID.getName()))
                .fetch()
                .map(StepInstanceRepositoryImpl::toStepAnalyticsRow);
    }

    @Override
    public List<Object[]> findGroupInstanceProgress(UUID protocolDefId, String facilityId,
                                                    OffsetDateTime startDate, OffsetDateTime endDate) {
        var groupInstances = finalAs(STEP_GROUP_INSTANCES, "g");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");
        // Step instances per group instance, counting only the ones directly in it. The caller adds
        // those of the groups nested inside.
        var stepCounts = DSL.table(DSL.sql(
                "(SELECT step_group_instance_id AS gid, count() AS steps,"
                        + " countIf(step_status = 'COMPLETED') AS done"
                        + " FROM step_instances" + finalClause()
                        + " WHERE isNotNull(step_group_instance_id)"
                        + " AND protocol_instance_id IN (SELECT id FROM protocol_instances" + finalClause()
                        + " WHERE protocol_definition_id = toUUID(?))"
                        + " GROUP BY step_group_instance_id) sc", protocolDefId.toString()));

        var select = dsl.select(
                    DSL.field("toString(g.id)", String.class).as("group_instance_id"),
                    DSL.field("toString(g.parent_group_instance_id)", String.class).as("parent_group_instance_id"),
                    DSL.field("g.group_action_id", String.class).as("group_action_id"),
                    DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(), String.class).as("patient_id"),
                    DSL.field("isNotNull(g.completed_at)", Boolean.class).as("recorded_complete"),
                    DSL.field("sc.steps", Long.class).as("steps"),
                    DSL.field("sc.done", Long.class).as("done"))
                .from(groupInstances)
                .join(protocolInstances).on(DSL.condition("g.protocol_instance_id = pi.id"))
                .leftJoin(stepCounts).on(DSL.condition("sc.gid = g.id"));
        var query = select
                .where(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefId.toString()))
                .and(enrolledWithin(startDate, endDate))
                .and(seenAtFacility("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(), facilityId));
        return query.fetch().map(r -> new Object[]{
                parseUUID(r.get("group_instance_id", String.class)),
                parseUUID(r.get("parent_group_instance_id", String.class)),
                r.get("group_action_id", String.class),
                r.get("patient_id", String.class),
                Boolean.TRUE.equals(r.get("recorded_complete", Boolean.class)),
                r.get("steps", Long.class) != null ? r.get("steps", Long.class) : 0L,
                r.get("done", Long.class) != null ? r.get("done", Long.class) : 0L});
    }

    @Override
    public List<Object[]> findCompletionFunnel(UUID protocolDefId, OffsetDateTime startDate, OffsetDateTime endDate,
                                               String facilityId) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");

        return dsl.select(
                    DSL.field("si." + STEP_INSTANCES.ACTION_ID.getName())
                       .as(STEP_INSTANCES.ACTION_ID.getName()),
                    uniq("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()).as("reached_count"),
                    uniqIf("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(),
                            "si." + STEP_INSTANCES.STEP_STATUS.getName() + " = 'COMPLETED'").as("completed_count")
                )
                .from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .where(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefId.toString()))
                .and(enrolledWithin(startDate, endDate))
                .and(seenAtFacility("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(), facilityId))
                .groupBy(DSL.field("si." + STEP_INSTANCES.ACTION_ID.getName()))
                .fetch()
                .map(StepInstanceRepositoryImpl::toFunnelRow);
    }

    @Override
    public List<Object[]> findStepComplianceByFacility(UUID protocolDefinitionId,
                                                       OffsetDateTime startDate, OffsetDateTime endDate) {
        String pid = protocolDefinitionId != null ? protocolDefinitionId.toString() : "";
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");
        var patientFacility = patientFacilities("pf");
        var deviations = finalAs(DEVIATIONS, "d");

        return dsl.select(
                    DSL.field("pf.facility_id").as("facility_id"),
                    uniq("si.id").as("total_steps"),
                    completedStepsAggregate("si")
                )
                .from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .join(patientFacility).on(DSL.condition(
                        "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .leftJoin(deviations).on(DSL.condition("d.step_instance_id = si.id"))
                .where(DSL.field("pf.facility_id").ne(""))
                .and(DSL.condition(
                        "toUUIDOrNull(?) IS NULL OR pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() +
                        " = toUUIDOrNull(?)", pid, pid))
                .and(enrolledWithin(startDate, endDate))
                .groupBy(DSL.field("pf.facility_id"))
                .fetch()
                .map(r -> toComplianceRow(r, "facility_id"));
    }

    @Override
    public List<Object[]> findReferralEventCountsByFacility(UUID protocolDefinitionId,
                                                            OffsetDateTime startDate, OffsetDateTime endDate) {
        String pid = protocolDefinitionId != null ? protocolDefinitionId.toString() : "";
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");
        var patientFacility = patientFacilities("pf");
        String actionId = "si." + STEP_INSTANCES.ACTION_ID.getName();

        return dsl.select(
                    DSL.field("pf.facility_id").as("facility_id"),
                    DSL.field("uniqIf(si.id, endsWith(" + actionId + ", '-referral'))",
                            Long.class).as("outbound_events"),
                    DSL.field("uniqIf(si.id, endsWith(" + actionId + ", '-referral-ack'))",
                            Long.class).as("inbound_events")
                )
                .from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .join(patientFacility).on(DSL.condition(
                        "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .where(DSL.field("pf.facility_id").ne(""))
                .and(DSL.condition(
                        "(endsWith(" + actionId + ", '-referral') OR endsWith(" + actionId + ", '-referral-ack'))"))
                .and(DSL.field("si." + STEP_INSTANCES.STEP_STATUS.getName()).eq("COMPLETED"))
                .and(DSL.condition(
                        "toUUIDOrNull(?) IS NULL OR pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() +
                        " = toUUIDOrNull(?)", pid, pid))
                .and(clinicalTimeWithin("si." + STEP_INSTANCES.COMPLETED_AT.getName(), startDate, endDate))
                .groupBy(DSL.field("pf.facility_id"))
                .fetch()
                .map(StepInstanceRepositoryImpl::toReferralRow);
    }

    @Override
    public List<Object[]> findStepComplianceByPractitioner() {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");
        var practitionerPairs = practitionerPairsSubquery();
        var deviations = finalAs(DEVIATIONS, "d");

        return dsl.select(
                    DSL.field("iel.practitioner_ref").as("practitioner_ref"),
                    uniq("si.id").as("total_steps"),
                    completedStepsAggregate("si")
                )
                .from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .join(practitionerPairs).on(DSL.condition(
                        "iel.subject = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .leftJoin(deviations).on(DSL.condition("d.step_instance_id = si.id"))
                .where(DSL.field("iel.practitioner_ref").ne(""))
                .groupBy(DSL.field("iel.practitioner_ref"))
                .fetch()
                .map(r -> toComplianceRow(r, "practitioner_ref"));
    }

    @Override
    public List<Object[]> findStepComplianceByPractitionerFiltered(OffsetDateTime startDate,
                                                                    OffsetDateTime endDate,
                                                                    String facilityId) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");
        var practitionerPairs = practitionerPairsSubqueryFiltered(startDate, endDate, facilityId);
        var deviations = finalAs(DEVIATIONS, "d");

        return dsl.select(
                    DSL.field("iel.practitioner_ref").as("practitioner_ref"),
                    uniq("si.id").as("total_steps"),
                    completedStepsAggregate("si")
                )
                .from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .join(practitionerPairs).on(DSL.condition(
                        "iel.subject = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                .leftJoin(deviations).on(DSL.condition("d.step_instance_id = si.id"))
                .where(DSL.field("iel.practitioner_ref").ne(""))
                .groupBy(DSL.field("iel.practitioner_ref"))
                .fetch()
                .map(r -> toComplianceRow(r, "practitioner_ref"));
    }

    @Override
    public List<Object[]> findStepComplianceByPatientIds(List<String> patientIds,
                                                         OffsetDateTime startDate, OffsetDateTime endDate) {
        if (patientIds == null || patientIds.isEmpty()) return List.of();
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");
        var deviations = finalAs(DEVIATIONS, "d");

        // Grouped by the patient the list filters on, so every group lies within one chunk.
        List<Object[]> result = new java.util.ArrayList<>();
        for (List<String> chunk : chunkIds(patientIds)) {
            result.addAll(dsl.select(
                        DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()).as("patient_id"),
                        uniq("si.id").as("total_steps"),
                        completedStepsAggregate("si")
                    )
                    .from(stepInstances)
                    .join(protocolInstances).on(DSL.condition(
                            "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                    .leftJoin(deviations).on(DSL.condition("d.step_instance_id = si.id"))
                    .where(DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()).in(chunk))
                    .and(enrolledWithin(startDate, endDate))
                    .groupBy(DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                    .fetch()
                    .map(r -> toComplianceRow(r, "patient_id")));
        }
        return result;
    }

    @Override
    public List<Object[]> findAtRiskHotspotCounts(UUID protocolDefinitionId, OffsetDateTime startDate, OffsetDateTime endDate) {
        var stepInstances = finalAs(STEP_INSTANCES, "si");
        var protocolInstances = finalAs(PROTOCOL_INSTANCES, "pi");
        var patientFacility = patientFacilities("pf");
        String stepStatus = "si." + STEP_INSTANCES.STEP_STATUS.getName();
        String slaStatus = "si." + STEP_INSTANCES.SLA_STATUS.getName();
        String patientId = "pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName();

        // Outstanding steps only: a step completed late keeps its OVERDUE/MISSED verdict but no
        // longer puts the patient at risk (1.x: state MISSED / OVERDUE, never COMPLETED).
        var perPatient = dsl.select(
                    DSL.field("pf.facility_id").as("facility_id"),
                    DSL.field(patientId).as("patient_id"),
                    DSL.field("maxIf(1, " + stepStatus + " != 'COMPLETED' AND " + slaStatus + " = 'MISSED')",
                            Integer.class).as("has_missed"),
                    DSL.field("maxIf(1, " + stepStatus + " != 'COMPLETED' AND " + slaStatus + " = 'OVERDUE')",
                            Integer.class).as("has_overdue")
                )
                .from(stepInstances)
                .join(protocolInstances).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .join(patientFacility).on(DSL.condition("pf.patient_id = " + patientId))
                .where(DSL.field("pf.facility_id").ne(""))
                .and(enrolledWithin(startDate, endDate))
                // One protocol's enrolments when one is chosen; every protocol's otherwise
                .and(protocolDefinitionId == null ? DSL.noCondition() : DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefinitionId.toString()))
                .groupBy(DSL.field("pf.facility_id"), DSL.field(patientId))
                .asTable("per_patient");

        return dsl.select(
                    DSL.field("per_patient.facility_id", String.class).as("facility_id"),
                    DSL.field("countIf(per_patient.has_missed = 1)", Long.class).as("non_compliant"),
                    DSL.field("countIf(per_patient.has_missed = 0 AND per_patient.has_overdue = 1)", Long.class).as("at_risk"),
                    DSL.field("countIf(per_patient.has_missed = 0 AND per_patient.has_overdue = 0)", Long.class).as("on_track")
                )
                .from(perPatient)
                .groupBy(DSL.field("per_patient.facility_id"))
                .fetch()
                .map(r -> new Object[]{
                        r.get("facility_id", String.class),
                        r.get("non_compliant", Long.class),
                        r.get("at_risk", Long.class),
                        r.get("on_track", Long.class)
                });
    }

    @Override
    public Object[] aggregateStepMetrics(UUID protocolDefinitionId, OffsetDateTime startDate, OffsetDateTime endDate) {
        var si = finalAs(STEP_INSTANCES, "si");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");

        org.jooq.Record r = dsl.select(stepMetricsFields())
                .from(pi)
                .leftJoin(si).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .where(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefinitionId.toString()))
                .and(enrolledWithin(startDate, endDate))
                .fetchOne();
        return r != null ? r.intoArray() : new Object[]{0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L};
    }

    @Override
    public Object[] aggregateStepMetricsByFacility(String facilityId, OffsetDateTime startDate, OffsetDateTime endDate) {
        var si = finalAs(STEP_INSTANCES, "si");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");

        org.jooq.Record r = dsl.select(stepMetricsFields())
                .from(pi)
                .leftJoin(si).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .where(seenAtFacility("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(), facilityId))
                .and(enrolledWithin(startDate, endDate))
                .fetchOne();
        return r != null ? r.intoArray() : new Object[]{0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L};
    }

    @Override
    public Object[] aggregateStepMetricsByProtocolAndFacility(UUID protocolDefinitionId, String facilityId,
                                                              OffsetDateTime startDate, OffsetDateTime endDate) {
        var si = finalAs(STEP_INSTANCES, "si");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");

        org.jooq.Record r = dsl.select(stepMetricsFields())
                .from(pi)
                .leftJoin(si).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .where(DSL.condition(
                        "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                        protocolDefinitionId.toString()))
                .and(seenAtFacility("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(), facilityId))
                .and(enrolledWithin(startDate, endDate))
                .fetchOne();
        return r != null ? r.intoArray() : new Object[]{0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L};
    }

    @Override
    public Object[] aggregateStepMetricsAll(OffsetDateTime startDate, OffsetDateTime endDate) {
        var si = finalAs(STEP_INSTANCES, "si");
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");

        org.jooq.Record r = dsl.select(stepMetricsFields())
                .from(pi)
                .leftJoin(si).on(DSL.condition(
                        "si." + STEP_INSTANCES.PROTOCOL_INSTANCE_ID.getName() + " = pi.id"))
                .where(enrolledWithin(startDate, endDate))
                .fetchOne();
        return r != null ? r.intoArray() : new Object[]{0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L};
    }

    @Override
    public List<Object[]> findHandoffMetrics(List<String> actionIds, List<String> fromActionIds,
                                             OffsetDateTime startDate, OffsetDateTime endDate, String facilityId) {
        if (actionIds.isEmpty()) return List.of();
        List<Object> binds = new java.util.ArrayList<>();
        // The step each hand-off starts from: multiIf(si.action_id = ?, ?, ..., '')
        StringBuilder from = new StringBuilder("multiIf(");
        for (int i = 0; i < actionIds.size(); i++) {
            from.append("si.action_id = ?, ?, ");
            binds.add(actionIds.get(i));
            binds.add(fromActionIds.get(i) == null ? "" : fromActionIds.get(i));
        }
        from.append("'')");
        String in = String.join(", ", java.util.Collections.nCopies(actionIds.size(), "?"));
        binds.addAll(actionIds);
        binds.add(dtStart(startDate));
        binds.add(dtEnd(endDate));
        String fin = finalClause();
        // The facility scope, rendered by jOOQ with its values inlined (escaped), since this query binds with ?
        String atScope = facilityId == null || facilityId.isEmpty() ? ""
                : " AND si.protocol_instance_id IN (SELECT pi.id FROM protocol_instances pi" + fin + " WHERE "
                        + dsl.renderInlined(seenAtFacility("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(), facilityId)) + ")";
        String sql = "SELECT si.action_id,"
                + " count() AS total,"
                + " countIf(si.step_status = 'COMPLETED') AS completed,"
                + " countIf(si.step_status = 'COMPLETED' AND si.sla_status = 'MET') AS on_time,"
                + " countIf(si.step_status = 'COMPLETED' AND si.sla_status IN ('OVERDUE', 'MISSED')) AS completed_late,"
                + " countIf(si.step_status != 'COMPLETED' AND si.sla_status IN ('OVERDUE', 'MISSED')) AS overdue_open,"
                + " countIf(si.step_status != 'COMPLETED' AND (si.sla_status IS NULL OR si.sla_status = '')) AS pending,"
                + " medianIf(dateDiff('second', prev.completed_at, si.completed_at),"
                + "   si.step_status = 'COMPLETED' AND prev.completed_at IS NOT NULL"
                + "   AND si.completed_at >= prev.completed_at) AS median_seconds"
                + " FROM step_instances si" + fin
                + " LEFT JOIN (SELECT step_group_instance_id, action_id, max(completed_at) AS completed_at"
                + "   FROM step_instances" + fin
                + "   WHERE step_status = 'COMPLETED' GROUP BY step_group_instance_id, action_id) prev"
                + "   ON prev.step_group_instance_id = si.step_group_instance_id AND prev.action_id = " + from
                + " WHERE si.action_id IN (" + in + ")"
                + "   AND NOT (si.step_status = 'COMPLETED' AND (si.sla_status IS NULL OR si.sla_status = ''))"
                + "   AND si.due_date >= parseDateTime64BestEffort(?) AND si.due_date <= parseDateTime64BestEffort(?)"
                + atScope
                + " GROUP BY si.action_id";
        return dsl.resultQuery(sql, binds.toArray()).fetch().stream().map(org.jooq.Record::intoArray).toList();
    }
}
