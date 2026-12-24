package vn.mep.inventory;

/**
 * Cổng kiểm tra chất lượng của phiếu nhập (đảo phụ thuộc, ADR 0055): {@code inventory} khai, {@code quality} cài, tối đa một bean; không có
 * bean nào thì không kiểm. Gọi trong transaction của phiếu kho, sau khi chứng từ nguồn đã kiểm, lúc trình và mỗi lần duyệt phiếu nhập mua
 * và nhập sản phẩm; phiếu đảo không gọi.
 */
public interface ReceiptInspection {

    /** Ném lỗi nghiệp vụ khi một dòng của mặt hàng có tiêu chuẩn đang dùng chưa có kết luận khớp số đạt và số không đạt của dòng. */
    void check(StockMoveView move, CheckPhase phase);
}
