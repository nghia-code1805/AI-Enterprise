package vn.mep.platform.internal.persistence;

import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.platform.kernel.ReportingUnavailableException;

/**
 * Kiểm role của kết nối đọc báo cáo, bản mềm của {@link DatabaseRoleGuard} (ADR 0019, mục "Cập nhật 2026-12-25"):
 * <ul>
 *   <li>lúc khởi động nối được mà role bỏ qua được Row-Level Security: từ chối khởi động, như pool chính;
 *   <li>lúc khởi động không nối được: ghi {@code WARN} và vẫn khởi động, kiểm lại ở lần đọc đầu tiên;
 *   <li>kiểm muộn mà role sai: ghi {@code ERROR} và từ chối mọi lần đọc cho tới khi khởi động lại với cấu hình đúng.
 * </ul>
 * Không câu truy vấn báo cáo nào chạy trước khi {@link #requireVerified()} qua.
 */
final class ReportingRoleGuard implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(ReportingRoleGuard.class);

    private enum State {
        UNVERIFIED,
        VERIFIED,
        REJECTED
    }

    private final DatabaseRoleGuard guard;
    private final AtomicReference<State> state = new AtomicReference<>(State.UNVERIFIED);

    ReportingRoleGuard(JdbcClient reportingJdbcClient) {
        this.guard = new DatabaseRoleGuard(reportingJdbcClient, ReportingDataSourceConfiguration.POOL_NAME);
    }

    @Override
    public void afterSingletonsInstantiated() {
        try {
            guard.verify();
            state.set(State.VERIFIED);
        } catch (DataAccessException unreachable) {
            log.warn(
                    "Pool {} không nối được database lúc khởi động: báo cáo trả 503 cho tới khi nối lại được, phần khác chạy bình"
                            + " thường. Quyền của role sẽ kiểm ở lần nối đầu tiên.",
                    ReportingDataSourceConfiguration.POOL_NAME,
                    unreachable);
        }
    }

    /**
     * Qua khi role đã được kiểm là an toàn; chưa kiểm thì kiểm ngay.
     *
     * @throws DataAccessException            khi chưa nối được để kiểm
     * @throws ReportingUnavailableException khi role bỏ qua được Row-Level Security
     */
    void requireVerified() {
        if (state.get() == State.UNVERIFIED) {
            try {
                guard.verify();
                state.compareAndSet(State.UNVERIFIED, State.VERIFIED);
            } catch (RoleBypassesRlsException unsafe) {
                if (state.getAndSet(State.REJECTED) != State.REJECTED) {
                    log.error(
                            "Từ chối mọi báo cáo: role của pool {} bỏ qua được cách ly tenant. Sửa MEP_REPORTING_DB_* rồi khởi động lại.",
                            ReportingDataSourceConfiguration.POOL_NAME,
                            unsafe);
                }
            }
        }
        if (state.get() == State.REJECTED) {
            throw new ReportingUnavailableException("Role của kết nối báo cáo không an toàn.", null);
        }
    }
}
