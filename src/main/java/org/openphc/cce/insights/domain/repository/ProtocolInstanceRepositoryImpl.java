package org.openphc.cce.insights.domain.repository;

import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.openphc.cce.insights.domain.entity.ProtocolInstance;
import org.openphc.cce.insights.domain.enums.ProtocolInstanceStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.openphc.cce.insights.jooq.Tables.PROTOCOL_INSTANCES;

@Repository
public class ProtocolInstanceRepositoryImpl
        extends AbstractClickHouseRepository<ProtocolInstance, UUID>
        implements ProtocolInstanceRepository {

    public ProtocolInstanceRepositoryImpl(DSLContext dsl) {
        super(dsl);
    }

    @Override
    protected String getTableName() {
        return PROTOCOL_INSTANCES.getName();
    }

    @Override
    protected ProtocolInstance fromRecord(Record r) {
        return toProtocolInstance(r);
    }

    /** Derived column (see protocolInstancesWithCanonical) — 2.0.0 dropped protocol_instances.protocol_canonical. */
    private static final String PROTOCOL_CANONICAL = "protocol_canonical";

    /** The generic find* methods read protocol_instances with its canonical too. */
    @Override
    protected Table<?> baseTable() {
        return protocolInstancesWithCanonical("pi");
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // Result mappers
    // ══════════════════════════════════════════════════════════════════════════════

    private ProtocolInstance toProtocolInstance(Record r) {
        ProtocolInstanceStatus status = null;
        try {
            String s = r.get(PROTOCOL_INSTANCES.STATUS.getName(), String.class);
            if (s != null) status = ProtocolInstanceStatus.valueOf(s);
        } catch (Exception ignored) {}
        return ProtocolInstance.builder()
                .id(r.get(PROTOCOL_INSTANCES.ID.getName(), UUID.class))
                .protocolDefinitionId(r.get(PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName(), UUID.class))
                .patientId(r.get(PROTOCOL_INSTANCES.PATIENT_ID.getName(), String.class))
                .protocolCanonical(r.field(PROTOCOL_CANONICAL) != null ? r.get(PROTOCOL_CANONICAL, String.class) : null)
                .status(status)
                .enrolledAt(recordDateTime(r, PROTOCOL_INSTANCES.ENROLLED_AT.getName()))
                .createdAt(recordDateTime(r, PROTOCOL_INSTANCES.CREATED_AT.getName()))
                .updatedAt(recordDateTime(r, PROTOCOL_INSTANCES.UPDATED_AT.getName()))
                .build();
    }

    // ══════════════════════════════════════════════════════════════════════════════
    // Repository methods — full jOOQ DSL
    // ══════════════════════════════════════════════════════════════════════════════

    @Override
    public List<String> findDistinctPatientIds() {
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        return dsl.selectDistinct(DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .from(pi)
                  .orderBy(DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .fetch(0, String.class);
    }

    @Override
    public long countDistinctPatientsEnrolledWithin(OffsetDateTime startDate, OffsetDateTime endDate, String facilityId) {
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        Long r = dsl.select(DSL.field("uniqExact(pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName() + ")", Long.class))
                    .from(pi)
                    .where(enrolledWithin(startDate, endDate))
                    .and(seenAtFacility("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(), facilityId))
                    .fetchOne(0, Long.class);
        return r != null ? r : 0L;
    }

    @Override
    public List<Object[]> countEnrolmentsByFacility(UUID protocolDefinitionId,
                                                    OffsetDateTime startDate, OffsetDateTime endDate) {
        String pid = protocolDefinitionId != null ? protocolDefinitionId.toString() : "";
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        return dsl.select(
                    DSL.field("pf.facility_id"),
                    DSL.field("uniqExact(pi.id)", Long.class).as("enrolments"))
                  .from(pi)
                  .join(patientFacilities("pf")).on(DSL.condition(
                          "pf.patient_id = pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .where(DSL.condition(
                          "toUUIDOrNull(?) IS NULL OR pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() +
                          " = toUUIDOrNull(?)", pid, pid))
                  .and(enrolledWithin(startDate, endDate))
                  .groupBy(DSL.field("pf.facility_id"))
                  .fetch()
                  .map(r -> new Object[]{r.get(0, String.class), r.get(1, Long.class)});
    }

    @Override
    public List<ProtocolInstance> findByPatientId(String patientId) {
        var pi = protocolInstancesWithCanonical("pi");
        return dsl.select(DSL.asterisk())
                  .from(pi)
                  .where(DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()).eq(patientId))
                  .fetch()
                  .map(this::toProtocolInstance);
    }

    @Override
    public List<ProtocolInstance> findByProtocolDefinitionId(UUID protocolDefinitionId) {
        var pi = protocolInstancesWithCanonical("pi");
        return dsl.select(DSL.asterisk())
                  .from(pi)
                  .where(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                          protocolDefinitionId.toString()))
                  .fetch()
                  .map(this::toProtocolInstance);
    }

    @Override
    public List<ProtocolInstance> findForComplianceExport(UUID protocolDefinitionId, String facilityId,
                                                          OffsetDateTime startDate, OffsetDateTime endDate) {
        var pi = protocolInstancesWithCanonical("pi");
        return dsl.select(DSL.asterisk())
                  .from(pi)
                  .where(inComplianceExport(protocolDefinitionId, facilityId, startDate, endDate))
                  .orderBy(DSL.field("pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName()),
                           DSL.field("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName()))
                  .fetch()
                  .map(this::toProtocolInstance);
    }

    @Override
    public Page<ProtocolInstance> findByProtocolDefinitionId(UUID protocolDefinitionId,
                                                             OffsetDateTime startDate, OffsetDateTime endDate,
                                                             String facilityId, Pageable pageable) {
        var pi = protocolInstancesWithCanonical("pi");
        var condition = DSL.condition(
                "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                protocolDefinitionId.toString())
            .and(enrolledWithin(startDate, endDate))
            .and(seenAtFacility("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(), facilityId));
        List<ProtocolInstance> content = dsl.select(DSL.asterisk())
                .from(pi)
                .where(condition)
                // id breaks enrolled_at ties, so offset paging sees one fixed order and no row
                // shows on two pages or none.
                .orderBy(DSL.field("pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName()).desc(),
                         DSL.field("pi." + PROTOCOL_INSTANCES.ID.getName()).asc())
                .limit(pageable.getPageSize())
                .offset(pageable.getOffset())
                .fetch()
                .map(this::toProtocolInstance);
        long total = dsl.select(DSL.field("count()", Long.class))
                .from(pi)
                .where(condition)
                .fetchOne(0, Long.class);
        return new PageImpl<>(content, pageable, total);
    }

    @Override
    public List<Object[]> countByProtocolDefinitionIdGroupByStatus(UUID protocolDefId,
                                                                   OffsetDateTime startDate, OffsetDateTime endDate,
                                                                   String facilityId) {
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        return dsl.select(
                    DSL.field("pi." + PROTOCOL_INSTANCES.STATUS.getName()),
                    DSL.field("count()", Long.class))
                  .from(pi)
                  .where(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                          protocolDefId.toString()))
                  .and(enrolledWithin(startDate, endDate))
                  .and(seenAtFacility("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(), facilityId))
                  .groupBy(DSL.field("pi." + PROTOCOL_INSTANCES.STATUS.getName()))
                  .fetch()
                  .map(r -> new Object[]{r.value1(), r.value2()});
    }

    @Override
    public List<Object[]> findEnrollmentTrends(UUID protocolDefId, String interval,
                                               OffsetDateTime startDate, OffsetDateTime endDate,
                                               String facilityId) {
        var pi = finalAs(PROTOCOL_INSTANCES, "pi");
        String periodExpr = dateTruncExpr(interval, "pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName());
        return dsl.select(
                    DSL.field(DSL.sql(periodExpr)).as("period"),
                    DSL.field("count()", Long.class).as("enrollments"))
                  .from(pi)
                  .where(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                          protocolDefId.toString()))
                  .and(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName() + " >= parseDateTime64BestEffort(?)",
                          dtStart(startDate)))
                  .and(DSL.condition(
                          "pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName() + " <= parseDateTime64BestEffort(?)",
                          dtEnd(endDate)))
                  .and(seenAtFacility("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(), facilityId))
                  .groupBy(DSL.field(DSL.sql("period")))
                  .orderBy(DSL.field(DSL.sql("period")))
                  .fetch()
                  .map(r -> new Object[]{r.value1(), r.value2()});
    }

    @Override
    public Page<ProtocolInstance> findByProtocolDefinitionIdAndStatus(UUID protocolDefId,
                                                                       ProtocolInstanceStatus status,
                                                                       Pageable pageable) {
        var pi = protocolInstancesWithCanonical("pi");
        var condition = DSL.condition(
                "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                protocolDefId.toString())
            .and(DSL.field("pi." + PROTOCOL_INSTANCES.STATUS.getName()).eq(status.name()));
        List<ProtocolInstance> content = dsl.select(DSL.asterisk())
                .from(pi)
                .where(condition)
                // id breaks enrolled_at ties, so offset paging sees one fixed order and no row
                // shows on two pages or none.
                .orderBy(DSL.field("pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName()).desc(),
                         DSL.field("pi." + PROTOCOL_INSTANCES.ID.getName()).asc())
                .limit(pageable.getPageSize())
                .offset(pageable.getOffset())
                .fetch()
                .map(this::toProtocolInstance);
        long total = dsl.select(DSL.field("count()", Long.class))
                .from(pi)
                .where(condition)
                .fetchOne(0, Long.class);
        return new PageImpl<>(content, pageable, total);
    }

    @Override
    public Page<ProtocolInstance> findByProtocolDefinitionIdAndPatientIdContaining(UUID protocolDefId,
                                                                                    String patientId,
                                                                                    OffsetDateTime startDate,
                                                                                    OffsetDateTime endDate,
                                                                                    String facilityId,
                                                                                    Pageable pageable) {
        String pattern = "%" + patientId.toLowerCase() + "%";
        var pi = protocolInstancesWithCanonical("pi");
        var condition = DSL.condition(
                "pi." + PROTOCOL_INSTANCES.PROTOCOL_DEFINITION_ID.getName() + " = toUUID(?)",
                protocolDefId.toString())
            .and(DSL.condition(
                    "lower(pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName() + ") LIKE ?", pattern))
            .and(enrolledWithin(startDate, endDate))
            .and(seenAtFacility("pi." + PROTOCOL_INSTANCES.PATIENT_ID.getName(), facilityId));
        List<ProtocolInstance> content = dsl.select(DSL.asterisk())
                .from(pi)
                .where(condition)
                // id breaks enrolled_at ties, so offset paging sees one fixed order and no row
                // shows on two pages or none.
                .orderBy(DSL.field("pi." + PROTOCOL_INSTANCES.ENROLLED_AT.getName()).desc(),
                         DSL.field("pi." + PROTOCOL_INSTANCES.ID.getName()).asc())
                .limit(pageable.getPageSize())
                .offset(pageable.getOffset())
                .fetch()
                .map(this::toProtocolInstance);
        long total = dsl.select(DSL.field("count()", Long.class))
                .from(pi)
                .where(condition)
                .fetchOne(0, Long.class);
        return new PageImpl<>(content, pageable, total);
    }
}
