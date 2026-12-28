package org.openphc.cce.insights.web.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class PractitionerRankingDto {
    private int rank;
    private String practitionerRef;
    private String practitionerName;
    private String facilityId;
    private String facilityName;
    private long totalPatients;
    /** Steps completed with no deviation / all steps of the practitioner's patients; null with no steps. */
    private Double complianceRate;
    private long totalSteps;
    private long completedSteps;
    private long activeDeviations;
    private long totalEvents;
}
