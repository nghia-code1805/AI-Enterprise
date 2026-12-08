package vn.mep.platform.internal.setting;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.setting.TenantSettingService.Entry;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;

/**
 * Cài đặt của doanh nghiệp ({@code /api/tenant-settings}, ADR 0022). Khóa là chuỗi cố định do code định nghĩa; cài đặt chưa
 * đặt trả giá trị mặc định và không có {@code ETag}. Đổi cài đặt đã có cần {@code If-Match} (ADR 0014).
 */
@RestController
@Profile("api")
@RequestMapping("/api/tenant-settings")
public class TenantSettingController {

    private final TenantSettingService service;

    TenantSettingController(TenantSettingService service) {
        this.service = service;
    }

    @GetMapping
    public List<SettingView> settings() {
        return service.list().stream().map(TenantSettingController::view).toList();
    }

    @GetMapping("/{key}")
    public ResponseEntity<SettingView> setting(@PathVariable String key) {
        Entry entry = service.get(keyOf(key));
        return withETag(entry);
    }

    @PutMapping("/{key}")
    public ResponseEntity<SettingView> update(
            @PathVariable String key,
            @RequestHeader(name = "If-Match", required = false) @Nullable String ifMatch,
            @Valid @RequestBody UpdateSettingRequest request) {
        @Nullable Long version = ifMatch == null || ifMatch.isBlank() ? null : ETags.parseIfMatch(ifMatch);
        return withETag(service.update(keyOf(key), request.value(), version));
    }

    private static ResponseEntity<SettingView> withETag(Entry entry) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok();
        entry.row().ifPresent(row -> builder.eTag(ETags.of(row)));
        return builder.body(view(entry));
    }

    private static TenantSettingKey keyOf(String key) {
        return TenantSettingKey.ofKey(key)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không có cài đặt " + key));
    }

    private static SettingView view(Entry entry) {
        return new SettingView(
                entry.key().key(),
                entry.value(),
                entry.isDefault(),
                entry.key().description(),
                entry.row().map(TenantSetting::getVersion).orElse(null));
    }

    /** Một cài đặt: giá trị hiện hành, có phải mặc định không, mô tả; {@code version} rỗng khi chưa đặt. */
    public record SettingView(
            String key,
            String value,
            boolean isDefault,
            String description,
            @Nullable Long version) {}

    /** Body đặt giá trị cài đặt. */
    public record UpdateSettingRequest(
            @NotBlank @Size(max = 500) String value) {}
}
