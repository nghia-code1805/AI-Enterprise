package vn.mep.masterdata.internal;

import vn.mep.platform.kernel.ErrorCode;

/**
 * Mã lỗi của dữ liệu chủ (nhóm {@code MD}, ADR 0028). Danh mục đầy đủ ở {@code docs/api/ma-loi.md};
 * {@code ErrorCodeCatalogTest} chặn lệch giữa enum và tài liệu theo cả hai chiều.
 */
public enum MasterDataErrorCode implements ErrorCode {

    /** Mã đã có trong doanh nghiệp (mã duy nhất trong tenant, hoặc trong một kho với vị trí). */
    CODE_TAKEN("MEP-MD-CODE-TAKEN", 409, "Mã đã được dùng"),

    /** Đơn vị cha (hoặc vị trí cha) không hợp lệ cho loại của bản ghi: sai loại, khác kho, hoặc thiếu/thừa cha. */
    PARENT_INVALID("MEP-MD-PARENT-INVALID", 422, "Đơn vị cha không hợp lệ"),

    /** Chuyển bản ghi xuống dưới chính nó hoặc dưới con cháu của nó sẽ tạo chu trình. */
    HIERARCHY_CYCLE("MEP-MD-HIERARCHY-CYCLE", 422, "Thay đổi này làm cây bị khép vòng"),

    /** Không ngừng dùng được bản ghi còn con đang dùng. */
    HAS_ACTIVE_CHILDREN("MEP-MD-HAS-ACTIVE-CHILDREN", 409, "Còn mục con đang dùng"),

    /** Không ngừng dùng được bản ghi còn được bản ghi khác đang dùng trỏ tới. */
    IN_USE("MEP-MD-IN-USE", 409, "Đang được bản ghi khác sử dụng"),

    /** Bản ghi được trỏ tới (đơn vị, kho, cha…) đã ngừng dùng hoặc không có trong doanh nghiệp. */
    REFERENCE_INACTIVE("MEP-MD-REFERENCE-INACTIVE", 422, "Bản ghi được chọn đã ngừng dùng hoặc không tồn tại");

    private final String code;
    private final int httpStatus;
    private final String title;

    MasterDataErrorCode(String code, int httpStatus, String title) {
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
