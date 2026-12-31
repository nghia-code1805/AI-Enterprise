package vn.mep.accounting.internal.openitem;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Chứng từ gốc của một khoản mở, để người đọc một dòng bù trừ hay một dòng khớp biết đó là hóa đơn, phiếu thu nào. */
public record OpenItemSourceView(
        String sourceDocType,
        UUID sourceDocId,
        @Nullable String docNo,
        LocalDate docDate,
        @Nullable LocalDate dueDate,
        ItemSide side) {}
