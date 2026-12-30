package org.openphc.cce.insights.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.openphc.cce.insights.domain.repository.InboundEventRepository;
import org.openphc.cce.insights.domain.repository.MatcherEventLogRepository;
import org.openphc.cce.insights.web.dto.EventVolumeSummaryDto;
import org.openphc.cce.insights.web.dto.FacilityEventCountDto;
import org.openphc.cce.insights.web.dto.PractitionerEventCountDto;
import org.openphc.cce.insights.web.dto.ResourceTypeCountDto;
import tools.jackson.databind.json.JsonMapper;

/** The event volume figures agree with each other and honour their filters. The repositories are mocked. */
class EventVolumeServiceTest {

    private final MatcherEventLogRepository matcherEventLogRepository = mock(MatcherEventLogRepository.class);
    private final InboundEventRepository inboundEventRepository = mock(InboundEventRepository.class);
    private final EventVolumeService service =
            new EventVolumeService(matcherEventLogRepository, inboundEventRepository, JsonMapper.builder().build());

    @Test
    void summary_totalLeavesOutDuplicates() {
        when(matcherEventLogRepository.countResourceEventsByProcessingStatus(isNull(), isNull(), any(), any())).thenReturn(List.of(
                new Object[]{"MATCHED", 70L}, new Object[]{"ZERO_MATCH", 25L}, new Object[]{"DUPLICATE", 5L}));
        when(matcherEventLogRepository.countByFacility(isNull(), isNull(), isNull(), any(), any())).thenReturn(List.of());
        when(inboundEventRepository.countBySource(isNull(), any(), any())).thenReturn(List.of());

        EventVolumeSummaryDto summary = service.getSummary(null, null, null, null);

        var breakdown = summary.getProcessingStatusBreakdown();
        assertThat(summary.getTotalEvents()).isEqualTo(95)
                .isEqualTo(breakdown.get("matched").getCount() + breakdown.get("zeroMatch").getCount());
        assertThat(breakdown.get("duplicate").getCount()).isEqualTo(5);
        // The breakdown's percentages are shares of all three statuses.
        assertThat(breakdown.get("matched").getPercentage()).isEqualTo(70.0);
        assertThat(breakdown.get("duplicate").getPercentage()).isEqualTo(5.0);
    }

    @Test
    void summary_countsTheEventsTheResourceTypeBreakdownCounts() {
        when(matcherEventLogRepository.countResourceEventsByProcessingStatus(any(), any(), any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{"MATCHED", 3L}));
        when(matcherEventLogRepository.countByFacility(any(), any(), any(), any(), any())).thenReturn(List.of());
        when(inboundEventRepository.countBySource(any(), any(), any())).thenReturn(List.of());

        service.getSummary("FAC-1", "spice", null, null);

        // Only events with a resource type, as /by-resource-type: not every event the matcher logged.
        verify(matcherEventLogRepository).countResourceEventsByProcessingStatus("FAC-1", "spice", null, null);
        verify(matcherEventLogRepository, never()).countByProcessingStatus(any(), any(), any(), any());
    }

    @Test
    void summary_ofOneSourceCountsOnlyThatSource() {
        when(matcherEventLogRepository.countResourceEventsByProcessingStatus(isNull(), eq("spice"), any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{"MATCHED", 4L}));
        when(matcherEventLogRepository.countByFacility(isNull(), eq("spice"), isNull(), any(), any()))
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
    void byFacility_passesTheResourceTypeFilter() {
        when(matcherEventLogRepository.countByFacility(isNull(), isNull(), eq("Encounter"), any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{"FAC-1", "Encounter", 7L}));

        assertThat(service.getByFacility("Encounter", null, null, null)).singleElement()
                .satisfies(f -> assertThat(f.getTotalEvents()).isEqualTo(7));
    }

    @Test
    void byPractitioner_passesTheFacilityFilter() {
        when(matcherEventLogRepository.findPractitionerCandidateEvents(any(), any(), any(), any())).thenReturn(List.of());

        service.getByPractitioner("FAC-1", null, null, null);

        verify(matcherEventLogRepository).findPractitionerCandidateEvents(null, null, "FAC-1", null);
    }

    @Test
    void byPractitioner_passesTheResourceTypeFilter() {
        when(matcherEventLogRepository.findPractitionerCandidateEvents(any(), any(), any(), any())).thenReturn(List.of());

        service.getByPractitioner(null, "Encounter", null, null);

        verify(matcherEventLogRepository).findPractitionerCandidateEvents(null, null, null, "Encounter");
    }

    @Test
    void byPractitioner_isSortedByPractitionerReference() {
        when(matcherEventLogRepository.findPractitionerCandidateEvents(any(), any(), any(), any())).thenReturn(List.of(
                candidate("Practitioner/b"), candidate("Practitioner/a"), candidate("Practitioner/b")));

        assertThat(service.getByPractitioner(null, null, null, null))
                .extracting(PractitionerEventCountDto::getPractitionerRef, PractitionerEventCountDto::getTotalEvents)
                .containsExactly(tuple("Practitioner/a", 1L), tuple("Practitioner/b", 2L));
    }

    @Test
    void byPractitioner_givesTheFirstFacilityTheirEventsCarry_namedFromTheFacilityTable() {
        String body = "{\"resourceType\":\"Encounter\",\"participant\":[{\"individual\":{\"reference\":\"%s\"}}]}";
        when(matcherEventLogRepository.findPractitionerCandidateEvents(any(), any(), any(), any())).thenReturn(List.of(
                new Object[]{"P-1", "", String.format(body, "Practitioner/a")},
                new Object[]{"P-1", "FAC-1", String.format(body, "Practitioner/a")},
                new Object[]{"P-2", "FAC-9", String.format(body, "Practitioner/b")},
                new Object[]{"P-3", null, String.format(body, "Practitioner/c")}));
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FAC-1", "Embu County Referral Hospital", "Embu County"}));

        assertThat(service.getByPractitioner(null, null, null, null))
                .extracting(PractitionerEventCountDto::getPractitionerRef,
                        PractitionerEventCountDto::getFacilityId, PractitionerEventCountDto::getFacilityName)
                .containsExactly(
                        tuple("Practitioner/a", "FAC-1", "Embu County Referral Hospital"),
                        tuple("Practitioner/b", "FAC-9", "FAC-9"),
                        tuple("Practitioner/c", null, null));
    }

    @Test
    void byFacility_isSortedByFacilityId() {
        when(matcherEventLogRepository.countByFacility(any(), any(), any(), any(), any())).thenReturn(List.of(
                new Object[]{"FAC-2", "Encounter", 9L}, new Object[]{"FAC-1", "Encounter", 1L}));

        assertThat(service.getByFacility(null, null, null, null))
                .extracting(FacilityEventCountDto::getFacilityId).containsExactly("FAC-1", "FAC-2");
    }

    @Test
    void byFacility_namesEachFacilityFromTheFacilityTableThenItsEventsThenItsId() {
        when(matcherEventLogRepository.countByFacility(any(), any(), any(), any(), any())).thenReturn(List.of(
                new Object[]{"FAC-1", "Encounter", 1L}, new Object[]{"FAC-2", "Encounter", 1L},
                new Object[]{"FAC-3", "Encounter", 1L}));
        when(matcherEventLogRepository.findFacilityNames()).thenReturn(List.<Object[]>of(
                new Object[]{"FAC-1", "FAC-1"}, new Object[]{"FAC-2", "Kanja Health Centre"}));
        when(matcherEventLogRepository.findRegisteredFacilities()).thenReturn(List.<Object[]>of(
                new Object[]{"FAC-1", "Embu County Referral Hospital", "Embu County"}));

        assertThat(service.getByFacility(null, null, null, null))
                .extracting(FacilityEventCountDto::getFacilityName)
                .containsExactly("Embu County Referral Hospital", "Kanja Health Centre", "FAC-3");
    }

    @Test
    void trends_passTheResourceTypeFilter() {
        service.getTrends("weekly", null, null, "FAC-1", null, "Encounter");
        service.getTrends("weekly", null, null, null, "spice", "Encounter");

        verify(matcherEventLogRepository).findEventTrends(any(), eq("FAC-1"), isNull(), eq("Encounter"), isNull(), isNull());
        verify(inboundEventRepository).findEventTrends(any(), isNull(), eq("spice"), eq("Encounter"), isNull(), isNull());
    }

    @Test
    void summary_byResourceTypeAddsUpToTheTotal() {
        when(matcherEventLogRepository.countResourceEventsByProcessingStatus(eq("FAC-1"), eq("spice"), any(), any()))
                .thenReturn(List.of(new Object[]{"MATCHED", 6L}, new Object[]{"ZERO_MATCH", 3L}, new Object[]{"DUPLICATE", 4L}));
        when(matcherEventLogRepository.countByResourceType(eq("FAC-1"), eq("spice"), any(), any()))
                .thenReturn(List.of(new Object[]{"Encounter", 6L}, new Object[]{"Observation", 3L}));

        EventVolumeSummaryDto summary = service.getSummary("FAC-1", "spice", null, null);

        assertThat(summary.getByResourceType())
                .extracting(ResourceTypeCountDto::getResourceType, ResourceTypeCountDto::getCount, ResourceTypeCountDto::getPercentage)
                .containsExactly(tuple("Encounter", 6L, 66.7), tuple("Observation", 3L, 33.3));
        assertThat(summary.getByResourceType().stream().mapToLong(ResourceTypeCountDto::getCount).sum())
                .isEqualTo(summary.getTotalEvents());
    }

    /** A matcher candidate row whose body names {@code practitionerRef} as the Encounter's participant. */
    private static Object[] candidate(String practitionerRef) {
        return new Object[]{"P-1", "FAC-1", "{\"resourceType\":\"Encounter\",\"participant\":[{\"individual\":"
                + "{\"reference\":\"" + practitionerRef + "\"}}]}"};
    }

    @Test
    void bySource_passesTheFacilityFilter() {
        when(inboundEventRepository.countEventsBySourceAndStatus(eq("FAC-1"), any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{"spice", "ACCEPTED", 2L}));

        assertThat(service.getBySource("FAC-1", null, null)).singleElement()
                .satisfies(s -> assertThat(s.getTotalEvents()).isEqualTo(2));
    }

    @Test
    void trends_leaveOutEventsWithoutAClinicalTime() {
        when(matcherEventLogRepository.findEventTrends(any(), any(), any(), any(), any(), any())).thenReturn(List.of(
                new Object[]{null, "Encounter", 3L},
                new Object[]{java.time.OffsetDateTime.parse("2026-11-02T00:00:00Z"), "Encounter", 5L}));

        var trends = service.getTrends("weekly", null, null, null, null, null).getTrends();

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
