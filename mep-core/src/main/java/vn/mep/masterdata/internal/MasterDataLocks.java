package vn.mep.masterdata.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.TenantContext;

/**
 * Khóa advisory theo (tenant, bảng) cho thay đổi làm cây hoặc mã duy nhất phụ thuộc vào dòng khác. Mỗi thao tác ghi chạy trong
 * transaction READ COMMITTED riêng, nên hai request đồng thời có thể cùng thấy "chưa có chu trình" hoặc "chưa có mã này": khóa
 * xếp chúng thành hàng, người sau thấy kết quả của người trước. Khóa nhả khi transaction kết thúc.
 */
@Component
public class MasterDataLocks {

    private final JdbcClient jdbc;

    MasterDataLocks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Lấy khóa của {@code resource} (ví dụ {@code md.org_unit}) trong tenant hiện tại; gọi trong transaction đang chạy. */
    public void lock(String resource) {
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:resource), hashtext(cast(:tenant as text)))")
                .param("resource", resource)
                .param("tenant", TenantContext.requireTenantId())
                .query(resultSet -> {});
    }
}
