package org.openphc.cce.insights.web.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class FacilityRankingDto {
    private int rank;
    private String facilityId;
    private String facilityName;
    /** Administrative area from the facility table (county in Kenya, district in Rwanda); null when unset. */
    private String districtName;
    /** True when the facility has events or protocol steps in the requested period. */
    private boolean active;
    private long totalEnrollments;
    /** Null for an inactive facility: it has no steps in the period to score. */
    private Double complianceRate;
    private long activeDeviations;
    private long totalEvents;
    private long outboundEvents;
    private long inboundEvents;
    private long patientsFromHIE;
}
