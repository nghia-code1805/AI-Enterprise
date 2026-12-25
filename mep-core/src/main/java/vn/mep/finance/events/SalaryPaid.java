package vn.mep.finance.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>FIN-SAL</b> (mục 6 của đặc tả, ADR 0059): phiếu chi trả lương, tạm ứng lương, nộp bảo hiểm hoặc nộp thuế TNCN được duyệt đủ cấp. Bộ
 * hạch toán ghi Nợ 334 hoặc các tài khoản phải nộp / Có tài khoản của quỹ. Tên thành phần của record là hợp đồng với {@code acc.posting_rule}.
 *
 * @param documentType    {@link SupplierPaymentMade#DOCUMENT_TYPE}: cùng loại chứng từ phiếu chi
 * @param paymentKind     loại phiếu chi
 * @param cashAccountCode số hiệu tài khoản sổ cái của quỹ
 * @param salaryAmount    trả người lao động: lương hoặc tạm ứng
 * @param amount          tổng tiền chi, bằng tổng sáu số
 */
public record SalaryPaid(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        String paymentKind,
        UUID cashAccountId,
        String cashAccountCode,
        BigDecimal salaryAmount,
        BigDecimal socialInsurance,
        BigDecimal healthInsurance,
        BigDecimal unemploymentInsurance,
        BigDecimal unionFee,
        BigDecimal incomeTax,
        BigDecimal amount)
        implements PostableEvent {

    public static final String EVENT_TYPE = "fin.SalaryPaid";

    public static final String EVENT_CODE = "FIN-SAL";
}
