package vn.mep.quality;

/**
 * API công khai của module <b>Chất lượng</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 * <p>
 * Chưa có phương thức và chưa module nào phụ thuộc {@code quality}: kho hỏi kết quả kiểm tra qua cổng
 * {@code vn.mep.inventory.ReceiptInspection} do module này cài (đảo phụ thuộc, ADR 0055).
 */
public interface QualityApi {}
