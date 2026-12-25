package vn.mep.reporting.internal.cash;

/** Cách nhóm báo cáo dòng tiền. */
public enum CashFlowGrouping {
    DAY("Ngày"),
    MONTH("Tháng"),
    CASH_ACCOUNT("Quỹ");

    private final String label;

    CashFlowGrouping(String label) {
        this.label = label;
    }

    String label() {
        return label;
    }
}
