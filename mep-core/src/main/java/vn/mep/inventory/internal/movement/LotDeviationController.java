package vn.mep.inventory.internal.movement;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.CursorPage;
import vn.mep.platform.kernel.CursorQuery;

/** Các dòng xuất đã lấy lô khác lô phải lấy trước ({@code /api/lot-deviations}). Quyền kiểm ở {@link StockMoveService}. */
@RestController
@Profile("api")
public class LotDeviationController {

    private final StockMoveService service;

    LotDeviationController(StockMoveService service) {
        this.service = service;
    }

    @GetMapping("/api/lot-deviations")
    public CursorPage<LotDeviation> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable UUID warehouseId,
            CursorQuery page) {
        return service.lotDeviations(from, to, warehouseId, page);
    }
}
