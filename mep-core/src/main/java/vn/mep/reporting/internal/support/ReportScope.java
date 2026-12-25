package vn.mep.reporting.internal.support;

import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Phần số liệu một người được xem trong một báo cáo; cũng là một phần khóa của bộ nhớ 15 giây, nên hai người khác quyền không bao giờ
 * dùng chung kết quả.
 *
 * @param orgUnitIds  các đơn vị được xem (đã gồm đơn vị cấp dưới); {@code null} là cả doanh nghiệp, kể cả số không chia được cho đơn vị
 *                    nào. Không bao giờ rỗng
 * @param costVisible được xem giá vốn, giá trị tồn, chi phí trên <b>toàn bộ</b> phạm vi này
 */
public record ReportScope(@Nullable Set<UUID> orgUnitIds, boolean costVisible) {

    public ReportScope {
        if (orgUnitIds != null) {
            if (orgUnitIds.isEmpty()) {
                throw new IllegalArgumentException("Phạm vi báo cáo không có đơn vị nào; cả doanh nghiệp là null.");
            }
            orgUnitIds = Set.copyOf(orgUnitIds);
        }
    }

    public boolean wholeTenant() {
        return orgUnitIds == null;
    }

    /** Điều kiện lọc đơn vị để nối vào sau một điều kiện khác; rỗng khi xem cả doanh nghiệp. Đi cùng {@link #bind}. */
    public String filter(String orgUnitColumn) {
        return wholeTenant() ? "" : " and " + orgUnitColumn + " in (:reportUnits)";
    }

    /** Gắn tham số của {@link #filter}. */
    public JdbcClient.StatementSpec bind(JdbcClient.StatementSpec statement) {
        return orgUnitIds == null ? statement : statement.param("reportUnits", orgUnitIds);
    }
}
