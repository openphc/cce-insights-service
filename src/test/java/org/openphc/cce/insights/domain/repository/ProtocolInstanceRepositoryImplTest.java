package org.openphc.cce.insights.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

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
import org.springframework.data.domain.PageRequest;

/** The SQL the repository sends. A jOOQ mock connection records it and answers with no rows. */
class ProtocolInstanceRepositoryImplTest {

    private final List<String> sql = new CopyOnWriteArrayList<>();
    private final List<List<Object>> bindings = new CopyOnWriteArrayList<>();
    private final DSLContext dsl = DSL.using(new MockConnection(ctx -> {
        sql.add(ctx.sql());
        bindings.add(Arrays.asList(ctx.bindings()));
        return new MockResult[]{new MockResult(0, DSL.using(SQLDialect.DEFAULT).newResult(DSL.field("id")))};
    }), SQLDialect.DEFAULT);
    private final ProtocolInstanceRepositoryImpl repository = new ProtocolInstanceRepositoryImpl(dsl);

    @Test
    void complianceExportAppliesEveryFilterLikeTheComplianceSummary() {
        UUID protocol = UUID.randomUUID();
        OffsetDateTime start = OffsetDateTime.parse("2026-01-01T00:00:00Z");
        OffsetDateTime end = OffsetDateTime.parse("2026-06-30T23:59:59Z");

        repository.findForComplianceExport(protocol, "FAC-1", start, end);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .contains("pi.enrolled_at >= parseDateTime64BestEffort(?)")
                .contains("pi.enrolled_at <= parseDateTime64BestEffort(?)")
                .contains("pi.protocol_definition_id = toUUID(?)")
                .contains("pi.patient_id IN (SELECT subject FROM inbound_event_logs WHERE subject != '' AND facility_id != ''"
                        + " AND status != 'RECEIVED' AND (facility_id = ?))"));
        assertThat(bindings.get(0)).containsExactly(start.toString(), end.toString(), protocol.toString(), "FAC-1");
    }

    @Test
    void thePatientListKeepsThePatientsSeenAtTheChosenFacility() {
        UUID protocol = UUID.randomUUID();

        // The mock has no count row, so building the page fails after the queries are sent.
        catchThrowable(() -> repository.findByProtocolDefinitionId(protocol, null, null, "FAC-1", PageRequest.of(0, 20)));
        catchThrowable(() -> repository.findByProtocolDefinitionIdAndPatientIdContaining(
                protocol, "hand", null, null, "FAC-1", PageRequest.of(0, 20)));

        // Each runs its page query and its count; all four keep the facility's patients.
        assertThat(sql).hasSize(4).allSatisfy(statement -> assertThat(statement)
                .contains("pi.patient_id IN (SELECT subject FROM inbound_event_logs WHERE subject != '' AND facility_id != ''"
                        + " AND status != 'RECEIVED' AND (facility_id = ?))"));
        assertThat(bindings).allSatisfy(values -> assertThat(values).contains("FAC-1"));
    }

    @Test
    void complianceExportWithoutFiltersListsEveryEnrolment() {
        repository.findForComplianceExport(null, null, null, null);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .doesNotContain("protocol_definition_id = toUUID")
                .doesNotContain("inbound_event_logs"));
    }
}
