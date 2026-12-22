package vn.mep.inventory;

/**
 * Hướng của phiếu kho, cũng là loại chứng từ (ADR 0046, GĐ 2 D-2): mỗi hướng một dãy số liên tục riêng.
 */
public enum MoveDirection {
    /** Phiếu nhập kho {@code STOCK_RECEIPT}, số {@code PNK-…}. */
    RECEIPT("STOCK_RECEIPT", "PNK"),
    /** Phiếu xuất kho {@code STOCK_ISSUE}, số {@code PXK-…}. */
    ISSUE("STOCK_ISSUE", "PXK"),
    /** Phiếu chuyển kho {@code STOCK_TRANSFER}, số {@code PCK-…}. */
    TRANSFER("STOCK_TRANSFER", "PCK");

    private final String documentType;
    private final String numberPrefix;

    MoveDirection(String documentType, String numberPrefix) {
        this.documentType = documentType;
        this.numberPrefix = numberPrefix;
    }

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public String documentType() {
        return documentType;
    }

    /** Mã đứng đầu số chứng từ. */
    public String numberPrefix() {
        return numberPrefix;
    }
}
