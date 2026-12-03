package org.openphc.cce.insights.web;

import org.openphc.cce.insights.web.dto.PaginationDto;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.function.Function;

/**
 * One page of a list sorted by a unique text key, in ascending order.
 *
 * <ul>
 *   <li>The cursor is opaque to the caller. It holds the key of the last item of the previous page.</li>
 *   <li>A page starts after that key. So a page never repeats or skips an item, even when items are
 *       added or removed between two requests.</li>
 *   <li>{@code nextCursor} is null on the last page, and {@code hasMore} is false.</li>
 * </ul>
 */
public record CursorPage<T>(List<T> items, PaginationDto pagination) {

    /** The largest page the API serves (api-reference: "Page size (max 200)"). */
    public static final int MAX_LIMIT = 200;

    /** The page size when the caller sends a cursor but no limit. */
    public static final int DEFAULT_LIMIT = 50;

    /**
     * The page of {@code sortedByKey} that follows {@code cursor}. The list must be sorted by
     * {@code key} in ascending order, and each key must be unique.
     */
    public static <T> CursorPage<T> of(List<T> sortedByKey, Function<T, String> key, int limit, String cursor) {
        int size = pageSize(limit);
        int start = firstAfter(sortedByKey, key, keyIn(cursor));
        int end = Math.min(start + size, sortedByKey.size());
        List<T> items = List.copyOf(sortedByKey.subList(start, end));
        boolean hasMore = end < sortedByKey.size();
        String nextCursor = hasMore ? cursorFor(key.apply(items.get(items.size() - 1))) : null;
        return new CursorPage<>(items, new PaginationDto(size, nextCursor, hasMore));
    }

    /**
     * Paging that the caller turns on. With neither {@code limit} nor {@code cursor}, the whole list
     * comes back as one last page. A cursor without a limit uses {@link #DEFAULT_LIMIT}.
     */
    public static <T> CursorPage<T> ofOptIn(List<T> sortedByKey, Function<T, String> key,
                                            Integer limit, String cursor) {
        boolean pagingAsked = limit != null || (cursor != null && !cursor.isEmpty());
        if (!pagingAsked) {
            return whole(sortedByKey);
        }
        return of(sortedByKey, key, limit != null ? limit : DEFAULT_LIMIT, cursor);
    }

    /** The whole list as one last page: no next cursor, and its limit is the number of items. */
    static <T> CursorPage<T> whole(List<T> items) {
        return new CursorPage<>(List.copyOf(items), new PaginationDto(items.size(), null, false));
    }

    /** The page size asked for, capped at {@link #MAX_LIMIT}. Less than 1 is the caller's mistake. */
    static int pageSize(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1");
        }
        return Math.min(limit, MAX_LIMIT);
    }

    /** The key a cursor holds; null when there is no cursor (the first page). */
    static String keyIn(String cursor) {
        if (cursor == null || cursor.isEmpty()) {
            return null;
        }
        try {
            return new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("cursor is not one this endpoint returned");
        }
    }

    /** The cursor that starts the next page after {@code key}. */
    static String cursorFor(String key) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(key.getBytes(StandardCharsets.UTF_8));
    }

    /** Index of the first item whose key comes after {@code afterKey}; 0 when there is none. */
    private static <T> int firstAfter(List<T> sortedByKey, Function<T, String> key, String afterKey) {
        if (afterKey == null) {
            return 0;
        }
        int index = 0;
        while (index < sortedByKey.size() && key.apply(sortedByKey.get(index)).compareTo(afterKey) <= 0) {
            index++;
        }
        return index;
    }
}
