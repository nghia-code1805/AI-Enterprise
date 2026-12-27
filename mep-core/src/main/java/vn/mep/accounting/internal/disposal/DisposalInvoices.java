package vn.mep.accounting.internal.disposal;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.AccountingLocks;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;

/** Gắn và gỡ hóa đơn của chứng từ ghi giảm (ADR 0070). Người gọi đã khóa chứng từ và kiểm quyền. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class DisposalInvoices {

    private final AssetDisposalInvoiceRepository links;
    private final DisposalLedger ledger;
    private final FiscalPeriodService periods;
    private final AccountingLocks locks;
    private final Clock clock;

    DisposalInvoices(
            AssetDisposalInvoiceRepository links,
            DisposalLedger ledger,
            FiscalPeriodService periods,
            AccountingLocks locks,
            Clock clock) {
        this.links = links;
        this.ledger = ledger;
        this.periods = periods;
        this.locks = locks;
        this.clock = clock;
    }

    /** @throws BusinessException {@code DISPOSAL_INVOICE_INVALID}, {@code PERIOD_NOT_OPEN} */
    void attach(AssetDisposal disposal, DisposalInvoiceType type, String docNo) {
        DisposalLedger.Booked invoice = ledger.booked(type, docNo)
                .orElseThrow(() -> invalid("Không có hóa đơn " + docNo + " trong sổ cái: sai số, hoặc chưa ghi sổ."));
        // Khóa theo hóa đơn đầu chuỗi: hai người không gắn hai hóa đơn của cùng một chuỗi thay thế vào hai chứng từ.
        locks.exclusiveRecord("acc.asset_disposal_invoice:" + ledger.firstOfChain(type, invoice.docId()));
        if (invoice.reversed()) {
            throw invalid("Hóa đơn " + docNo + " đã bị đảo hoặc thay thế; gắn hóa đơn mới nhất.");
        }
        if (!invoice.hasAccount()) {
            throw invalid("Hóa đơn " + docNo + " không có dòng ghi vào " + type.account() + ".");
        }
        ledger.attachedTo(type, invoice.docId()).ifPresent(other -> {
            throw invalid("Hóa đơn " + docNo + " đã gắn vào chứng từ ghi giảm " + other + ".");
        });
        requireOpenPeriods(type, invoice.docId());
        links.saveAndFlush(new AssetDisposalInvoice(disposal.requireId(), type, invoice.docId(), docNo));
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code DISPOSAL_INVOICE_INVALID}, {@code PERIOD_NOT_OPEN} */
    void remove(AssetDisposal disposal, UUID linkId, String reason) {
        AssetDisposalInvoice link = links.findById(linkId)
                .filter(row -> row.getAssetDisposalId().equals(disposal.requireId()))
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không tìm thấy hóa đơn gắn " + linkId + " trên chứng từ này"));
        if (link.getRemovedAt() != null) {
            throw invalid("Hóa đơn " + link.getDocNo() + " đã được gỡ.");
        }
        requireOpenPeriods(link.getDocType(), link.getDocId());
        link.remove(CurrentUser.require().userId(), clock.instant(), reason);
        links.saveAndFlush(link);
    }

    AssetDisposalDetail detail(AssetDisposal disposal) {
        return new AssetDisposalDetail(disposal, ledger.invoicesOf(disposal.requireId()));
    }

    /** Số các hóa đơn còn tác dụng: còn chúng thì chưa đảo được chứng từ ghi giảm. */
    List<String> effective(UUID disposalId) {
        return ledger.invoicesOf(disposalId).stream()
                .filter(invoice -> !invoice.reversed())
                .map(AssetDisposalDetail.Invoice::docNo)
                .toList();
    }

    /** Báo cáo của kỳ đã khóa không được đổi. */
    private void requireOpenPeriods(DisposalInvoiceType type, UUID docId) {
        ledger.entryDates(type, docId).forEach(periods::requireOpen);
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(AccountingErrorCode.DISPOSAL_INVOICE_INVALID, detail);
    }
}
