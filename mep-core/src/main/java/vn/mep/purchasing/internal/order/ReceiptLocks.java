package vn.mep.purchasing.internal.order;

import jakarta.persistence.EntityManager;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLine;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLineRepository;

/**
 * Khóa các đơn mua (theo id) rồi các dòng nhận hàng (theo id) và đọc lại số mới nhất: một thứ tự cho nhận hàng, trả hàng, hóa đơn mua và
 * chứng từ giảm công nợ. Chứng từ giảm công nợ khóa hóa đơn gốc trước.
 */
@Component
public class ReceiptLocks {

    private final PurchaseOrderRepository orders;
    private final GoodsReceiptLineRepository receiptLines;
    private final EntityManager entityManager;

    ReceiptLocks(PurchaseOrderRepository orders, GoodsReceiptLineRepository receiptLines, EntityManager entityManager) {
        this.orders = orders;
        this.receiptLines = receiptLines;
        this.entityManager = entityManager;
    }

    /** Dòng nhận hàng đã khóa theo id; id không có trong tenant thì vắng mặt. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, GoodsReceiptLine> lock(Collection<UUID> receiptLineIds) {
        // Chỉ lấy id: nạp thực thể trước khi chờ khóa thì người tới sau gặp lỗi lệch phiên bản thay cho lý do thật.
        new TreeSet<>(receiptLines.findOrderIds(receiptLineIds)).forEach(orders::findForUpdate);
        Map<UUID, GoodsReceiptLine> locked = new LinkedHashMap<>();
        for (GoodsReceiptLine receipt : receiptLines.lockAll(receiptLineIds)) {
            entityManager.refresh(receipt);
            locked.put(receipt.requireId(), receipt);
        }
        return locked;
    }
}
