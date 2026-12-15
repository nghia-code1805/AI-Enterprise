package vn.mep.finance.internal.cash;

import java.util.UUID;

/**
 * Cổng để quỹ biết còn chứng từ chưa ghi sổ nào trỏ tới nó (chặn ngừng dùng). Mỗi gói chứng từ của {@code finance} (phiếu thu,
 * sau này phiếu chi) cài một bean; {@link CashAccountService} hỏi tất cả. Gọi trong transaction đang chạy, sau khi quỹ đã được
 * khóa dòng {@code FOR UPDATE}: chứng từ mới chọn quỹ giữ khóa chia sẻ trên dòng quỹ nên không lọt giữa lúc kiểm và lúc ghi.
 */
public interface CashAccountUsage {

    /** Quỹ {@code cashAccountId} còn chứng từ chưa ghi sổ (nháp, chờ duyệt, đã duyệt chưa hạch toán). */
    boolean hasUnpostedDocuments(UUID cashAccountId);
}
