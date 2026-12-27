package vn.mep.finance.internal.payment;

import java.util.Arrays;
import java.util.Optional;

/**
 * Loại thuế nộp bằng phiếu chi {@code TAX} và nhóm tài khoản của nó (ADR 0071). Không có 3335: thuế TNCN nộp bằng phiếu {@code INCOME_TAX} theo số
 * {@code hr} giữ.
 */
public enum TaxType {
    VAT("33311"),
    VAT_IMPORT("33312"),
    CORPORATE_INCOME("3334"),
    EXCISE("3332"),
    CUSTOMS("3333"),
    NATURAL_RESOURCE("3336"),
    LAND("3337"),
    ENVIRONMENT("33381"),
    OTHER("33382"),
    /** Phí, lệ phí, tiền phạt, tiền chậm nộp. */
    FEE("3339");

    private final String account;

    TaxType(String account) {
        this.account = account;
    }

    /** Tài khoản mặc định; tài khoản chi tiết phải bắt đầu bằng số hiệu này. */
    String account() {
        return account;
    }

    static Optional<TaxType> ofAccount(String accountCode) {
        return Arrays.stream(values())
                .filter(type -> accountCode.startsWith(type.account))
                .findFirst();
    }
}
