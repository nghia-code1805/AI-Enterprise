package vn.mep.accounting.internal.report;

import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Các dòng đọc từ sổ cái cho báo cáo tài chính. */
final class LedgerRows {

    private LedgerRows() {}

    /** Số dư Nợ trừ Có lũy kế của một cặp (số hiệu, đối tượng); đối tượng {@code null} gom mọi dòng không có đối tượng. */
    record Balance(String accountCode, @Nullable UUID partnerId, BigDecimal net) {}

    /** Phát sinh Nợ trừ Có trong kỳ của một số hiệu, đã loại bút toán kết chuyển và số dư đầu kỳ. */
    record Turnover(String accountCode, BigDecimal net) {}

    /**
     * Một dòng của bút toán có dòng tiền, kèm loại chứng từ nguồn của bút toán; {@code assetDisposal} là dòng công nợ của hóa đơn gắn với một lần
     * ghi giảm tài sản (ADR 0070).
     */
    record EntryLine(
            UUID entryId,
            String sourceDocType,
            String accountCode,
            BigDecimal debit,
            BigDecimal credit,
            boolean assetDisposal) {

        EntryLine(UUID entryId, String sourceDocType, String accountCode, BigDecimal debit, BigDecimal credit) {
            this(entryId, sourceDocType, accountCode, debit, credit, false);
        }
    }
}
