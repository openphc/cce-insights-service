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
    /**
     * True when another facility carries the same name, so the list shows this one's ID beside it.
     * Worked out over every known facility, not just the page sent.
     */
    private boolean nameShared;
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
