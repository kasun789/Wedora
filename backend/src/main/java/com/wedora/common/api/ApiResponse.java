package com.wedora.common.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.data.domain.Page;

/**
 * Standard envelope for successful responses that return a body: {@code {"data": ..., "meta": {...}}}.
 * Errors never use this type; they use RFC 9457 problem details (see GlobalExceptionHandler).
 * Responses without a body (204 No Content) have no envelope.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(T data, Meta meta) {

    /** Response metadata. {@code page} is present for paginated collections only. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Meta(Instant timestamp, PageInfo page) {
    }

    /** Pagination details; {@code number} is zero-based. */
    public record PageInfo(int number, int size, long totalElements, int totalPages) {
    }

    public static <T> ApiResponse<T> of(T data) {
        return new ApiResponse<>(data, new Meta(now(), null));
    }

    public static <T> ApiResponse<List<T>> ofPage(Page<T> page) {
        PageInfo info = new PageInfo(page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
        return new ApiResponse<>(page.getContent(), new Meta(now(), info));
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }
}
