package org.openphc.cce.insights.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** Offset paging over a list the service holds whole: the cursor is the offset, and the total is given. */
class OffsetPageTest {

    private static final List<String> LETTERS = List.of("a", "b", "c", "d", "e");

    @Test
    void theFirstPageGivesTheNextOffsetAndTheTotal() {
        OffsetPage<String> page = OffsetPage.of(LETTERS, 2, null);

        assertThat(page.items()).containsExactly("a", "b");
        assertThat(page.pagination().isHasMore()).isTrue();
        assertThat(page.pagination().getNextCursor()).isEqualTo("2");
        assertThat(page.pagination().getTotal()).isEqualTo(5L);
    }

    @Test
    void theLastPageIsShortAndHasNoNextCursor() {
        OffsetPage<String> page = OffsetPage.of(LETTERS, 2, "4");

        assertThat(page.items()).containsExactly("e");
        assertThat(page.pagination().isHasMore()).isFalse();
        assertThat(page.pagination().getNextCursor()).isNull();
    }

    @Test
    void anOffsetPastTheEndIsAnEmptyLastPage() {
        assertThat(OffsetPage.of(LETTERS, 2, "40").items()).isEmpty();
    }

    @Test
    void aCursorThatIsNotAnOffsetStartsAtTheTop() {
        assertThat(OffsetPage.of(LETTERS, 2, "abc").items()).containsExactly("a", "b");
        assertThat(OffsetPage.of(LETTERS, 2, "-3").items()).containsExactly("a", "b");
    }

    @Test
    void aLimitBelowOneIsRefused() {
        assertThatThrownBy(() -> OffsetPage.of(LETTERS, 0, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theWholeListIsOneLastPage() {
        OffsetPage<String> page = OffsetPage.whole(LETTERS);

        assertThat(page.items()).containsExactlyElementsOf(LETTERS);
        assertThat(page.pagination().isHasMore()).isFalse();
        assertThat(page.pagination().getTotal()).isEqualTo(5L);
    }

    @Test
    void aSearchMatchesTheNameOrTheIdIgnoringCaseAndKeepsTheOrder() {
        record Facility(String id, String name) {}
        List<Facility> facilities = List.of(
                new Facility("FID-1", "Kanja Health Centre"),
                new Facility("FID-2", "Embu Dispensary"),
                new Facility("KANJA-3", null));

        assertThat(OffsetPage.matching(facilities, " kanja ", Facility::name, Facility::id))
                .extracting(Facility::id).containsExactly("FID-1", "KANJA-3");
        assertThat(OffsetPage.matching(facilities, "", Facility::name, Facility::id)).hasSize(3);
    }
}
