package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

/** {@code PageResult} đổi trang của Spring Data thành thân JSON phẳng và giữ nguyên số liệu khi đổi kiểu phần tử. */
class PageResultTest {

    @Test
    void reportsPageNumberSizeAndTotals() {
        PageImpl<String> page = new PageImpl<>(List.of("c", "d"), PageRequest.of(1, 2), 5);

        PageResult<String> result = PageResult.of(page);

        assertThat(result.items()).containsExactly("c", "d");
        assertThat(result.page()).isEqualTo(1);
        assertThat(result.size()).isEqualTo(2);
        assertThat(result.totalItems()).isEqualTo(5);
        assertThat(result.totalPages()).isEqualTo(3);
    }

    @Test
    void mapKeepsTheNumbersAndConvertsTheItems() {
        PageResult<String> result = PageResult.of(new PageImpl<>(List.of("a", "bb"), PageRequest.of(0, 2), 4));

        PageResult<Integer> mapped = result.map(String::length);

        assertThat(mapped.items()).containsExactly(1, 2);
        assertThat(mapped.page()).isZero();
        assertThat(mapped.size()).isEqualTo(2);
        assertThat(mapped.totalItems()).isEqualTo(4);
        assertThat(mapped.totalPages()).isEqualTo(2);
    }
}
