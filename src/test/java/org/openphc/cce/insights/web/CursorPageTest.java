package org.openphc.cce.insights.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Pages of a list sorted by a unique key: each item once, in order, whatever the page size. */
class CursorPageTest {

    private static final List<String> KEYS = List.of("a", "b", "c", "d", "e");

    @Test
    void theFirstPageStartsAtTheFirstItem() {
        CursorPage<String> page = CursorPage.of(KEYS, Function.identity(), 2, null);

        assertThat(page.items()).containsExactly("a", "b");
        assertThat(page.pagination().isHasMore()).isTrue();
        assertThat(page.pagination().getNextCursor()).isNotBlank();
        assertThat(page.pagination().getLimit()).isEqualTo(2);
    }

    @Test
    void theNextCursorStartsTheNextPage() {
        String next = CursorPage.of(KEYS, Function.identity(), 2, null).pagination().getNextCursor();

        assertThat(CursorPage.of(KEYS, Function.identity(), 2, next).items()).containsExactly("c", "d");
    }

    @Test
    void theLastPageHasNoNextCursor() {
        CursorPage<String> page = CursorPage.of(KEYS, Function.identity(), 5, null);

        assertThat(page.items()).containsExactly("a", "b", "c", "d", "e");
        assertThat(page.pagination().isHasMore()).isFalse();
        assertThat(page.pagination().getNextCursor()).isNull();
    }

    @Test
    void walkingEveryPageGivesEachItemOnceInOrder() {
        List<String> many = IntStream.range(0, 451).mapToObj(i -> String.format("FAC-%04d", i)).toList();
        List<String> seen = new ArrayList<>();
        String cursor = null;
        do {
            CursorPage<String> page = CursorPage.of(many, Function.identity(), 100, cursor);
            seen.addAll(page.items());
            cursor = page.pagination().getNextCursor();
        } while (cursor != null);

        assertThat(seen).isEqualTo(many);
    }

    @Test
    void anItemRemovedBetweenRequestsMakesTheNextPageNeitherSkipNorRepeat() {
        String next = CursorPage.of(KEYS, Function.identity(), 2, null).pagination().getNextCursor();

        // "b", the last item of the first page, is gone; "a" is gone too.
        assertThat(CursorPage.of(List.of("c", "d", "e"), Function.identity(), 2, next).items()).containsExactly("c", "d");
    }

    @Test
    void anItemAddedBeforeTheCursorDoesNotShiftTheNextPage() {
        String next = CursorPage.of(KEYS, Function.identity(), 2, null).pagination().getNextCursor();

        assertThat(CursorPage.of(List.of("a", "aa", "b", "c", "d", "e"), Function.identity(), 2, next).items())
                .containsExactly("c", "d");
    }

    @Test
    void theLimitIsCappedAt200() {
        List<String> many = IntStream.range(0, 300).mapToObj(i -> String.format("%03d", i)).toList();

        CursorPage<String> page = CursorPage.of(many, Function.identity(), 1_000, null);

        assertThat(page.items()).hasSize(200);
        assertThat(page.pagination().getLimit()).isEqualTo(200);
    }

    @Test
    void aLimitBelowOneIsRejected() {
        assertThatThrownBy(() -> CursorPage.of(KEYS, Function.identity(), 0, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aCursorThisEndpointDidNotReturnIsRejected() {
        assertThatThrownBy(() -> CursorPage.of(KEYS, Function.identity(), 2, "not base64!"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void optInWithNeitherLimitNorCursorGivesTheWholeList() {
        List<String> many = IntStream.range(0, 60).mapToObj(i -> String.format("%02d", i)).toList();

        CursorPage<String> page = CursorPage.ofOptIn(many, Function.identity(), null, null);

        assertThat(page.items()).isEqualTo(many);
        assertThat(page.pagination().isHasMore()).isFalse();
        assertThat(page.pagination().getNextCursor()).isNull();
    }

    @Test
    void optInWithALimitPages() {
        CursorPage<String> page = CursorPage.ofOptIn(KEYS, Function.identity(), 2, null);

        assertThat(page.items()).containsExactly("a", "b");
        assertThat(page.pagination().isHasMore()).isTrue();
    }

    @Test
    void optInWithACursorButNoLimitUsesTheDefaultPageSize() {
        List<String> many = IntStream.range(0, 60).mapToObj(i -> String.format("%02d", i)).toList();
        String afterFirst = CursorPage.of(many, Function.identity(), 1, null).pagination().getNextCursor();

        CursorPage<String> page = CursorPage.ofOptIn(many, Function.identity(), null, afterFirst);

        assertThat(page.items()).hasSize(CursorPage.DEFAULT_LIMIT).startsWith("01");
    }

    @Test
    void anEmptyListIsOneEmptyLastPage() {
        CursorPage<String> page = CursorPage.of(List.<String>of(), Function.identity(), 50, null);

        assertThat(page.items()).isEmpty();
        assertThat(page.pagination().isHasMore()).isFalse();
        assertThat(page.pagination().getNextCursor()).isNull();
    }
}
