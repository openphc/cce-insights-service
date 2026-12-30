package org.openphc.cce.insights;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.openphc.cce.insights.service.EventVolumeService;
import org.openphc.cce.insights.web.controller.EventVolumeController;
import org.openphc.cce.insights.web.GlobalExceptionHandler;
import org.openphc.cce.insights.web.dto.*;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(EventVolumeController.class)
@Import(GlobalExceptionHandler.class)
class EventVolumeControllerIT extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventVolumeService eventVolumeService;

    @BeforeEach
    void setUp() {
        when(eventVolumeService.getSummary(any(), any(), any(), any()))
                .thenReturn(EventVolumeSummaryDto.builder()
                        .totalEvents(10)
                        .processingStatusBreakdown(Map.of(
                                "matched", EventVolumeSummaryDto.StatusCount.builder().count(8).percentage(80.0).build()))
                        .byFacility(List.of())
                        .bySource(List.of())
                        .build());

        when(eventVolumeService.getTrends(anyString(), any(), any(), any(), any(), any()))
                .thenReturn(EventVolumeTrendDto.builder()
                        .interval("monthly")
                        .trends(List.of(EventVolumeTrendDto.TrendPoint.builder()
                                .period("2026-03").total(5).byResourceType(Map.of("Encounter", 5L)).build()))
                        .build());

        when(eventVolumeService.getByResourceType(any(), any(), any(), any()))
                .thenReturn(List.of(ResourceTypeCountDto.builder()
                        .resourceType("Encounter").count(10).build()));

        when(eventVolumeService.getByFacility(any(), any(), any(), any()))
                .thenReturn(List.of(
                        FacilityEventCountDto.builder().facilityId("fac-1").totalEvents(5).byResourceType(List.of()).build(),
                        FacilityEventCountDto.builder().facilityId("fac-2").totalEvents(9).byResourceType(List.of()).build(),
                        FacilityEventCountDto.builder().facilityId("fac-3").totalEvents(1).byResourceType(List.of()).build()));

        when(eventVolumeService.getByPractitioner(any(), any(), any(), any()))
                .thenReturn(List.of(
                        PractitionerEventCountDto.builder().practitionerRef("Practitioner/1").totalEvents(3).byResourceType(List.of()).build(),
                        PractitionerEventCountDto.builder().practitionerRef("Practitioner/2").totalEvents(8).byResourceType(List.of()).build(),
                        PractitionerEventCountDto.builder().practitionerRef("Practitioner/3").totalEvents(1).byResourceType(List.of()).build()));

        when(eventVolumeService.getBySource(any(), any(), any()))
                .thenReturn(List.of(SourceSystemCountDto.builder()
                        .source("ebuzima-direct").totalEvents(5).byResourceType(List.of()).build()));

        when(eventVolumeService.compareSourceSystems(eq("ebuzima/kigali-south"), eq("rhie-mediator"),
                eq(300L), any(), any(), any(), anyInt()))
                .thenReturn(SourceComparisonDto.builder()
                        .sourceA("ebuzima/kigali-south").sourceB("rhie-mediator").matchWindowSeconds(300)
                        .sourceASummary(SourceComparisonDto.SourceSummary.builder()
                                .source("ebuzima/kigali-south").totalEvents(8).uniqueEvents(2)
                                .overlappingEvents(6).overlapPercentage(75.0).uniqueByResourceType(List.of()).build())
                        .sourceBSummary(SourceComparisonDto.SourceBSummary.builder()
                                .source("rhie-mediator").totalEvents(7).uniqueEvents(1)
                                .overlappingEvents(6).overlapPercentage(85.7).uniqueByResourceType(List.of()).build())
                        .overlap(SourceComparisonDto.OverlapSummary.builder()
                                .totalOverlappingEvents(6)
                                .byResourceType(List.of(SourceComparisonDto.ResourceTypeCount.builder()
                                        .resourceType("Encounter").count(4).build())).build())
                        .build());
    }

    @Test
    void getSummary_returnsTotalEvents() throws Exception {
        mockMvc.perform(get("/v1/insights/events/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalEvents").isNumber());
    }

    @Test
    void getSummary_passesTheSourceAndFacilityFilters() throws Exception {
        mockMvc.perform(get("/v1/insights/events/summary").param("source", "spice").param("facilityId", "FAC-1"))
                .andExpect(status().isOk());
        verify(eventVolumeService).getSummary("FAC-1", "spice", null, null);
    }

    @Test
    void getByResourceType_passesTheSourceAndFacilityFilters() throws Exception {
        mockMvc.perform(get("/v1/insights/events/by-resource-type").param("source", "spice").param("facilityId", "FAC-1"))
                .andExpect(status().isOk());
        verify(eventVolumeService).getByResourceType("FAC-1", "spice", null, null);
    }

    @Test
    void getTrends_returnsTrendData() throws Exception {
        mockMvc.perform(get("/v1/insights/events/trends").param("interval", "monthly"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.interval").value("monthly"))
                .andExpect(jsonPath("$.data.trends").isArray());
    }

    @Test
    void getByResourceType_returnsGroupedCounts() throws Exception {
        mockMvc.perform(get("/v1/insights/events/by-resource-type"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data[0].resourceType").isString());
    }

    @Test
    void getByFacility_returnsGroupedCounts() throws Exception {
        mockMvc.perform(get("/v1/insights/events/by-facility"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());
    }

    @Test
    void getByPractitioner_returnsGroupedCounts() throws Exception {
        mockMvc.perform(get("/v1/insights/events/by-practitioner"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());
    }

    @Test
    void getBySource_returnsGroupedCounts() throws Exception {
        mockMvc.perform(get("/v1/insights/events/by-source"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());
    }

    @Test
    void getByFacility_passesTheResourceTypeFilter() throws Exception {
        mockMvc.perform(get("/v1/insights/events/by-facility").param("resourceType", "Encounter"))
                .andExpect(status().isOk());
        verify(eventVolumeService).getByFacility("Encounter", null, null, null);
    }

    @Test
    void getByPractitioner_passesTheFacilityFilter() throws Exception {
        mockMvc.perform(get("/v1/insights/events/by-practitioner").param("facilityId", "FAC-1"))
                .andExpect(status().isOk());
        verify(eventVolumeService).getByPractitioner("FAC-1", null, null, null);
    }

    @Test
    void getByPractitioner_passesTheResourceTypeFilter() throws Exception {
        mockMvc.perform(get("/v1/insights/events/by-practitioner").param("resourceType", "Encounter"))
                .andExpect(status().isOk());
        verify(eventVolumeService).getByPractitioner(null, "Encounter", null, null);
    }

    @Test
    void getTrends_passesTheResourceTypeFilter() throws Exception {
        mockMvc.perform(get("/v1/insights/events/trends").param("resourceType", "Encounter"))
                .andExpect(status().isOk());
        verify(eventVolumeService).getTrends("weekly", null, null, null, null, "Encounter");
    }

    @Test
    void getByFacility_pagesWithTheNextCursor() throws Exception {
        String body = mockMvc.perform(get("/v1/insights/events/by-facility").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].facilityId").value(org.hamcrest.Matchers.contains("fac-1", "fac-2")))
                .andExpect(jsonPath("$.pagination.hasMore").value(true))
                .andReturn().getResponse().getContentAsString();
        String next = com.jayway.jsonpath.JsonPath.read(body, "$.pagination.nextCursor");

        mockMvc.perform(get("/v1/insights/events/by-facility").param("limit", "2").param("cursor", next))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].facilityId").value(org.hamcrest.Matchers.contains("fac-3")))
                .andExpect(jsonPath("$.pagination.hasMore").value(false));
    }

    @Test
    void getByFacility_withoutALimitReturnsEveryFacility() throws Exception {
        when(eventVolumeService.getByFacility(any(), any(), any(), any())).thenReturn(facilities(60));

        mockMvc.perform(get("/v1/insights/events/by-facility"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(60))
                .andExpect(jsonPath("$.data[59].facilityId").value("FAC-59"))
                .andExpect(jsonPath("$.pagination.hasMore").value(false))
                .andExpect(jsonPath("$.pagination.nextCursor").doesNotExist());
    }

    @Test
    void getByFacility_aCursorWithoutALimitGivesAPageOf50() throws Exception {
        when(eventVolumeService.getByFacility(any(), any(), any(), any())).thenReturn(facilities(60));
        String body = mockMvc.perform(get("/v1/insights/events/by-facility").param("limit", "5"))
                .andReturn().getResponse().getContentAsString();
        String next = com.jayway.jsonpath.JsonPath.read(body, "$.pagination.nextCursor");

        mockMvc.perform(get("/v1/insights/events/by-facility").param("cursor", next))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(50))
                .andExpect(jsonPath("$.data[0].facilityId").value("FAC-05"))
                .andExpect(jsonPath("$.pagination.limit").value(50))
                .andExpect(jsonPath("$.pagination.hasMore").value(true));
    }

    @Test
    void getByFacility_rejectsALimitBelowOneAndACursorItDidNotIssue() throws Exception {
        mockMvc.perform(get("/v1/insights/events/by-facility").param("limit", "0"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/v1/insights/events/by-facility").param("cursor", "not base64!"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    /** {@code n} facilities, FAC-00 to FAC-(n-1), sorted by id as the service returns them. */
    private static List<FacilityEventCountDto> facilities(int n) {
        return java.util.stream.IntStream.range(0, n)
                .mapToObj(i -> FacilityEventCountDto.builder().facilityId(String.format("FAC-%02d", i))
                        .totalEvents(1).byResourceType(List.of()).build())
                .toList();
    }

    @Test
    void getByPractitioner_pagesWithTheNextCursor() throws Exception {
        String body = mockMvc.perform(get("/v1/insights/events/by-practitioner").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].practitionerRef")
                        .value(org.hamcrest.Matchers.contains("Practitioner/1", "Practitioner/2")))
                .andExpect(jsonPath("$.pagination.limit").value(2))
                .andExpect(jsonPath("$.pagination.hasMore").value(true))
                .andReturn().getResponse().getContentAsString();
        String next = com.jayway.jsonpath.JsonPath.read(body, "$.pagination.nextCursor");

        mockMvc.perform(get("/v1/insights/events/by-practitioner").param("limit", "2").param("cursor", next))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].practitionerRef").value(org.hamcrest.Matchers.contains("Practitioner/3")))
                .andExpect(jsonPath("$.pagination.hasMore").value(false))
                .andExpect(jsonPath("$.pagination.nextCursor").doesNotExist());
    }

    @Test
    void getByPractitioner_capsTheLimitAt200() throws Exception {
        mockMvc.perform(get("/v1/insights/events/by-practitioner").param("limit", "500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.limit").value(200));
    }

    @Test
    void getByPractitioner_rejectsACursorItDidNotReturn() throws Exception {
        mockMvc.perform(get("/v1/insights/events/by-practitioner").param("cursor", "not base64!"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    void getBySource_passesTheFacilityFilter() throws Exception {
        mockMvc.perform(get("/v1/insights/events/by-source").param("facilityId", "FAC-1"))
                .andExpect(status().isOk());
        verify(eventVolumeService).getBySource("FAC-1", null, null);
    }

    @Test
    void wrongMethod_isMethodNotAllowedWithAnAllowHeader() throws Exception {
        mockMvc.perform(post("/v1/insights/events/summary"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", org.hamcrest.Matchers.containsString("GET")));
    }

    @Test
    void sourceComparison_returnsOverlapAndUnique() throws Exception {
        mockMvc.perform(get("/v1/insights/events/source-comparison")
                        .param("sourceA", "ebuzima/kigali-south")
                        .param("sourceB", "rhie-mediator")
                        .param("windowSeconds", "300"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sourceA").value("ebuzima/kigali-south"))
                .andExpect(jsonPath("$.data.sourceB").value("rhie-mediator"))
                .andExpect(jsonPath("$.data.matchWindowSeconds").value(300))
                .andExpect(jsonPath("$.data.sourceASummary.source").value("ebuzima/kigali-south"))
                .andExpect(jsonPath("$.data.sourceASummary.totalEvents").isNumber())
                .andExpect(jsonPath("$.data.sourceASummary.uniqueEvents").isNumber())
                .andExpect(jsonPath("$.data.sourceBSummary.source").value("rhie-mediator"))
                .andExpect(jsonPath("$.data.overlap.totalOverlappingEvents").isNumber())
                .andExpect(jsonPath("$.data.overlap.byResourceType").isArray());
    }

    @Test
    void unknownPath_isNotFound() throws Exception {
        mockMvc.perform(get("/v1/insights/no-such-endpoint"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    @Test
    void sourceComparison_requiresBothSources() throws Exception {
        mockMvc.perform(get("/v1/insights/events/source-comparison")
                        .param("sourceA", "ebuzima/kigali-south"))
                .andExpect(status().isBadRequest());
    }
}
