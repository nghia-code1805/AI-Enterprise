package vn.mep.accounting.internal.posting;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.DocumentPostingTarget;

/**
 * Các cổng đặt "Đã ghi sổ" do module nghiệp vụ cài ({@link DocumentPostingTarget}, ADR 0033), theo loại chứng từ. Hai cài đặt cùng
 * loại thì lõi không khởi động.
 */
@Component
class PostingTargets {

    private final Map<String, DocumentPostingTarget> byType = new HashMap<>();

    PostingTargets(ObjectProvider<DocumentPostingTarget> targets) {
        targets.orderedStream().forEach(target -> {
            DocumentPostingTarget previous = byType.putIfAbsent(target.documentType(), target);
            if (previous != null) {
                throw new IllegalStateException("Hai DocumentPostingTarget cùng loại chứng từ " + target.documentType()
                        + ": " + previous.getClass().getName() + " và "
                        + target.getClass().getName());
            }
        });
    }

    /** Đặt chứng từ nguồn sang {@code POSTED} nếu module của nó có cài cổng; không có thì bỏ qua. */
    void markPosted(String documentType, UUID documentId) {
        DocumentPostingTarget target = byType.get(documentType);
        if (target != null) {
            target.markPosted(documentId);
        }
    }
}
