package vn.mep.finance.internal;

import vn.mep.platform.kernel.ErrorCode;

/**
 * Mã lỗi của tài chính (nhóm {@code FIN}, ADR 0035). Danh mục đầy đủ ở {@code docs/api/ma-loi.md};
 * {@code ErrorCodeCatalogTest} chặn lệch giữa enum và tài liệu theo cả hai chiều.
 */
public enum FinanceErrorCode implements ErrorCode {

    /** Mã quỹ đã có trong doanh nghiệp (không phân biệt hoa thường). */
    CODE_TAKEN("MEP-FIN-CODE-TAKEN", 409, "Mã quỹ đã được dùng"),

    /** Không ngừng dùng được quỹ còn phiếu chưa ghi sổ trỏ tới. */
    IN_USE("MEP-FIN-IN-USE", 409, "Quỹ còn phiếu chưa ghi sổ"),

    /** Quỹ, khách hàng hoặc đơn vị được chọn không có trong doanh nghiệp hoặc đã ngừng dùng. */
    REFERENCE_INVALID("MEP-FIN-REFERENCE-INVALID", 422, "Tham chiếu không dùng được"),

    /** Phiếu thu không hợp lệ: phân bổ vượt số thu, chứng từ được đóng trùng nhau. */
    RECEIPT_INVALID("MEP-FIN-RECEIPT-INVALID", 422, "Phiếu thu không hợp lệ"),

    /** Phiếu chi không hợp lệ: phân bổ vượt số chi, chứng từ được đóng trùng nhau. */
    PAYMENT_INVALID("MEP-FIN-PAYMENT-INVALID", 422, "Phiếu chi không hợp lệ"),

    /** Tài khoản ngân hàng nhận tiền đã đổi từ lúc lập phiếu chi (bản chụp không còn khớp). */
    PAYEE_CHANGED("MEP-FIN-PAYEE-CHANGED", 409, "Tài khoản nhận tiền đã đổi từ lúc lập phiếu chi");

    private final String code;
    private final int httpStatus;
    private final String title;

    FinanceErrorCode(String code, int httpStatus, String title) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.title = title;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public int httpStatus() {
        return httpStatus;
    }

    @Override
    public String title() {
        return title;
    }
}
