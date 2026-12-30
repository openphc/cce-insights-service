package org.openphc.cce.insights.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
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
    private final List<List<Object>> bindings = new CopyOnWriteArrayList<>();
    private final DSLContext dsl = DSL.using(new MockConnection(ctx -> {
        sql.add(ctx.sql());
        bindings.add(Arrays.asList(ctx.bindings()));
        DSLContext plain = DSL.using(SQLDialect.DEFAULT);
        return new MockResult[]{new MockResult(0, plain.newResult(
                DSL.field("a"), DSL.field("b"), DSL.field("c"), DSL.field("d")))};
    }), SQLDialect.DEFAULT);
    private final MatcherEventLogRepositoryImpl repository = new MatcherEventLogRepositoryImpl(dsl);

    @Test
    void anEventIsPairedWithTheInboundRowOfItsOwnSource() {
        // Sources reuse CloudEvents ids; joined on the id alone, such an event is counted twice.
        repository.countByResourceType(null, null, null, null);
        repository.countByFacility(null, null, null, null, null);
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
    void registeredFacilitiesAreReadFromTheFacilityTable() {
        repository.findRegisteredFacilities();

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .contains("from facility fac")
                .contains("fac.district_name")
                .contains("fac.facility_id <> ?"));
    }

    @Test
    void facilityCountsCanBeNarrowedToOneSource() {
        repository.countByFacility(null, "spice", null, null, null);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .doesNotContain("iel.facility_id = ?").contains("iel.source = ?"));
    }

    @Test
    void facilityCountsCanBeNarrowedToOneFacility() {
        repository.countByFacility("FAC-1", null, null, null, null);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .contains("(iel.facility_id = ?)").doesNotContain("FAC-1"));
        assertThat(bindings.get(0)).contains("FAC-1");
    }

    @Test
    void facilityCountsCanBeNarrowedToTheFacilitiesOfOneCounty() {
        repository.countByFacility(FacilityScope.of(null, "Garissa County"), null, null, null, null);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .contains("iel.facility_id IN (SELECT fac.facility_id FROM facility fac")
                .contains("WHERE fac.facility_id != '' AND lowerUTF8(trimBoth(fac.district_name)) = lowerUTF8(?))")
                .doesNotContain("Garissa"));
        assertThat(bindings.get(0)).contains("Garissa County").doesNotContain("county:Garissa County");
    }

    @Test
    void facilityCountsCanBeNarrowedToOneResourceType() {
        repository.countByFacility(null, null, "Encounter", null, null);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .contains("? = '' OR iel.resource_type = ?")
                .doesNotContain("Encounter"));
        assertThat(bindings.get(0)).containsSequence("Encounter", "Encounter");
    }

    @Test
    void facilityCountsCanBeNarrowedToTheFacilitiesWithNoCounty() {
        repository.countByFacility(FacilityScope.of(null, FacilityScope.NO_COUNTY), null, null, null, null);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .contains("iel.facility_id NOT IN (SELECT fac.facility_id FROM facility fac")
                .contains("WHERE fac.facility_id != '' AND trimBoth(fac.district_name) != '')")
                .doesNotContain("__none__"));
    }

    @Test
    void practitionerCandidatesCanBeNarrowedToOneResourceType() {
        repository.findPractitionerCandidateEvents(null, null, "FAC-1", "Encounter");

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .contains("? = '' OR iel.resource_type = ?")
                .doesNotContain("FAC-1"));
        assertThat(bindings.get(0)).containsSubsequence("FAC-1", "Encounter", "Encounter");
    }

    @Test
    void trendsCanBeNarrowedToOneResourceType() {
        repository.findEventTrends("week", null, null, "Encounter", null, null);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .contains("? = '' OR iel.resource_type = ?"));
        assertThat(bindings.get(0)).containsSequence("Encounter", "Encounter");
    }

    @Test
    void theSummaryStatusCountCountsTheEventsTheResourceTypeCountCounts() {
        repository.countResourceEventsByProcessingStatus(null, null, null, null);
        repository.countByResourceType(null, null, null, null);
        repository.countByProcessingStatus(null, null, null, null);

        String resourceTypeSet = "iel.resource_type <> ?";
        assertThat(sql.get(0)).contains(resourceTypeSet);
        assertThat(sql.get(1)).contains(resourceTypeSet);
        // The processing-quality view still counts every event the matcher logged.
        assertThat(sql.get(2)).doesNotContain("resource_type");
    }
}
