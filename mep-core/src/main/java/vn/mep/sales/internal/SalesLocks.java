package vn.mep.sales.internal;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.TenantContext;

/**
 * Khóa advisory của bán hàng, nhả khi transaction kết thúc (thiết kế GĐ 2 mục 2.5):
 * <ul>
 *   <li>{@link #customer}: trình và duyệt đơn bán của một khách hàng xếp hàng ở đây trước khi tính mức dùng hạn mức công nợ
 *       (ADR 0047), nên hai đơn đồng thời không cùng lọt hạn mức. Khóa này đứng đầu thứ tự khóa (trước dòng đơn bán và tồn
 *       kho);</li>
 *   <li>{@link #lock}: theo (tenant, bảng) cho thay đổi mà tính duy nhất phụ thuộc dòng khác (mã bảng giá không phân biệt hoa
 *       thường).</li>
 * </ul>
 */
@Component
public class SalesLocks {

    private final JdbcClient jdbc;

    SalesLocks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Khóa độc quyền theo khách hàng; gọi trong transaction đang chạy. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void customer(UUID customerId) {
        jdbc.sql("select pg_advisory_xact_lock(hashtext('sal.customer'), hashtext(cast(:customer as text)))")
                .param("customer", customerId)
                .query(resultSet -> {});
    }

    /** Khóa của {@code resource} (ví dụ {@code sal.price_list}) trong tenant hiện tại; gọi trong transaction đang chạy. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(String resource) {
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:resource), hashtext(cast(:tenant as text)))")
                .param("resource", resource)
                .param("tenant", TenantContext.requireTenantId())
                .query(resultSet -> {});
    }
}
