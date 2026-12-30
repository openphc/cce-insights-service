package org.openphc.cce.insights.web.controller;

import org.junit.jupiter.api.Test;
import org.openphc.cce.insights.service.DeviationAnalyticsService;
import org.openphc.cce.insights.service.DeviationAnalyticsService.DeviationPage;
import org.openphc.cce.insights.web.dto.DeviationDto;
import org.openphc.cce.insights.web.dto.PaginationDto;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The deviations list is paged by the service: the cursor is the offset of the page's first
 * deviation, and the pagination carries the total so the UI can show "page X of Y".
 */
class DeviationControllerPagingTest {

    private final DeviationAnalyticsService service = mock(DeviationAnalyticsService.class);
    private final DeviationController controller = new DeviationController(service);

    private static List<DeviationDto> deviations(int count) {
        return IntStream.range(0, count).mapToObj(i -> DeviationDto.builder().patientId("P" + i).build()).toList();
    }

    private PaginationDto page(String cursor, int limit, int returned, long total) {
        when(service.getDeviations(any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new DeviationPage(deviations(returned), total));
        return controller.getDeviations(null, null, null, null, null, null, "shrp", limit, cursor).getBody().getPagination();
    }

    @Test
    void aMiddlePageGivesTheNextOffsetAndTheTotal() {
        PaginationDto pagination = page("20", 20, 20, 4132);

        verify(service).getDeviations(any(), any(), any(), eq("shrp"), any(), any(), eq(20), eq(20));
        assertThat(pagination.isHasMore()).isTrue();
        assertThat(pagination.getNextCursor()).isEqualTo("40");
        assertThat(pagination.getTotal()).isEqualTo(4132L);
    }

    @Test
    void theLastPageHasNoNextCursor() {
        PaginationDto pagination = page("4120", 20, 12, 4132);

        assertThat(pagination.isHasMore()).isFalse();
        assertThat(pagination.getNextCursor()).isNull();
    }

    @Test
    void aFullLastPageHasNoNextCursorEither() {
        PaginationDto pagination = page("40", 20, 20, 60);

        assertThat(pagination.isHasMore()).isFalse();
        assertThat(pagination.getNextCursor()).isNull();
    }

    @Test
    void noCursorOrAnUnreadableOneStartsAtTheFirstDeviation() {
        page(null, 20, 20, 100);
        verify(service).getDeviations(any(), any(), any(), any(), any(), any(), eq(20), eq(0));
    }
}
