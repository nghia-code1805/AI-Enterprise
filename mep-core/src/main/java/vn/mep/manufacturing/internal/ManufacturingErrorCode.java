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
    PLANNED_COST_INVALID("MEP-MFG-PLANNED-COST-INVALID", 422, "Giá kế hoạch không hợp lệ"),

    /** Lệnh sản xuất sai dạng hoặc tham chiếu (mặt hàng, phân xưởng, kho, dòng định mức). */
    ORDER_INVALID("MEP-MFG-ORDER-INVALID", 422, "Lệnh sản xuất không hợp lệ"),

    /** Mặt hàng chưa có BOM hiệu lực ở ngày bắt đầu của lệnh. */
    BOM_NOT_FOUND("MEP-MFG-BOM-NOT-FOUND", 422, "Chưa có BOM hiệu lực"),

    /** Lệnh chưa duyệt hoặc đã đóng: không lập, duyệt hay đảo phiếu kho được. */
    ORDER_NOT_OPEN("MEP-MFG-ORDER-NOT-OPEN", 409, "Lệnh sản xuất không mở"),

    /** Đóng lệnh khi còn phiếu kho của lệnh chưa ghi sổ. */
    ORDER_HAS_OPEN_MOVES("MEP-MFG-ORDER-HAS-OPEN-MOVES", 409, "Lệnh còn phiếu kho chưa ghi sổ"),

    /** Phiếu kho không khớp lệnh sản xuất (kho, dòng, mặt hàng). */
    STOCK_MOVE_INVALID("MEP-MFG-STOCK-MOVE-INVALID", 422, "Phiếu kho không khớp lệnh sản xuất"),

    /** Phiếu xuất đi luồng thường nay vượt định mức: trả về nháp rồi trình lại (ADR 0051). */
    ISSUE_EXCEEDS_NORM("MEP-MFG-ISSUE-EXCEEDS-NORM", 409, "Xuất vượt định mức"),

    /** Trả nguyên vật liệu nhiều hơn số đang ở xưởng. */
    RETURN_EXCEEDS_ISSUE("MEP-MFG-RETURN-EXCEEDS-ISSUE", 409, "Trả vượt số đã xuất"),

    /** Nhập sản phẩm vượt số đạt của công đoạn cuối, hoặc vượt số lượng lệnh khi không có quy trình. */
    RECEIPT_EXCEEDS_OUTPUT("MEP-MFG-RECEIPT-EXCEEDS-OUTPUT", 409, "Nhập vượt sản lượng"),

    /** Không có giá kế hoạch và không tự tính được giá tạm của sản phẩm. */
    PLANNED_COST_MISSING("MEP-MFG-PLANNED-COST-MISSING", 422, "Thiếu giá kế hoạch"),

    /** Đảo phiếu xuất khi nguyên vật liệu của nó đã trả kho. */
    MOVE_NOT_REVERSIBLE("MEP-MFG-MOVE-NOT-REVERSIBLE", 409, "Không đảo được phiếu kho của lệnh"),

    /** Đóng lệnh khi còn phiếu báo công đoạn của lệnh chưa ghi sổ. */
    ORDER_HAS_OPEN_REPORTS("MEP-MFG-ORDER-HAS-OPEN-REPORTS", 409, "Lệnh còn phiếu báo công đoạn chưa ghi sổ"),

    /** Phiếu báo công đoạn sai dạng hoặc tham chiếu (phân xưởng, công đoạn, nhân viên, giờ, số lượng). */
    REPORT_INVALID("MEP-MFG-REPORT-INVALID", 422, "Phiếu báo công đoạn không hợp lệ"),

    /** Phân xưởng đã có phiếu báo còn hiệu lực của ngày và ca này (ADR 0054). */
    REPORT_DUPLICATE("MEP-MFG-REPORT-DUPLICATE", 409, "Ca này đã có phiếu báo công đoạn"),

    /** Số đạt lũy kế vượt công đoạn trước, hoặc vượt số lượng lệnh cho phép ở công đoạn đầu. */
    REPORT_EXCEEDS("MEP-MFG-REPORT-EXCEEDS", 409, "Số đạt vượt mức cho phép"),

    /** Phiếu báo chưa ghi sổ, là phiếu đảo, đã bị đảo, hoặc sản lượng của nó đã được dùng tiếp. */
    REPORT_NOT_REVERSIBLE("MEP-MFG-REPORT-NOT-REVERSIBLE", 409, "Không đảo được phiếu báo công đoạn"),

    /** Năng lực hoặc ngày riêng của trung tâm công việc không hợp lệ (ADR 0065). */
    CAPACITY_INVALID("MEP-MFG-CAPACITY-INVALID", 422, "Năng lực không hợp lệ"),

    /** Dự báo, dòng kế hoạch, khoảng ngày chạy MRP hoặc thông tin chuyển đổi đề xuất không hợp lệ (ADR 0053). */
    PLAN_INVALID("MEP-MFG-PLAN-INVALID", 422, "Kế hoạch không hợp lệ"),

    /** Doanh nghiệp đang có một lần chạy MRP chưa xong. */
    MRP_RUNNING("MEP-MFG-MRP-RUNNING", 409, "MRP đang chạy"),

    /** Khoảng ngày xếp lịch hoặc giờ ghim không hợp lệ (ADR 0065). */
    SCHEDULE_INVALID("MEP-MFG-SCHEDULE-INVALID", 422, "Lịch xưởng không hợp lệ"),

    /** Doanh nghiệp đang có một lần xếp lịch chưa xong. */
    SCHEDULE_RUNNING("MEP-MFG-SCHEDULE-RUNNING", 409, "Đang xếp lịch"),

    /** Mã trạm đã có (không phân biệt hoa thường). */
    STATION_CODE_TAKEN("MEP-MFG-STATION-CODE-TAKEN", 409, "Mã trạm đã có"),

    /** Trạm chọn trung tâm chưa khai năng lực, tài khoản không dùng được hoặc đã gắn với trạm khác (ADR 0066). */
    STATION_INVALID("MEP-MFG-STATION-INVALID", 422, "Trạm xưởng không hợp lệ"),

    /** Tài khoản đang đăng nhập không gắn với trạm nào đang dùng. */
    STATION_NOT_ASSIGNED("MEP-MFG-STATION-NOT-ASSIGNED", 403, "Tài khoản không phải của trạm"),

    /** Sai thẻ, sai PIN, chưa có PIN hoặc đang bị khóa: một câu cho mọi trường hợp. */
    STATION_SIGN_IN_FAILED("MEP-MFG-STATION-SIGN-IN-FAILED", 422, "Không nhận diện được"),

    /** Phiên của công nhân ở trạm đã đóng, hết giờ hoặc không có. */
    STATION_SESSION_ENDED("MEP-MFG-STATION-SESSION-ENDED", 409, "Phiên ở trạm đã hết"),

    /** Công nhân còn dùng PIN được cấp nên chưa ghi việc được. */
    STATION_PIN_CHANGE_REQUIRED("MEP-MFG-STATION-PIN-CHANGE-REQUIRED", 409, "Cần đổi PIN trước"),

    /** Công đoạn không thuộc trung tâm của trạm, thiếu máy, sai máy hoặc không xác định được ca. */
    STATION_ENTRY_INVALID("MEP-MFG-STATION-ENTRY-INVALID", 422, "Việc ở trạm không hợp lệ"),

    /** Công nhân còn một việc chưa kết thúc. */
    STATION_WORK_OPEN("MEP-MFG-STATION-WORK-OPEN", 409, "Còn việc chưa kết thúc"),

    /** Kết thúc việc đã kết thúc, hoặc sửa số của việc chưa kết thúc. */
    STATION_ENTRY_STATE("MEP-MFG-STATION-ENTRY-STATE", 409, "Việc ở trạm không ở trạng thái phù hợp"),

    /** Đề xuất đã chuyển đổi, hoặc đã bị lần chạy MRP sau thay. */
    SUGGESTION_NOT_OPEN("MEP-MFG-SUGGESTION-NOT-OPEN", 409, "Đề xuất không còn mở");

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
