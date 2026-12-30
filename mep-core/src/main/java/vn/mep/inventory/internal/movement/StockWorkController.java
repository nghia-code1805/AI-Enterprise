package vn.mep.inventory.internal.movement;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.StockPartnerType;
import vn.mep.platform.kernel.DocumentStatus;

/** Việc của kho ({@code GET /api/stock-work}): chứng từ chờ nhập, chờ xuất. Quyền và phạm vi kiểm ở {@link StockWorkService}. */
@RestController
@Profile("api")
public class StockWorkController {

    private final StockWorkService service;

    StockWorkController(StockWorkService service) {
        this.service = service;
    }

    @GetMapping("/api/stock-work")
    public StockWorkView list(
            @RequestParam(required = false) @Nullable MoveDirection direction,
            @RequestParam(required = false) @Nullable UUID warehouseId) {
        StockWorkService.StockWork work = service.of(direction, warehouseId);
        return new StockWorkView(
                work.items().stream()
                        .map(item -> new StockWorkItemView(
                                item.moveType().direction(),
                                item.moveType(),
                                item.sourceDocType(),
                                item.source().docId(),
                                item.source().docNo(),
                                item.source().warehouseId(),
                                item.source().partnerType(),
                                item.source().partnerId(),
                                item.source().dueOn(),
                                item.source().openLines(),
                                item.unfinished().stream()
                                        .map(move -> new StockWorkMoveView(
                                                move.requireId(), move.getStatus(), move.getCreatedBy()))
                                        .toList()))
                        .toList(),
                work.more());
    }

    public record StockWorkView(List<StockWorkItemView> items, boolean more) {}

    /** {@code dueOn} trống khi chứng từ không hẹn ngày; {@code moves} là các phiếu kho đang làm dở cho chứng từ. */
    public record StockWorkItemView(
            MoveDirection direction,
            MoveType moveType,
            String sourceDocType,
            UUID sourceDocId,
            String sourceDocNo,
            UUID warehouseId,
            @Nullable StockPartnerType partnerType,
            @Nullable UUID partnerId,
            @Nullable LocalDate dueOn,
            int openLines,
            List<StockWorkMoveView> moves) {}

    public record StockWorkMoveView(
            UUID id, DocumentStatus status, @Nullable UUID createdBy) {}
}
