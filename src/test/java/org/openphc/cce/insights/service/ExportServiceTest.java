package org.openphc.cce.insights.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.openphc.cce.insights.domain.entity.ProtocolInstance;
import org.openphc.cce.insights.domain.entity.StepInstance;
import org.openphc.cce.insights.domain.repository.ProtocolInstanceRepository;
import org.openphc.cce.insights.domain.repository.StepInstanceRepository;

/** The compliance export lists the enrolments its filters select. The repositories are mocked. */
class ExportServiceTest {

    private static final UUID PROTOCOL = UUID.randomUUID();
    private static final OffsetDateTime START = OffsetDateTime.parse("2026-01-01T00:00:00Z");
    private static final OffsetDateTime END = OffsetDateTime.parse("2026-06-30T23:59:59Z");

    private final ProtocolInstanceRepository protocolInstanceRepository = mock(ProtocolInstanceRepository.class);
    private final StepInstanceRepository stepInstanceRepository = mock(StepInstanceRepository.class);
    private final ExportService service = new ExportService(protocolInstanceRepository, stepInstanceRepository);

    private final UUID enrolment = UUID.randomUUID();
    private final UUID enrolmentWithoutSteps = UUID.randomUUID();

    ExportServiceTest() {
        when(protocolInstanceRepository.findForComplianceExport(PROTOCOL, "FAC-1", START, END)).thenReturn(List.of(
                ProtocolInstance.builder().id(enrolment).patientId("P-1").protocolCanonical("http://x|1").build(),
                ProtocolInstance.builder().id(enrolmentWithoutSteps).patientId("P-2").protocolCanonical("http://x|1").build()));
        when(stepInstanceRepository.findForComplianceExport(PROTOCOL, "FAC-1", START, END)).thenReturn(List.of(
                StepInstance.builder().id(UUID.randomUUID()).protocolInstanceId(enrolment).completedAt(END).build(),
                StepInstance.builder().id(UUID.randomUUID()).protocolInstanceId(enrolment).build()));
    }

    @Test
    void jsonExportPassesProtocolFacilityAndDatesToTheEnrolmentQuery() {
        List<Map<String, Object>> rows = service.exportComplianceJson(PROTOCOL, "FAC-1", START, END);

        verify(protocolInstanceRepository).findForComplianceExport(PROTOCOL, "FAC-1", START, END);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("patientId", "P-1").containsEntry("totalSteps", 2L)
                .containsEntry("completedSteps", 1L);
    }

    @Test
    void stepsAreReadInOneQueryWithTheSameFiltersNotByIdList() {
        service.exportComplianceJson(PROTOCOL, "FAC-1", START, END);
        service.writeComplianceCsv(PROTOCOL, "FAC-1", START, END, new ByteArrayOutputStream());

        // Once per export: one query, however many enrolments there are.
        verify(stepInstanceRepository, times(2)).findForComplianceExport(PROTOCOL, "FAC-1", START, END);
        verify(stepInstanceRepository, never()).findByProtocolInstanceIdIn(any());
    }

    @Test
    void anEnrolmentWithNoStepsIsListedWithZeroCounts() {
        List<Map<String, Object>> rows = service.exportComplianceJson(PROTOCOL, "FAC-1", START, END);

        assertThat(rows.get(1)).containsEntry("patientId", "P-2").containsEntry("totalSteps", 0L)
                .containsEntry("completedSteps", 0L).containsEntry("complianceRate", 0.0);
    }

    @Test
    void stepsOfAnEnrolmentNotListedAreLeftOut() {
        UUID notListed = UUID.randomUUID();
        when(stepInstanceRepository.findForComplianceExport(PROTOCOL, "FAC-1", START, END)).thenReturn(List.of(
                StepInstance.builder().id(UUID.randomUUID()).protocolInstanceId(enrolment).build(),
                StepInstance.builder().id(UUID.randomUUID()).protocolInstanceId(notListed).build()));

        List<Map<String, Object>> rows = service.exportComplianceJson(PROTOCOL, "FAC-1", START, END);

        assertThat(rows).extracting(row -> row.get("totalSteps")).containsExactly(1L, 0L);
    }

    @Test
    void csvExportPassesProtocolFacilityAndDatesToTheEnrolmentQuery() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        service.writeComplianceCsv(PROTOCOL, "FAC-1", START, END, out);

        verify(protocolInstanceRepository).findForComplianceExport(PROTOCOL, "FAC-1", START, END);
        List<String> lines = out.toString(StandardCharsets.UTF_8).lines().toList();
        assertThat(lines).hasSize(3);
        assertThat(lines.get(1)).startsWith("P-1,http://x|1,");
    }
}
