package vn.mep.sales.internal;

import vn.mep.platform.kernel.ErrorCode;

/**
 * Mã lỗi của module Bán hàng (nhóm {@code MEP-SAL-*}, ADR 0014, thiết kế GĐ 2 mục 6). Mỗi mã có một dòng ở
 * {@code docs/api/ma-loi.md} ({@code ErrorCodeCatalogTest} chặn lệch) và một dòng ở {@code ERROR_POLICY} của giao diện.
 */
public enum SalesErrorCode implements ErrorCode {
    /** Bảng giá sai dạng (ngày hiệu lực, dòng trùng, đơn giá) hoặc tham chiếu không dùng được. */
    PRICE_LIST_INVALID("MEP-SAL-PRICE-LIST-INVALID", 422, "Bảng giá không hợp lệ"),

    /** Mã bảng giá đã có trong doanh nghiệp. */
    PRICE_LIST_CODE_TAKEN("MEP-SAL-PRICE-LIST-CODE-TAKEN", 409, "Mã bảng giá đã có"),

    /** Báo giá sai dạng (dòng, số lượng, đơn giá, chiết khấu, ngày hiệu lực). */
    QUOTATION_INVALID("MEP-SAL-QUOTATION-INVALID", 422, "Báo giá không hợp lệ"),

    /** Báo giá đã được chuyển thành đơn bán. */
    QUOTATION_USED("MEP-SAL-QUOTATION-USED", 409, "Báo giá đã có đơn bán"),

    /** Đơn bán sai dạng (dòng, số lượng, đơn giá, chiết khấu, không có giá). */
    ORDER_INVALID("MEP-SAL-ORDER-INVALID", 422, "Đơn bán không hợp lệ"),

    /** Khách hàng, kho, mặt hàng, đơn vị tính hoặc đơn vị không dùng được. */
    REFERENCE_INVALID("MEP-SAL-REFERENCE-INVALID", 422, "Tham chiếu không dùng được"),

    /** Lúc duyệt cấp cuối, đơn đi luồng thường mà mức dùng hạn mức công nợ nay vượt hạn mức (ADR 0047). */
    CREDIT_LIMIT_EXCEEDED("MEP-SAL-CREDIT-LIMIT-EXCEEDED", 409, "Vượt hạn mức công nợ"),

    /** Đơn bán chưa duyệt hoặc đã đóng: không giao thêm, không đóng lại. */
    ORDER_NOT_OPEN("MEP-SAL-ORDER-NOT-OPEN", 409, "Đơn bán không còn mở"),

    /** Số xuất vượt phần chưa giao của dòng đơn bán. */
    DELIVERY_EXCEEDS_ORDER("MEP-SAL-DELIVERY-EXCEEDS-ORDER", 409, "Giao vượt đơn bán"),

    /** Đảo phiếu xuất khi dòng giao đã có trên hóa đơn bán. */
    DELIVERY_INVOICED("MEP-SAL-DELIVERY-INVOICED", 409, "Phiếu xuất đã có hóa đơn bán"),

    /** Hóa đơn bán sai dạng (dòng, dòng giao hàng, khách hàng, đơn vị, thiếu mã số thuế người bán). */
    INVOICE_INVALID("MEP-SAL-INVOICE-INVALID", 422, "Hóa đơn bán không hợp lệ"),

    /** Số lập hóa đơn vượt phần đã giao chưa lập hóa đơn. */
    INVOICE_QUANTITY_EXCEEDED("MEP-SAL-INVOICE-QUANTITY-EXCEEDED", 409, "Vượt số đã giao chưa lập hóa đơn"),

    /** Gửi lại hóa đơn điện tử, hoặc áp kết quả phát hành, khi hóa đơn không ở trạng thái cho phép. */
    EINVOICE_INVALID_STATE("MEP-SAL-EINVOICE-INVALID-STATE", 409, "Trạng thái hóa đơn điện tử không cho phép");

    private final String code;
    private final int httpStatus;
    private final String title;

    SalesErrorCode(String code, int httpStatus, String title) {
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
