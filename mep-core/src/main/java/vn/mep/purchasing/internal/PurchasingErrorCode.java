package vn.mep.purchasing.internal;

import vn.mep.platform.kernel.ErrorCode;

/**
 * Mã lỗi của module Mua hàng (nhóm {@code MEP-PUR-*}, ADR 0014, thiết kế GĐ 2 mục 5). Mỗi mã có một dòng ở
 * {@code docs/api/ma-loi.md} ({@code ErrorCodeCatalogTest} chặn lệch) và một dòng ở {@code ERROR_POLICY} của giao diện.
 */
public enum PurchasingErrorCode implements ErrorCode {
    /** Đề nghị mua sai dạng hoặc tham chiếu (mặt hàng, đơn vị tính, bộ phận). */
    REQUISITION_INVALID("MEP-PUR-REQUISITION-INVALID", 422, "Đề nghị mua không hợp lệ"),

    /** Đề nghị mua đã được chuyển thành đơn mua. */
    REQUISITION_USED("MEP-PUR-REQUISITION-USED", 409, "Đề nghị mua đã có đơn mua"),

    /** Đơn mua sai dạng (dòng, số lượng, đơn giá, chiết khấu). */
    ORDER_INVALID("MEP-PUR-ORDER-INVALID", 422, "Đơn mua không hợp lệ"),

    /** Nhà cung cấp, kho, mặt hàng, đơn vị tính hoặc đơn vị không dùng được. */
    REFERENCE_INVALID("MEP-PUR-REFERENCE-INVALID", 422, "Tham chiếu không dùng được"),

    /** Đơn mua chưa duyệt hoặc đã đóng: không nhận thêm hàng. */
    ORDER_NOT_OPEN("MEP-PUR-ORDER-NOT-OPEN", 409, "Đơn mua không còn mở"),

    /** Số nhận (đạt cộng không đạt) vượt phần còn lại của dòng đơn mua. */
    RECEIPT_EXCEEDS_ORDER("MEP-PUR-RECEIPT-EXCEEDS-ORDER", 409, "Nhận vượt đơn mua"),

    /** Người lập đơn mua duyệt phiếu nhập kho của chính đơn đó (mục 10.3, M-5). */
    SELF_RECEIPT("MEP-PUR-SELF-RECEIPT", 422, "Người lập đơn mua không xác nhận nhận hàng"),

    /** Đảo phiếu nhập khi dòng nhập đã có trên hóa đơn mua. */
    RECEIPT_INVOICED("MEP-PUR-RECEIPT-INVOICED", 409, "Phiếu nhập đã có hóa đơn mua"),

    /** Đảo phiếu nhập khi lần nhận đã có hàng trả nhà cung cấp (ADR 0068). */
    RECEIPT_IN_USE("MEP-PUR-RECEIPT-IN-USE", 409, "Phiếu nhập đã có hàng trả"),

    /** Số trả nhà cung cấp vượt phần đã nhận chưa trả của lần nhận. */
    RETURN_EXCEEDS_RECEIPT("MEP-PUR-RETURN-EXCEEDS-RECEIPT", 409, "Trả vượt số đã nhận"),

    /** Chứng từ giảm công nợ sai dạng hoặc tham chiếu (hóa đơn gốc, dòng, số tiền, số hóa đơn điều chỉnh trùng). */
    CREDIT_NOTE_INVALID("MEP-PUR-CREDIT-NOTE-INVALID", 422, "Chứng từ giảm công nợ không hợp lệ"),

    /** Tổng các lần giảm của một dòng vượt số lượng, tiền hoặc thuế của dòng hóa đơn gốc. */
    CREDIT_EXCEEDS_INVOICE("MEP-PUR-CREDIT-EXCEEDS-INVOICE", 409, "Giảm vượt hóa đơn gốc"),

    /** Tiền thuế hoặc giá tạm đã khác lúc trình: trả về nháp rồi trình lại. */
    CREDIT_NOTE_STALE("MEP-PUR-CREDIT-NOTE-STALE", 409, "Chứng từ giảm công nợ cần tính lại"),

    /** Hóa đơn mua sai dạng hoặc tham chiếu (dòng nhận hàng, nhà cung cấp, đơn vị, số hóa đơn trùng). */
    INVOICE_INVALID("MEP-PUR-INVOICE-INVALID", 422, "Hóa đơn mua không hợp lệ"),

    /** Số lập hóa đơn vượt phần đã nhận chưa lập hóa đơn của dòng nhận hàng. */
    INVOICE_QUANTITY_EXCEEDED("MEP-PUR-INVOICE-QUANTITY-EXCEEDED", 409, "Vượt số đã nhận chưa lập hóa đơn"),

    /** Giá tạm của dòng hóa đơn đã khác lúc trình (hóa đơn khác của cùng dòng nhận hàng vừa ghi): trả về nháp rồi trình lại. */
    INVOICE_STALE("MEP-PUR-INVOICE-STALE", 409, "Hóa đơn mua cần tính lại"),

    /** Chứng từ chưa đảo được: chưa ghi sổ, là phiếu đảo, đã trả tiền, đã khấu hao, đang gắn phiếu bảo trì… (ADR 0068). */
    NOT_REVERSIBLE("MEP-PUR-NOT-REVERSIBLE", 409, "Chứng từ chưa đảo được"),

    /** Chứng từ đã có phiếu đảo, kể cả còn nháp. */
    ALREADY_REVERSED("MEP-PUR-ALREADY-REVERSED", 409, "Chứng từ đã có phiếu đảo"),

    /** Yêu cầu báo giá sai dạng hoặc tham chiếu (dòng hỏi giá, nhà cung cấp, đơn giá), hoặc nhà cung cấp được chọn chưa báo giá đủ. */
    RFQ_INVALID("MEP-PUR-RFQ-INVALID", 422, "Yêu cầu báo giá không hợp lệ"),

    /** Mã yêu cầu báo giá đã có (không phân biệt hoa thường). */
    RFQ_CODE_TAKEN("MEP-PUR-RFQ-CODE-TAKEN", 409, "Mã yêu cầu báo giá đã có"),

    /** Yêu cầu báo giá đã đóng, đã hủy hoặc đã sinh đơn mua. */
    RFQ_NOT_OPEN("MEP-PUR-RFQ-NOT-OPEN", 409, "Yêu cầu báo giá không còn mở");

    private final String code;
    private final int httpStatus;
    private final String title;

    PurchasingErrorCode(String code, int httpStatus, String title) {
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
