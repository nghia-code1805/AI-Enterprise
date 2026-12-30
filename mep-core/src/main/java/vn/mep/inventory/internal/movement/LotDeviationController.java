package vn.mep.inventory.internal.movement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.inventory.internal.stock.BaseUnits;
import vn.mep.inventory.internal.stock.LotIssue;
import vn.mep.platform.kernel.CursorPage;
import vn.mep.platform.kernel.CursorQuery;

/** Các dòng xuất đã lấy lô khác lô phải lấy trước ({@code /api/lot-deviations}). Quyền kiểm ở {@link StockMoveService}. */
@RestController
@Profile("api")
public class LotDeviationController {

    private final StockMoveService service;
    private final BaseUnits units;

    LotDeviationController(StockMoveService service, BaseUnits units) {
        this.service = service;
        this.units = units;
    }

    @GetMapping("/api/lot-deviations")
    public CursorPage<LotDeviationView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable UUID warehouseId,
            CursorQuery page) {
        CursorPage<LotDeviation> found = service.lotDeviations(from, to, warehouseId, page);
        Map<UUID, UUID> uoms =
                units.of(found.items().stream().map(LotDeviation::itemId).toList());
        return new CursorPage<>(
                found.items().stream()
                        .map(row -> new LotDeviationView(
                                row.lineId(),
                                row.stockMoveId(),
                                row.docNo(),
                                row.docDate(),
                                row.warehouseId(),
                                row.lineNo(),
                                row.itemId(),
                                Objects.requireNonNull(uoms.get(row.itemId()), "baseUomId"),
                                row.lotId(),
                                row.lotNo(),
                                row.quantity(),
                                row.lotIssue(),
                                row.skippedLotId(),
                                row.skippedLotNo(),
                                row.createdBy()))
                        .toList(),
                found.nextCursor());
    }

    /** Một dòng xuất lấy lô khác lô phải lấy trước; {@code quantity} theo {@code baseUomId}. */
    public record LotDeviationView(
            UUID lineId,
            UUID stockMoveId,
            @Nullable String docNo,
            LocalDate docDate,
            UUID warehouseId,
            int lineNo,
            UUID itemId,
            UUID baseUomId,
            UUID lotId,
            String lotNo,
            BigDecimal quantity,
            LotIssue lotIssue,
            @Nullable UUID skippedLotId,
            @Nullable String skippedLotNo,
            UUID createdBy) {}
}
