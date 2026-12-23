package vn.mep.purchasing.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.TenantContext;

/** Khóa advisory của mua hàng theo (tenant, bảng), nhả khi transaction kết thúc: cho tính duy nhất kiểm ở service (mã yêu cầu báo giá). */
@Component
public class PurchasingLocks {

    private final JdbcClient jdbc;

    PurchasingLocks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Khóa của {@code resource} (ví dụ {@code pur.rfq}) trong tenant hiện tại; gọi trong transaction đang chạy. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(String resource) {
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:resource), hashtext(cast(:tenant as text)))")
                .param("resource", resource)
                .param("tenant", TenantContext.requireTenantId())
                .query(resultSet -> {});
    }
}
