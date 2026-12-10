package vn.mep.accounting.internal;

import vn.mep.platform.kernel.ErrorCode;

/**
 * Mã lỗi của kế toán (nhóm {@code ACC}, ADR 0029). Danh mục đầy đủ ở {@code docs/api/ma-loi.md};
 * {@code ErrorCodeCatalogTest} chặn lệch giữa enum và tài liệu theo cả hai chiều.
 */
public enum AccountingErrorCode implements ErrorCode {

    /** Số hiệu đã có: trong tài khoản chi tiết của doanh nghiệp, hoặc trùng một số hiệu của danh mục TT99. */
    CODE_TAKEN("MEP-ACC-CODE-TAKEN", 409, "Số hiệu tài khoản đã được dùng"),

    /** Tài khoản cấp 1 được chọn không có trong danh mục TT99 (hoặc không phải cấp 1). */
    SYSTEM_ACCOUNT_INVALID("MEP-ACC-SYSTEM-ACCOUNT-INVALID", 422, "Tài khoản cấp 1 không có trong danh mục"),

    /** Tài khoản cha không hợp lệ: không có, đã ngừng dùng, khác tài khoản cấp 1 hoặc số hiệu không nối tiếp số hiệu cha. */
    PARENT_INVALID("MEP-ACC-PARENT-INVALID", 422, "Tài khoản cha không hợp lệ"),

    /** Không ngừng dùng được tài khoản còn tài khoản con đang dùng. */
    HAS_ACTIVE_CHILDREN("MEP-ACC-HAS-ACTIVE-CHILDREN", 409, "Còn tài khoản con đang dùng");

    private final String code;
    private final int httpStatus;
    private final String title;

    AccountingErrorCode(String code, int httpStatus, String title) {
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
