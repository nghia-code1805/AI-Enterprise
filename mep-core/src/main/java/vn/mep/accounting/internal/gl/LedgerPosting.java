package vn.mep.accounting.internal.gl;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một bút toán cần ghi vào sổ cái qua {@link GeneralLedger#post}.
 *
 * @param orgUnitId         đơn vị (pháp nhân, chi nhánh) của chứng từ nguồn
 * @param entryDate         ngày hạch toán = ngày chứng từ nguồn; quyết định kỳ
 * @param source            nguồn
 * @param sourceDocType     loại chứng từ nguồn ({@code JOURNAL_VOUCHER}…)
 * @param sourceDocId       id chứng từ nguồn
 * @param sourceDocNo       số chứng từ nguồn
 * @param sourceEventId     sự kiện outbox sinh bút toán, bắt buộc khi {@code source} là {@link LedgerSource#EVENT}
 * @param reversalOfEntryId bút toán bị đảo, khi đây là bút toán đảo
 * @param description       diễn giải
 * @param lines             các dòng, theo thứ tự (số dòng đánh từ 1)
 * @param dueDate           hạn thanh toán của khoản công nợ mở mà bút toán sinh ra, nếu có (ADR 0034)
 * @param lineOrigins       chứng từ gốc của khoản mở theo vị trí dòng (từ 0) trong {@code lines}, khi khác chứng từ ghi sổ: chỉ số
 *                          dư đầu kỳ dùng (ADR 0045); dòng có ở đây thì khoản mở lấy số, ngày, hạn của nó thay cho
 *                          {@code sourceDocNo}, {@code entryDate}, {@code dueDate}
 */
public record LedgerPosting(
        UUID orgUnitId,
        LocalDate entryDate,
        LedgerSource source,
        String sourceDocType,
        UUID sourceDocId,
        @Nullable String sourceDocNo,
        @Nullable UUID sourceEventId,
        @Nullable UUID reversalOfEntryId,
        String description,
        List<LedgerLine> lines,
        @Nullable LocalDate dueDate,
        Map<Integer, OpenItemOrigin> lineOrigins) {

    public LedgerPosting(
            UUID orgUnitId,
            LocalDate entryDate,
            LedgerSource source,
            String sourceDocType,
            UUID sourceDocId,
            @Nullable String sourceDocNo,
            @Nullable UUID sourceEventId,
            @Nullable UUID reversalOfEntryId,
            String description,
            List<LedgerLine> lines,
            @Nullable LocalDate dueDate) {
        this(
                orgUnitId,
                entryDate,
                source,
                sourceDocType,
                sourceDocId,
                sourceDocNo,
                sourceEventId,
                reversalOfEntryId,
                description,
                lines,
                dueDate,
                Map.of());
    }

    /** Bút toán không có hạn thanh toán. */
    public LedgerPosting(
            UUID orgUnitId,
            LocalDate entryDate,
            LedgerSource source,
            String sourceDocType,
            UUID sourceDocId,
            @Nullable String sourceDocNo,
            @Nullable UUID sourceEventId,
            @Nullable UUID reversalOfEntryId,
            String description,
            List<LedgerLine> lines) {
        this(
                orgUnitId,
                entryDate,
                source,
                sourceDocType,
                sourceDocId,
                sourceDocNo,
                sourceEventId,
                reversalOfEntryId,
                description,
                lines,
                null);
    }

    public LedgerPosting {
        Objects.requireNonNull(orgUnitId, "orgUnitId");
        Objects.requireNonNull(entryDate, "entryDate");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(sourceDocType, "sourceDocType");
        Objects.requireNonNull(sourceDocId, "sourceDocId");
        Objects.requireNonNull(description, "description");
        lines = List.copyOf(lines);
        lineOrigins = Map.copyOf(lineOrigins);
        for (Integer index : lineOrigins.keySet()) {
            if (index < 0 || index >= lines.size()) {
                throw new IllegalArgumentException("lineOrigins trỏ dòng " + index + " ngoài bút toán.");
            }
        }
        if (source == LedgerSource.EVENT && sourceEventId == null) {
            throw new IllegalArgumentException("Bút toán từ sự kiện phải có sourceEventId.");
        }
    }
}
