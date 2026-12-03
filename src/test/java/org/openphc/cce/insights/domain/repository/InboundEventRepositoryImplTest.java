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
class InboundEventRepositoryImplTest {

    private final List<String> sql = new CopyOnWriteArrayList<>();
    private final DSLContext dsl = DSL.using(new MockConnection(ctx -> {
        sql.add(ctx.sql());
        return new MockResult[]{new MockResult(0, DSL.using(SQLDialect.DEFAULT).newResult(DSL.field("a"), DSL.field("b")))};
    }), SQLDialect.DEFAULT);
    private final InboundEventRepositoryImpl repository = new InboundEventRepositoryImpl(dsl);

    @Test
    void anEventCountsAsLostOnlyWhenTheMatcherHasNoEventWithItsIdAndSource() {
        // Sources reuse CloudEvents ids: matched on the id alone, a lost event counted as seen
        // whenever another source's event with that id reached the matcher.
        assertThat(repository.countPipelineLoss(null, null, null, null)).isZero();
        repository.findPipelineLossBySource(null, null, null, null);

        assertThat(sql).hasSize(2).allSatisfy(statement -> assertThat(statement).contains(
                "(iel.cloudevents_id, iel.source) NOT IN (SELECT cloudevents_id, source FROM matcher_event_logs"));
    }

    @Test
    void aZeroMatchEventIsPairedWithTheInboundRowOfItsOwnSource() {
        repository.findZeroMatchEvents(null, null, null, null);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .contains("iel.cloudevents_id = cel.cloudevents_id AND iel.source = cel.source"));
    }
}
