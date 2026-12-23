package vn.mep.manufacturing.internal.setting;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Cài đặt sản xuất (quyền {@code manufacturing.plan:read|update}): phần trăm nhập kho được vượt số lượng lệnh khi lệnh không có quy trình,
 * và phần trăm xuất nguyên vật liệu được vượt định mức trước khi phải đi luồng duyệt riêng. Phiên bản khi chưa có dòng là 0.
 */
@Service
public class ProductionSettingService {

    /** Chủ đề change feed. */
    public static final String TOPIC = "mfg.production_setting";

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final ProductionSettingRepository settings;
    private final PlatformApi platform;

    ProductionSettingService(ProductionSettingRepository settings, PlatformApi platform) {
        this.settings = settings;
        this.platform = platform;
    }

    /** Hai mức cho phép vượt (phần trăm). */
    public record Limits(BigDecimal overProductionPercent, BigDecimal overIssuePercent) {}

    /** Cài đặt hiện tại và phiên bản (ETag). */
    public record Current(Limits limits, long version) {}

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public Current current() {
        return settings.findCurrent()
                .map(ProductionSettingService::current)
                .orElse(new Current(new Limits(BigDecimal.ZERO, BigDecimal.ZERO), 0));
    }

    /** Hai mức cho phép vượt, cho phiếu kho của lệnh. Không kiểm quyền: người gọi đã kiểm quyền của mình. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Limits limits() {
        return settings.findCurrent()
                .map(ProductionSettingService::limits)
                .orElse(new Limits(BigDecimal.ZERO, BigDecimal.ZERO));
    }

    /** @throws BusinessException {@code VALIDATION}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('manufacturing.plan:update')")
    @Transactional
    public Current change(long expectedVersion, Limits limits) {
        List<FieldViolation> violations = new ArrayList<>();
        checkPercent("overProductionPercent", limits.overProductionPercent(), violations);
        checkPercent("overIssuePercent", limits.overIssuePercent(), violations);
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Cài đặt sản xuất không hợp lệ.", violations);
        }
        ProductionSetting setting = settings.findForUpdate().orElse(null);
        if (setting == null) {
            if (expectedVersion != 0) {
                throw new BusinessException(CommonErrorCode.CONFLICT, "Cài đặt sản xuất đã đổi; tải lại rồi thử lại.");
            }
            setting = new ProductionSetting(limits.overProductionPercent(), limits.overIssuePercent());
        } else {
            ETags.requireVersion(setting, expectedVersion);
            setting.change(limits.overProductionPercent(), limits.overIssuePercent());
        }
        ProductionSetting saved = settings.saveAndFlush(setting);
        platform.notifyChange(TOPIC, saved.requireId());
        return current(saved);
    }

    private static void checkPercent(String field, BigDecimal value, List<FieldViolation> violations) {
        if (value.signum() < 0
                || value.compareTo(HUNDRED) > 0
                || value.stripTrailingZeros().scale() > 4) {
            violations.add(new FieldViolation(field, "Phần trăm từ 0 đến 100, tối đa bốn chữ số lẻ."));
        }
    }

    private static Current current(ProductionSetting setting) {
        Long version = setting.getVersion();
        return new Current(limits(setting), version == null ? 0 : version);
    }

    private static Limits limits(ProductionSetting setting) {
        return new Limits(setting.getOverProductionPercent(), setting.getOverIssuePercent());
    }
}
