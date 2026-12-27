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

    /** Nhãn trình bày báo cáo tài chính không áp được cho nút danh mục của tài khoản chi tiết (ADR 0043). */
    REPORT_TAG_INVALID("MEP-ACC-REPORT-TAG-INVALID", 422, "Nhãn báo cáo không hợp lệ cho tài khoản"),

    /** Sổ kế toán có nhiều dòng hơn mức một tệp xuất cho phép (thiết kế GĐ 5 mục 10.3). */
    LEDGER_BOOK_TOO_LARGE("MEP-ACC-LEDGER-BOOK-TOO-LARGE", 422, "Sổ kế toán quá dài"),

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

    /** Kỳ cần khóa còn việc dở do các {@code PeriodCloseCheck} báo: chứng từ chưa ghi sổ, sự kiện hạch toán, số dư chưa kết chuyển (ADR 0032, 0042). */
    PERIOD_HAS_PENDING("MEP-ACC-PERIOD-HAS-PENDING", 409, "Kỳ còn chứng từ chưa ghi sổ"),

    /** Phiếu không đảo được: chưa ghi sổ, hoặc chính nó là phiếu đảo (ADR 0032). */
    NOT_REVERSIBLE("MEP-ACC-NOT-REVERSIBLE", 409, "Phiếu không đảo được"),

    /** Phiếu đã có phiếu đảo (kể cả phiếu đảo còn nháp); ADR 0032. */
    ALREADY_REVERSED("MEP-ACC-ALREADY-REVERSED", 409, "Phiếu đã có phiếu đảo"),

    /** Quy tắc hạch toán sai: thiếu bên Nợ hoặc Có, đường dẫn trường sai dạng, số hiệu không có; ADR 0033. */
    POSTING_RULE_INVALID("MEP-ACC-POSTING-RULE-INVALID", 422, "Quy tắc hạch toán không hợp lệ"),

    /** Đã có quy tắc cùng mã sự kiện và cùng ngày hiệu lực; ADR 0033. */
    POSTING_RULE_EXISTS("MEP-ACC-POSTING-RULE-EXISTS", 409, "Quy tắc hạch toán đã có"),

    /** Không có quy tắc đang dùng cho mã sự kiện ở ngày chứng từ (mã lỗi của sự kiện trong hàng đợi); ADR 0033. */
    POSTING_RULE_NOT_FOUND("MEP-ACC-POSTING-RULE-NOT-FOUND", 422, "Thiếu quy tắc hạch toán"),

    /** Trường mà quy tắc trỏ tới thiếu hoặc sai trong nội dung sự kiện (mã lỗi của sự kiện trong hàng đợi); ADR 0033. */
    POSTING_FIELD_INVALID("MEP-ACC-POSTING-FIELD-INVALID", 422, "Nội dung sự kiện không hạch toán được"),

    /** Hạch toán lại hoặc bỏ qua một sự kiện không ở trạng thái lỗi; ADR 0033. */
    POSTING_EVENT_INVALID_STATE("MEP-ACC-POSTING-EVENT-INVALID-STATE", 409, "Sự kiện hạch toán không ở trạng thái lỗi"),

    /** Chưa ghi được bút toán đảo: không có bút toán gốc, hoặc công nợ của nó đang được khớp tay. Chỉ có ở hàng đợi hạch toán. */
    REVERSAL_BLOCKED("MEP-ACC-REVERSAL-BLOCKED", 422, "Chưa ghi được bút toán đảo"),

    /** Dòng 131 không có khách hàng, dòng 331 không có nhà cung cấp; ADR 0034. */
    PARTNER_REQUIRED("MEP-ACC-PARTNER-REQUIRED", 422, "Dòng công nợ thiếu đối tượng"),

    /** Lần khớp tay sai: khoản mở không có, khác tài khoản hay đối tượng, vượt số còn mở, hai bên không bằng nhau; ADR 0034. */
    CLEARING_INVALID("MEP-ACC-CLEARING-INVALID", 422, "Lần khớp công nợ không hợp lệ"),

    /** Hủy lần khớp đã hủy, hoặc lần khớp của chứng từ bù trừ (sửa bằng phiếu đảo); ADR 0034. */
    CLEARING_INVALID_STATE("MEP-ACC-CLEARING-INVALID-STATE", 409, "Lần khớp không hủy được"),

    /**
     * Chứng từ bù trừ không hợp lệ (ADR 0034): hai bên chưa có liên kết bù trừ đang hiệu lực, khoản mở không thuộc khách hàng
     * (131 bên Nợ) hay nhà cung cấp (331 bên Có) của chứng từ, vượt số còn mở, hai bên lệch, hoặc vượt số nhỏ hơn giữa phải thu
     * và phải trả.
     */
    NETTING_INVALID("MEP-ACC-NETTING-INVALID", 422, "Chứng từ bù trừ không hợp lệ"),

    /**
     * Dòng mang ngoại tệ chưa được hỗ trợ (ADR 0041): dòng tài khoản 131/331 chưa theo dõi ngoại tệ (đợi hóa đơn ngoại tệ ở
     * GĐ 2), hoặc ngoại tệ không có, đã ngừng dùng (bút toán mới) hay số lẻ vượt số chữ số lẻ của loại tiền.
     */
    FX_NOT_SUPPORTED("MEP-ACC-FX-NOT-SUPPORTED", 422, "Ngoại tệ của dòng không được hỗ trợ"),

    /**
     * Lệnh sản xuất của dòng bút toán không hợp lệ (thiết kế GĐ 3 mục 9.1): dòng 621 thiếu lệnh, tài khoản ngoài 154, 621, 622, 627
     * mang lệnh, hoặc lệnh không có hay chưa duyệt.
     */
    PRODUCTION_ORDER_INVALID("MEP-ACC-PRODUCTION-ORDER-INVALID", 422, "Lệnh sản xuất của dòng bút toán không hợp lệ"),

    /**
     * Chứng từ ghi tăng TSCĐ không hợp lệ (ADR 0038): tài khoản sai nhóm (nguyên giá 211/213, hao mòn 214, chi phí 627/641/642),
     * thiếu tài khoản thuế khi có thuế, số tháng ngoài khoảng cho phép.
     */
    ASSET_INVALID("MEP-ACC-ASSET-INVALID", 422, "Chứng từ ghi tăng tài sản cố định không hợp lệ"),

    /** Mã thẻ TSCĐ đã có, hoặc đang được giữ bởi chứng từ ghi tăng chưa ghi sổ khác (ADR 0038). */
    ASSET_CODE_TAKEN("MEP-ACC-ASSET-CODE-TAKEN", 409, "Mã thẻ tài sản cố định đã được dùng"),

    /** Chứng từ chạy khấu hao không hợp lệ: tháng đã có chứng từ khấu hao còn hiệu lực, hoặc không có thẻ nào đến hạn khấu hao (ADR 0038). */
    DEPRECIATION_INVALID("MEP-ACC-DEPRECIATION-INVALID", 422, "Chứng từ khấu hao không hợp lệ"),

    /**
     * Hao mòn lũy kế của một thẻ đã đổi so với lúc tính chứng từ khấu hao (có chứng từ khấu hao khác ghi sổ, hoặc chạy sai thứ
     * tháng): tính lại chứng từ rồi trình duyệt lại (ADR 0038).
     */
    DEPRECIATION_STALE("MEP-ACC-DEPRECIATION-STALE", 409, "Khấu hao đã tính lại cần làm mới"),

    /** Chứng từ ghi giảm không hợp lệ: thẻ không còn dùng, ngày trước ngày ghi nhận, đã khấu hao tháng sau, tài khoản sai (ADR 0070). */
    ASSET_DISPOSAL_INVALID("MEP-ACC-ASSET-DISPOSAL-INVALID", 422, "Chứng từ ghi giảm không hợp lệ"),

    /** Thẻ đã đổi so với lúc tính chứng từ ghi giảm (ADR 0070). */
    ASSET_DISPOSAL_STALE("MEP-ACC-ASSET-DISPOSAL-STALE", 409, "Chứng từ ghi giảm cần tính lại"),

    /** Không gắn hay gỡ được hóa đơn của chứng từ ghi giảm (ADR 0070). */
    DISPOSAL_INVOICE_INVALID("MEP-ACC-DISPOSAL-INVOICE-INVALID", 422, "Không gắn được hóa đơn vào chứng từ ghi giảm"),

    /**
     * Chứng từ ghi nhận chi phí chờ phân bổ hoặc thẻ không hợp lệ (ADR 0039): tài khoản sai nhóm (chờ phân bổ 242, chi phí 627/641/642,
     * thuế 133), thiếu tài khoản thuế khi có thuế, số tháng ngoài khoảng cho phép.
     */
    DEFERRED_EXPENSE_INVALID(
            "MEP-ACC-DEFERRED-EXPENSE-INVALID", 422, "Chứng từ ghi nhận chi phí chờ phân bổ không hợp lệ"),

    /** Mã thẻ chi phí chờ phân bổ đã có, hoặc đang được giữ bởi chứng từ ghi nhận chưa ghi sổ khác (ADR 0039). */
    DEFERRED_EXPENSE_CODE_TAKEN("MEP-ACC-DEFERRED-EXPENSE-CODE-TAKEN", 409, "Mã thẻ chi phí chờ phân bổ đã được dùng"),

    /** Chứng từ phân bổ không hợp lệ: tháng đã có chứng từ phân bổ còn hiệu lực, hoặc không có thẻ nào đến hạn phân bổ (ADR 0039). */
    ALLOCATION_INVALID("MEP-ACC-ALLOCATION-INVALID", 422, "Chứng từ phân bổ không hợp lệ"),

    /**
     * Số đã phân bổ của một thẻ đã đổi so với lúc tính chứng từ phân bổ (có chứng từ phân bổ khác ghi sổ, hoặc chạy sai thứ tự
     * tháng): tính lại chứng từ rồi trình duyệt lại (ADR 0039).
     */
    ALLOCATION_STALE("MEP-ACC-ALLOCATION-STALE", 409, "Phân bổ đã tính lại cần làm mới"),

    /**
     * Chứng từ khấu trừ thuế GTGT không hợp lệ: tháng đã có chứng từ còn hiệu lực, tháng sau đã có chứng từ còn hiệu lực (khấu trừ theo
     * số dư lũy kế nên phải đi đúng thứ tự), hoặc không có thuế GTGT được khấu trừ / thuế GTGT đầu ra để khấu trừ (ADR 0040).
     */
    VAT_DEDUCTION_INVALID("MEP-ACC-VAT-DEDUCTION-INVALID", 422, "Chứng từ khấu trừ thuế GTGT không hợp lệ"),

    /**
     * Số dư thuế GTGT của sổ cái đã đổi so với lúc tính chứng từ khấu trừ (có bút toán 133 hay 33311 mới, hoặc chứng từ khác đã ghi
     * sổ trước): tính lại chứng từ rồi trình duyệt lại (ADR 0040).
     */
    VAT_DEDUCTION_STALE("MEP-ACC-VAT-DEDUCTION-STALE", 409, "Số khấu trừ thuế GTGT đã tính lại cần làm mới"),

    /**
     * Chứng từ đánh giá lại ngoại tệ không hợp lệ: tháng đã có chứng từ còn hiệu lực, tháng sau đã có chứng từ còn hiệu lực (đánh giá
     * theo số dư lũy kế nên phải đi đúng thứ tự), phiếu đảo khác ngày chứng từ gốc, hoặc không có số dư ngoại tệ nào chênh lệch để
     * đánh giá lại (ADR 0041).
     */
    FX_REVALUATION_INVALID("MEP-ACC-FX-REVALUATION-INVALID", 422, "Chứng từ đánh giá lại ngoại tệ không hợp lệ"),

    /**
     * Số dư ngoại tệ của sổ cái hoặc tỷ giá cuối tháng đã đổi so với lúc tính chứng từ đánh giá lại (có bút toán ngoại tệ mới, tỷ giá
     * nhập lại, hoặc chứng từ khác đã ghi sổ trước): tính lại chứng từ rồi trình duyệt lại (ADR 0041).
     */
    FX_REVALUATION_STALE("MEP-ACC-FX-REVALUATION-STALE", 409, "Chứng từ đánh giá lại ngoại tệ đã tính lại cần làm mới"),

    /**
     * Chứng từ kết chuyển không hợp lệ: tháng đã có một chứng từ kết chuyển chưa ghi sổ, cuối tháng trước còn số dư chưa kết chuyển
     * (kết chuyển phải đi đúng thứ tự tháng), phiếu đảo khác ngày chứng từ gốc, hoặc không có số dư nào để kết chuyển (ADR 0042).
     */
    CLOSING_INVALID("MEP-ACC-CLOSING-INVALID", 422, "Chứng từ kết chuyển không hợp lệ"),

    /**
     * Số dư cuối tháng của sổ cái đã đổi so với lúc tính chứng từ kết chuyển (có bút toán mới trong tháng, hoặc chứng từ khác đã ghi
     * sổ trước): tính lại chứng từ rồi trình duyệt lại (ADR 0042).
     */
    CLOSING_STALE("MEP-ACC-CLOSING-STALE", 409, "Chứng từ kết chuyển đã tính lại cần làm mới"),

    /** Sai thứ tự kỳ, năm đang có chứng từ chưa ghi sổ, lỗ được chuyển vượt mức hoặc quá hạn, thiếu lý do (ADR 0071). */
    INCOME_TAX_INVALID("MEP-ACC-INCOME-TAX-INVALID", 422, "Chứng từ thuế thu nhập doanh nghiệp không hợp lệ"),

    /** Lợi nhuận trên sổ cái hoặc số thuế đã ghi trong năm đã đổi so với lúc tính chứng từ (ADR 0071). */
    INCOME_TAX_STALE("MEP-ACC-INCOME-TAX-STALE", 409, "Chứng từ thuế thu nhập doanh nghiệp cần tính lại"),

    /** Năm trước chưa kết chuyển xong, năm đang có chứng từ chưa ghi sổ, hoặc không còn gì để chuyển (ADR 0071). */
    PROFIT_TRANSFER_INVALID("MEP-ACC-PROFIT-TRANSFER-INVALID", 422, "Chứng từ chuyển lợi nhuận không hợp lệ"),

    /** Số lợi nhuận còn phải chuyển trên sổ cái đã đổi so với lúc tính chứng từ (ADR 0071). */
    PROFIT_TRANSFER_STALE("MEP-ACC-PROFIT-TRANSFER-STALE", 409, "Chứng từ chuyển lợi nhuận cần tính lại"),

    /**
     * Chưa tính được giá thành: tháng chưa kết thúc, đã có chứng từ, tháng trước chưa chốt hay tháng sau đã có chứng từ, còn sự kiện
     * chưa vào sổ cái, hoặc số liệu không chia được (ADR 0052).
     */
    COSTING_INVALID("MEP-ACC-COSTING-INVALID", 422, "Chưa tính được giá thành"),

    /** Chi phí, sản lượng hoặc tồn kho của tháng đã đổi so với lúc tính giá thành: tính lại rồi trình duyệt lại (ADR 0052). */
    COSTING_STALE("MEP-ACC-COSTING-STALE", 409, "Chứng từ giá thành đã tính lại cần làm mới"),

    /** Ngày của phiếu kho, kiểm kê, phiếu báo công đoạn hay đóng lệnh nằm trong tháng đã chốt giá thành (ADR 0052). */
    COSTING_CLOSED("MEP-ACC-COSTING-CLOSED", 409, "Tháng đã chốt giá thành"),

    /**
     * Chứng từ số dư đầu kỳ không hợp lệ: ngày chuyển đổi không phải ngày đầu tháng, tenant đã có chứng từ số dư đầu kỳ, sổ cái đã
     * có bút toán trước ngày chuyển đổi, chưa có chứng từ nháp để nạp tệp, dòng sai dạng (ADR 0045).
     */
    OPENING_BALANCE_INVALID("MEP-ACC-OPENING-BALANCE-INVALID", 422, "Chứng từ số dư đầu kỳ không hợp lệ"),

    /**
     * Số chi tiết của chứng từ số dư đầu kỳ chưa khớp số dư tài khoản (Nợ ≠ Có, công nợ theo hóa đơn ≠ 131/331, thẻ TSCĐ ≠
     * 211/213/214, thẻ 242 ≠ 242): còn một chỗ lệch là chưa trình, chưa duyệt được (mục 11.2 bước 3, ADR 0045).
     */
    OPENING_BALANCE_MISMATCH("MEP-ACC-OPENING-BALANCE-MISMATCH", 422, "Số dư đầu kỳ chưa khớp"),

    /** Ngày hạch toán trước ngày chuyển đổi của số dư đầu kỳ đã ghi sổ: sổ cái của MEP bắt đầu từ ngày đó (ADR 0045). */
    ENTRY_BEFORE_OPENING("MEP-ACC-ENTRY-BEFORE-OPENING", 422, "Ngày hạch toán trước ngày chuyển đổi số dư đầu kỳ");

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
