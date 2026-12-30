package vn.mep.finance.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>FIN-SUP-REF</b> (ADR 0068): phiếu thu tiền nhà cung cấp hoàn được duyệt đủ cấp. Bộ hạch toán ghi Nợ tài khoản của quỹ / Có 331 theo
 * nhà cung cấp, đóng khoản nợ âm của chứng từ giảm công nợ được chỉ đích danh; phần còn lại ({@link #unallocatedAmount}) nằm ở công nợ mở,
 * khớp tay với khoản ứng trước. Tên thành phần của record là hợp đồng với {@code acc.posting_rule}.
 *
 * @param documentType    {@link CustomerPaymentReceived#DOCUMENT_TYPE}: cùng loại chứng từ phiếu thu
 * @param cashAccountCode số hiệu tài khoản sổ cái của quỹ
 * @param openItemLines   các khoản công nợ mở được chỉ đích danh (tiền trả trước, số dư đầu kỳ)
 */
public record SupplierRefunded(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID supplierId,
        UUID cashAccountId,
        String cashAccountCode,
        BigDecimal amount,
        BigDecimal unallocatedAmount,
        List<CustomerPaymentReceived.SettledLine> creditNoteLines,
        List<CustomerPaymentReceived.SettledLine> openItemLines)
        implements PostableEvent {

    public static final String EVENT_TYPE = "fin.SupplierRefunded";

    public static final String EVENT_CODE = "FIN-SUP-REF";

    public SupplierRefunded {
        creditNoteLines = List.copyOf(creditNoteLines);
        openItemLines = List.copyOf(openItemLines);
    }
}
