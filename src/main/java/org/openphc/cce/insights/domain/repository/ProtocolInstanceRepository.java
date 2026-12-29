package org.openphc.cce.insights.domain.repository;

import org.openphc.cce.insights.domain.entity.ProtocolInstance;
import org.openphc.cce.insights.domain.enums.ProtocolInstanceStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface ProtocolInstanceRepository extends ReadOnlyRepository<ProtocolInstance, UUID> {

    List<String> findDistinctPatientIds();

    /** Distinct patients with an enrolment whose clinical enrolled_at falls within [startDate, endDate]. */
    long countDistinctPatientsEnrolledWithin(OffsetDateTime startDate, OffsetDateTime endDate, String facilityId);

    /**
     * Enrolments per facility ID, as [facilityId, enrolments]: those enrolled within
     * [startDate, endDate] whose patient was seen at the facility ID, the same enrolments the
     * facility's steps and its compliance page count. A null protocol counts every protocol.
     */
    List<Object[]> countEnrolmentsByFacility(UUID protocolDefinitionId, OffsetDateTime startDate, OffsetDateTime endDate);

    List<ProtocolInstance> findByPatientId(String patientId);

    List<ProtocolInstance> findByProtocolDefinitionId(UUID protocolDefinitionId);

    /**
     * The enrolments the compliance export lists, oldest first: of one protocol (null: every protocol),
     * of the patients attributed to one facility (null: every facility), with enrolled_at in
     * [startDate, endDate] (null bounds are open). Same enrolments as the compliance summary counts
     * for the same filters.
     */
    List<ProtocolInstance> findForComplianceExport(UUID protocolDefinitionId, String facilityId,
                                                   OffsetDateTime startDate, OffsetDateTime endDate);

    /** Enrolments of a protocol with enrolled_at in [startDate, endDate] (null bounds are open), newest first. */
    /** The protocol's enrolments within the range, of the patients seen at a facility in the {@link FacilityScope} {@code facilityId} (null: all). */
    Page<ProtocolInstance> findByProtocolDefinitionId(UUID protocolDefinitionId,
                                                      OffsetDateTime startDate, OffsetDateTime endDate,
                                                      String facilityId, Pageable pageable);

    List<Object[]> countByProtocolDefinitionIdGroupByStatus(UUID protocolDefId, OffsetDateTime startDate, OffsetDateTime endDate, String facilityId);

    List<Object[]> findEnrollmentTrends(UUID protocolDefId, String interval,
                                        OffsetDateTime startDate, OffsetDateTime endDate, String facilityId);

    Page<ProtocolInstance> findByProtocolDefinitionIdAndStatus(UUID protocolDefId,
                                                               ProtocolInstanceStatus status,
                                                               Pageable pageable);

    Page<ProtocolInstance> findByProtocolDefinitionIdAndPatientIdContaining(UUID protocolDefId,
                                                                             String patientId,
                                                                             OffsetDateTime startDate,
                                                                             OffsetDateTime endDate,
                                                                             String facilityId,
                                                                             Pageable pageable);
}
