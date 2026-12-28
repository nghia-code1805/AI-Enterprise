package vn.mep.platform.internal.document;

import java.time.Clock;
import java.util.Set;
import java.util.UUID;
import org.hibernate.event.spi.PostDeleteEvent;
import org.hibernate.event.spi.PostDeleteEventListener;
import org.hibernate.event.spi.PostInsertEvent;
import org.hibernate.event.spi.PostInsertEventListener;
import org.hibernate.event.spi.PostUpdateEvent;
import org.hibernate.event.spi.PostUpdateEventListener;
import org.hibernate.persister.entity.EntityPersister;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Nghe thay đổi của chứng từ và dòng chứng từ để ghi hành động "sửa" vào lịch sử ({@code plt.document_event}, ADR 0022):
 * <ul>
 *   <li>dòng con ({@link DocumentLine}) được thêm, sửa hoặc xóa: ghi cho chứng từ cha;</li>
 *   <li>chứng từ ({@link DocumentEntity}) đổi một thuộc tính nghiệp vụ: ghi cho chính nó. Thêm chứng từ (lúc lập, do người
 *       lập, đã bị chặn duyệt ở mọi mức) và xóa chứng từ nháp không ghi; thay đổi chỉ gồm {@code version}, dấu vết sửa và các
 *       cột do vòng đời giữ ({@code status}, số chứng từ, hạn lưu, mã băm) cũng không ghi, nếu không người nạp chứng từ bằng
 *       khóa tăng phiên bản hoặc người duyệt sẽ bị tính là người đã sửa.</li>
 * </ul>
 * Cùng listener này báo mục lục chứng từ ({@link DocumentIndexWriter}, ADR 0073) mỗi khi chứng từ được thêm, sửa, xóa hoặc dòng của nó
 * đổi, kể cả thay đổi do vòng đời.
 * <p>
 * Là listener "post" như {@code AuditEventListener}: chạy trong lúc flush, chỉ gom; {@link DocumentEditWriter} ghi.
 */
final class DocumentEditListener implements PostInsertEventListener, PostUpdateEventListener, PostDeleteEventListener {

    /** Thuộc tính của chứng từ không tính là "sửa nội dung": phiên bản, dấu vết sửa và cột do vòng đời giữ. */
    private static final Set<String> NON_CONTENT_PROPERTIES =
            Set.of("version", "updatedAt", "updatedBy", "status", "docNo", "retentionUntil", "contentHash");

    private final DocumentEditWriter writer;
    private final DocumentIndexWriter index;
    private final Clock clock;

    DocumentEditListener(DocumentEditWriter writer, DocumentIndexWriter index, Clock clock) {
        this.writer = writer;
        this.index = index;
        this.clock = clock;
    }

    @Override
    public void onPostInsert(PostInsertEvent event) {
        if (event.getEntity() instanceof DocumentLine line) {
            record(event.getSession(), event.getEntity(), line);
        } else if (event.getEntity() instanceof DocumentEntity document) {
            index.saved(event.getSession(), document);
        }
    }

    @Override
    public void onPostUpdate(PostUpdateEvent event) {
        Object entity = event.getEntity();
        if (entity instanceof DocumentLine line) {
            record(event.getSession(), entity, line);
        } else if (entity instanceof DocumentEntity document) {
            index.saved(event.getSession(), document);
            if (changesContent(event)) {
                writer.enqueue(
                        event.getSession(),
                        new DocumentEditWriter.Edit(
                                tenantOf(document),
                                document.documentType(),
                                document.requireId(),
                                actorId(),
                                clock.instant()));
            }
        }
    }

    @Override
    public void onPostDelete(PostDeleteEvent event) {
        if (event.getEntity() instanceof DocumentLine line) {
            record(event.getSession(), event.getEntity(), line);
        } else if (event.getEntity() instanceof DocumentEntity document) {
            index.deleted(event.getSession(), document);
        }
    }

    @Override
    public boolean requiresPostCommitHandling(EntityPersister persister) {
        return false;
    }

    private void record(
            org.hibernate.engine.spi.SharedSessionContractImplementor session, Object entity, DocumentLine line) {
        index.lineChanged(session, line);
        writer.enqueue(
                session,
                new DocumentEditWriter.Edit(
                        tenantOf(entity), line.documentType(), line.documentId(), actorId(), clock.instant()));
    }

    private static boolean changesContent(PostUpdateEvent event) {
        EntityPersister persister = event.getPersister();
        Object @Nullable [] oldState = event.getOldState();
        Object[] state = event.getState();
        if (oldState == null) {
            // Không có trạng thái cũ (cập nhật thực thể tách rời không nạp lại): coi là có sửa, thà ghi thừa còn hơn
            // sót.
            return true;
        }
        for (int i = 0; i < state.length; i++) {
            String name = persister.getPropertyNames()[i];
            if (!NON_CONTENT_PROPERTIES.contains(name)
                    && !persister.getPropertyTypes()[i].isEqual(oldState[i], state[i], event.getFactory())) {
                return true;
            }
        }
        return false;
    }

    private static UUID tenantOf(Object entity) {
        @Nullable UUID tenantId = entity instanceof TenantEntity tenantEntity ? tenantEntity.getTenantId() : null;
        if (tenantId == null) {
            throw new IllegalStateException("Thực thể " + entity.getClass().getName()
                    + " không có tenant: lịch sử sửa chứng từ cần tenant_id.");
        }
        return tenantId;
    }

    private static UUID actorId() {
        return TenantContext.currentUserId().orElse(TenantContext.SYSTEM_USER_ID);
    }
}
