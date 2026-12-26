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
    REFERENCE_INACTIVE("MEP-MD-REFERENCE-INACTIVE", 422, "Bản ghi được chọn đã ngừng dùng hoặc không tồn tại"),

    /** Mã số thuế đã có ở một khách hàng (hoặc nhà cung cấp) khác trong doanh nghiệp. */
    TAX_CODE_TAKEN("MEP-MD-TAX-CODE-TAKEN", 409, "Mã số thuế đã được dùng"),

    /** Thao tác không hợp với trạng thái hiện tại (duyệt bản ghi đã duyệt, ngừng dùng bản ghi chưa duyệt…). */
    INVALID_STATE("MEP-MD-INVALID-STATE", 409, "Trạng thái hiện tại không cho phép thao tác này"),

    /** Người tạo hoặc người sửa cuối tự duyệt khách hàng hay nhà cung cấp (ADR 0028). */
    SELF_APPROVAL("MEP-MD-SELF-APPROVAL", 403, "Không được tự duyệt bản ghi do mình tạo hoặc sửa"),

    /** Tên hoặc mã số thuế của khách hàng, nhà cung cấp đã duyệt không sửa được (ADR 0028): sửa nghĩa là thành bản ghi khác. */
    FIELD_LOCKED("MEP-MD-FIELD-LOCKED", 409, "Trường này không sửa được sau khi đã duyệt"),

    /** Tổ hợp loại mặt hàng, nhóm hạch toán, cách theo dõi và hạn dùng không hợp lệ. */
    ITEM_INVALID("MEP-MD-ITEM-INVALID", 422, "Thông tin mặt hàng không hợp lệ"),

    /** Quy đổi đơn vị tính không hợp lệ (hệ số, đơn vị trùng đơn vị cơ sở). */
    CONVERSION_INVALID("MEP-MD-CONVERSION-INVALID", 422, "Quy đổi đơn vị tính không hợp lệ"),

    /** Khách hàng hoặc nhà cung cấp đã có liên kết bù trừ đang chờ duyệt hoặc đang hiệu lực (mỗi bên tối đa một). */
    LINK_EXISTS("MEP-MD-LINK-EXISTS", 409, "Đã có liên kết bù trừ"),

    /** Khách hàng và nhà cung cấp không cùng mã số thuế gốc (10 chữ số đầu), hoặc một bên chưa có mã số thuế. */
    LINK_TAX_CODE_MISMATCH("MEP-MD-LINK-TAX-CODE-MISMATCH", 422, "Hai bên không cùng mã số thuế"),

    /** Chưa có tỷ giá của ngoại tệ từ ngày hỏi trở về trước (ADR 0041); không có tỷ giá mặc định. */
    EXCHANGE_RATE_NOT_FOUND("MEP-MD-EXCHANGE-RATE-NOT-FOUND", 422, "Chưa có tỷ giá"),

    /** Tỷ giá không dương, quá bốn chữ số lẻ hoặc giá bán nhỏ hơn giá mua (ADR 0041). */
    EXCHANGE_RATE_INVALID("MEP-MD-EXCHANGE-RATE-INVALID", 422, "Tỷ giá không hợp lệ"),

    /** Khách hàng đã có một đề nghị tăng hạn mức đang chờ duyệt (ADR 0050): duyệt, từ chối hoặc hủy đề nghị đó trước. */
    CREDIT_LIMIT_CHANGE_PENDING("MEP-MD-CREDIT-LIMIT-CHANGE-PENDING", 409, "Đã có đề nghị tăng hạn mức đang chờ duyệt"),

    /** Hạn mức của khách hàng đã đổi kể từ lúc đề nghị tăng (ADR 0050): đề nghị không còn hợp lệ, lập đề nghị mới. */
    CREDIT_LIMIT_CHANGE_STALE("MEP-MD-CREDIT-LIMIT-CHANGE-STALE", 409, "Hạn mức đã đổi kể từ lúc đề nghị"),

    /** Khách hàng hoặc nhà cung cấp đã có một đề nghị sửa tên, mã số thuế đang chờ duyệt (ADR 0069). */
    IDENTITY_CHANGE_PENDING("MEP-MD-IDENTITY-CHANGE-PENDING", 409, "Đã có đề nghị sửa thông tin đang chờ duyệt"),

    /** Tên hoặc mã số thuế đã đổi kể từ lúc đề nghị (ADR 0069): lập đề nghị mới. */
    IDENTITY_CHANGE_STALE("MEP-MD-IDENTITY-CHANGE-STALE", 409, "Thông tin đã đổi kể từ lúc đề nghị"),

    /** Mã vạch đang dùng cho một mặt hàng khác, hoặc đã gắn cho chính mặt hàng này (GĐ 5 lát 5b). */
    BARCODE_TAKEN("MEP-MD-BARCODE-TAKEN", 409, "Mã vạch đã được dùng");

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
