package vn.mep.platform.internal.document;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import org.hibernate.Session;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.engine.spi.TransactionCompletionCallbacks.AfterCompletionCallback;
import org.hibernate.engine.spi.TransactionCompletionCallbacks.BeforeCompletionCallback;
import vn.mep.platform.kernel.Ids;

/**
 * Ghi các dòng {@link DocumentAction#EDIT} của một phiên Hibernate vào {@code plt.document_event} <b>trong cùng
 * transaction với thay đổi, trước khi commit, mỗi (chứng từ, người) đúng một lần</b> (ADR 0022). Cùng cơ chế với
 * {@code AuditWriter} của nhật ký thay đổi: listener chỉ gom, callback "trước khi hoàn tất" ghi cả hàng chờ bằng JDBC trên
 * connection của phiên (lỗi ghi làm hỏng commit, rollback thì không có dòng), callback "sau khi hoàn tất" bỏ hàng chờ.
 * Một chứng từ sửa nhiều lần (nhiều dòng, nhiều thuộc tính) trong một transaction chỉ ghi một dòng.
 */
final class DocumentEditWriter {

    /** Một lần sửa chứng từ. Hai lần sửa cùng chứng từ, cùng người, cùng thời điểm là một khóa. */
    record Edit(UUID tenantId, String documentType, UUID documentId, UUID actorId, Instant occurredAt) {

        /** Khóa trùng lặp: bỏ thời điểm để nhiều lần sửa trong một transaction gộp thành một dòng. */
        private record Key(UUID tenantId, String documentType, UUID documentId, UUID actorId) {}

        private Key key() {
            return new Key(tenantId, documentType, documentId, actorId);
        }
    }

    private static final String INSERT_SQL = "insert into plt.document_event (id, tenant_id, document_type,"
            + " document_id, action, level_no, actor_id, occurred_at, comment)"
            + " values (?, ?, ?, ?, 'EDIT', null, ?, ?, null)";

    /** Hàng chờ theo phiên; map dùng chung giữa các phiên nên phải đồng bộ. */
    private final Map<SharedSessionContractImplementor, Map<Object, Edit>> pending =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Gom một lần sửa vào hàng chờ của {@code session}; lần gom đầu của một transaction đăng ký callback ghi.
     *
     * @throws IllegalStateException khi phiên không ở trong transaction (dòng lịch sử sẽ mất mà không báo)
     */
    void enqueue(SharedSessionContractImplementor session, Edit edit) {
        synchronized (pending) {
            Map<Object, Edit> edits = pending.get(session);
            if (edits == null) {
                if (!session.isTransactionInProgress()) {
                    throw new IllegalStateException(
                            "Không ghi được lịch sử sửa chứng từ ngoài transaction: thay đổi chứng từ phải nằm trong một"
                                    + " transaction để dòng lịch sử được ghi cùng nó.");
                }
                edits = new LinkedHashMap<>();
                pending.put(session, edits);
                Map<Object, Edit> queue = edits;
                session.getTransactionCompletionCallbacks()
                        .registerCallback((BeforeCompletionCallback) completing -> write(completing, queue));
                session.getTransactionCompletionCallbacks()
                        .registerCallback((AfterCompletionCallback) (success, completed) -> pending.remove(completed));
            }
            edits.putIfAbsent(edit.key(), edit);
        }
    }

    private static void write(SharedSessionContractImplementor session, Map<Object, Edit> queue) {
        List<Edit> toWrite = new ArrayList<>(queue.values());
        queue.clear();
        if (toWrite.isEmpty()) {
            return;
        }
        if (!(session instanceof Session hibernateSession)) {
            throw new IllegalStateException("Phiên Hibernate "
                    + session.getClass().getName() + " không hỗ trợ ghi lịch sử sửa chứng từ bằng JDBC.");
        }
        hibernateSession.doWork(connection -> insertAll(connection, toWrite));
    }

    private static void insertAll(Connection connection, List<Edit> edits) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(INSERT_SQL)) {
            for (Edit edit : edits) {
                statement.setObject(1, Ids.newId());
                statement.setObject(2, edit.tenantId());
                statement.setString(3, edit.documentType());
                statement.setObject(4, edit.documentId());
                statement.setObject(5, edit.actorId());
                statement.setObject(6, OffsetDateTime.ofInstant(edit.occurredAt(), ZoneOffset.UTC));
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }
}
