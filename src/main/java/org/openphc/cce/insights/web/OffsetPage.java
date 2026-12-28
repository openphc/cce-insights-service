package org.openphc.cce.insights.web;

import org.openphc.cce.insights.web.dto.PaginationDto;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * One page of a list the service holds whole and in order, such as a ranking, where the cursor is
 * the offset of the page's first item (as the deviation and protocol patient lists' are) and the
 * pagination says how many items the whole list holds.
 */
public record OffsetPage<T>(List<T> items, PaginationDto pagination) {

    /** The page of {@code all} at {@code cursor}, at most {@code limit} items long. */
    public static <T> OffsetPage<T> of(List<T> all, int limit, String cursor) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1");
        }
        int start = Math.min(offsetIn(cursor), all.size());
        int end = Math.min(start + limit, all.size());
        boolean hasMore = end < all.size();
        return new OffsetPage<>(List.copyOf(all.subList(start, end)),
                new PaginationDto(limit, hasMore ? String.valueOf(end) : null, hasMore, (long) all.size()));
    }

    /** The whole list as one last page, with its size as the limit and the total. */
    public static <T> OffsetPage<T> whole(List<T> all) {
        return new OffsetPage<>(List.copyOf(all),
                new PaginationDto(all.size(), null, false, (long) all.size()));
    }

    /** The offset a cursor holds: 0 for none, and for one that isn't a whole number or is negative. */
    static int offsetIn(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(cursor.trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * The items whose name or ID contains {@code search}, ignoring case; every item when there is
     * no search. The list keeps its order, so an item keeps the rank it has in the whole list.
     */
    public static <T> List<T> matching(List<T> all, String search,
                                       Function<T, String> name, Function<T, String> id) {
        if (search == null || search.isBlank()) {
            return all;
        }
        String query = search.trim().toLowerCase(Locale.ROOT);
        return all.stream()
                .filter(item -> contains(name.apply(item), query) || contains(id.apply(item), query))
                .toList();
    }

    private static boolean contains(String value, String query) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(query);
    }
}
