package com.wedora.common.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

class ApiResponseTests {

    @Test
    void ofWrapsDataWithTimestampOnly() {
        ApiResponse<String> response = ApiResponse.of("value");

        assertThat(response.data()).isEqualTo("value");
        assertThat(response.meta().timestamp()).isNotNull();
        assertThat(response.meta().page()).isNull();
    }

    @Test
    void ofPageDescribesPaginationWithZeroBasedPageNumber() {
        PageImpl<String> page = new PageImpl<>(List.of("a", "b"), PageRequest.of(1, 2), 5);

        ApiResponse<List<String>> response = ApiResponse.ofPage(page);

        assertThat(response.data()).containsExactly("a", "b");
        assertThat(response.meta().page()).isEqualTo(new ApiResponse.PageInfo(1, 2, 5, 3));
    }
}
