package vn.mep.masterdata.internal.org;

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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Cơ cấu tổ chức ({@code /api/org-units}, ADR 0028). Controller chỉ chuyển lời gọi sang {@link OrgUnitService}; quyền kiểm ở
 * service, tenant lấy từ token. Sửa cần {@code If-Match} là {@code ETag} của lần đọc trước, {@code POST} cần {@code Idempotency-Key}.
 */
@RestController
@Profile("api")
@RequestMapping("/api/org-units")
public class OrgUnitController {

    static final String CODE_PATTERN = "^[A-Za-z0-9][A-Za-z0-9._-]*$";
    static final String TAX_CODE_PATTERN = "^\\s*(\\d{10}(-\\d{3})?)?\\s*$";

    private final OrgUnitService service;

    OrgUnitController(OrgUnitService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<OrgUnitView> list(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable MasterStatus status,
            @SortableBy(
                            value = {"code", "name", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(q, status, pageQuery.toPageable())).map(OrgUnitController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<OrgUnitView> get(@PathVariable UUID id) {
        OrgUnit unit = service.get(id);
        return ResponseEntity.ok().eTag(ETags.of(unit)).body(view(unit));
    }

    @PostMapping
    public ResponseEntity<OrgUnitView> create(@Valid @RequestBody OrgUnitCreateRequest request) {
        OrgUnit unit = service.create(
                request.code(),
                request.name().strip(),
                request.unitType(),
                request.parentId(),
                blankToNull(request.taxCode()),
                blankToNull(request.address()),
                blankToNull(request.phone()));
        return ResponseEntity.created(URI.create("/api/org-units/" + unit.requireId()))
                .eTag(ETags.of(unit))
                .body(view(unit));
    }

    @PutMapping("/{id}")
    public ResponseEntity<OrgUnitView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody OrgUnitUpdateRequest request) {
        OrgUnit unit = service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                request.name().strip(),
                request.parentId(),
                blankToNull(request.taxCode()),
                blankToNull(request.address()),
                blankToNull(request.phone()),
                request.status());
        return ResponseEntity.ok().eTag(ETags.of(unit)).body(view(unit));
    }

    private static OrgUnitView view(OrgUnit unit) {
        return new OrgUnitView(
                unit.requireId(),
                unit.getCode(),
                unit.getName(),
                unit.getUnitType(),
                unit.getParentId(),
                unit.getTaxCode(),
                unit.getAddress(),
                unit.getPhone(),
                unit.getStatus());
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    /** Thân tạo đơn vị; {@code parentId} trống chỉ hợp lệ với pháp nhân, địa chỉ và điện thoại chỉ nhận ở pháp nhân và chi nhánh. */
    public record OrgUnitCreateRequest(
            @NotBlank @Size(max = 50) @Pattern(regexp = CODE_PATTERN)
            String code,

            @NotBlank @Size(max = 200) String name,
            @NotNull OrgUnitType unitType,
            @Nullable UUID parentId,

            @Nullable
            @Size(max = 20)
            @Pattern(regexp = TAX_CODE_PATTERN, message = "phải gồm 10 chữ số, hoặc 10 chữ số, gạch ngang, 3 chữ số")
            String taxCode,

            @Nullable @Size(max = 500) String address,
            @Nullable @Size(max = 50) String phone) {}

    /** Thân sửa đơn vị: thay nguyên tên, cha, mã số thuế, địa chỉ, điện thoại và trạng thái (mã và loại không đổi). */
    public record OrgUnitUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @Nullable UUID parentId,

            @Nullable
            @Size(max = 20)
            @Pattern(regexp = TAX_CODE_PATTERN, message = "phải gồm 10 chữ số, hoặc 10 chữ số, gạch ngang, 3 chữ số")
            String taxCode,

            @Nullable @Size(max = 500) String address,
            @Nullable @Size(max = 50) String phone,
            @NotNull MasterStatus status) {}

    public record OrgUnitView(
            UUID id,
            String code,
            String name,
            OrgUnitType unitType,
            @Nullable UUID parentId,
            @Nullable String taxCode,
            @Nullable String address,
            @Nullable String phone,
            MasterStatus status) {}
}
