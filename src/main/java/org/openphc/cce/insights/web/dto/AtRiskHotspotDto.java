package org.openphc.cce.insights.web.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class AtRiskHotspotDto {
    private String facilityId;
    private String facilityName;
    /** The facility's county/district from the facility table, as in the facility ranking; null when not set. */
    private String districtName;
    private long totalPatients;
    private CategoryCount onTrack;
    private CategoryCount atRisk;
    private CategoryCount nonCompliant;

    @Data
    @Builder
    public static class CategoryCount {
        private long count;
        private double percentage;
    }
}
