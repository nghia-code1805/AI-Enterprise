package vn.mep.platform.internal.document;

import java.sql.Connection;
import java.sql.SQLException;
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
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentLine;

/**
 * Ghi mục lục {@code plt.document_index} (ADR 0073) cùng transaction với chứng từ, theo đúng cách của {@link DocumentEditWriter}:
 * listener chỉ gom, callback trước khi hoàn tất mới dựng dòng từ <b>trạng thái cuối</b> của chứng từ rồi ghi bằng JDBC, mỗi chứng từ
 * một lần. Rollback thì không có gì.
 */
final class DocumentIndexWriter {

    /** Chứng từ cần ghi lại: có sẵn thực thể, chỉ biết loại (dòng con đổi), hoặc đã xóa. */
    private record Entry(String documentType, @Nullable DocumentEntity document, boolean deleted) {}

    private final Map<SharedSessionContractImplementor, Map<UUID, Entry>> pending =
            Collections.synchronizedMap(new WeakHashMap<>());

    /** Đọc metamodel một lần, ở lần ghi đầu: lúc gắn listener thì metamodel chưa dựng xong. */
    private volatile @Nullable DocumentTypeCatalog types;

    void saved(SharedSessionContractImplementor session, DocumentEntity document) {
        queue(session).put(document.requireId(), new Entry(document.documentType(), document, false));
    }

    /** Dòng con đổi: số tiền của chứng từ có thể tính từ dòng mà chính chứng từ không đổi cột nào. */
    void lineChanged(SharedSessionContractImplementor session, DocumentLine line) {
        queue(session).putIfAbsent(line.documentId(), new Entry(line.documentType(), null, false));
    }

    void deleted(SharedSessionContractImplementor session, DocumentEntity document) {
        queue(session).put(document.requireId(), new Entry(document.documentType(), null, true));
    }

    private Map<UUID, Entry> queue(SharedSessionContractImplementor session) {
        synchronized (pending) {
            Map<UUID, Entry> entries = pending.get(session);
            if (entries == null) {
                if (!session.isTransactionInProgress()) {
                    throw new IllegalStateException("Không ghi được mục lục chứng từ ngoài transaction.");
                }
                entries = new LinkedHashMap<>();
                pending.put(session, entries);
                Map<UUID, Entry> queue = entries;
                session.getTransactionCompletionCallbacks()
                        .registerCallback((BeforeCompletionCallback) completing -> write(completing, queue));
                session.getTransactionCompletionCallbacks()
                        .registerCallback((AfterCompletionCallback) (success, completed) -> pending.remove(completed));
            }
            return entries;
        }
    }

    private void write(SharedSessionContractImplementor session, Map<UUID, Entry> queue) {
        Map<UUID, Entry> entries = new LinkedHashMap<>(queue);
        queue.clear();
        if (entries.isEmpty()) {
            return;
        }
        if (!(session instanceof Session hibernateSession)) {
            throw new IllegalStateException(
                    "Phiên Hibernate " + session.getClass().getName() + " không hỗ trợ ghi mục lục chứng từ.");
        }
        List<DocumentIndexRow> rows = new ArrayList<>();
        List<UUID> deleted = new ArrayList<>();
        entries.forEach((id, entry) -> {
            DocumentEntity document = entry.deleted() ? null : current(hibernateSession, id, entry);
            if (document == null) {
                deleted.add(id);
            } else {
                rows.add(DocumentIndexRow.of(document));
            }
        });
        hibernateSession.doWork(connection -> writeAll(connection, rows, deleted));
    }

    /** Thực thể đang được phiên quản lý; phiên đã {@code clear()} thì đọc lại, vì thực thể rời không nạp được dòng con. */
    private @Nullable DocumentEntity current(Session session, UUID id, Entry entry) {
        DocumentEntity document = entry.document();
        if (document != null && session.contains(document)) {
            return document;
        }
        return session.find(catalog(session).require(entry.documentType()).entityClass(), id);
    }

    private DocumentTypeCatalog catalog(Session session) {
        DocumentTypeCatalog known = types;
        if (known == null) {
            known = new DocumentTypeCatalog(session.getSessionFactory().getMetamodel());
            types = known;
        }
        return known;
    }

    private static void writeAll(Connection connection, List<DocumentIndexRow> rows, List<UUID> deleted)
            throws SQLException {
        DocumentIndexRow.upsert(connection, rows);
        DocumentIndexRow.delete(connection, deleted);
    }
}
