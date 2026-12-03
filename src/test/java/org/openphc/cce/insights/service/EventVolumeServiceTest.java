package org.openphc.cce.insights.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.openphc.cce.insights.domain.repository.InboundEventRepository;
import org.openphc.cce.insights.domain.repository.MatcherEventLogRepository;
import org.openphc.cce.insights.web.dto.EventVolumeSummaryDto;
import org.openphc.cce.insights.web.dto.ResourceTypeCountDto;
import tools.jackson.databind.json.JsonMapper;

/** The event volume figures agree with each other and honour their filters. The repositories are mocked. */
class EventVolumeServiceTest {

    private final MatcherEventLogRepository matcherEventLogRepository = mock(MatcherEventLogRepository.class);
    private final InboundEventRepository inboundEventRepository = mock(InboundEventRepository.class);
    private final EventVolumeService service =
            new EventVolumeService(matcherEventLogRepository, inboundEventRepository, JsonMapper.builder().build());

    @Test
    void summary_totalIsTheSumOfItsProcessingStatusBreakdown() {
        when(matcherEventLogRepository.countByProcessingStatus(isNull(), isNull(), any(), any())).thenReturn(List.of(
                new Object[]{"MATCHED", 70L}, new Object[]{"ZERO_MATCH", 25L}, new Object[]{"DUPLICATE", 5L}));
        when(matcherEventLogRepository.countByFacility(isNull(), isNull(), any(), any())).thenReturn(List.of());
        when(inboundEventRepository.countBySource(isNull(), any(), any())).thenReturn(List.of());

        EventVolumeSummaryDto summary = service.getSummary(null, null, null, null);

        var breakdown = summary.getProcessingStatusBreakdown();
        assertThat(breakdown.get("matched").getCount() + breakdown.get("zeroMatch").getCount()
                + breakdown.get("duplicate").getCount()).isEqualTo(summary.getTotalEvents()).isEqualTo(100);
    }

    @Test
    void summary_ofOneSourceCountsOnlyThatSource() {
        when(matcherEventLogRepository.countByProcessingStatus(isNull(), eq("spice"), any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{"MATCHED", 4L}));
        when(matcherEventLogRepository.countByFacility(isNull(), eq("spice"), any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{"FAC-1", "Encounter", 4L}));
        when(inboundEventRepository.countBySource(isNull(), any(), any()))
                .thenReturn(List.of(new Object[]{"openmrs", 90L}, new Object[]{"spice", 6L}));

        EventVolumeSummaryDto summary = service.getSummary(null, "spice", null, null);

        assertThat(summary.getTotalEvents()).isEqualTo(4);
        assertThat(summary.getByFacility()).singleElement()
                .satisfies(f -> assertThat(f.getCount()).isEqualTo(4));
        assertThat(summary.getBySource()).extracting(EventVolumeSummaryDto.SourceCount::getSource)
                .containsExactly("spice");
    }

    @Test
    void trends_leaveOutEventsWithoutAClinicalTime() {
        when(matcherEventLogRepository.findEventTrends(any(), any(), any(), any(), any(), any())).thenReturn(List.of(
                new Object[]{null, "Encounter", 3L},
                new Object[]{java.time.OffsetDateTime.parse("2026-11-02T00:00:00Z"), "Encounter", 5L}));

        var trends = service.getTrends("weekly", null, null, null, null).getTrends();

        assertThat(trends).singleElement().satisfies(point -> {
            assertThat(point.getPeriod()).isEqualTo("2026-11-02");
            assertThat(point.getTotal()).isEqualTo(5);
        });
    }

    @Test
    void byResourceType_percentagesAddUpTo100() {
        when(matcherEventLogRepository.countByResourceType(isNull(), isNull(), any(), any())).thenReturn(List.of(
                new Object[]{"Encounter", 2L}, new Object[]{"Observation", 1L}));

        List<ResourceTypeCountDto> rows = service.getByResourceType(null, null, null, null);

        assertThat(rows).extracting(ResourceTypeCountDto::getPercentage).containsExactly(66.7, 33.3);
        assertThat(rows.stream().mapToDouble(ResourceTypeCountDto::getPercentage).sum()).isEqualTo(100.0);
    }

    @Test
    void byResourceType_passesItsFilters() {
        when(matcherEventLogRepository.countByResourceType(eq("FAC-1"), eq("spice"), any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{"Encounter", 3L}));

        assertThat(service.getByResourceType("FAC-1", "spice", null, null)).singleElement()
                .satisfies(row -> assertThat(row.getPercentage()).isEqualTo(100.0));
    }

    @Test
    void byResourceType_withNoEventsHasNoPercentages() {
        when(matcherEventLogRepository.countByResourceType(any(), any(), any(), any())).thenReturn(List.of());

        assertThat(service.getByResourceType(null, null, null, null)).isEmpty();
        assertThat(EventVolumeService.percentage(0, 0)).isZero();
    }
}
