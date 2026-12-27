package vn.mep.finance.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Sự kiện <b>FIN-TAX</b> (ADR 0071): phiếu chi nộp thuế được duyệt đủ cấp. Bộ hạch toán ghi Nợ tài khoản thuế của từng dòng / Có tài khoản của quỹ. Tên
 * thành phần của record là hợp đồng với {@code acc.posting_rule}.
 *
 * @param documentType    {@link SupplierPaymentMade#DOCUMENT_TYPE}: cùng loại chứng từ phiếu chi
 * @param cashAccountCode số hiệu tài khoản sổ cái của quỹ
 */
public record TaxPaid(
        String documentType,
        UUID documentId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        UUID cashAccountId,
        String cashAccountCode,
        BigDecimal amount,
        List<TaxLine> taxLines)
        implements PostableEvent {

    public static final String EVENT_TYPE = "fin.TaxPaid";

    public static final String EVENT_CODE = "FIN-TAX";

    public TaxPaid {
        taxLines = List.copyOf(taxLines);
    }

    /** @param accountCode số hiệu tài khoản thuế, thuộc nhóm 333 */
    public record TaxLine(String taxType, String accountCode, String period, BigDecimal amount) {}
}
