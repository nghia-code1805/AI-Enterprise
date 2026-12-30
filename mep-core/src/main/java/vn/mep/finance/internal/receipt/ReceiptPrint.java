package vn.mep.finance.internal.receipt;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.internal.CashVoucherPrint;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.PartnerContact;
import vn.mep.platform.DocumentPrinter;
import vn.mep.platform.kernel.PrintedFile;

/** Bản in phiếu thu tiền mặt theo bố cục mẫu 01 - TT của Thông tư 99 (ADR 0075). */
@Service
class ReceiptPrint {

    private static final CashVoucherPrint.Form FORM = new CashVoucherPrint.Form(
            "Mẫu số: 01 - TT",
            "PHIẾU THU",
            "Họ và tên người nộp tiền",
            List.of("Giám đốc", "Kế toán trưởng", "Người nộp tiền", "Người lập phiếu", "Thủ quỹ"));

    private final ReceiptService service;
    private final CashVoucherPrint voucher;
    private final MasterDataApi masterData;
    private final DocumentPrinter printer;

    ReceiptPrint(ReceiptService service, CashVoucherPrint voucher, MasterDataApi masterData, DocumentPrinter printer) {
        this.service = service;
        this.voucher = voucher;
        this.masterData = masterData;
        this.printer = printer;
    }

    /** @throws vn.mep.platform.kernel.BusinessException {@code NOT_FOUND}, {@code REFERENCE_INVALID} khi phiếu của quỹ ngân hàng */
    @PreAuthorize("hasAuthority('finance.receipt:read')")
    @Transactional(readOnly = true)
    public PrintedFile pdf(UUID id) {
        Receipt receipt = service.get(id);
        UUID original = receipt.getReversalOfId();
        return printer.print(
                receipt,
                voucher.content(
                        FORM,
                        new CashVoucherPrint.Voucher(
                                receipt.getOrgUnitId(),
                                receipt.getCashAccountId(),
                                receipt.getPayerName(),
                                address(receipt),
                                receipt.getDescription(),
                                receipt.getAmount(),
                                original == null ? null : service.get(original).getDocNo())));
    }

    private @Nullable String address(Receipt receipt) {
        UUID customerId = receipt.getCustomerId();
        UUID supplierId = receipt.getSupplierId();
        Optional<PartnerContact> partner = customerId != null
                ? masterData.customerContact(customerId)
                : supplierId != null ? masterData.supplierContact(supplierId) : Optional.empty();
        return partner.map(PartnerContact::address).orElse(null);
    }
}
