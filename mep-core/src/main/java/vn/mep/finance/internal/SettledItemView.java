package vn.mep.finance.internal;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.finance.PartnerBalances;

/** Khoản công nợ mà một dòng phiếu chỉ đích danh: chứng từ sinh ra nó, số và hạn như trên sổ công nợ. */
public record SettledItemView(
        String sourceDocType,
        UUID sourceDocId,
        @Nullable String docNo,
        LocalDate docDate,
        @Nullable LocalDate dueDate) {

    public static @Nullable SettledItemView of(PartnerBalances.@Nullable Source source) {
        return source == null
                ? null
                : new SettledItemView(
                        source.sourceDocType(),
                        source.sourceDocId(),
                        source.docNo(),
                        source.docDate(),
                        source.dueDate());
    }
}
