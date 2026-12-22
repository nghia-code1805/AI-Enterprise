package vn.mep.testsupport.sample;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.TestComponent;
import vn.mep.inventory.CheckPhase;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.PostedLine;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.StockMoveSource;
import vn.mep.inventory.StockMoveView;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;

/**
 * Chứng từ nguồn giả của phiếu kho (GĐ 2 lát 1): thay cho đơn mua, đơn bán chưa có, để thử luồng "lập phiếu từ nguồn" mà
 * không cần module nguồn. Test đăng ký bản nháp ({@link #register}), đánh dấu nguồn từ chối lúc trình hoặc duyệt
 * ({@link #reject}) và đọc lại các lần báo ghi sổ. Nạp sẵn ở {@code MepTestDatabaseConfiguration} (một context dùng chung).
 */
public final class TestStockMoveSources {

    /** Loại chứng từ nguồn của phiếu nhập mua giả. */
    public static final String RECEIPT_TYPE = "TST_RECEIPT";

    /** Loại chứng từ nguồn của phiếu xuất bán giả. */
    public static final String ISSUE_TYPE = "TST_ISSUE";

    private TestStockMoveSources() {}

    /** Một lần nguồn được báo ghi sổ hoặc đảo. */
    public record Callback(UUID moveId, boolean reversal, List<PostedLine> lines) {}

    /** Phần dùng chung của hai nguồn. */
    public abstract static class Recording implements StockMoveSource {

        private final Map<UUID, SourceDraft> drafts = new ConcurrentHashMap<>();
        private final Set<UUID> rejected = ConcurrentHashMap.newKeySet();
        private final List<Callback> callbacks = new CopyOnWriteArrayList<>();

        public void register(UUID sourceDocId, SourceDraft draft) {
            drafts.put(sourceDocId, draft);
        }

        /** Chứng từ nguồn từ chối lần trình hoặc duyệt kế tiếp (như đơn mua đã đóng). */
        public void reject(UUID sourceDocId, boolean reject) {
            if (reject) {
                rejected.add(sourceDocId);
            } else {
                rejected.remove(sourceDocId);
            }
        }

        public List<Callback> callbacksOf(UUID moveId) {
            return callbacks.stream().filter(c -> c.moveId().equals(moveId)).toList();
        }

        @Override
        public SourceDraft draft(UUID sourceDocId) {
            SourceDraft draft = drafts.get(sourceDocId);
            if (draft == null) {
                throw new BusinessException(CommonErrorCode.VALIDATION, "Không có chứng từ nguồn " + sourceDocId + ".");
            }
            return draft;
        }

        @Override
        public void check(StockMoveView move, CheckPhase phase) {
            if (phase != CheckPhase.REVERSE && rejected.contains(move.sourceDocId())) {
                throw new BusinessException(CommonErrorCode.VALIDATION, "Chứng từ nguồn đã đóng (" + phase + ").");
            }
        }

        @Override
        public void posted(StockMoveView move, List<PostedLine> lines) {
            callbacks.add(new Callback(move.id(), false, lines));
        }

        @Override
        public void reversed(StockMoveView reversal, List<PostedLine> lines) {
            callbacks.add(new Callback(reversal.id(), true, lines));
        }
    }

    /** Nhập mua giả: đơn giá theo nguồn. */
    @TestComponent
    public static class Receipt extends Recording {

        @Override
        public String sourceDocType() {
            return RECEIPT_TYPE;
        }

        @Override
        public MoveType moveType() {
            return MoveType.PURCHASE;
        }
    }

    /** Xuất bán giả: giá xuất do kho tính. */
    @TestComponent
    public static class Issue extends Recording {

        @Override
        public String sourceDocType() {
            return ISSUE_TYPE;
        }

        @Override
        public MoveType moveType() {
            return MoveType.SALES;
        }
    }
}
