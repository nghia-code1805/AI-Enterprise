package vn.mep.accounting.internal.disposal;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Chứng từ ghi giảm kèm hóa đơn đang gắn. */
public record AssetDisposalDetail(AssetDisposal disposal, List<Invoice> invoices) {

    /**
     * @param linkId   id của lần gắn
     * @param docId    hóa đơn lúc gắn
     * @param docNo    số chứng từ nội bộ lúc gắn
     * @param amount   số trước thuế ở 711 (bán) hoặc 811 (chi phí), đã tính hóa đơn thay thế và phiếu đảo
     * @param reversed hóa đơn đã bị đảo: lần gắn hết tác dụng
     * @param currentDocId hóa đơn mới nhất của chuỗi thay thế; trùng {@code docId} khi chưa bị thay
     */
    public record Invoice(
            UUID linkId,
            DisposalInvoiceType docType,
            UUID docId,
            String docNo,
            BigDecimal amount,
            boolean reversed,
            UUID currentDocId) {}

    /** Tiền bán trước thuế. */
    public BigDecimal income() {
        return total(DisposalInvoiceType.SALES_INVOICE);
    }

    /** Chi phí thanh lý trước thuế. */
    public BigDecimal cost() {
        return total(DisposalInvoiceType.SUPPLIER_INVOICE);
    }

    /** Lãi (dương) hoặc lỗ (âm): tiền bán trừ giá trị còn lại và chi phí thanh lý. */
    public BigDecimal profit() {
        return income().subtract(disposal.getTotalWrittenOff()).subtract(cost());
    }

    private BigDecimal total(DisposalInvoiceType type) {
        return invoices.stream()
                .filter(invoice -> invoice.docType() == type)
                .map(Invoice::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
