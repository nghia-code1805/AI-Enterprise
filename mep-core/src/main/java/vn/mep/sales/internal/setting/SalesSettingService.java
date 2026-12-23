package vn.mep.sales.internal.setting;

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
 * Cài đặt bán hàng (quyền {@code sales.setting:read|update}): chiết khấu tối đa (phần trăm 0–100) của một dòng báo giá, đơn
 * bán; dòng đơn bán vượt mức thì đơn đi luồng duyệt ngoại lệ (thiết kế GĐ 2 mục 6.3). Phiên bản khi chưa có dòng là 0.
 */
@Service
public class SalesSettingService {

    /** Chủ đề change feed. */
    public static final String TOPIC = "sal.sales_setting";

    private final SalesSettingRepository settings;
    private final PlatformApi platform;

    SalesSettingService(SalesSettingRepository settings, PlatformApi platform) {
        this.settings = settings;
        this.platform = platform;
    }

    /** Cài đặt hiện tại và phiên bản (ETag). */
    public record Current(BigDecimal maxDiscountPercent, long version) {}

    @PreAuthorize("hasAuthority('sales.setting:read')")
    @Transactional(readOnly = true)
    public Current current() {
        return settings.findCurrent()
                .map(setting -> new Current(setting.getMaxDiscountPercent(), versionOf(setting)))
                .orElse(new Current(BigDecimal.ZERO, 0));
    }

    /**
     * Chiết khấu tối đa cho đơn bán. Không kiểm quyền: chỉ gọi từ service đơn bán đã kiểm quyền của nó, trong transaction
     * đang chạy.
     */
    @Transactional(readOnly = true)
    public BigDecimal maxDiscountPercent() {
        return settings.findCurrent().map(SalesSetting::getMaxDiscountPercent).orElse(BigDecimal.ZERO);
    }

    /**
     * Đổi chiết khấu tối đa.
     *
     * @throws BusinessException {@code VALIDATION}, {@code CONFLICT}
     */
    @PreAuthorize("hasAuthority('sales.setting:update')")
    @Transactional
    public Current change(long expectedVersion, BigDecimal maxDiscountPercent) {
        if (maxDiscountPercent.signum() < 0
                || maxDiscountPercent.compareTo(BigDecimal.valueOf(100)) > 0
                || maxDiscountPercent.stripTrailingZeros().scale() > 4) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Chiết khấu tối đa không hợp lệ.",
                    List.of(new FieldViolation(
                            "maxDiscountPercent",
                            "Chiết khấu tối đa là phần trăm từ 0 đến 100, tối đa bốn chữ số lẻ.")));
        }
        SalesSetting setting = settings.findForUpdate().orElse(null);
        SalesSetting saved;
        if (setting == null) {
            if (expectedVersion != 0) {
                throw new BusinessException(CommonErrorCode.CONFLICT, "Cài đặt bán hàng đã đổi; tải lại rồi thử lại.");
            }
            saved = settings.saveAndFlush(new SalesSetting(maxDiscountPercent));
        } else {
            ETags.requireVersion(setting, expectedVersion);
            setting.change(maxDiscountPercent);
            saved = settings.saveAndFlush(setting);
        }
        platform.notifyChange(TOPIC, saved.requireId());
        return new Current(saved.getMaxDiscountPercent(), versionOf(saved));
    }

    private static long versionOf(SalesSetting setting) {
        Long version = setting.getVersion();
        return version == null ? 0 : version;
    }
}
