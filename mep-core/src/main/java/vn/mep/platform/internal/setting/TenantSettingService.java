package vn.mep.platform.internal.setting;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.iam.AdminGuard;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Đọc và đổi cài đặt của tenant hiện tại (ADR 0022). Đọc nội bộ ({@link #booleanValue}) không kiểm quyền: khung chứng từ
 * cần nó để quyết định cho phép ngoại lệ hay không; API ngoài ({@link #list}, {@link #update}) kiểm quyền ở đây.
 */
@Service
public class TenantSettingService {

    private final TenantSettingRepository repository;
    private final AdminGuard guard;

    TenantSettingService(TenantSettingRepository repository, AdminGuard guard) {
        this.repository = repository;
        this.guard = guard;
    }

    /** Cài đặt đã có dòng (cùng phiên bản) hoặc mặc định của khóa; dùng cho màn cài đặt. */
    public record Entry(TenantSettingKey key, String value, boolean isDefault, Optional<TenantSetting> row) {}

    /** Giá trị công tắc: giá trị đã đặt, hoặc mặc định của khóa khi tenant chưa đặt. Gọi trong transaction đang chạy. */
    @Transactional(readOnly = true)
    public boolean booleanValue(TenantSettingKey key) {
        return Boolean.parseBoolean(repository
                .findBySettingKey(key.key())
                .map(TenantSetting::getSettingValue)
                .orElse(key.defaultValue()));
    }

    @PreAuthorize("hasAuthority('platform.tenant-setting:read')")
    @Transactional(readOnly = true)
    public List<Entry> list() {
        return Arrays.stream(TenantSettingKey.values()).map(this::entryOf).toList();
    }

    @PreAuthorize("hasAuthority('platform.tenant-setting:read')")
    @Transactional(readOnly = true)
    public Entry get(TenantSettingKey key) {
        return entryOf(key);
    }

    /**
     * Đặt giá trị cài đặt. Cài đặt đã có dòng thì cần {@code ifMatchVersion} khớp {@code ETag} (ADR 0014); chưa có dòng thì tạo
     * mới và không cần.
     *
     * @throws BusinessException {@code VALIDATION} khi giá trị không hợp lệ cho khóa; {@code CONFLICT} khi phiên bản
     *     đã đổi; {@code PRECONDITION_REQUIRED} khi cài đặt đã có dòng mà thiếu {@code If-Match}
     */
    @PreAuthorize("hasAuthority('platform.tenant-setting:update')")
    @Transactional
    public Entry update(TenantSettingKey key, String value, @Nullable Long ifMatchVersion) {
        guard.requireWholeTenant("platform.tenant-setting:update");
        if (!key.accepts(value)) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Giá trị cài đặt " + key.key() + " không hợp lệ.",
                    List.of(new FieldViolation("value", "Chỉ nhận true hoặc false.")));
        }
        TenantSetting row = repository.findBySettingKey(key.key()).orElse(null);
        if (row == null) {
            row = repository.saveAndFlush(new TenantSetting(key, value));
        } else {
            if (ifMatchVersion == null) {
                throw new BusinessException(
                        CommonErrorCode.PRECONDITION_REQUIRED,
                        "Cài đặt này đã có giá trị: gửi kèm If-Match là ETag của lần đọc trước.");
            }
            ETags.requireVersion(row, ifMatchVersion);
            row.changeValue(value);
            row = repository.saveAndFlush(row);
        }
        return new Entry(key, row.getSettingValue(), false, Optional.of(row));
    }

    private Entry entryOf(TenantSettingKey key) {
        return repository
                .findBySettingKey(key.key())
                .map(row -> new Entry(key, row.getSettingValue(), false, Optional.of(row)))
                .orElseGet(() -> new Entry(key, key.defaultValue(), true, Optional.empty()));
    }
}
