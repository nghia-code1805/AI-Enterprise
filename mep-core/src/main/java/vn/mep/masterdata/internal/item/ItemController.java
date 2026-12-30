package vn.mep.masterdata.internal.item;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.VatCategory;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.EntityLabel;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Mặt hàng ({@code /api/items}, ADR 0028). Quyền kiểm ở {@link ItemService}; sửa cần {@code If-Match}. Loại, đơn vị cơ sở, cách
 * theo dõi và hạn dùng chỉ nhận lúc tạo (field đó trong thân {@code PUT} là 400).
 */
@RestController
@Profile("api")
@RequestMapping("/api/items")
public class ItemController {

    private static final String CODE_PATTERN = "^[A-Za-z0-9][A-Za-z0-9._/-]*$";

    private final ItemService service;

    ItemController(ItemService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<ItemView> list(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable ItemType itemType,
            @SortableBy(
                            value = {"code", "name", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery,
            @RequestParam(required = false) @Nullable MasterStatus status) {
        return PageResult.of(service.page(q, status, itemType, pageQuery.toPageable()))
                .map(ItemController::view);
    }

    /**
     * Tra tối đa 50 mã một lần (dán dòng hàng từ bảng tính). Không phân biệt hoa thường; mã không có thì vắng trong kết quả, mặt hàng đã ngừng
     * dùng thì vẫn trả kèm trạng thái.
     */
    @GetMapping("/by-codes")
    public List<ItemByCodeView> byCodes(
            @RequestParam @Size(min = 1, max = 50) List<@NotBlank @Size(max = 50) String> codes) {
        return service.byCodes(codes).stream()
                .map(found -> new ItemByCodeView(view(found.item()), found.uoms()))
                .toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<ItemView> get(@PathVariable UUID id) {
        Item item = service.get(id);
        return ResponseEntity.ok().eTag(ETags.of(item)).body(view(item));
    }

    @PostMapping
    public ResponseEntity<ItemView> create(@Valid @RequestBody ItemCreateRequest request) {
        Item item = service.create(
                request.code(),
                request.name().strip(),
                request.itemType(),
                request.accountingGroup(),
                request.baseUomId(),
                request.tracking() == null ? ItemTracking.NONE : request.tracking(),
                Boolean.TRUE.equals(request.hasExpiry()),
                request.shelfLifeDays(),
                request.vatCategory());
        return ResponseEntity.created(URI.create("/api/items/" + item.requireId()))
                .eTag(ETags.of(item))
                .body(view(item));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ItemView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody ItemUpdateRequest request) {
        Item item = service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                request.name().strip(),
                request.accountingGroup(),
                request.shelfLifeDays(),
                request.status(),
                request.vatCategory());
        return ResponseEntity.ok().eTag(ETags.of(item)).body(view(item));
    }

    private static ItemView view(Item item) {
        return new ItemView(
                item.requireId(),
                item.getCode(),
                item.getName(),
                item.getItemType(),
                item.getAccountingGroup(),
                item.getBaseUomId(),
                item.getTracking(),
                item.isHasExpiry(),
                item.getShelfLifeDays(),
                item.getVatCategory(),
                item.getStatus());
    }

    public record ItemCreateRequest(
            @NotBlank @Size(max = 50) @Pattern(regexp = CODE_PATTERN)
            String code,

            @NotBlank @Size(max = 200) String name,
            @NotNull ItemType itemType,
            @Nullable AccountingGroup accountingGroup,
            @NotNull UUID baseUomId,
            @Nullable ItemTracking tracking,
            @Nullable Boolean hasExpiry,
            @Nullable @Min(1) @Max(36500) Integer shelfLifeDays,
            @Nullable VatCategory vatCategory) {}

    public record ItemUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @NotNull AccountingGroup accountingGroup,
            @Nullable @Min(1) @Max(36500) Integer shelfLifeDays,
            @NotNull MasterStatus status,
            @Nullable VatCategory vatCategory) {}

    /** @param uoms các đơn vị tính dùng được, đơn vị cơ sở đứng đầu */
    public record ItemByCodeView(ItemView item, List<EntityLabel> uoms) {}

    public record ItemView(
            UUID id,
            String code,
            String name,
            ItemType itemType,
            AccountingGroup accountingGroup,
            UUID baseUomId,
            ItemTracking tracking,
            boolean hasExpiry,
            @Nullable Integer shelfLifeDays,
            VatCategory vatCategory,
            MasterStatus status) {}
}
