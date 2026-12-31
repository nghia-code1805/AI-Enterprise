package vn.mep.accounting.internal.asset;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Thẻ TSCĐ ({@code /api/fixed-assets}, ADR 0038): đọc, và đổi tên, bộ phận, tài khoản chi phí; số liệu do chứng từ sinh ra và đổi. */
@RestController
@Profile("api")
@RequestMapping("/api/fixed-assets")
public class FixedAssetController {

    private final FixedAssetService service;

    FixedAssetController(FixedAssetService service) {
        this.service = service;
    }

    /** Thẻ ở phạm vi của người xem; {@code q} tìm trong mã và tên. */
    @GetMapping
    public PageResult<FixedAssetView> list(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable FixedAssetStatus status,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @SortableBy(
                            value = {"code", "name", "inServiceDate", "originalCost"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(q, status, orgUnitId, pageQuery.toPageable()))
                .map(FixedAssetController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<FixedAssetView> get(@PathVariable UUID id) {
        FixedAsset asset = service.get(id);
        return ResponseEntity.ok().eTag(ETags.of(asset)).body(view(asset));
    }

    /** Đổi tên, bộ phận sử dụng và tài khoản chi phí khấu hao (ảnh hưởng các lần khấu hao sau). */
    @PutMapping("/{id}")
    public ResponseEntity<FixedAssetView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody FixedAssetUpdateRequest request) {
        FixedAsset asset = service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                request.name().strip(),
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                request.expenseAccount().strip());
        return ResponseEntity.ok().eTag(ETags.of(asset)).body(view(asset));
    }

    private static FixedAssetView view(FixedAsset asset) {
        return new FixedAssetView(
                asset.requireId(),
                asset.getCode(),
                asset.getName(),
                asset.getOrgUnitId(),
                asset.getAssetAccount(),
                asset.getAccumulatedAccount(),
                asset.getExpenseAccount(),
                asset.getOriginalCost(),
                asset.getAccumulatedDepreciation(),
                asset.getOpeningAccumulated(),
                asset.getNetBookValue(),
                asset.getUsefulLifeMonths(),
                asset.getInServiceDate(),
                asset.getDepreciationStart(),
                asset.getAcquisitionId(),
                asset.getSourceDocType(),
                asset.getSourceDocId(),
                asset.getStatus(),
                asset.getCancelledOn(),
                asset.getCancelDocId(),
                asset.getDisposedOn(),
                asset.getDisposalId(),
                Objects.requireNonNull(asset.getVersion(), "version"));
    }

    /** Thân đổi thẻ: tên, bộ phận sử dụng và tài khoản chi phí khấu hao. */
    public record FixedAssetUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @NotNull UUID orgUnitId,
            @NotBlank @Size(max = 20) String expenseAccount) {}

    public record FixedAssetView(
            UUID id,
            String code,
            String name,
            UUID orgUnitId,
            String assetAccount,
            String accumulatedAccount,
            String expenseAccount,
            BigDecimal originalCost,
            BigDecimal accumulatedDepreciation,
            BigDecimal openingAccumulated,
            BigDecimal netBookValue,
            int usefulLifeMonths,
            LocalDate inServiceDate,
            LocalDate depreciationStart,
            @Nullable UUID acquisitionId,
            @Nullable String sourceDocType,
            @Nullable UUID sourceDocId,
            FixedAssetStatus status,
            @Nullable LocalDate cancelledOn,
            @Nullable UUID cancelDocId,
            @Nullable LocalDate disposedOn,
            @Nullable UUID disposalId,
            long version) {}
}
