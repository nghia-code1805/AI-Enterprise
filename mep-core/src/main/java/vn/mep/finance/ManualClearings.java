package vn.mep.finance;

import java.util.List;
import java.util.UUID;

/**
 * Cổng hỏi công nợ của một phiếu thu, phiếu chi có đang bị khớp tay không (ADR 0067, đảo phụ thuộc): {@code finance} khai,
 * {@code accounting} cài, vì {@code accounting} đã phụ thuộc {@code finance :: events}. Đúng một bean.
 */
public interface ManualClearings {

    /**
     * Các lần khớp do người lập (khớp tay, bù trừ) còn hiệu lực trên khoản công nợ mở của chứng từ, trong transaction của người gọi,
     * không khóa. Có lần nào thì chưa đảo được chứng từ. Bộ hạch toán kiểm lại dưới khóa lúc ghi sổ.
     *
     * @return id các lần khớp; rỗng là không có
     */
    List<UUID> activeOf(String documentType, UUID documentId);
}
