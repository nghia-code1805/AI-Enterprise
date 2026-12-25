package vn.mep.reporting.internal.support;

import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Điều kiện lọc bằng lời, in trên tệp xuất; đọc tên trong cùng lần đọc với số liệu. */
public final class ReportConditions {

    private ReportConditions() {}

    /** Đơn vị đang xem; trống khi xem cả doanh nghiệp. */
    public static Optional<String> unit(JdbcClient jdbc, @Nullable UUID orgUnitId, ReportScope scope) {
        if (orgUnitId == null) {
            return scope.wholeTenant() ? Optional.empty() : Optional.of("Đơn vị: các đơn vị người xuất được xem");
        }
        return named(jdbc, "Đơn vị", "org_unit", orgUnitId);
    }

    /**
     * {@code "<label>: <mã> – <tên>"}; trống khi không lọc hoặc id không có trong doanh nghiệp.
     *
     * @param view tên view tên của {@code bi}, là hằng số trong code
     */
    public static Optional<String> named(JdbcClient jdbc, String label, String view, @Nullable UUID id) {
        return id == null
                ? Optional.empty()
                : jdbc.sql("select code || ' – ' || name from bi." + view + " where id = :id")
                        .param("id", id)
                        .query(String.class)
                        .optional()
                        .map(name -> label + ": " + name);
    }
}
