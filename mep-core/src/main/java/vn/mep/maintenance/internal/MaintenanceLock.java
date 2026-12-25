package vn.mep.maintenance.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.TenantContext;

/**
 * Một khóa advisory cho mỗi tenant: mọi thao tác đổi thiết bị, chỉ số, kế hoạch và phiếu xếp hàng ở đây, kể cả việc lập phiếu theo lịch.
 * Các bảng này ít người ghi, còn điều kiện thì chéo nhau (phiếu mở, thiết bị đang dùng, giờ cộng dồn, số phiếu kế tiếp), nên một khóa chung
 * đơn giản và chắc hơn khóa từng dòng. Lấy trước khi đọc dữ liệu để kiểm.
 */
@Component
public class MaintenanceLock {

    private final JdbcClient jdbc;

    MaintenanceLock(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void acquire() {
        jdbc.sql("select pg_advisory_xact_lock(hashtext('mnt'), hashtext(cast(:tenant as text)))")
                .param("tenant", TenantContext.requireTenantId())
                .query(resultSet -> {});
    }
}
