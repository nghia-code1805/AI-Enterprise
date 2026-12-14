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
    HAS_ACTIVE_CHILDREN("MEP-ACC-HAS-ACTIVE-CHILDREN", 409, "Còn tài khoản con đang dùng"),

    /** Không mở tài khoản chi tiết dưới tài khoản đã có bút toán (nó sẽ thành tài khoản tổng hợp còn số phát sinh; ADR 0032). */
    ACCOUNT_HAS_ENTRIES("MEP-ACC-ACCOUNT-HAS-ENTRIES", 409, "Tài khoản đã có bút toán"),

    /** Không ngừng dùng tài khoản còn số dư (ADR 0032). */
    ACCOUNT_HAS_BALANCE("MEP-ACC-ACCOUNT-HAS-BALANCE", 409, "Tài khoản còn số dư"),

    /** Tài khoản không hạch toán được: không có, tổng hợp, ngừng dùng hoặc chưa (hết) hiệu lực tại ngày hạch toán (ADR 0032). */
    ACCOUNT_NOT_POSTABLE("MEP-ACC-ACCOUNT-NOT-POSTABLE", 422, "Tài khoản không hạch toán được"),

    /** Bút toán không cân: dưới hai dòng hoặc tổng Nợ khác tổng Có (mục 6, ADR 0032). */
    UNBALANCED("MEP-ACC-UNBALANCED", 422, "Bút toán không cân"),

    /** Ngày hạch toán không thuộc kỳ kế toán nào đang mở (chưa mở năm tài chính, hoặc kỳ đã khóa; ADR 0032). */
    PERIOD_NOT_OPEN("MEP-ACC-PERIOD-NOT-OPEN", 422, "Kỳ kế toán không mở"),

    /** Năm tài chính đã có, hoặc không liền kề các năm đã mở (ADR 0032). */
    FISCAL_YEAR_INVALID("MEP-ACC-FISCAL-YEAR-INVALID", 409, "Không mở được năm tài chính"),

    /** Khóa kỳ không theo thứ tự (kỳ trước chưa khóa) hoặc mở lại không ngược thứ tự (kỳ sau đã khóa); ADR 0032. */
    PERIOD_ORDER("MEP-ACC-PERIOD-ORDER", 409, "Sai thứ tự khóa hoặc mở lại kỳ"),

    /** Còn phiếu kế toán chưa ghi sổ có ngày trong kỳ cần khóa (ADR 0032). */
    PERIOD_HAS_PENDING("MEP-ACC-PERIOD-HAS-PENDING", 409, "Kỳ còn chứng từ chưa ghi sổ"),

    /** Phiếu không đảo được: chưa ghi sổ, hoặc chính nó là phiếu đảo (ADR 0032). */
    NOT_REVERSIBLE("MEP-ACC-NOT-REVERSIBLE", 409, "Phiếu không đảo được"),

    /** Phiếu đã có phiếu đảo (kể cả phiếu đảo còn nháp); ADR 0032. */
    ALREADY_REVERSED("MEP-ACC-ALREADY-REVERSED", 409, "Phiếu đã có phiếu đảo");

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
