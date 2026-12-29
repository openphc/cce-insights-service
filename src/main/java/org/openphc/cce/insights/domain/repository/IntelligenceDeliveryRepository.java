package org.openphc.cce.insights.domain.repository;

import org.openphc.cce.insights.domain.entity.IntelligenceDelivery;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface IntelligenceDeliveryRepository extends ReadOnlyRepository<IntelligenceDelivery, UUID> {

    List<Object[]> countByStatus();

    List<Object[]> countByActionType();

    List<Object[]> countBySeverity();

    List<Object[]> countByDestination();

    long countDelivered();

    long countFailed();

    Double avgDeliveryLatencySeconds();

    long countFiltered(OffsetDateTime startDate, OffsetDateTime endDate, String facilityId);

    long countDeliveredFiltered(OffsetDateTime startDate, OffsetDateTime endDate, String facilityId);

    long countFailedFiltered(OffsetDateTime startDate, OffsetDateTime endDate, String facilityId);

    Double avgDeliveryLatencySecondsFiltered(OffsetDateTime startDate, OffsetDateTime endDate, String facilityId);

    List<Object[]> countByStatusFiltered(OffsetDateTime startDate, OffsetDateTime endDate, String facilityId);

    List<Object[]> countByActionTypeFiltered(OffsetDateTime startDate, OffsetDateTime endDate, String facilityId);

    List<Object[]> countBySeverityFiltered(OffsetDateTime startDate, OffsetDateTime endDate, String facilityId);

    List<Object[]> countByDestinationFiltered(OffsetDateTime startDate, OffsetDateTime endDate, String facilityId);
}
