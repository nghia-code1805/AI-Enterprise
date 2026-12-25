package vn.mep.reporting.internal.support;

import java.util.List;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.reporting.internal.ReportingErrorCode;

/**
 * Giới hạn và cắt trang các dòng nhóm của một báo cáo. Báo cáo tính cả bảng một lần rồi cắt trang trong bộ nhớ: chuyển trang trong 15 giây
 * không chạy lại câu truy vấn, và dòng tổng luôn là tổng của mọi trang.
 */
public final class ReportRows {

    /** Số dòng nhóm tối đa của một báo cáo. */
    public static final int MAX_ROWS = 10_000;

    /** Câu truy vấn lấy dư một dòng để biết có vượt giới hạn hay không. */
    public static final int FETCH_LIMIT = MAX_ROWS + 1;

    private ReportRows() {}

    /** @throws BusinessException {@code MEP-BI-TOO-LARGE} khi có hơn {@link #MAX_ROWS} dòng */
    public static <T> List<T> bounded(List<T> rows) {
        if (rows.size() > MAX_ROWS) {
            throw new BusinessException(
                    ReportingErrorCode.TOO_LARGE,
                    "Báo cáo có hơn 10.000 dòng. Hãy thu hẹp khoảng ngày hoặc lọc thêm điều kiện.");
        }
        return List.copyOf(rows);
    }

    /** Tên hiện ra của một nhóm; nhóm không có khóa là phần không chia được cho nhóm nào. */
    public static String nameOf(@Nullable String key, @Nullable String name) {
        return name != null ? name : key == null ? "Chưa phân bổ" : key;
    }

    public static <T> PageResult<T> page(List<T> rows, PageQuery query) {
        int from = Math.min(query.page() * query.size(), rows.size());
        int to = Math.min(from + query.size(), rows.size());
        int pages = (rows.size() + query.size() - 1) / query.size();
        return new PageResult<>(rows.subList(from, to), query.page(), query.size(), rows.size(), pages);
    }
}
