package org.openphc.cce.insights.service;

import org.junit.jupiter.api.Test;
import org.openphc.cce.insights.domain.repository.MatcherEventLogRepository;
import org.openphc.cce.insights.domain.repository.DailyKpiRepository;
import org.openphc.cce.insights.domain.repository.InboundEventRepository;
import org.openphc.cce.insights.web.dto.EventKpiDto;
import org.openphc.cce.insights.web.dto.EventVolumeSummaryDto;
import org.openphc.cce.insights.web.dto.ResourceTypeCountDto;

import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link EventVolumeService} — the Events-page reconciliation math over the
 * event_time processing MV (mv_daily_event_kpis). These lock the invariants the UI relies on:
 * every card is a share of the same total, pipeline loss is a non-negative pass-through, and
 * a zero-event period never divides by zero. Repositories are mocked so no ClickHouse is needed.
 */
class EventVolumeServiceTest {

    private final MatcherEventLogRepository complianceRepo = mock(MatcherEventLogRepository.class);
    private final InboundEventRepository inboundRepo = mock(InboundEventRepository.class);
    private final DailyKpiRepository dailyKpiRepo = mock(DailyKpiRepository.class);
    private final EventVolumeService service = new EventVolumeService(complianceRepo, inboundRepo, dailyKpiRepo);

    /** eventProcessingKpis row shape: [total, matched, zeroMatch, duplicate, pipelineLoss]. */
    private static Object[] proc(long total, long matched, long zero, long dup, long loss) {
        return new Object[]{total, matched, zero, dup, loss};
    }

    @Test
    void getSummary_reconcilesEveryCardAgainstTotal() {
        // The real reconciliation case from the migration: 108 = 44 matched + 60 zero + 0 dup + 4 loss.
        when(inboundRepo.eventProcessingKpis(any(), any(), any(), any(), any())).thenReturn(proc(108, 44, 60, 0, 4));
        when(inboundRepo.eventVolumeByFacilityAndType(any(), any(), any(), any(), any(), any())).thenReturn(List.of());
        when(inboundRepo.eventVolumeBySource(any(), any(), any(), any())).thenReturn(List.of());

        EventVolumeSummaryDto dto = service.getSummary(null, null, null, null, null);

        assertThat(dto.getTotalEvents()).isEqualTo(108);
        assertThat(dto.getPipelineLossCount()).isEqualTo(4);
        // Percentages are each count / total, rounded to one decimal.
        assertThat(dto.getProcessingStatusBreakdown().get("matched").getCount()).isEqualTo(44);
        assertThat(dto.getProcessingStatusBreakdown().get("matched").getPercentage()).isEqualTo(40.7);
        assertThat(dto.getProcessingStatusBreakdown().get("zeroMatch").getPercentage()).isEqualTo(55.6);
        assertThat(dto.getProcessingStatusBreakdown().get("duplicate").getPercentage()).isEqualTo(0.0);

        // Structural invariant: matched + zeroMatch + duplicate + pipelineLoss == total.
        long parts = dto.getProcessingStatusBreakdown().get("matched").getCount()
                + dto.getProcessingStatusBreakdown().get("zeroMatch").getCount()
                + dto.getProcessingStatusBreakdown().get("duplicate").getCount()
                + dto.getPipelineLossCount();
        assertThat(parts).isEqualTo(dto.getTotalEvents());
    }

    @Test
    void getSummary_pipelineLossIsNeverNegativeAndZeroTotalDoesNotDivideByZero() {
        // A period with no clinical events must yield zeroed cards, not NaN/Infinity or an exception.
        when(inboundRepo.eventProcessingKpis(any(), any(), any(), any(), any())).thenReturn(proc(0, 0, 0, 0, 0));
        when(inboundRepo.eventVolumeByFacilityAndType(any(), any(), any(), any(), any(), any())).thenReturn(List.of());
        when(inboundRepo.eventVolumeBySource(any(), any(), any(), any())).thenReturn(List.of());

        EventVolumeSummaryDto dto = service.getSummary(null, null, null, null, null);

        assertThat(dto.getTotalEvents()).isZero();
        assertThat(dto.getPipelineLossCount()).isGreaterThanOrEqualTo(0);
        assertThat(dto.getProcessingStatusBreakdown().get("matched").getPercentage()).isEqualTo(0.0);
        assertThat(dto.getProcessingStatusBreakdown().get("zeroMatch").getPercentage()).isEqualTo(0.0);
        assertThat(dto.getProcessingStatusBreakdown().get("duplicate").getPercentage()).isEqualTo(0.0);
    }

    @Test
    void getSummary_aggregatesFacilitiesAndOrdersByVolumeDescending() {
        // Rows: [facility_id, resource_type, count]. F-A splits across two resource types (30+5),
        // so it must out-rank F-B (20) after aggregation.
        when(inboundRepo.eventProcessingKpis(any(), any(), any(), any(), any())).thenReturn(proc(55, 55, 0, 0, 0));
        when(inboundRepo.eventVolumeByFacilityAndType(any(), any(), any(), any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"F-A", "Encounter", 30L},
                new Object[]{"F-B", "Observation", 20L},
                new Object[]{"F-A", "Condition", 5L}));
        when(inboundRepo.eventVolumeBySource(any(), any(), any(), any())).thenReturn(List.of());

        EventVolumeSummaryDto dto = service.getSummary(null, null, null, null, null);

        assertThat(dto.getByFacility()).hasSize(2);
        assertThat(dto.getByFacility().get(0).getFacilityId()).isEqualTo("F-A");
        assertThat(dto.getByFacility().get(0).getCount()).isEqualTo(35);
        assertThat(dto.getByFacility().get(1).getFacilityId()).isEqualTo("F-B");
        assertThat(dto.getByFacility().get(1).getCount()).isEqualTo(20);
    }

    @Test
    void getSummary_cardsFollowTheSourceFilter() {
        // totalEvents, the processing breakdown and pipeline loss come from the processing MV, read
        // with the same facility / source / district / dates as the volume breakdowns.
        OffsetDateTime start = OffsetDateTime.parse("2026-11-01T00:00:00Z");
        OffsetDateTime end = OffsetDateTime.parse("2026-11-30T23:59:59Z");
        when(inboundRepo.eventProcessingKpis(any(), any(), any(), any(), any())).thenReturn(proc(0, 0, 0, 0, 0));
        when(inboundRepo.eventProcessingKpis("FAC-1", "spice", "Gasabo", start, end)).thenReturn(proc(10, 6, 2, 1, 1));
        when(inboundRepo.eventVolumeByFacilityAndType(any(), any(), any(), any(), any(), any())).thenReturn(List.of());
        when(inboundRepo.eventVolumeBySource(any(), any(), any(), any())).thenReturn(List.of());

        EventVolumeSummaryDto dto = service.getSummary("FAC-1", "spice", "Gasabo", start, end);

        assertThat(dto.getTotalEvents()).isEqualTo(10);
        assertThat(dto.getProcessingStatusBreakdown().get("matched").getCount()).isEqualTo(6);
        assertThat(dto.getProcessingStatusBreakdown().get("zeroMatch").getCount()).isEqualTo(2);
        assertThat(dto.getProcessingStatusBreakdown().get("duplicate").getCount()).isEqualTo(1);
        assertThat(dto.getPipelineLossCount()).isEqualTo(1);
    }

    @Test
    void getEventKpis_computesRatesAndPassesCountsThrough() {
        when(inboundRepo.eventProcessingKpis(null, null, null, null, null)).thenReturn(proc(100, 80, 15, 5, 2));

        EventKpiDto dto = service.getEventKpis();

        assertThat(dto.getTotalEvents()).isEqualTo(100);
        assertThat(dto.getMatchedCount()).isEqualTo(80);
        assertThat(dto.getZeroMatchCount()).isEqualTo(15);
        assertThat(dto.getDuplicateCount()).isEqualTo(5);
        assertThat(dto.getMatchedRatePct()).isEqualTo(80.0);
        assertThat(dto.getZeroMatchRatePct()).isEqualTo(15.0);
        assertThat(dto.getPipelineLossCount()).isEqualTo(2);
    }

    @Test
    void getEventKpis_zeroTotalYieldsZeroRates() {
        when(inboundRepo.eventProcessingKpis(null, null, null, null, null)).thenReturn(proc(0, 0, 0, 0, 0));

        EventKpiDto dto = service.getEventKpis();

        assertThat(dto.getMatchedRatePct()).isEqualTo(0.0);
        assertThat(dto.getZeroMatchRatePct()).isEqualTo(0.0);
    }

    @Test
    void byResourceType_percentagesAddUpTo100() {
        when(inboundRepo.eventVolumeByResourceType(any(), any(), any(), any(), any())).thenReturn(List.of(
                new Object[]{"Encounter", 2L}, new Object[]{"Observation", 1L}));

        List<ResourceTypeCountDto> rows = service.getByResourceType(null, null, null, null, null);

        assertThat(rows).extracting(ResourceTypeCountDto::getPercentage).containsExactly(66.7, 33.3);
        assertThat(rows.stream().mapToDouble(ResourceTypeCountDto::getPercentage).sum()).isEqualTo(100.0);
    }

    @Test
    void byResourceType_passesItsFilters() {
        when(inboundRepo.eventVolumeByResourceType(eq("FAC-1"), eq("spice"), isNull(), any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{"Encounter", 3L}));

        assertThat(service.getByResourceType("FAC-1", "spice", null, null, null)).singleElement()
                .satisfies(row -> assertThat(row.getPercentage()).isEqualTo(100.0));
    }

    @Test
    void byResourceType_withNoEventsHasNoPercentages() {
        when(inboundRepo.eventVolumeByResourceType(any(), any(), any(), any(), any())).thenReturn(List.of());

        assertThat(service.getByResourceType(null, null, null, null, null)).isEmpty();
        assertThat(EventVolumeService.percentage(0, 0)).isZero();
    }

    @Test
    void summary_byResourceTypeIsFilledFromTheSameQueryAsByResourceType() {
        when(inboundRepo.eventProcessingKpis(any(), any(), any(), any(), any())).thenReturn(proc(3, 3, 0, 0, 0));
        when(inboundRepo.eventVolumeByFacilityAndType(any(), any(), any(), any(), any(), any())).thenReturn(List.of());
        when(inboundRepo.eventVolumeBySource(any(), any(), any(), any())).thenReturn(List.of());
        when(inboundRepo.eventVolumeByResourceType(eq("FAC-1"), eq("spice"), isNull(), any(), any())).thenReturn(List.of(
                new Object[]{"Encounter", 2L}, new Object[]{"Observation", 1L}));

        EventVolumeSummaryDto dto = service.getSummary("FAC-1", "spice", null, null, null);

        assertThat(dto.getByResourceType()).extracting(ResourceTypeCountDto::getResourceType)
                .containsExactly("Encounter", "Observation");
        assertThat(dto.getByResourceType()).extracting(ResourceTypeCountDto::getPercentage)
                .containsExactly(66.7, 33.3);
    }

    @Test
    void trends_passTheResourceTypeFilter() {
        when(inboundRepo.eventVolumeTrends(any(), any(), any(), eq("Encounter"), any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{java.time.OffsetDateTime.parse("2026-11-02T00:00:00Z"), "Encounter", 5L}));

        var trends = service.getTrends("weekly", null, null, null, null, "Encounter", null).getTrends();

        assertThat(trends).singleElement().satisfies(point -> assertThat(point.getTotal()).isEqualTo(5));
    }
}
