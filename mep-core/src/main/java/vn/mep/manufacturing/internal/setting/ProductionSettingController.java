package vn.mep.manufacturing.internal.setting;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;

/** Cài đặt sản xuất ({@code /api/production-settings}); quyền kiểm ở {@link ProductionSettingService}. */
@RestController
@Profile("api")
public class ProductionSettingController {

    private final ProductionSettingService service;

    ProductionSettingController(ProductionSettingService service) {
        this.service = service;
    }

    @GetMapping("/api/production-settings")
    public ResponseEntity<ProductionSettingView> get() {
        return view(service.current());
    }

    @PutMapping("/api/production-settings")
    public ResponseEntity<ProductionSettingView> update(
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody ProductionSettingUpdateRequest request) {
        return view(service.change(
                ETags.parseIfMatch(ifMatch),
                new ProductionSettingService.Limits(request.overProductionPercent(), request.overIssuePercent())));
    }

    private static ResponseEntity<ProductionSettingView> view(ProductionSettingService.Current current) {
        return ResponseEntity.ok()
                .eTag(ETags.of(current.version()))
                .body(new ProductionSettingView(
                        current.limits().overProductionPercent(),
                        current.limits().overIssuePercent()));
    }

    /** Phần trăm nhập được vượt số lượng lệnh (lệnh không có quy trình), phần trăm xuất được vượt định mức. */
    public record ProductionSettingView(BigDecimal overProductionPercent, BigDecimal overIssuePercent) {}

    public record ProductionSettingUpdateRequest(
            @NotNull BigDecimal overProductionPercent,
            @NotNull BigDecimal overIssuePercent) {}
}
