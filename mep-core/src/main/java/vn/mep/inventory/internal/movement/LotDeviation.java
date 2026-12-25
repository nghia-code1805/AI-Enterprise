package vn.mep.inventory.internal.movement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.internal.stock.LotIssue;

/** Một dòng xuất đã ghi sổ mà lấy lô khác lô phải lấy trước; số lượng theo đơn vị cơ sở. */
public record LotDeviation(
        UUID lineId,
        UUID stockMoveId,
        @Nullable String docNo,
        LocalDate docDate,
        UUID warehouseId,
        int lineNo,
        UUID itemId,
        UUID lotId,
        String lotNo,
        BigDecimal quantity,
        LotIssue lotIssue,
        @Nullable UUID skippedLotId,
        @Nullable String skippedLotNo,
        UUID createdBy) {}
