package org.openphc.cce.insights.domain.repository;

import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** The SQL a patient's deviations are read with, with the clinical date each one happened. */
class DeviationOccurrenceSqlTest {

    private final List<String> sql = new CopyOnWriteArrayList<>();
    private final DSLContext dsl = DSL.using(new MockConnection(ctx -> {
        sql.add(ctx.sql());
        return new MockResult[]{new MockResult(0, DSL.using(SQLDialect.DEFAULT).newResult(DSL.field("id")))};
    }), SQLDialect.DEFAULT);
    private final DeviationRepositoryImpl deviations = new DeviationRepositoryImpl(dsl);

    @Test
    void aPatientsDeviationsCarryTheDateTheyHappened_asOnTheDeviationsPage() {
        deviations.findWithOccurrenceByProtocolInstanceIdIn(List.of(UUID.randomUUID()));

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                // Overdue: the due threshold; missed: the missed threshold; order violation: the step's
                // completion; then the step's due date, then detected_at.
                .contains("d.deviation_type = 'OVERDUE', sla.due_threshold")
                .contains("d.deviation_type = 'MISSED', sla.missed_threshold")
                .contains("d.deviation_type = 'ORDER_VIOLATION', si.completed_at")
                .contains("si.due_date, d.detected_at)")
                .contains("occurred_at")
                // A deviation whose step or thresholds are missing is still read.
                .contains("left outer join"));
    }

    @Test
    void noProtocolInstances_noQuery() {
        assertThat(deviations.findWithOccurrenceByProtocolInstanceIdIn(List.of())).isEmpty();
        assertThat(sql).isEmpty();
    }
}
