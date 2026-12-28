package org.openphc.cce.insights.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
@AllArgsConstructor
public class PaginationDto {
    private int limit;
    private String nextCursor;
    private boolean hasMore;
    /** How many items the whole list holds, for a "page X of Y" display; left out where not counted. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long total;

    public PaginationDto(int limit, String nextCursor, boolean hasMore) {
        this(limit, nextCursor, hasMore, null);
    }
}
