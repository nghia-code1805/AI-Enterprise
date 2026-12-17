package vn.mep.finance.internal.bank;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Phiếu thu hoặc phiếu chi có thể khớp với một dòng sao kê: cùng quỹ, cùng chiều, cùng số tiền, đã duyệt, chưa khớp dòng nào. */
public record MatchSuggestion(
        BankMatchDocType docType,
        UUID docId,
        @Nullable String docNo,
        LocalDate docDate,
        BigDecimal amount,
        String description) {}
