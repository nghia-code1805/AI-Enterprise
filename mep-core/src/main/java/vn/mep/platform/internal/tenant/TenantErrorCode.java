package vn.mep.platform.internal.tenant;

import vn.mep.platform.kernel.ErrorCode;

/**
 * Mã lỗi của sổ tenant (nhóm {@code PLT}, ADR 0021). Danh mục đầy đủ ở {@code docs/api/ma-loi.md};
 * {@code ErrorCodeCatalogTest} chặn lệch giữa enum và tài liệu theo cả hai chiều.
 */
public enum TenantErrorCode implements ErrorCode {

    /** Tenant của người dùng chưa đăng ký hoặc đang tạm ngưng (không phân biệt, để không lộ tenant có tồn tại). */
    TENANT_INACTIVE("MEP-PLT-TENANT-INACTIVE", 403, "Doanh nghiệp chưa được kích hoạt hoặc đang tạm ngưng"),

    /** Mã tenant (hoặc id) đã được đăng ký. */
    TENANT_CODE_TAKEN("MEP-PLT-TENANT-CODE-TAKEN", 409, "Mã doanh nghiệp đã được đăng ký");

    private final String code;
    private final int httpStatus;
    private final String title;

    TenantErrorCode(String code, int httpStatus, String title) {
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
