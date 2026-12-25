package vn.mep.masterdata.internal.item;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Mã vạch của một mặt hàng ({@code /api/items/{itemId}/barcodes}, GĐ 5 lát 5b). Quyền kiểm ở {@link ItemBarcodeService}; {@code PUT} chỉ
 * đổi trạng thái và cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping("/api/items/{itemId}/barcodes")
public class ItemBarcodeController {

    private final ItemBarcodeService service;

    ItemBarcodeController(ItemBarcodeService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<ItemBarcodeView> list(
            @PathVariable UUID itemId,
            @SortableBy(
                            value = {"code", "createdAt"},
                            defaultSort = "createdAt,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(itemId, pageQuery.toPageable())).map(ItemBarcodeController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<ItemBarcodeView> get(@PathVariable UUID itemId, @PathVariable UUID id) {
        ItemBarcode barcode = service.get(itemId, id);
        return ResponseEntity.ok().eTag(ETags.of(barcode)).body(view(barcode));
    }

    @PostMapping
    public ResponseEntity<ItemBarcodeView> create(
            @PathVariable UUID itemId, @Valid @RequestBody ItemBarcodeCreateRequest request) {
        ItemBarcode barcode = service.create(itemId, request.uomId(), request.code());
        return ResponseEntity.created(URI.create("/api/items/" + itemId + "/barcodes/" + barcode.requireId()))
                .eTag(ETags.of(barcode))
                .body(view(barcode));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ItemBarcodeView> update(
            @PathVariable UUID itemId,
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody ItemBarcodeUpdateRequest request) {
        ItemBarcode barcode = service.update(itemId, id, ETags.parseIfMatch(ifMatch), request.status());
        return ResponseEntity.ok().eTag(ETags.of(barcode)).body(view(barcode));
    }

    private static ItemBarcodeView view(ItemBarcode barcode) {
        return new ItemBarcodeView(
                barcode.requireId(), barcode.getItemId(), barcode.getUomId(), barcode.getCode(), barcode.getStatus());
    }

    public record ItemBarcodeCreateRequest(
            @NotNull UUID uomId,

            @NotBlank
            @Size(max = ItemBarcodeService.MAX_CODE_LENGTH)
            @Pattern(
                    regexp = ItemBarcodeService.CODE_PATTERN,
                    message = "chỉ gồm chữ không dấu, số, ký hiệu thường và không mở đầu bằng I|, L| hoặc V|")
            String code) {}

    public record ItemBarcodeUpdateRequest(@NotNull MasterStatus status) {}

    public record ItemBarcodeView(UUID id, UUID itemId, UUID uomId, String code, MasterStatus status) {}
}
