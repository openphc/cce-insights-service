package org.openphc.cce.insights.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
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
 * Every "matched by a protocol" cohort pairs an inbound event with its matcher row on
 * (cloudevents_id, source), like cce-data-pipeline's mv_daily_event_kpis. Sources reuse CloudEvents
 * ids: on the id alone, a patient joined the cohort when another source's event with the same id
 * was matched. A jOOQ mock connection records the SQL and answers with no rows.
 */
class MatchedCohortSqlTest {

    private static final String BY_ID_AND_SOURCE =
            "(iel.cloudevents_id, iel.source) IN (SELECT cel.cloudevents_id, cel.source FROM matcher_event_logs cel";
    private static final String BY_ID_ALONE = "iel.cloudevents_id IN (";

    private static final OffsetDateTime START = OffsetDateTime.parse("2026-01-01T00:00:00Z");
    private static final OffsetDateTime END = OffsetDateTime.parse("2026-06-30T23:59:59Z");

    private final List<String> sql = new CopyOnWriteArrayList<>();
    private final DSLContext dsl = DSL.using(new MockConnection(ctx -> {
        sql.add(ctx.sql());
        return new MockResult[]{new MockResult(0, DSL.using(SQLDialect.DEFAULT).newResult(DSL.field("a")))};
    }), SQLDialect.DEFAULT);

    private void assertEveryStatementPairsOnIdAndSource() {
        assertThat(sql).isNotEmpty().allSatisfy(statement -> assertThat(statement)
                .contains(BY_ID_AND_SOURCE)
                .contains("WHERE cel.processing_status = 'MATCHED')")
                .doesNotContain(BY_ID_ALONE));
    }

    @Test
    void dashboardTrackedPatients() {
        new InboundEventRepositoryImpl(dsl).countDistinctPatientsWithMatchedEvents("FAC-1", null, START, END);
        assertEveryStatementPairsOnIdAndSource();
    }

    @Test
    void complianceStepAnalytics() {
        new StepInstanceRepositoryImpl(dsl).findStepAnalytics(UUID.randomUUID(), "Gasabo", START, END);
        assertEveryStatementPairsOnIdAndSource();
    }

    @Test
    void facilityLeaderboardAndActivityDrillDown() {
        ProtocolInstanceRepositoryImpl enrolments = new ProtocolInstanceRepositoryImpl(dsl);
        enrolments.countPatientComplianceByFacility(START, END);
        enrolments.findByProtocolDefinitionIdWithActivityBetween(UUID.randomUUID(), START, END);
        assertThat(sql).hasSize(2);
        assertEveryStatementPairsOnIdAndSource();
    }

    @Test
    void nonCompliantAmongMatched() {
        new DeviationRepositoryImpl(dsl).countDistinctNonCompliantAmongMatched("FAC-1", null, START, END);
        assertEveryStatementPairsOnIdAndSource();
    }

    @Test
    void aPatientsReferralIsTheirOwnSourcesMatchedEvent() {
        new InboundEventRepositoryImpl(dsl).referralsReceivedByHIEByPatient(START, END);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .contains("SELECT cel.cloudevents_id AS cid, cel.source AS csource")
                .contains("GROUP BY cel.cloudevents_id, cel.source")
                .contains("rs.cid = iel.cloudevents_id AND rs.csource = iel.source"));
    }
}
