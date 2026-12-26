package vn.mep.masterdata.internal.partner;

/** Bên nào của {@link PartnerIdentityChange}: khách hàng hay nhà cung cấp. */
public enum PartnerKind {
    CUSTOMER("masterdata.customer", "khách hàng"),
    SUPPLIER("masterdata.supplier", "nhà cung cấp");

    private final String function;
    private final String label;

    PartnerKind(String function, String label) {
        this.function = function;
        this.label = label;
    }

    /** Mã quyền của hành động trên loại đối tác này. */
    String permission(String action) {
        return function + ":" + action;
    }

    String label() {
        return label;
    }
}
