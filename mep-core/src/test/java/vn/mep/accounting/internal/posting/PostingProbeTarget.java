package vn.mep.accounting.internal.posting;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.test.context.TestComponent;
import vn.mep.platform.kernel.DocumentPostingTarget;

/**
 * Cổng "Đã ghi sổ" mẫu cho loại chứng từ {@value #DOCUMENT_TYPE}: ghi lại id đã được đặt {@code POSTED}, và ném lỗi kỹ thuật với
 * id nằm trong {@link #failFor} (giả lập module nguồn lỗi, để chứng minh bút toán rollback theo và outbox thử lại). Bộ nhớ dùng
 * chung giữa các test, nên mỗi test dùng id chứng từ riêng.
 */
@TestComponent
public class PostingProbeTarget implements DocumentPostingTarget {

    public static final String DOCUMENT_TYPE = "TST_PROBE";

    private final Set<UUID> marked = ConcurrentHashMap.newKeySet();

    private final Set<UUID> failFor = ConcurrentHashMap.newKeySet();

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public void markPosted(UUID documentId) {
        if (failFor.contains(documentId)) {
            throw new IllegalStateException("Lỗi kỹ thuật giả lập của module nguồn");
        }
        marked.add(documentId);
    }

    public boolean isMarked(UUID documentId) {
        return marked.contains(documentId);
    }

    public void failFor(UUID documentId) {
        failFor.add(documentId);
    }

    public void recover(UUID documentId) {
        failFor.remove(documentId);
    }
}
