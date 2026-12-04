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

    private static final List<Integer> bindCounts = new CopyOnWriteArrayList<>();
    private static final DSLContext dsl = DSL.using(new MockConnection(ctx -> {
        bindCounts.add(ctx.bindings().length);
        return new MockResult[]{new MockResult(0, DSL.using(SQLDialect.DEFAULT).newResult(DSL.field("id")))};
    }), SQLDialect.DEFAULT);

    /** Each lookup, as a call on a given list of ids. */
    static Stream<Arguments> lookups() {
        var protocolInstances = new ProtocolInstanceRepositoryImpl(dsl);
        var deviations = new DeviationRepositoryImpl(dsl);
        var steps = new StepInstanceRepositoryImpl(dsl);
        var events = new MatcherEventLogRepositoryImpl(dsl);
        return Stream.of(
                Arguments.of("findAllById", (Consumer<List<UUID>>) protocolInstances::findAllById),
                Arguments.of("deviations findByProtocolInstanceIdIn", (Consumer<List<UUID>>) deviations::findByProtocolInstanceIdIn),
                Arguments.of("countDeviationsByProtocolInstanceIdIn", (Consumer<List<UUID>>) ids ->
                        deviations.countDeviationsByProtocolInstanceIdIn(ids, null, null)),
                Arguments.of("findDeviationTypesByInstanceIdIn", (Consumer<List<UUID>>) ids ->
                        deviations.findDeviationTypesByInstanceIdIn(ids, null, null)),
                Arguments.of("findByMatcherEventIds", (Consumer<List<UUID>>) events::findByMatcherEventIds),
                Arguments.of("steps findByProtocolInstanceIdIn", (Consumer<List<UUID>>) steps::findByProtocolInstanceIdIn));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("lookups")
    void sendsTheIdsInChunks(String name, Consumer<List<UUID>> lookup) {
        assertThat(bindCountsPerQuery(lookup, IDS)).as("values bound per query, less the fixed ones")
                .containsExactly(1_000, 1_000, 500);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("lookups")
    void sendsAnExactMultipleInFullChunks(String name, Consumer<List<UUID>> lookup) {
        assertThat(bindCountsPerQuery(lookup, IDS.subList(0, 2_000))).as("values bound per query, less the fixed ones")
                .containsExactly(1_000, 1_000);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("lookups")
    void sendsNoQueryForNoIds(String name, Consumer<List<UUID>> lookup) {
        bindCounts.clear();

        lookup.accept(List.of());

        assertThat(bindCounts).as("queries sent").isEmpty();
    }

    /**
     * Runs the lookup on {@code ids} and returns the ids bound by each query it sent. Some queries
     * bind a few fixed values too; the first query carries a full chunk, so its excess is the fixed part.
     */
    private static List<Integer> bindCountsPerQuery(Consumer<List<UUID>> lookup, List<UUID> ids) {
        bindCounts.clear();

        lookup.accept(ids);

        int fixed = bindCounts.get(0) - 1_000;
        assertThat(fixed).as("fixed values bound per query").isBetween(0, 10);
        return bindCounts.stream().map(count -> count - fixed).toList();
    }
}
