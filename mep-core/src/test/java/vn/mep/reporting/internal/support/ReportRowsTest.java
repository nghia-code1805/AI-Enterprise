package vn.mep.reporting.internal.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.reporting.internal.ReportingErrorCode;

/** Giới hạn số dòng nhóm và cắt trang của báo cáo. */
class ReportRowsTest {

    @Test
    void tenThousandRowsPassAndOneMoreIsRefused() {
        assertThat(ReportRows.bounded(rows(ReportRows.MAX_ROWS))).hasSize(10_000);

        assertThatThrownBy(() -> ReportRows.bounded(rows(ReportRows.FETCH_LIMIT)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ReportingErrorCode.TOO_LARGE));
    }

    @Test
    void pagesCoverEveryRowOnceAndPastTheEndIsEmpty() {
        List<Integer> rows = rows(5);

        assertThat(page(rows, 0, 2).items()).containsExactly(0, 1);
        assertThat(page(rows, 2, 2).items()).containsExactly(4);
        assertThat(page(rows, 3, 2).items()).isEmpty();
        assertThat(page(rows, 0, 2).totalItems()).isEqualTo(5);
        assertThat(page(rows, 0, 2).totalPages()).isEqualTo(3);
        assertThat(page(rows(4), 0, 2).totalPages()).isEqualTo(2);
        assertThat(page(List.of(), 0, 2).totalPages()).isZero();
    }

    private static PageResult<Integer> page(List<Integer> rows, int page, int size) {
        return ReportRows.page(rows, new PageQuery(page, size, Sort.unsorted()));
    }

    private static List<Integer> rows(int count) {
        return IntStream.range(0, count).boxed().toList();
    }
}
