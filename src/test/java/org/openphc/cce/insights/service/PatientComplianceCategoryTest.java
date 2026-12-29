package org.openphc.cce.insights.service;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openphc.cce.insights.domain.entity.ProtocolDefinition;
import org.openphc.cce.insights.domain.entity.ProtocolInstance;
import org.openphc.cce.insights.domain.entity.StepInstance;
import org.openphc.cce.insights.domain.enums.ProtocolInstanceStatus;
import org.openphc.cce.insights.domain.enums.SlaStatus;
import org.openphc.cce.insights.domain.enums.StepStatus;
import org.openphc.cce.insights.domain.repository.DeviationRepository;
import org.openphc.cce.insights.domain.repository.MatcherEventLogRepository;
import org.openphc.cce.insights.domain.repository.ProtocolDefinitionRepository;
import org.openphc.cce.insights.domain.repository.ProtocolInstanceRepository;
import org.openphc.cce.insights.domain.repository.StepInstanceRepository;
import org.openphc.cce.insights.web.dto.PatientComplianceDto;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The patient list's compliance category must agree with the dashboard tiles, which count a
 * patient with any deviation (overdue, missed or order violation) as non-compliant.
 */
class PatientComplianceCategoryTest {

    private static StepInstance step(StepStatus stepStatus, SlaStatus slaStatus) {
        return StepInstance.builder().id(UUID.randomUUID()).stepStatus(stepStatus).slaStatus(slaStatus).build();
    }

    @Nested
    class ComputeCategory {

        @Test
        void noDeviationAndNothingLateIsOnTrack() {
            List<StepInstance> steps = List.of(
                    step(StepStatus.COMPLETED, SlaStatus.MET),
                    step(StepStatus.NOT_STARTED, null));

            assertThat(ComplianceSummaryService.computeCategory(steps, 0)).isEqualTo("on_track");
        }

        @Test
        void orderViolationOnCompletedStepsIsNonCompliant() {
            // Every step completed or not yet due: only the deviation count shows the out-of-order step.
            List<StepInstance> steps = List.of(
                    step(StepStatus.COMPLETED, SlaStatus.MET),
                    step(StepStatus.NOT_STARTED, null),
                    step(StepStatus.NOT_STARTED, null));

            assertThat(ComplianceSummaryService.computeCategory(steps, 1)).isEqualTo("non_compliant");
        }

        @Test
        void outstandingMissedStepIsNonCompliantEvenBeforeItsDeviationIsRecorded() {
            List<StepInstance> steps = List.of(step(StepStatus.NOT_STARTED, SlaStatus.MISSED));

            assertThat(ComplianceSummaryService.computeCategory(steps, 0)).isEqualTo("non_compliant");
        }

        @Test
        void outstandingOverdueStepIsNonCompliant() {
            List<StepInstance> steps = List.of(step(StepStatus.NOT_STARTED, SlaStatus.OVERDUE));

            assertThat(ComplianceSummaryService.computeCategory(steps, 0)).isEqualTo("non_compliant");
        }

        @Test
        void noStepsAndNoDeviationIsOnTrack() {
            assertThat(ComplianceSummaryService.computeCategory(List.of(), 0)).isEqualTo("on_track");
        }
    }

    @Nested
    class ProtocolPatientList {

        private final ProtocolDefinitionRepository protocolDefinitionRepository = mock(ProtocolDefinitionRepository.class);
        private final ProtocolInstanceRepository protocolInstanceRepository = mock(ProtocolInstanceRepository.class);
        private final StepInstanceRepository stepInstanceRepository = mock(StepInstanceRepository.class);
        private final DeviationRepository deviationRepository = mock(DeviationRepository.class);
        private final ComplianceSummaryService complianceSummaryService = new ComplianceSummaryService(
                protocolDefinitionRepository, protocolInstanceRepository, stepInstanceRepository,
                deviationRepository, mock(MatcherEventLogRepository.class));

        private final UUID protocolDefinitionId = UUID.randomUUID();
        private final List<StepInstance> allSteps = new ArrayList<>();

        /** Enrols a patient with one completed step and two not yet due. */
        private ProtocolInstance enrol(String patientId) {
            ProtocolInstance enrolment = ProtocolInstance.builder()
                    .id(UUID.randomUUID()).patientId(patientId)
                    .status(ProtocolInstanceStatus.ACTIVE).enrolledAt(OffsetDateTime.now()).build();
            allSteps.add(enrolledStep(enrolment, StepStatus.COMPLETED, SlaStatus.MET));
            allSteps.add(enrolledStep(enrolment, StepStatus.NOT_STARTED, null));
            allSteps.add(enrolledStep(enrolment, StepStatus.NOT_STARTED, null));
            return enrolment;
        }

        private StepInstance enrolledStep(ProtocolInstance enrolment, StepStatus stepStatus, SlaStatus slaStatus) {
            return StepInstance.builder().id(UUID.randomUUID()).protocolInstanceId(enrolment.getId())
                    .stepStatus(stepStatus).slaStatus(slaStatus).build();
        }

        /**
         * The dashboard case: three patients with nothing late, one of whom completed a step out of
         * order. The dashboard counts 2 compliant; the list must too.
         */
        private void givenThreePatientsOneWithAnOrderViolation() {
            ProtocolInstance firstPatient = enrol("KE-SHRP-FIRST");
            ProtocolInstance secondPatient = enrol("KE-SHRP-SECOND");
            ProtocolInstance patientWithOrderViolation = enrol("KE-SHRP-ORDER-VIOLATION");

            when(protocolDefinitionRepository.findById(protocolDefinitionId))
                    .thenReturn(Optional.of(mock(ProtocolDefinition.class)));
            when(protocolInstanceRepository.findByProtocolDefinitionId(eq(protocolDefinitionId), any(), any(), any(), any()))
                    .thenReturn(new PageImpl<>(List.of(firstPatient, secondPatient, patientWithOrderViolation)));
            when(stepInstanceRepository.findByProtocolInstanceIdIn(anyList())).thenReturn(allSteps);
            when(deviationRepository.countDeviationsByProtocolInstanceIdIn(anyList()))
                    .thenReturn(List.<Object[]>of(new Object[]{patientWithOrderViolation.getId(), 1L}));
        }

        @Test
        void patientWithOrderViolationIsListedAsNonCompliant() {
            givenThreePatientsOneWithAnOrderViolation();

            List<PatientComplianceDto> patients = complianceSummaryService.getProtocolPatients(
                    protocolDefinitionId, null, null, null, null, null, 50, 0);

            assertThat(patients)
                    .extracting(PatientComplianceDto::getPatientId, PatientComplianceDto::getComplianceCategory,
                            PatientComplianceDto::getActiveDeviations)
                    .containsExactly(
                            tuple("KE-SHRP-FIRST", "on_track", 0L),
                            tuple("KE-SHRP-SECOND", "on_track", 0L),
                            tuple("KE-SHRP-ORDER-VIOLATION", "non_compliant", 1L));
        }

        @Test
        void compliantFilterMatchesTheDashboardCount() {
            givenThreePatientsOneWithAnOrderViolation();

            List<PatientComplianceDto> compliantPatients = complianceSummaryService.getProtocolPatients(
                    protocolDefinitionId, "on_track", null, null, null, null, 50, 0);
            List<PatientComplianceDto> nonCompliantPatients = complianceSummaryService.getProtocolPatients(
                    protocolDefinitionId, "non_compliant", null, null, null, null, 50, 0);

            assertThat(compliantPatients).extracting(PatientComplianceDto::getPatientId)
                    .containsExactly("KE-SHRP-FIRST", "KE-SHRP-SECOND");
            assertThat(nonCompliantPatients).extracting(PatientComplianceDto::getPatientId)
                    .containsExactly("KE-SHRP-ORDER-VIOLATION");
        }
    }

    /**
     * The category is computed, not stored, so a filtered list cannot be paged in the query. A
     * filtered page must still hold {@code limit} matching patients while more exist, and the
     * cursor (offset) counts matching patients.
     */
    @Nested
    class FilteredPaging {

        private final ProtocolInstanceRepository protocolInstanceRepository = mock(ProtocolInstanceRepository.class);
        private final StepInstanceRepository stepInstanceRepository = mock(StepInstanceRepository.class);
        private final DeviationRepository deviationRepository = mock(DeviationRepository.class);
        private final ProtocolDefinitionRepository protocolDefinitionRepository = mock(ProtocolDefinitionRepository.class);
        private final ComplianceSummaryService complianceSummaryService = new ComplianceSummaryService(
                protocolDefinitionRepository, protocolInstanceRepository, stepInstanceRepository,
                deviationRepository, mock(MatcherEventLogRepository.class));
        private final UUID protocolDefinitionId = UUID.randomUUID();

        /**
         * {@code count} enrolments, newest first, named P0000, P0001, …; every third one (P0000,
         * P0003, …) has no deviation and is on track, the rest have one deviation each.
         */
        private void givenEnrolments(int count) {
            List<ProtocolInstance> cohort = IntStream.range(0, count)
                    .mapToObj(i -> ProtocolInstance.builder().id(UUID.randomUUID())
                            .patientId(String.format("P%04d", i)).status(ProtocolInstanceStatus.ACTIVE)
                            .enrolledAt(OffsetDateTime.now().minusMinutes(i)).build())
                    .toList();
            Map<UUID, Integer> position = IntStream.range(0, count).boxed()
                    .collect(Collectors.toMap(i -> cohort.get(i).getId(), i -> i));

            when(protocolDefinitionRepository.findById(protocolDefinitionId))
                    .thenReturn(Optional.of(mock(ProtocolDefinition.class)));
            when(protocolInstanceRepository.findByProtocolDefinitionId(eq(protocolDefinitionId), any(), any(), any(), any()))
                    .thenAnswer(call -> {
                        Pageable pageable = call.getArgument(4);
                        int from = (int) Math.min(pageable.getOffset(), count);
                        int to = Math.min(from + pageable.getPageSize(), count);
                        return new PageImpl<>(cohort.subList(from, to), pageable, count);
                    });
            when(stepInstanceRepository.findByProtocolInstanceIdIn(anyList())).thenReturn(List.of());
            when(deviationRepository.countDeviationsByProtocolInstanceIdIn(anyList())).thenAnswer(call -> {
                List<UUID> ids = call.getArgument(0);
                return ids.stream().filter(id -> position.get(id) % 3 != 0)
                        .map(id -> new Object[]{id, 1L}).toList();
            });
        }

        private List<String> page(String status, int limit, int offset) {
            return complianceSummaryService.getProtocolPatients(
                            protocolDefinitionId, status, null, null, null, null, limit, offset)
                    .stream().map(PatientComplianceDto::getPatientId).toList();
        }

        @Test
        void aFilteredPageIsFullWhileMoreMatch() {
            givenEnrolments(60);

            // Only 7 of the first 20 enrolments are on track; the page must still hold 20.
            assertThat(page("on_track", 20, 0)).hasSize(20).first().isEqualTo("P0000");
            assertThat(page("on_track", 20, 0)).last().isEqualTo("P0057");
        }

        @Test
        void theCursorCountsMatchingPatientsAndTheLastPageIsShort() {
            givenEnrolments(60);   // 20 on track, 40 non-compliant

            assertThat(page("non_compliant", 15, 0)).hasSize(15).first().isEqualTo("P0001");
            assertThat(page("non_compliant", 15, 15)).hasSize(15).first().isEqualTo("P0023");
            assertThat(page("non_compliant", 15, 30)).hasSize(10).last().isEqualTo("P0059");
            assertThat(page("non_compliant", 15, 45)).isEmpty();
        }

        @Test
        void matchesAreFoundAcrossQueryBatches() {
            int count = ComplianceSummaryService.STATUS_FILTER_BATCH_SIZE * 2 + 200;   // 1200 enrolments, 400 on track
            givenEnrolments(count);

            List<String> lastPage = page("on_track", 50, 350);
            assertThat(lastPage).hasSize(50);
            assertThat(lastPage).last().isEqualTo(String.format("P%04d", count - 3));
            assertThat(page("on_track", 50, 400)).isEmpty();
        }

        @Test
        void anUnfilteredPageIsReadStraightFromTheQuery() {
            givenEnrolments(60);

            assertThat(page(null, 20, 20)).hasSize(20).first().isEqualTo("P0020");
        }
    }
}
