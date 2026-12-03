package org.openphc.cce.insights.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.Test;

/** The SQL the repository sends. A jOOQ mock connection records it and answers with no rows. */
class StepInstanceRepositoryImplTest {

    private final List<Integer> bindCounts = new CopyOnWriteArrayList<>();
    private final DSLContext dsl = DSL.using(new MockConnection(ctx -> {
        bindCounts.add(ctx.bindings().length);
        return new MockResult[]{new MockResult(0, DSL.using(SQLDialect.DEFAULT).newResult(DSL.field("id")))};
    }), SQLDialect.DEFAULT);
    private final StepInstanceRepositoryImpl repository = new StepInstanceRepositoryImpl(dsl);

    @Test
    void stepsOfManyEnrolmentsAreReadInChunksThatFitClickHousesQuerySize() {
        // The compliance export asks for the steps of every enrolment (20,590 on DEV). In one IN list
        // the query exceeded max_query_size (256 KiB) and the export answered 503.
        List<UUID> enrolments = Stream.generate(UUID::randomUUID).limit(2_500).toList();

        assertThat(repository.findByProtocolInstanceIdIn(enrolments)).isEmpty();

        assertThat(bindCounts).containsExactly(1_000, 1_000, 500);
    }
}
