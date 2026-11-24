package vn.mep.platform.internal.audit;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import org.hibernate.Session;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.engine.spi.TransactionCompletionCallbacks.AfterCompletionCallback;
import org.hibernate.engine.spi.TransactionCompletionCallbacks.BeforeCompletionCallback;
import vn.mep.platform.kernel.Ids;

/**
 * Ghi các {@link AuditEntry} của một phiên Hibernate vào {@code plt.audit_log} <b>trong cùng transaction với thay đổi, trước
 * khi commit, đúng một lần</b> (ADR 0017).
 * <p>
 * Cách làm: listener ({@link AuditEventListener}) chỉ <b>gom</b> dòng vào hàng chờ của phiên ({@link #enqueue}); lần gom đầu
 * của một transaction đăng ký hai callback trên phiên (đăng ký ở {@code TransactionCompletionCallbacks}, cùng cơ chế của
 * {@code ActionQueue}):
 * <ul>
 *   <li><b>trước khi hoàn tất transaction</b> ({@code BeforeCompletionCallback}): Hibernate đã flush hết thay đổi còn lại
 *       (nên hàng chờ đã đủ), rồi gọi callback này; nó ghi cả hàng chờ bằng một lô {@code insert} JDBC trên <b>chính connection
 *       của phiên</b>, tức trong transaction đang chạy. Lỗi ở đây (SQL, mạng, dữ liệu sai) không bị nuốt: ném ra thì
 *       commit thất bại và transaction rollback, thay đổi nghiệp vụ mất theo, không có thay đổi nào mà thiếu dấu vết;</li>
 *   <li><b>sau khi hoàn tất</b> ({@code AfterCompletionCallback}, chạy cả khi commit lẫn rollback): bỏ hàng chờ của phiên.
 *       Rollback thì callback ghi không bao giờ chạy và dòng chờ bị bỏ cùng hàng chờ, nên phiên dùng lại cho transaction sau
 *       (một {@code EntityManager} sống qua nhiều transaction) không mang dòng của transaction đã rollback sang.</li>
 * </ul>
 * Ghi bằng JDBC (không bằng JPA) để việc ghi nhật ký không sinh thêm sự kiện flush của chính nó.
 * <p>
 * Hàng chờ nằm ở một {@link WeakHashMap} theo phiên (như Envers giữ tiến trình của nó): phiên bị thu gom thì hàng chờ đi theo,
 * không rò bộ nhớ dù transaction không bao giờ hoàn tất. Callback không giữ tham chiếu mạnh tới phiên (nhận phiên qua tham
 * số).
 * <p>
 * Hai điều cần nhớ khi nâng Hibernate hay đo tải: (1) {@code TransactionCompletionCallbacks} là API {@code @Incubating} của
 * Hibernate 7.4, có thể đổi giữa các bản; ba IT của nhật ký (rollback không để dòng, đúng một lần, lỗi ghi làm hỏng commit)
 * là chốt chặn; (2) mọi lần gom đi qua một khóa {@code synchronized} chung của {@code pending}: đo ở M8 trước khi coi là
 * đủ nhanh.
 */
final class AuditWriter {

    private static final String INSERT_SQL =
            "insert into plt.audit_log (id, tenant_id, occurred_at, actor_id, actor_kind,"
                    + " source, client_ip, trace_id, entity_type, entity_id, action, changes)"
                    + " values (?, ?, ?, ?, ?, ?, cast(? as inet), ?, ?, ?, ?, cast(? as jsonb))";

    /** Hàng chờ theo phiên. Phiên chỉ chạy trên một luồng; map dùng chung giữa các phiên nên phải đồng bộ. */
    private final Map<SharedSessionContractImplementor, List<AuditEntry>> pending =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Gom {@code entry} vào hàng chờ của {@code session}; lần gom đầu của một transaction đăng ký callback ghi.
     *
     * @throws IllegalStateException khi phiên không ở trong một transaction: callback "trước khi hoàn tất" chỉ chạy ở
     *                               transaction, nên ngoài transaction dòng nhật ký sẽ mất mà không báo
     */
    void enqueue(SharedSessionContractImplementor session, AuditEntry entry) {
        synchronized (pending) {
            List<AuditEntry> entries = pending.get(session);
            if (entries == null) {
                if (!session.isTransactionInProgress()) {
                    throw new IllegalStateException(
                            "Không ghi được nhật ký thay đổi ngoài transaction: thay đổi thực thể @AuditTrail phải nằm trong"
                                    + " một transaction để dòng nhật ký được ghi cùng nó.");
                }
                entries = new ArrayList<>();
                pending.put(session, entries);
                List<AuditEntry> queue = entries;
                session.getTransactionCompletionCallbacks()
                        .registerCallback((BeforeCompletionCallback) completing -> write(completing, queue));
                session.getTransactionCompletionCallbacks()
                        .registerCallback((AfterCompletionCallback) (success, completed) -> pending.remove(completed));
            }
            entries.add(entry);
        }
    }

    /** Ghi cả hàng chờ trên connection của {@code session}; hàng chờ được tháo rỗng nên một lần gọi lại không ghi hai lần. */
    private static void write(SharedSessionContractImplementor session, List<AuditEntry> queue) {
        List<AuditEntry> toWrite = List.copyOf(queue);
        queue.clear();
        if (toWrite.isEmpty()) {
            return;
        }
        if (!(session instanceof Session hibernateSession)) {
            throw new IllegalStateException("Phiên Hibernate "
                    + session.getClass().getName() + " không hỗ trợ ghi nhật ký thay đổi bằng JDBC.");
        }
        hibernateSession.doWork(connection -> insertAll(connection, toWrite));
    }

    private static void insertAll(Connection connection, List<AuditEntry> entries) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(INSERT_SQL)) {
            for (AuditEntry entry : entries) {
                statement.setObject(1, Ids.newId());
                statement.setObject(2, entry.tenantId());
                statement.setObject(3, OffsetDateTime.ofInstant(entry.occurredAt(), ZoneOffset.UTC));
                statement.setObject(4, entry.actorId());
                statement.setString(5, entry.actorKind());
                statement.setString(6, entry.source());
                statement.setString(7, entry.clientIp());
                statement.setString(8, entry.traceId());
                statement.setString(9, entry.entityType());
                statement.setObject(10, entry.entityId());
                statement.setString(11, entry.action());
                statement.setString(12, entry.changesJson());
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }
}
