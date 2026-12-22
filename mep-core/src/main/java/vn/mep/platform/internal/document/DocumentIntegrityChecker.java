package vn.mep.platform.internal.document;

import jakarta.persistence.EntityManager;
import jakarta.persistence.metamodel.EntityType;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Tính lại mã băm của chứng từ đã ghi sổ và so với mã đã lưu (mục 12.2, ADR 0044). Chứng từ đã ghi sổ không sửa được qua
 * ứng dụng (khung chứng từ) hay qua {@code mep_app} (trigger {@code MEP02}), nên mã lệch nghĩa là dữ liệu bị sửa ngầm ở tầng
 * database (role chủ bảng tắt trigger, khôi phục sai bản sao lưu…).
 * <p>
 * Loại chứng từ lấy từ metamodel JPA: mọi thực thể kế thừa {@link DocumentEntity}, của bất kỳ module nào, nên module thêm
 * chứng từ mới không phải đăng ký gì. {@code platform} không phụ thuộc lúc biên dịch vào lớp của module khác: chỉ đọc qua
 * metamodel và gọi {@link DocumentEntity#contentForHash()}.
 */
@Component
class DocumentIntegrityChecker {

    /** Số chứng từ một lô (một transaction). */
    static final int BATCH_SIZE = 200;

    private final EntityManager entityManager;
    private final ContentHasher hasher;
    private final JdbcClient jdbc;
    private final Clock clock;

    DocumentIntegrityChecker(EntityManager entityManager, ContentHasher hasher, JdbcClient jdbc, Clock clock) {
        this.entityManager = entityManager;
        this.hasher = hasher;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Kết quả một lô: id cuối đã xét ({@code null} khi lô rỗng), số chứng từ đã xét và số sự cố mới ghi. */
    record Batch(@Nullable UUID lastId, int checked, int newIssues) {}

    /** Tên thực thể (JPQL) của mọi loại chứng từ không trừu tượng, sắp theo tên để thứ tự chạy ổn định. */
    List<String> documentEntities() {
        return entityManager.getMetamodel().getEntities().stream()
                .filter(type -> DocumentEntity.class.isAssignableFrom(type.getJavaType()))
                // Lớp gốc trừu tượng của single table (phiếu kho): truy vấn nó trả cả chứng từ của các lớp con, mà lớp
                // con đã
                // được xét riêng, nên bỏ để mỗi chứng từ chỉ băm một lần.
                .filter(type -> !java.lang.reflect.Modifier.isAbstract(
                        type.getJavaType().getModifiers()))
                .map(EntityType::getName)
                .sorted(Comparator.naturalOrder())
                .toList();
    }

    /**
     * Xét tối đa {@value #BATCH_SIZE} chứng từ {@code POSTED} của thực thể {@code entityName} có id sau {@code after}, trong
     * tenant của transaction. Chứng từ lệch mã thì thêm một dòng {@code plt.document_integrity_issue}; đã có dòng cho cùng mã
     * băm tính lại thì không thêm (job chạy lại không nhân đôi, {@code newIssues} chỉ đếm dòng mới).
     */
    @Transactional
    Batch checkBatch(String entityName, @Nullable UUID after) {
        String jpql = "select d from " + entityName + " d where d.status = :posted"
                + (after == null ? "" : " and d.id > :after") + " order by d.id";
        var query = entityManager
                .createQuery(jpql, DocumentEntity.class)
                .setParameter("posted", DocumentStatus.POSTED)
                .setMaxResults(BATCH_SIZE);
        if (after != null) {
            query.setParameter("after", after);
        }
        List<DocumentEntity> documents = query.getResultList();
        int newIssues = 0;
        UUID lastId = null;
        for (DocumentEntity document : documents) {
            lastId = document.requireId();
            String stored = document.getContentHash();
            String computed = hasher.sha256Hex(document.contentForHash());
            if (!computed.equals(stored)) {
                newIssues += record(document, stored, computed);
            }
        }
        // Chỉ đọc: không để thay đổi vô tình trên thực thể (getter lười…) bị ghi xuống lúc commit.
        entityManager.clear();
        return new Batch(lastId, documents.size(), newIssues);
    }

    private int record(DocumentEntity document, @Nullable String stored, String computed) {
        Instant now = clock.instant();
        return jdbc.sql("""
                        insert into plt.document_integrity_issue
                            (id, tenant_id, document_type, document_id, doc_no, stored_hash, computed_hash, detected_at)
                        values (:id, :tenant, :type, :documentId, :docNo, :stored, :computed, :now)
                        on conflict (tenant_id, document_type, document_id, computed_hash) do nothing
                        """)
                .param("id", Ids.newId())
                .param("tenant", TenantContext.requireTenantId())
                .param("type", document.documentType())
                .param("documentId", document.requireId())
                .param("docNo", document.getDocNo())
                // Chứng từ POSTED luôn có mã băm (khung đặt lúc ghi sổ); thiếu thì ghi mã 0 để sự cố vẫn lên báo cáo.
                .param("stored", Objects.requireNonNullElse(stored, "0".repeat(64)))
                .param("computed", computed)
                .param("now", java.sql.Timestamp.from(now))
                .update();
    }
}
