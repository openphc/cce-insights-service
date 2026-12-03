package org.openphc.cce.insights.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Lookups by a list of ids send at most MAX_IN_CLAUSE_SIZE ids per query: one IN list of thousands of
 * UUIDs exceeds ClickHouse's max_query_size (256 KiB) and the request fails with a 503. None of these
 * queries sorts or pages across the whole list, and the grouped ones group by the listed id, so the
 * chunks' results add up to the unchunked result.
 */
class IdListChunkingTest {

    private static final List<UUID> IDS = Stream.generate(UUID::randomUUID).limit(2_500).toList();
    private static final List<String> ID_STRINGS = IDS.stream().map(UUID::toString).toList();

    private static final List<Integer> bindCounts = new CopyOnWriteArrayList<>();
    private static final DSLContext dsl = DSL.using(new MockConnection(ctx -> {
        bindCounts.add(ctx.bindings().length);
        return new MockResult[]{new MockResult(0, DSL.using(SQLDialect.DEFAULT).newResult(DSL.field("id")))};
    }), SQLDialect.DEFAULT);

    static Stream<Arguments> lookups() {
        var protocolInstances = new ProtocolInstanceRepositoryImpl(dsl);
        var deviations = new DeviationRepositoryImpl(dsl);
        var steps = new StepInstanceRepositoryImpl(dsl);
        var events = new MatcherEventLogRepositoryImpl(dsl);
        return Stream.of(
                Arguments.of("findAllById", (Consumer<Void>) v -> protocolInstances.findAllById(IDS)),
                Arguments.of("deviations findByProtocolInstanceIdIn", (Consumer<Void>) v -> deviations.findByProtocolInstanceIdIn(IDS)),
                Arguments.of("countDeviationsByProtocolInstanceIdIn", (Consumer<Void>) v -> deviations.countDeviationsByProtocolInstanceIdIn(IDS)),
                Arguments.of("findStepComplianceByPatientIds", (Consumer<Void>) v -> steps.findStepComplianceByPatientIds(ID_STRINGS)),
                Arguments.of("findByMatcherEventIds", (Consumer<Void>) v -> events.findByMatcherEventIds(IDS)),
                Arguments.of("steps findByProtocolInstanceIdIn", (Consumer<Void>) v -> steps.findByProtocolInstanceIdIn(IDS)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("lookups")
    void sendsTheIdsInChunks(String name, Consumer<Void> lookup) {
        bindCounts.clear();

        lookup.accept(null);

        // Some queries bind a few fixed values too; the ids are what differs between the chunks.
        int fixed = bindCounts.get(0) - 1_000;
        assertThat(bindCounts).as("values bound per query").containsExactly(1_000 + fixed, 1_000 + fixed, 500 + fixed);
        assertThat(fixed).isBetween(0, 10);
    }
}
