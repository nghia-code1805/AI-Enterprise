package vn.mep.finance.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>FIN-SAL-RET</b> (ADR 0067): phiếu thu tiền lương ngân hàng trả lại được duyệt đủ cấp. Bộ hạch toán ghi Nợ tài khoản của quỹ / Có 334.
 * Tên thành phần của record là hợp đồng với {@code acc.posting_rule}.
 *
 * @param documentType    {@link CustomerPaymentReceived#DOCUMENT_TYPE}: cùng loại chứng từ phiếu thu
 * @param cashAccountCode số hiệu tài khoản sổ cái của quỹ
 */
public record SalaryReturned(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID cashAccountId,
        String cashAccountCode,
        BigDecimal amount)
        implements PostableEvent {

    public static final String EVENT_TYPE = "fin.SalaryReturned";

    public static final String EVENT_CODE = "FIN-SAL-RET";
}
