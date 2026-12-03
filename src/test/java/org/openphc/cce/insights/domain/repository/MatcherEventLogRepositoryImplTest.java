package org.openphc.cce.insights.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.Test;

/** The SQL the repository sends. A jOOQ mock connection records it and answers with no rows. */
class MatcherEventLogRepositoryImplTest {

    private static final String SAME_EVENT =
            "iel.cloudevents_id = cel.cloudevents_id AND iel.source = cel.source";

    private final List<String> sql = new CopyOnWriteArrayList<>();
    private final DSLContext dsl = DSL.using(new MockConnection(ctx -> {
        sql.add(ctx.sql());
        DSLContext plain = DSL.using(SQLDialect.DEFAULT);
        return new MockResult[]{new MockResult(0, plain.newResult(
                DSL.field("a"), DSL.field("b"), DSL.field("c"), DSL.field("d")))};
    }), SQLDialect.DEFAULT);
    private final MatcherEventLogRepositoryImpl repository = new MatcherEventLogRepositoryImpl(dsl);

    @Test
    void anEventIsPairedWithTheInboundRowOfItsOwnSource() {
        // Sources reuse CloudEvents ids; joined on the id alone, such an event is counted twice.
        repository.countByResourceType(null, null, null, null);
        repository.countByFacility(null, null);
        repository.findProcessingQualityBySource(null, null, null, null);

        assertThat(sql).hasSize(3).allSatisfy(statement -> assertThat(statement).contains(SAME_EVENT));
    }

    @Test
    void theProcessingStatusBreakdownCountsTheSameJoinedEventsAsTheOtherCounts() {
        repository.countByProcessingStatus(null, "spice", null, null);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .doesNotContainIgnoringCase("left outer join")
                .containsIgnoringCase("join")
                .contains(SAME_EVENT)
                .contains("iel.source = ?"));
    }

    @Test
    void facilityCountsCanBeNarrowedToOneSource() {
        repository.countByFacility(null, "spice", null, null);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .contains("iel.facility_id = ?").contains("iel.source = ?"));
    }
}
