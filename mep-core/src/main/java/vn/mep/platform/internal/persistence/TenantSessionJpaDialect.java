package vn.mep.platform.internal.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import org.hibernate.Session;
import org.springframework.orm.jpa.vendor.HibernateJpaDialect;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import vn.mep.platform.kernel.TenantContext;

/**
 * Đặt biến phiên của PostgreSQL ngay khi một transaction bắt đầu (ADR 0004): {@code app.tenant_id} lấy từ
 * {@link TenantContext} cho Row-Level Security, cùng {@code lock_timeout}, {@code statement_timeout} và
 * {@code idle_in_transaction_session_timeout} từ {@link DbSessionProperties}.
 * <p>
 * Cả bốn đặt bằng {@code set_config(..., true)} (chỉ có hiệu lực trong transaction), trong <b>một</b> câu lệnh, nên
 * kết nối trả về pool tự sạch sau commit hoặc rollback và biến phiên không rò sang request sau. Giá trị truyền
 * bằng tham số bind, không ghép vào SQL. Mỗi transaction (kể cả REQUIRES_NEW và read-only) đi qua đây nên đều có
 * đủ bốn biến.
 * <p>
 * Hệ quả cần nhớ:
 * <ul>
 *   <li>mọi truy cập database phải nằm trong transaction: ngoài transaction không có tenant nên đọc, sửa và xóa thấy
 *       0 dòng (không báo lỗi), còn {@code insert} bị RLS từ chối với SQLState {@code 42501};</li>
 *   <li>tenant đọc một lần lúc bắt đầu: đổi {@link TenantContext} giữa chừng không đổi tenant của transaction
 *       đang chạy.</li>
 * </ul>
 * Lỗi khi đặt biến phiên làm {@code JpaTransactionManager} đóng EntityManager và ném
 * {@code CannotCreateTransactionException}: transaction không bao giờ chạy mà thiếu cách ly.
 */
final class TenantSessionJpaDialect extends HibernateJpaDialect {

    private static final String SET_SESSION_SETTINGS = "select set_config('app.tenant_id', ?, true),"
            + " set_config('lock_timeout', ?, true), set_config('statement_timeout', ?, true),"
            + " set_config('idle_in_transaction_session_timeout', ?, true)";

    private final transient DbSessionProperties properties;

    TenantSessionJpaDialect(DbSessionProperties properties) {
        this.properties = properties;
    }

    @Override
    public Object beginTransaction(EntityManager entityManager, TransactionDefinition definition)
            throws PersistenceException, SQLException, TransactionException {
        Object transactionData = super.beginTransaction(entityManager, definition);
        // Chuỗi rỗng khi không có tenant: policy RLS chuyển "" thành null nên transaction không thấy dòng nào.
        String tenant = TenantContext.currentTenantId().map(UUID::toString).orElse("");
        String lockTimeoutMillis = String.valueOf(properties.lockTimeout().toMillis());
        String statementTimeoutMillis =
                String.valueOf(properties.statementTimeout().toMillis());
        String idleInTransactionTimeoutMillis =
                String.valueOf(properties.idleInTransactionTimeout().toMillis());
        entityManager
                .unwrap(Session.class)
                .doWork(connection -> applySessionSettings(
                        connection, tenant, lockTimeoutMillis, statementTimeoutMillis, idleInTransactionTimeoutMillis));
        return transactionData;
    }

    private static void applySessionSettings(
            Connection connection,
            String tenant,
            String lockTimeoutMillis,
            String statementTimeoutMillis,
            String idleInTransactionTimeoutMillis)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SET_SESSION_SETTINGS)) {
            statement.setString(1, tenant);
            statement.setString(2, lockTimeoutMillis);
            statement.setString(3, statementTimeoutMillis);
            statement.setString(4, idleInTransactionTimeoutMillis);
            statement.execute();
        }
    }
}
