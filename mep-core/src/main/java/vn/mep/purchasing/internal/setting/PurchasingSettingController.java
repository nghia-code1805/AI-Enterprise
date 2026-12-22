package vn.mep.purchasing.internal.setting;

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

/** Cài đặt mua hàng ({@code /api/purchasing-settings}); quyền kiểm ở {@link PurchasingSettingService}. */
@RestController
@Profile("api")
public class PurchasingSettingController {

    private final PurchasingSettingService service;

    PurchasingSettingController(PurchasingSettingService service) {
        this.service = service;
    }

    @GetMapping("/api/purchasing-settings")
    public ResponseEntity<PurchasingSettingView> get() {
        PurchasingSettingService.Current current = service.current();
        return ResponseEntity.ok()
                .eTag(ETags.of(current.version()))
                .body(new PurchasingSettingView(current.priceTolerancePercent()));
    }

    @PutMapping("/api/purchasing-settings")
    public ResponseEntity<PurchasingSettingView> update(
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PurchasingSettingUpdateRequest request) {
        PurchasingSettingService.Current current =
                service.change(ETags.parseIfMatch(ifMatch), request.priceTolerancePercent());
        return ResponseEntity.ok()
                .eTag(ETags.of(current.version()))
                .body(new PurchasingSettingView(current.priceTolerancePercent()));
    }

    public record PurchasingSettingView(BigDecimal priceTolerancePercent) {}

    public record PurchasingSettingUpdateRequest(@NotNull BigDecimal priceTolerancePercent) {}
}
