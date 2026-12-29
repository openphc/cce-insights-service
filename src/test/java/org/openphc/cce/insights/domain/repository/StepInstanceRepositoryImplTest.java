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

/** The SQL the repository sends. A jOOQ mock connection records it and answers with no rows. */
class StepInstanceRepositoryImplTest {

    private final List<String> sql = new CopyOnWriteArrayList<>();
    private final List<List<Object>> bindings = new CopyOnWriteArrayList<>();
    private final DSLContext dsl = DSL.using(new MockConnection(ctx -> {
        sql.add(ctx.sql());
        bindings.add(Arrays.asList(ctx.bindings()));
        return new MockResult[]{new MockResult(0, DSL.using(SQLDialect.DEFAULT).newResult(DSL.field("id")))};
    }), SQLDialect.DEFAULT);
    private final StepInstanceRepositoryImpl steps = new StepInstanceRepositoryImpl(dsl);
    private final ProtocolInstanceRepositoryImpl enrolments = new ProtocolInstanceRepositoryImpl(dsl);

    @Test
    void complianceExportStepsAreReadInOneQueryThatSelectsTheEnrolmentsItself() {
        UUID protocol = UUID.randomUUID();
        OffsetDateTime start = OffsetDateTime.parse("2026-01-01T00:00:00Z");
        OffsetDateTime end = OffsetDateTime.parse("2026-06-30T23:59:59Z");

        steps.findForComplianceExport(protocol, "FAC-1", start, end);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .contains("si.protocol_instance_id in (select pi.id from ")
                .contains("\"protocol_instances\" \"pi\" where")
                .contains("pi.enrolled_at >= parseDateTime64BestEffort(?)")
                .contains("pi.enrolled_at <= parseDateTime64BestEffort(?)")
                .contains("pi.protocol_definition_id = toUUID(?)")
                .contains("pi.patient_id IN (SELECT subject FROM inbound_event_logs WHERE subject != '' AND facility_id != ''"
                        + " AND status != 'RECEIVED' AND (facility_id = ?))"));
        assertThat(bindings.get(0)).containsExactly(start.toString(), end.toString(), protocol.toString(), "FAC-1");
    }

    @Test
    void complianceExportStepsUseTheSameEnrolmentFiltersAsTheEnrolmentList() {
        UUID protocol = UUID.randomUUID();
        OffsetDateTime start = OffsetDateTime.parse("2026-01-01T00:00:00Z");

        enrolments.findForComplianceExport(protocol, "FAC-1", start, null);
        steps.findForComplianceExport(protocol, "FAC-1", start, null);

        assertThat(bindings).hasSize(2);
        assertThat(bindings.get(1)).isEqualTo(bindings.get(0));
        String enrolmentWhere = sql.get(0).substring(sql.get(0).indexOf(" where ") + " where ".length(),
                sql.get(0).indexOf(" order by "));
        assertThat(sql.get(1)).contains(enrolmentWhere);
    }

    @Test
    void complianceExportStepsWithoutFiltersCoverEveryEnrolment() {
        steps.findForComplianceExport(null, null, null, null);

        assertThat(sql).singleElement().satisfies(statement -> assertThat(statement)
                .doesNotContain("protocol_definition_id = toUUID")
                .doesNotContain("inbound_event_logs"));
    }

    @Test
    void hotspotsCountOneProtocolsEnrolmentsWhenOneIsChosen() {
        UUID protocol = UUID.randomUUID();

        steps.findAtRiskHotspotCounts(protocol, null, null);
        steps.findAtRiskHotspotCounts(null, null, null);

        assertThat(sql).hasSize(2);
        assertThat(sql.get(0)).contains("pi.protocol_definition_id = toUUID(?)");
        assertThat(bindings.get(0)).contains(protocol.toString());
        assertThat(sql.get(1)).doesNotContain("protocol_definition_id");
    }

    @Test
    void handoffsCountOnlyThePatientsSeenAtTheChosenFacility() {
        steps.findHandoffMetrics(List.of("consultation"), java.util.Arrays.asList((String) null), null, null, "FAC-1");
        steps.findHandoffMetrics(List.of("consultation"), java.util.Arrays.asList((String) null), null, null, null);

        assertThat(sql).hasSize(2);
        assertThat(sql.get(0)).contains("si.protocol_instance_id IN (SELECT pi.id FROM protocol_instances pi")
                .contains("pi.patient_id IN (SELECT subject FROM inbound_event_logs")
                .contains("facility_id = 'FAC-1'");
        assertThat(sql.get(1)).doesNotContain("protocol_instances");
    }
}
