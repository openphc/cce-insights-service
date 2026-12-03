package org.openphc.cce.insights.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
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

    ExportServiceTest() {
        when(protocolInstanceRepository.findForComplianceExport(PROTOCOL, "FAC-1", START, END)).thenReturn(List.of(
                ProtocolInstance.builder().id(enrolment).patientId("P-1").protocolCanonical("http://x|1").build()));
        when(stepInstanceRepository.findByProtocolInstanceIdIn(any())).thenReturn(List.of(
                StepInstance.builder().id(UUID.randomUUID()).protocolInstanceId(enrolment).completedAt(END).build(),
                StepInstance.builder().id(UUID.randomUUID()).protocolInstanceId(enrolment).build()));
    }

    @Test
    void jsonExportPassesProtocolFacilityAndDatesToTheEnrolmentQuery() {
        List<Map<String, Object>> rows = service.exportComplianceJson(PROTOCOL, "FAC-1", START, END);

        verify(protocolInstanceRepository).findForComplianceExport(PROTOCOL, "FAC-1", START, END);
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("patientId", "P-1").containsEntry("totalSteps", 2L)
                    .containsEntry("completedSteps", 1L);
        });
    }

    @Test
    void csvExportPassesProtocolFacilityAndDatesToTheEnrolmentQuery() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        service.writeComplianceCsv(PROTOCOL, "FAC-1", START, END, out);

        verify(protocolInstanceRepository).findForComplianceExport(PROTOCOL, "FAC-1", START, END);
        assertThat(out.toString(StandardCharsets.UTF_8).lines().toList()).hasSize(2)
                .last().asString().startsWith("P-1,http://x|1,");
    }
}
