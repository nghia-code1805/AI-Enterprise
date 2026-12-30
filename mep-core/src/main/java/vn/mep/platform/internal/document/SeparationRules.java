package vn.mep.platform.internal.document;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import vn.mep.platform.kernel.SeparationLevel;

/**
 * Quy tắc tách nhiệm của người duyệt (mục 10.3, ADR 0022), thuần hàm trên lịch sử chứng từ.
 * <p>
 * Lịch sử tính theo <b>lượt trình</b>: lượt mới bắt đầu ở lần {@link DocumentAction#SUBMIT} gần nhất. Chỉ lần duyệt trong
 * lượt hiện tại mới tính vào "đã duyệt một cấp khác" (chứng từ bị trả về rồi trình lại thì mọi cấp duyệt lại từ đầu); trình và
 * sửa tính trên <b>toàn bộ</b> lịch sử, vì người đã sửa số tiền ở lượt trước vẫn là người đã sửa chứng từ này. Người chỉ trả về
 * thì không vướng: trả về không đổi nội dung.
 */
final class SeparationRules {

    private SeparationRules() {}

    /** Người lập không bao giờ duyệt chứng từ của mình, ở mọi mức tách nhiệm và kể cả bằng ngoại lệ. */
    static boolean isCreator(DocumentRef ref, UUID approver) {
        return approver.equals(ref.createdBy());
    }

    /** Số cấp đã duyệt trong lượt trình hiện tại. */
    static int approvedLevels(List<DocumentEvent> history) {
        int count = 0;
        for (int i = history.size() - 1; i >= 0; i--) {
            DocumentAction action = history.get(i).action();
            if (action == DocumentAction.SUBMIT) {
                break;
            }
            if (action == DocumentAction.APPROVE) {
                count++;
            }
        }
        return count;
    }

    /** Các hành động của {@code approver} trên chứng từ làm người đó không được duyệt ở mức {@code level}; rỗng nghĩa là được. */
    static Set<DocumentAction> conflicts(SeparationLevel level, UUID approver, List<DocumentEvent> history) {
        Set<DocumentAction> conflicts = EnumSet.noneOf(DocumentAction.class);
        int lastSubmit = -1;
        for (int i = 0; i < history.size(); i++) {
            if (history.get(i).action() == DocumentAction.SUBMIT) {
                lastSubmit = i;
            }
        }
        for (int i = 0; i < history.size(); i++) {
            DocumentEvent event = history.get(i);
            if (!event.actorId().equals(approver)) {
                continue;
            }
            switch (event.action()) {
                case SUBMIT -> {
                    if (level.blocksWorkflowActors()) {
                        conflicts.add(DocumentAction.SUBMIT);
                    }
                }
                case RETURN -> {
                    // Trả về là việc của người duyệt, không phải tham gia soạn: lượt sau vẫn duyệt được (ADR 0022).
                }
                case APPROVE -> {
                    if (level.blocksWorkflowActors() && i > lastSubmit) {
                        conflicts.add(DocumentAction.APPROVE);
                    }
                }
                case EDIT -> {
                    if (level.blocksEditors()) {
                        conflicts.add(DocumentAction.EDIT);
                    }
                }
            }
        }
        return conflicts;
    }
}
