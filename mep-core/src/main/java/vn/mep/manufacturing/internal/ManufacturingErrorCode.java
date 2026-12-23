package vn.mep.manufacturing.internal;

import vn.mep.platform.kernel.ErrorCode;

/**
 * Mã lỗi của module Sản xuất (nhóm {@code MEP-MFG-*}, ADR 0014, thiết kế GĐ 3). Mỗi mã có một dòng ở {@code docs/api/ma-loi.md}
 * ({@code ErrorCodeCatalogTest} chặn lệch) và một dòng ở {@code ERROR_POLICY} của giao diện.
 */
public enum ManufacturingErrorCode implements ErrorCode {
    /** Trung tâm công việc trỏ tới đơn vị không phải phân xưởng đang dùng. */
    WORK_CENTER_INVALID("MEP-MFG-WORK-CENTER-INVALID", 422, "Trung tâm công việc không hợp lệ"),

    /** Mã trung tâm công việc đã có (không phân biệt hoa thường). */
    WORK_CENTER_CODE_TAKEN("MEP-MFG-WORK-CENTER-CODE-TAKEN", 409, "Mã trung tâm công việc đã có"),

    /** Ngừng dùng trung tâm công việc còn trên quy trình đang dùng. */
    WORK_CENTER_IN_USE("MEP-MFG-WORK-CENTER-IN-USE", 409, "Trung tâm công việc đang được dùng"),

    /** BOM sai dạng hoặc tham chiếu (mặt hàng, đơn vị tính, số lượng). */
    BOM_INVALID("MEP-MFG-BOM-INVALID", 422, "BOM không hợp lệ"),

    /** Đưa BOM vào dùng làm một mặt hàng trở thành vật tư của chính nó, trực tiếp hoặc qua cấp dưới. */
    BOM_CYCLE("MEP-MFG-BOM-CYCLE", 422, "BOM tạo thành vòng"),

    /** Quy trình công đoạn sai dạng hoặc tham chiếu. */
    ROUTING_INVALID("MEP-MFG-ROUTING-INVALID", 422, "Quy trình công đoạn không hợp lệ"),

    /** Thao tác không hợp với trạng thái phiên bản: sửa bản đã đưa vào dùng, ngừng dùng bản nháp. */
    VERSION_INVALID_STATE("MEP-MFG-VERSION-INVALID-STATE", 409, "Trạng thái phiên bản không cho phép"),

    /** Mặt hàng đã có một phiên bản đang dùng cùng ngày hiệu lực. */
    EFFECTIVE_DATE_TAKEN("MEP-MFG-EFFECTIVE-DATE-TAKEN", 409, "Ngày hiệu lực đã có phiên bản khác"),

    /** Thông số hoạch định sai dạng, sai mặt hàng hoặc mặt hàng đã có thông số. */
    ITEM_PLANNING_INVALID("MEP-MFG-ITEM-PLANNING-INVALID", 422, "Thông số hoạch định không hợp lệ"),

    /** Giá kế hoạch sai dạng hoặc mặt hàng không phải bán thành phẩm, sản phẩm. */
    PLANNED_COST_INVALID("MEP-MFG-PLANNED-COST-INVALID", 422, "Giá kế hoạch không hợp lệ");

    private final String code;
    private final int httpStatus;
    private final String title;

    ManufacturingErrorCode(String code, int httpStatus, String title) {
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
