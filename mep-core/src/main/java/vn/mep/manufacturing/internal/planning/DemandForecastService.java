package vn.mep.manufacturing.internal.planning;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;

/** Dự báo nhu cầu theo mặt hàng và tháng (H-1): mỗi cặp một dòng, sửa và xóa thẳng. */
@Service
public class DemandForecastService {

    static final String TOPIC = "mfg.demand_forecast";

    private final DemandForecastRepository forecasts;
    private final MasterDataApi masterData;
    private final ManufacturingLocks locks;
    private final PlatformApi platform;

    DemandForecastService(
            DemandForecastRepository forecasts,
            MasterDataApi masterData,
            ManufacturingLocks locks,
            PlatformApi platform) {
        this.forecasts = forecasts;
        this.masterData = masterData;
        this.locks = locks;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public Page<DemandForecast> page(LocalDate from, LocalDate to, Pageable pageable) {
        PlanningChecks.range(from, to);
        return forecasts.findByMonthBetween(from, to, pageable);
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public DemandForecast get(UUID id) {
        return forecasts.findById(id).orElseThrow(() -> notFound(id));
    }

    /** @throws BusinessException {@code PLAN_INVALID} */
    @PreAuthorize("hasAuthority('manufacturing.plan:create')")
    @Transactional
    public DemandForecast create(UUID itemId, LocalDate month, BigDecimal quantity) {
        locks.lock(TOPIC);
        PlanningChecks.item(masterData, itemId);
        PlanningChecks.quantity(quantity);
        if (month.getDayOfMonth() != 1) {
            throw PlanningChecks.invalid("month", "Tháng ghi bằng ngày đầu tháng.");
        }
        if (forecasts.existsByItemIdAndMonth(itemId, month)) {
            throw PlanningChecks.invalid("month", "Mặt hàng đã có dự báo của tháng này, sửa dòng đã có.");
        }
        return saved(new DemandForecast(itemId, month, quantity));
    }

    /** @throws BusinessException {@code PLAN_INVALID}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('manufacturing.plan:update')")
    @Transactional
    public DemandForecast update(UUID id, long expectedVersion, BigDecimal quantity) {
        DemandForecast forecast = locked(id, expectedVersion);
        PlanningChecks.quantity(quantity);
        forecast.change(quantity);
        return saved(forecast);
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:update')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        forecasts.delete(locked(id, expectedVersion));
        forecasts.flush();
        platform.notifyChange(TOPIC, id);
    }

    private DemandForecast locked(UUID id, long expectedVersion) {
        DemandForecast forecast = forecasts.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(forecast, expectedVersion);
        return forecast;
    }

    private DemandForecast saved(DemandForecast forecast) {
        DemandForecast saved = forecasts.saveAndFlush(forecast);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy dự báo " + id);
    }
}
