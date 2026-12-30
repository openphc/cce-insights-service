package org.openphc.cce.insights.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.Test;

/**
 * Every per-facility figure ties a patient to the facility IDs that sent their events, so the
 * facility ranking and the compliance page count the same enrolments. A jOOQ mock connection
 * records the SQL and answers with no rows.
 */
class FacilityAttributionSqlTest {

    /** The patients seen at one facility ID, as the compliance page filters them. */
    private static final String SEEN_AT_FACILITY =
            "pi.patient_id IN (SELECT subject FROM inbound_event_logs WHERE subject != '' AND facility_id != ''"
                    + " AND status != 'RECEIVED' AND (facility_id = ?))";
    /** Every (patient, facility ID) pair once, as the facility ranking groups them. */
    private static final String PATIENT_FACILITY_PAIRS =
            "(SELECT DISTINCT subject AS patient_id, facility_id AS facility_id FROM inbound_event_logs WHERE subject != ''"
                    + " AND facility_id != '' AND status != 'RECEIVED') pf";

    private final List<String> sql = new CopyOnWriteArrayList<>();
    private final List<List<Object>> bindings = new CopyOnWriteArrayList<>();
    private final DSLContext dsl = DSL.using(new MockConnection(ctx -> {
        sql.add(ctx.sql());
        bindings.add(Arrays.asList(ctx.bindings()));
        return new MockResult[]{new MockResult(0, DSL.using(SQLDialect.DEFAULT).newResult(DSL.field("id")))};
    }), SQLDialect.DEFAULT);
    private final StepInstanceRepositoryImpl steps = new StepInstanceRepositoryImpl(dsl);
    private final DeviationRepositoryImpl deviations = new DeviationRepositoryImpl(dsl);
    private final ProtocolInstanceRepositoryImpl enrolments = new ProtocolInstanceRepositoryImpl(dsl);

    private final UUID protocol = UUID.randomUUID();
    private final OffsetDateTime start = OffsetDateTime.parse("2026-09-23T00:00:00+03:00");
    private final OffsetDateTime end = OffsetDateTime.parse("2026-12-22T23:59:59+03:00");

    @Test
    void theTransactionCardsCountOnlyMandatorySteps() {
        steps.aggregateStepMetrics(protocol, start, end);
        steps.aggregateStepMetricsAll(start, end);

        assertThat(sql).hasSize(2).allSatisfy(statement -> assertThat(statement)
                // Every step count is of mandatory steps; the optional ones are counted apart.
                .contains("countIf(si.required_behavior = 'must' AND si.step_status = 'COMPLETED')")
                .contains("countIf(si.required_behavior = 'must' AND si.step_status != '')")
                .contains("countIf(si.required_behavior = 'must' AND si.sla_status = 'OVERDUE')")
                .contains("countIf(si.required_behavior != 'must' AND si.step_status = 'COMPLETED')")
                // Every enrolment still counts.
                .contains("uniq(pi.id)"));
    }

    @Test
    void theCompliancePageCountsThePatientsSeenAtTheFacilityId() {
        steps.aggregateStepMetricsByProtocolAndFacility(protocol, "FID-07-115006-4", start, end);
        deviations.aggregateDeviationMetricsByProtocolAndFacility(protocol, "FID-07-115006-4", start, end);

        assertThat(sql).hasSize(2).allSatisfy(statement -> assertThat(statement)
                .contains(SEEN_AT_FACILITY)
                .contains("pi.enrolled_at >= parseDateTime64BestEffort(?)")
                .doesNotContain("mv_patient_facility_latest"));
        assertThat(bindings).allSatisfy(values -> assertThat(values).contains("FID-07-115006-4"));
    }

    @Test
    void theFacilityRankingGroupsTheSameEnrolmentsByEveryFacilityIdThatSentThem() {
        enrolments.countEnrolmentsByFacility(protocol, start, end);
        steps.findStepComplianceByFacility(protocol, start, end);
        deviations.countDeviationsByFacility(protocol, start, end);

        assertThat(sql).hasSize(3).allSatisfy(statement -> assertThat(statement)
                .contains(PATIENT_FACILITY_PAIRS)
                .contains("pf.patient_id = pi.patient_id")
                .contains("pi.enrolled_at >= parseDateTime64BestEffort(?)")
                .contains("group by pf.facility_id")
                .doesNotContain("mv_patient_facility_latest"));
    }

    @Test
    void withNoFacilityTheFilterAddsNothing() {
        steps.findGroupInstanceProgress(protocol, null, start, end);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .doesNotContain("inbound_event_logs"));
    }
}
