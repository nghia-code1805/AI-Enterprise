package vn.mep.finance.internal.payment;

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

/** Bản in phiếu chi tiền mặt theo bố cục mẫu 02 - TT của Thông tư 99 (ADR 0075). Phiếu chi lương chỉ có số tổng của đợt chi. */
@Service
class PaymentPrint {

    private static final CashVoucherPrint.Form FORM = new CashVoucherPrint.Form(
            "Mẫu số: 02 - TT",
            "PHIẾU CHI",
            "Họ và tên người nhận tiền",
            List.of("Giám đốc", "Kế toán trưởng", "Thủ quỹ", "Người lập phiếu", "Người nhận tiền"));

    private final PaymentService service;
    private final CashVoucherPrint voucher;
    private final MasterDataApi masterData;
    private final DocumentPrinter printer;

    PaymentPrint(PaymentService service, CashVoucherPrint voucher, MasterDataApi masterData, DocumentPrinter printer) {
        this.service = service;
        this.voucher = voucher;
        this.masterData = masterData;
        this.printer = printer;
    }

    /** @throws vn.mep.platform.kernel.BusinessException {@code NOT_FOUND}, {@code REFERENCE_INVALID} khi phiếu của quỹ ngân hàng */
    @PreAuthorize("hasAuthority('finance.payment:read')")
    @Transactional(readOnly = true)
    public PrintedFile pdf(UUID id) {
        Payment payment = service.get(id);
        UUID original = payment.getReversalOfId();
        return printer.print(
                payment,
                voucher.content(
                        FORM,
                        new CashVoucherPrint.Voucher(
                                payment.getOrgUnitId(),
                                payment.getCashAccountId(),
                                payment.getPayeeName(),
                                address(payment),
                                payment.getDescription(),
                                payment.getAmount(),
                                original == null ? null : service.get(original).getDocNo())));
    }

    private @Nullable String address(Payment payment) {
        UUID customerId = payment.getCustomerId();
        UUID supplierId = payment.getSupplierId();
        Optional<PartnerContact> partner = customerId != null
                ? masterData.customerContact(customerId)
                : supplierId != null ? masterData.supplierContact(supplierId) : Optional.empty();
        return partner.map(PartnerContact::address).orElse(null);
    }
}
