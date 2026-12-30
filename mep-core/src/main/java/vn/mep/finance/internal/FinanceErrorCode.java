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
    PAYEE_CHANGED("MEP-FIN-PAYEE-CHANGED", 409, "Tài khoản nhận tiền đã đổi từ lúc lập phiếu chi"),

    /** Phiếu trả tiền khách hàng có dòng vượt số doanh nghiệp đang nợ khách ở khoản đó, sau khi trừ phiếu chi khác (ADR 0069). */
    REFUND_EXCEEDS_CREDIT("MEP-FIN-REFUND-EXCEEDS-CREDIT", 409, "Số trả lại vượt số đang nợ khách hàng"),

    /** Dòng của phiếu thu, phiếu chi vượt số còn nợ của khoản được đóng, kể cả phần phiếu khác đang giữ. */
    EXCEEDS_OPEN_AMOUNT("MEP-FIN-EXCEEDS-OPEN-AMOUNT", 409, "Số tiền đóng vượt số còn nợ"),

    /** Phiếu chi lương có ngày ngoài tháng trả dự kiến của bảng lương. */
    PAYROLL_DATE("MEP-FIN-PAYROLL-DATE", 422, "Ngày chi lương ngoài tháng trả dự kiến"),

    /** Phiếu chưa đảo được: chưa ghi sổ, là phiếu đảo, công nợ đang khớp tay, hoặc còn nằm trong lệnh chuyển tiền chưa rõ kết quả. */
    NOT_REVERSIBLE("MEP-FIN-NOT-REVERSIBLE", 409, "Phiếu chưa đảo được"),

    /** Phiếu đã có phiếu đảo, kể cả phiếu đảo còn nháp. */
    ALREADY_REVERSED("MEP-FIN-ALREADY-REVERSED", 409, "Phiếu đã có phiếu đảo"),

    /** Sao kê không hợp lệ: số dư cuối không khớp tiền vào, tiền ra, số tham chiếu trùng trong cùng sao kê. */
    STATEMENT_INVALID("MEP-FIN-STATEMENT-INVALID", 422, "Sao kê không hợp lệ"),
    /** Sao kê (số hiệu) hoặc giao dịch (số tham chiếu ngân hàng) đã được nhập cho tài khoản này. */
    STATEMENT_DUPLICATE("MEP-FIN-STATEMENT-DUPLICATE", 409, "Sao kê đã được nhập"),
    /** Không khớp, bỏ qua hoặc bỏ khớp được dòng sao kê: sai quỹ, chiều, số tiền, phiếu chưa duyệt hay đã khớp dòng khác. */
    MATCH_INVALID("MEP-FIN-MATCH-INVALID", 422, "Không khớp được dòng sao kê"),

    /** Phiếu chi không vào được lệnh chuyển tiền, hoặc lệnh không xuất ra tệp đúng mẫu được. */
    TRANSFER_ORDER_INVALID("MEP-FIN-TRANSFER-ORDER-INVALID", 422, "Lệnh chuyển tiền không hợp lệ"),
    /** Lệnh ở trạng thái không làm được việc này: đã hủy, đã khớp sao kê, tệp quá hạn tải. */
    TRANSFER_ORDER_INVALID_STATE("MEP-FIN-TRANSFER-ORDER-INVALID-STATE", 409, "Lệnh chuyển tiền sai trạng thái"),
    /** Danh sách người nhận hoặc mẫu tệp đã khác lúc duyệt phiếu hay lúc xuất. */
    TRANSFER_ORDER_STALE("MEP-FIN-TRANSFER-ORDER-STALE", 409, "Dữ liệu của lệnh chuyển tiền đã đổi"),
    /** Người xuất đã duyệt phiếu trong lệnh, hoặc người hủy chính là người đã xuất. */
    TRANSFER_ORDER_SEPARATION("MEP-FIN-TRANSFER-ORDER-SEPARATION", 422, "Phải là người khác làm việc này");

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
