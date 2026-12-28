package vn.mep.platform.internal.document;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.hibernate.Session;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.document.DocumentTypeCatalog.DocumentType;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentStatus;

/**
 * So mục lục với bảng chứng từ gốc và sửa chỗ lệch (ADR 0073). Chứng từ lập trước khi có mục lục là chỗ thiếu, nên lần chạy đầu cũng là
 * lần nạp chúng. Chỉ nạp thực thể của chứng từ lệch; phần còn lại so bằng vài cột.
 */
@Component
class DocumentIndexChecker {

    /** Số chứng từ một lô (một transaction). */
    static final int BATCH_SIZE = 200;

    private final EntityManager entityManager;
    private final DocumentTypeCatalog types;
    private final JdbcClient jdbc;

    DocumentIndexChecker(EntityManager entityManager, DocumentTypeCatalog types, JdbcClient jdbc) {
        this.entityManager = entityManager;
        this.types = types;
        this.jdbc = jdbc;
    }

    /**
     * Kết quả một lô.
     *
     * @param lastId  id cuối đã xét; null khi hết
     * @param missing số chứng từ chưa có ở mục lục
     * @param wrong   số dòng sai số, trạng thái, ngày, đơn vị, hoặc của chứng từ không còn
     */
    record Batch(@Nullable UUID lastId, int checked, int missing, int wrong) {}

    /** Phần đem so. */
    private record Header(
            long version, DocumentStatus status, @Nullable String docNo, LocalDate docDate, UUID orgUnitId) {

        boolean sameContent(Header other) {
            return status == other.status
                    && Objects.equals(docNo, other.docNo)
                    && docDate.equals(other.docDate)
                    && orgUnitId.equals(other.orgUnitId);
        }
    }

    Collection<DocumentType> types() {
        return types.all();
    }

    /** So tối đa {@value #BATCH_SIZE} chứng từ có id sau {@code after} với mục lục, trong tenant của transaction. */
    @Transactional
    Batch checkBatch(DocumentType type, @Nullable UUID after) {
        var query = entityManager
                .createQuery(
                        "select d.id, d.version, d.status, d.docNo, d.docDate, d.orgUnitId from " + type.entityName()
                                + " d" + (after == null ? "" : " where d.id > :after") + " order by d.id",
                        Tuple.class)
                .setMaxResults(BATCH_SIZE);
        if (after != null) {
            query.setParameter("after", after);
        }
        Map<UUID, Header> documents = new HashMap<>();
        UUID lastId = null;
        for (Tuple row : query.getResultList()) {
            lastId = row.get(0, UUID.class);
            documents.put(
                    lastId,
                    new Header(
                            row.get(1, Long.class),
                            row.get(2, DocumentStatus.class),
                            row.get(3, String.class),
                            row.get(4, LocalDate.class),
                            row.get(5, UUID.class)));
        }
        if (documents.isEmpty()) {
            return new Batch(null, 0, 0, 0);
        }
        Map<UUID, Header> indexed = indexed(documents.keySet());
        List<UUID> stale = new ArrayList<>();
        int missing = 0;
        int wrong = 0;
        for (Map.Entry<UUID, Header> entry : documents.entrySet()) {
            Header document = entry.getValue();
            Header index = indexed.get(entry.getKey());
            if (index == null) {
                missing++;
            } else if (index.version() > document.version()) {
                // Người dùng vừa sửa chứng từ sau lúc đọc: dòng mới hơn đang đúng.
                continue;
            } else if (!index.sameContent(document)) {
                wrong++;
            } else if (index.version() == document.version()) {
                continue;
            }
            stale.add(entry.getKey());
        }
        rewrite(type, stale);
        return new Batch(lastId, documents.size(), missing, wrong);
    }

    /** Bỏ các dòng mục lục loại này mà chứng từ không còn; xét tối đa {@value #BATCH_SIZE} dòng có id sau {@code after}. */
    @Transactional
    Batch removeOrphans(DocumentType type, @Nullable UUID after) {
        List<UUID> ids = jdbc.sql("select id from plt.document_index where document_type = :type"
                        + (after == null ? "" : " and id > :after") + " order by id limit " + BATCH_SIZE)
                .params(after == null ? Map.of("type", type.type()) : Map.of("type", type.type(), "after", after))
                .query(UUID.class)
                .list();
        if (ids.isEmpty()) {
            return new Batch(null, 0, 0, 0);
        }
        Set<UUID> orphans = new HashSet<>(ids);
        entityManager
                .createQuery("select d.id from " + type.entityName() + " d where d.id in (:ids)", UUID.class)
                .setParameter("ids", ids)
                .getResultList()
                .forEach(orphans::remove);
        work(connection -> DocumentIndexRow.delete(connection, orphans));
        return new Batch(ids.getLast(), ids.size(), 0, orphans.size());
    }

    private Map<UUID, Header> indexed(Collection<UUID> ids) {
        Map<UUID, Header> indexed = new HashMap<>();
        jdbc.sql("select id, doc_version, status, doc_no, doc_date, org_unit_id from plt.document_index"
                        + " where id in (:ids)")
                .param("ids", ids)
                .query(rs -> {
                    indexed.put(
                            rs.getObject("id", UUID.class),
                            new Header(
                                    rs.getLong("doc_version"),
                                    DocumentStatus.valueOf(rs.getString("status")),
                                    rs.getString("doc_no"),
                                    rs.getObject("doc_date", LocalDate.class),
                                    rs.getObject("org_unit_id", UUID.class)));
                });
        return indexed;
    }

    private void rewrite(DocumentType type, List<UUID> ids) {
        if (ids.isEmpty()) {
            return;
        }
        List<DocumentIndexRow> rows = entityManager
                .createQuery("select d from " + type.entityName() + " d where d.id in (:ids)", DocumentEntity.class)
                .setParameter("ids", ids)
                .getResultList()
                .stream()
                .map(DocumentIndexRow::of)
                .toList();
        // Chỉ đọc chứng từ: không để thay đổi vô tình trên thực thể bị ghi xuống lúc commit.
        entityManager.clear();
        work(connection -> DocumentIndexRow.upsert(connection, rows));
    }

    private void work(org.hibernate.jdbc.Work work) {
        entityManager.unwrap(Session.class).doWork((Connection connection) -> work.execute(connection));
    }
}
