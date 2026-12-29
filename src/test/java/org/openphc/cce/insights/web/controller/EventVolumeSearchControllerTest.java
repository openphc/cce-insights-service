package org.openphc.cce.insights.web.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.openphc.cce.insights.service.EventVolumeService;
import org.openphc.cce.insights.web.dto.ApiResponse;
import org.openphc.cce.insights.web.dto.FacilityEventCountDto;
import org.openphc.cce.insights.web.dto.PractitionerEventCountDto;

/**
 * The Events page's By Facility and By Practitioner tables search through the service: the search
 * narrows the whole list before the paging, so a match on a later page is still found.
 */
class EventVolumeSearchControllerTest {

    private final EventVolumeService service = mock(EventVolumeService.class);
    private final EventVolumeController controller = new EventVolumeController(service);

    private static List<FacilityEventCountDto> facilities(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> FacilityEventCountDto.builder()
                .facilityId("FID-" + i).facilityName((i == 37 ? "Kanja" : "Facility") + " " + i)
                .totalEvents(1000 - i).byResourceType(List.of()).build()).toList();
    }

    private static List<PractitionerEventCountDto> practitioners(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> PractitionerEventCountDto.builder()
                .practitionerRef("Practitioner/P-" + i).practitionerDisplay(i == 33 ? "Dr Wanjiru" : "Dr " + i)
                .facilityId("FID-1").totalEvents(1000 - i).byResourceType(List.of()).build()).toList();
    }

    @Test
    void aFacilitySearchFindsAMatchBeyondTheFirstPageByNameOrId() {
        when(service.getByFacility(any(), any(), any(), any())).thenReturn(facilities(50));

        ApiResponse<List<FacilityEventCountDto>> byName =
                controller.getByFacility(null, null, null, 20, null, null, null, "kanja").getBody();
        ApiResponse<List<FacilityEventCountDto>> byId =
                controller.getByFacility(null, null, null, 20, null, null, null, "fid-42").getBody();

        assertThat(byName.getData()).extracting(FacilityEventCountDto::getFacilityId).containsExactly("FID-37");
        assertThat(byName.getPagination().isHasMore()).isFalse();
        assertThat(byId.getData()).extracting(FacilityEventCountDto::getFacilityId).containsExactly("FID-42");
    }

    @Test
    void withoutASearchTheFacilityListIsPagedAsBefore() {
        when(service.getByFacility(any(), any(), any(), any())).thenReturn(facilities(50));

        ApiResponse<List<FacilityEventCountDto>> page =
                controller.getByFacility(null, null, null, 20, null, null, null, null).getBody();

        assertThat(page.getData()).hasSize(20);
        assertThat(page.getPagination().isHasMore()).isTrue();
    }

    @Test
    void aPractitionerSearchMatchesTheDisplayNameOrTheReference() {
        when(service.getByPractitioner(any(), any(), any(), any())).thenReturn(practitioners(60));

        ApiResponse<List<PractitionerEventCountDto>> byName =
                controller.getByPractitioner(null, null, null, null, null, 20, null, "wanjiru").getBody();
        ApiResponse<List<PractitionerEventCountDto>> byRef =
                controller.getByPractitioner(null, null, null, null, null, 20, null, "P-45").getBody();

        assertThat(byName.getData()).extracting(PractitionerEventCountDto::getPractitionerRef)
                .containsExactly("Practitioner/P-33");
        assertThat(byRef.getData()).extracting(PractitionerEventCountDto::getPractitionerRef)
                .containsExactly("Practitioner/P-45");
    }
}
