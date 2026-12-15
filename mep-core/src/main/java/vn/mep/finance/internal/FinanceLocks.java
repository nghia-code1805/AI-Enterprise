package vn.mep.finance.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.TenantContext;

/**
 * Khóa advisory theo (tenant, bảng) cho thay đổi mà tính duy nhất phụ thuộc vào dòng khác (mã quỹ không phân biệt hoa thường):
 * mỗi thao tác ghi chạy ở transaction READ COMMITTED riêng, hai request đồng thời có thể cùng thấy "chưa có mã này"; khóa xếp
 * chúng thành hàng và người sau nhận lỗi nghiệp vụ thay vì lỗi toàn vẹn. Khóa nhả khi transaction kết thúc.
 */
@Component
public class FinanceLocks {

    private final JdbcClient jdbc;

    FinanceLocks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Lấy khóa của {@code resource} (ví dụ {@code fin.cash_account}) trong tenant hiện tại; gọi trong transaction đang chạy. */
    public void lock(String resource) {
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:resource), hashtext(cast(:tenant as text)))")
                .param("resource", resource)
                .param("tenant", TenantContext.requireTenantId())
                .query(resultSet -> {});
    }
}
