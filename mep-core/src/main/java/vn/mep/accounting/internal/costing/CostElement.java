package vn.mep.accounting.internal.costing;

import java.util.Optional;

/** Khoản mục chi phí sản xuất, theo tài khoản cấp 1. */
public enum CostElement {
    MATERIAL("621"),
    LABOR("622"),
    OVERHEAD("627");

    private final String account;

    CostElement(String account) {
        this.account = account;
    }

    /** Tài khoản cấp 1 tập hợp khoản mục. */
    String account() {
        return account;
    }

    /** Khoản mục của số hiệu tài khoản (cấp 1 hoặc chi tiết dưới nó); rỗng khi không phải tài khoản chi phí sản xuất. */
    static Optional<CostElement> of(String accountCode) {
        for (CostElement element : values()) {
            if (accountCode.startsWith(element.account)) {
                return Optional.of(element);
            }
        }
        return Optional.empty();
    }
}
