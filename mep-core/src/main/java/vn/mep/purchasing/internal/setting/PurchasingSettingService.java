package vn.mep.purchasing.internal.setting;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Cài đặt mua hàng (quyền {@code purchasing.setting:read|update}): dung sai đơn giá hóa đơn mua so với giá tạm của phiếu nhập,
 * phần trăm 0–100; vượt thì hóa đơn thêm một cấp duyệt. Phiên bản khi chưa có dòng là 0.
 */
@Service
public class PurchasingSettingService {

    /** Chủ đề change feed. */
    public static final String TOPIC = "pur.purchasing_setting";

    private final PurchasingSettingRepository settings;
    private final PlatformApi platform;

    PurchasingSettingService(PurchasingSettingRepository settings, PlatformApi platform) {
        this.settings = settings;
        this.platform = platform;
    }

    /** Cài đặt hiện tại và phiên bản (ETag). */
    public record Current(BigDecimal priceTolerancePercent, long version) {}

    /** Cài đặt hiện tại; người xem hóa đơn mua cũng đọc được, để biết trước đơn giá lệch bao nhiêu thì cần thêm cấp duyệt. */
    @PreAuthorize("hasAnyAuthority('purchasing.setting:read', 'purchasing.supplier-invoice:read')")
    @Transactional(readOnly = true)
    public Current current() {
        return settings.findCurrent()
                .map(setting -> new Current(setting.getPriceTolerancePercent(), versionOf(setting)))
                .orElse(new Current(BigDecimal.ZERO, 0));
    }

    /**
     * Dung sai giá cho hóa đơn mua. Không kiểm quyền: chỉ gọi từ service hóa đơn mua đã kiểm quyền của nó, trong transaction
     * đang chạy.
     */
    @Transactional(readOnly = true)
    public BigDecimal priceTolerancePercent() {
        return settings.findCurrent()
                .map(PurchasingSetting::getPriceTolerancePercent)
                .orElse(BigDecimal.ZERO);
    }

    /**
     * Đổi dung sai giá.
     *
     * @throws BusinessException {@code VALIDATION}, {@code CONFLICT}
     */
    @PreAuthorize("hasAuthority('purchasing.setting:update')")
    @Transactional
    public Current change(long expectedVersion, BigDecimal priceTolerancePercent) {
        if (priceTolerancePercent.signum() < 0
                || priceTolerancePercent.compareTo(BigDecimal.valueOf(100)) > 0
                || priceTolerancePercent.stripTrailingZeros().scale() > 4) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Dung sai giá không hợp lệ.",
                    List.of(new FieldViolation(
                            "priceTolerancePercent", "Dung sai là phần trăm từ 0 đến 100, tối đa bốn chữ số lẻ.")));
        }
        PurchasingSetting setting = settings.findForUpdate().orElse(null);
        PurchasingSetting saved;
        if (setting == null) {
            if (expectedVersion != 0) {
                throw new BusinessException(CommonErrorCode.CONFLICT, "Cài đặt mua hàng đã đổi; tải lại rồi thử lại.");
            }
            saved = settings.saveAndFlush(new PurchasingSetting(priceTolerancePercent));
        } else {
            ETags.requireVersion(setting, expectedVersion);
            setting.change(priceTolerancePercent);
            saved = settings.saveAndFlush(setting);
        }
        platform.notifyChange(TOPIC, saved.requireId());
        return new Current(saved.getPriceTolerancePercent(), versionOf(saved));
    }

    private static long versionOf(PurchasingSetting setting) {
        Long version = setting.getVersion();
        return version == null ? 0 : version;
    }
}
