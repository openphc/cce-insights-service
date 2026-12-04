package org.openphc.cce.insights.service;

import lombok.RequiredArgsConstructor;
import org.openphc.cce.insights.domain.entity.ProtocolInstance;
import org.openphc.cce.insights.domain.entity.StepInstance;
import org.openphc.cce.insights.domain.enums.SlaStatus;
import org.openphc.cce.insights.domain.repository.ProtocolInstanceRepository;
import org.openphc.cce.insights.domain.repository.StepInstanceRepository;
import org.springframework.stereotype.Service;

import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ExportService {

    private final ProtocolInstanceRepository protocolInstanceRepository;
    private final StepInstanceRepository stepInstanceRepository;

    public void writeComplianceCsv(UUID protocolDefinitionId, String facilityId,
                                     OffsetDateTime startDate, OffsetDateTime endDate,
                                     OutputStream outputStream) {
        PrintWriter writer = new PrintWriter(new OutputStreamWriter(outputStream, StandardCharsets.UTF_8));
        writer.println("patient_id,protocol_canonical,status,enrolled_at," +
                "total_steps,completed_steps,overdue_steps,missed_steps,compliance_rate");

        List<ProtocolInstance> instances = protocolInstanceRepository.findForComplianceExport(
                protocolDefinitionId, facilityId, startDate, endDate);

        Map<UUID, List<StepInstance>> stepsByInstance =
                stepsByEnrolment(protocolDefinitionId, facilityId, startDate, endDate);

        for (ProtocolInstance pi : instances) {
            List<StepInstance> steps = stepsByInstance.getOrDefault(pi.getId(), List.of());
            long total = steps.size();
            long completed = steps.stream().filter(s -> s.getCompletedAt() != null).count();
            // SLA verdicts, same as ComplianceSummaryDto.StepMetrics: a step completed late keeps its
            // OVERDUE / MISSED verdict, so it counts here as well as in completed.
            long overdue = steps.stream()
                    .filter(s -> s.getSlaStatus() == SlaStatus.OVERDUE).count();
            long missed = steps.stream()
                    .filter(s -> s.getSlaStatus() == SlaStatus.MISSED).count();
            double rate = total > 0 ? Math.round((double) completed / total * 100.0) / 100.0 : 0;

            writer.printf("%s,%s,%s,%s,%d,%d,%d,%d,%.2f%n",
                    escapeCsv(pi.getPatientId()),
                    escapeCsv(pi.getProtocolCanonical()),
                    pi.getStatus(),
                    pi.getEnrolledAt(),
                    total, completed, overdue, missed, rate);
        }
        writer.flush();
    }

    public List<Map<String, Object>> exportComplianceJson(UUID protocolDefinitionId, String facilityId,
                                                           OffsetDateTime startDate, OffsetDateTime endDate) {
        List<ProtocolInstance> instances = protocolInstanceRepository.findForComplianceExport(
                protocolDefinitionId, facilityId, startDate, endDate);

        Map<UUID, List<StepInstance>> stepsByInstance =
                stepsByEnrolment(protocolDefinitionId, facilityId, startDate, endDate);

        List<Map<String, Object>> results = new ArrayList<>();
        for (ProtocolInstance pi : instances) {
            List<StepInstance> steps = stepsByInstance.getOrDefault(pi.getId(), List.of());
            long total = steps.size();
            long completed = steps.stream().filter(s -> s.getCompletedAt() != null).count();
            // SLA verdicts, same as ComplianceSummaryDto.StepMetrics: a step completed late keeps its
            // OVERDUE / MISSED verdict, so it counts here as well as in completed.
            long overdue = steps.stream()
                    .filter(s -> s.getSlaStatus() == SlaStatus.OVERDUE).count();
            long missed = steps.stream()
                    .filter(s -> s.getSlaStatus() == SlaStatus.MISSED).count();
            double rate = total > 0 ? Math.round((double) completed / total * 100.0) / 100.0 : 0;

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("patientId", pi.getPatientId());
            row.put("protocolCanonical", pi.getProtocolCanonical());
            row.put("status", pi.getStatus());
            row.put("enrolledAt", pi.getEnrolledAt());
            row.put("totalSteps", total);
            row.put("completedSteps", completed);
            row.put("overdueSteps", overdue);
            row.put("missedSteps", missed);
            row.put("complianceRate", rate);
            results.add(row);
        }
        return results;
    }

    /**
     * The steps of the exported enrolments, by enrolment id. The repository selects the enrolments
     * with the same filters inside its query, so the steps match the enrolments listed.
     */
    private Map<UUID, List<StepInstance>> stepsByEnrolment(UUID protocolDefinitionId, String facilityId,
                                                           OffsetDateTime startDate, OffsetDateTime endDate) {
        return stepInstanceRepository.findForComplianceExport(protocolDefinitionId, facilityId, startDate, endDate)
                .stream()
                .collect(Collectors.groupingBy(StepInstance::getProtocolInstanceId));
    }

    private String escapeCsv(String value) {
        if (value == null) return "";
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }
}
