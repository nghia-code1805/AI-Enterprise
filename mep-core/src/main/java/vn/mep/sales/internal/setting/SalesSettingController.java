package vn.mep.sales.internal.setting;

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

/** Cài đặt bán hàng ({@code /api/sales-settings}); quyền kiểm ở {@link SalesSettingService}. */
@RestController
@Profile("api")
public class SalesSettingController {

    private final SalesSettingService service;

    SalesSettingController(SalesSettingService service) {
        this.service = service;
    }

    @GetMapping("/api/sales-settings")
    public ResponseEntity<SalesSettingView> get() {
        SalesSettingService.Current current = service.current();
        return ResponseEntity.ok()
                .eTag(ETags.of(current.version()))
                .body(new SalesSettingView(current.maxDiscountPercent()));
    }

    @PutMapping("/api/sales-settings")
    public ResponseEntity<SalesSettingView> update(
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SalesSettingUpdateRequest request) {
        SalesSettingService.Current current = service.change(ETags.parseIfMatch(ifMatch), request.maxDiscountPercent());
        return ResponseEntity.ok()
                .eTag(ETags.of(current.version()))
                .body(new SalesSettingView(current.maxDiscountPercent()));
    }

    public record SalesSettingView(BigDecimal maxDiscountPercent) {}

    public record SalesSettingUpdateRequest(@NotNull BigDecimal maxDiscountPercent) {}
}
