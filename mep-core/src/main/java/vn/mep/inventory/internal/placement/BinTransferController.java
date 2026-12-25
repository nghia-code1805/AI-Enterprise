package vn.mep.inventory.internal.placement;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Chuyển ô trong cùng kho ({@code /api/bin-transfers}): có hiệu lực ngay, không sửa, không xóa; ghi sai thì chuyển ngược lại. */
@RestController
@Profile("api")
@RequestMapping("/api/bin-transfers")
public class BinTransferController {

    private final BinTransferService service;

    BinTransferController(BinTransferService service) {
        this.service = service;
    }

    /** Các lần chuyển; {@code locationId} là ô đi hoặc ô đến. */
    @GetMapping
    public PageResult<BinTransferView> list(
            @RequestParam(required = false) @Nullable UUID warehouseId,
            @RequestParam(required = false) @Nullable UUID itemId,
            @RequestParam(required = false) @Nullable UUID locationId,
            @SortableBy(
                            value = {"createdAt"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(warehouseId, itemId, locationId, pageQuery.toPageable()))
                .map(BinTransferController::view);
    }

    /** Chuyển mọi dòng hoặc không dòng nào; ô trống là "chưa xếp ô". */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public List<BinTransferView> create(@Valid @RequestBody BinTransferCreateRequest request) {
        List<BinTransferService.LineInput> lines = request.lines().stream()
                .map(line -> new BinTransferService.LineInput(
                        line.itemId(),
                        line.lotNo(),
                        line.fromLocationId(),
                        line.toLocationId(),
                        line.quantity(),
                        line.uomId()))
                .toList();
        return service.transfer(request.warehouseId(), request.note(), lines).stream()
                .map(BinTransferController::view)
                .toList();
    }

    private static BinTransferView view(BinTransfer transfer) {
        return new BinTransferView(
                transfer.getId(),
                transfer.getBatchId(),
                transfer.getWarehouseId(),
                transfer.getItemId(),
                transfer.getLotId(),
                transfer.getFromLocationId(),
                transfer.getToLocationId(),
                transfer.getQuantity(),
                transfer.getNote(),
                transfer.getCreatedAt(),
                transfer.getCreatedBy());
    }

    public record BinTransferCreateRequest(
            @NotNull UUID warehouseId,
            @Nullable @Size(max = 500) String note,

            @NotNull @Size(min = 1, max = BinTransferService.MAX_LINES)
            List<@Valid @NotNull BinTransferLineRequest> lines) {}

    /** {@code uomId} trống là đơn vị cơ sở. */
    public record BinTransferLineRequest(
            @NotNull UUID itemId,
            @Nullable @Size(max = 100) String lotNo,
            @Nullable UUID fromLocationId,
            @Nullable UUID toLocationId,
            @NotNull @Positive BigDecimal quantity,
            @Nullable UUID uomId) {}

    /** {@code quantity} theo đơn vị cơ sở; {@code batchId} chung cho các dòng của một lần gửi. */
    public record BinTransferView(
            UUID id,
            UUID batchId,
            UUID warehouseId,
            UUID itemId,
            @Nullable UUID lotId,
            @Nullable UUID fromLocationId,
            @Nullable UUID toLocationId,
            BigDecimal quantity,
            @Nullable String note,
            Instant createdAt,
            UUID createdBy) {}
}
