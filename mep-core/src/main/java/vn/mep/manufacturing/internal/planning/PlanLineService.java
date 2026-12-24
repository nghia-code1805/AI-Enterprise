package vn.mep.manufacturing.internal.planning;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.sales.SalesApi;

/** Kế hoạch sản xuất tổng (H-2, ADR 0053): dòng kế hoạch do người lập kế hoạch giữ, và số gợi ý theo tháng từ dự báo và đơn bán. */
@Service
public class PlanLineService {

    static final String TOPIC = "mfg.plan_line";

    private static final int MAX_MONTHS = 24;

    private final PlanLineRepository lines;
    private final DemandForecastRepository forecasts;
    private final MasterDataApi masterData;
    private final SalesApi sales;
    private final PlatformApi platform;
    private final Clock clock;

    PlanLineService(
            PlanLineRepository lines,
            DemandForecastRepository forecasts,
            MasterDataApi masterData,
            SalesApi sales,
            PlatformApi platform,
            Clock clock) {
        this.lines = lines;
        this.forecasts = forecasts;
        this.masterData = masterData;
        this.sales = sales;
        this.platform = platform;
        this.clock = clock;
    }

    /**
     * Gợi ý của một mặt hàng trong một tháng.
     *
     * @param month      ngày đầu tháng
     * @param forecast   số dự báo
     * @param openOrders phần chưa giao của đơn bán có ngày giao trong tháng; tháng hiện tại gồm cả đơn không nêu ngày giao và đơn quá hạn
     * @param suggested  số lớn hơn trong hai số trên
     * @param planned    số đã có trên kế hoạch của tháng
     */
    public record Suggestion(
            UUID itemId,
            LocalDate month,
            BigDecimal forecast,
            BigDecimal openOrders,
            BigDecimal suggested,
            BigDecimal planned) {}

    private record Key(YearMonth month, UUID itemId) {}

    private static final class Sums {
        private BigDecimal forecast = BigDecimal.ZERO;
        private BigDecimal openOrders = BigDecimal.ZERO;
        private BigDecimal planned = BigDecimal.ZERO;
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public Page<PlanLine> page(LocalDate from, LocalDate to, Pageable pageable) {
        PlanningChecks.range(from, to);
        return lines.findByDueDateBetween(from, to, pageable);
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public PlanLine get(UUID id) {
        return lines.findById(id).orElseThrow(() -> notFound(id));
    }

    /** @throws BusinessException {@code PLAN_INVALID} */
    @PreAuthorize("hasAuthority('manufacturing.plan:create')")
    @Transactional
    public PlanLine create(UUID itemId, PlanLine.Content content) {
        PlanningChecks.item(masterData, itemId);
        PlanningChecks.quantity(content.quantity());
        return saved(new PlanLine(itemId, content));
    }

    /** @throws BusinessException {@code PLAN_INVALID}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('manufacturing.plan:update')")
    @Transactional
    public PlanLine update(UUID id, long expectedVersion, PlanLine.Content content) {
        PlanLine line = locked(id, expectedVersion);
        PlanningChecks.quantity(content.quantity());
        line.change(content);
        return saved(line);
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:update')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        lines.delete(locked(id, expectedVersion));
        lines.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Gợi ý kế hoạch cho các tháng từ tháng của {@code from} tới tháng của {@code to} (tối đa 24 tháng), xếp theo tháng rồi mặt hàng; cặp
     * không có dự báo, đơn bán lẫn kế hoạch thì không có mặt.
     *
     * @throws BusinessException {@code INVALID_PARAMETER}, {@code PLAN_INVALID}
     */
    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public List<Suggestion> suggestions(LocalDate from, LocalDate to) {
        PlanningChecks.range(from, to);
        YearMonth first = YearMonth.from(from);
        YearMonth last = YearMonth.from(to);
        if (first.plusMonths(MAX_MONTHS - 1).isBefore(last)) {
            throw PlanningChecks.invalid("to", "Xem tối đa " + MAX_MONTHS + " tháng một lần.");
        }
        YearMonth current = YearMonth.from(LocalDate.now(clock));
        Map<Key, Sums> sums = new HashMap<>();
        for (DemandForecast forecast : forecasts.findByMonthBetween(first.atDay(1), last.atDay(1))) {
            Sums sum = sumsOf(sums, YearMonth.from(forecast.getMonth()), forecast.getItemId());
            sum.forecast = sum.forecast.add(forecast.getQuantity());
        }
        for (SalesApi.OpenDemand demand : sales.openDemand()) {
            LocalDate deliveryDate = demand.deliveryDate();
            YearMonth month =
                    deliveryDate == null || YearMonth.from(deliveryDate).isBefore(current)
                            ? current
                            : YearMonth.from(deliveryDate);
            if (!month.isBefore(first) && !month.isAfter(last)) {
                Sums sum = sumsOf(sums, month, demand.itemId());
                sum.openOrders = sum.openOrders.add(demand.quantity());
            }
        }
        for (PlanLine line : lines.findByDueDateBetween(first.atDay(1), last.atEndOfMonth())) {
            Sums sum = sumsOf(sums, YearMonth.from(line.getDueDate()), line.getItemId());
            sum.planned = sum.planned.add(line.getQuantity());
        }
        List<Suggestion> suggestions = new ArrayList<>();
        sums.forEach((key, sum) -> suggestions.add(new Suggestion(
                key.itemId(),
                key.month().atDay(1),
                sum.forecast,
                sum.openOrders,
                sum.forecast.max(sum.openOrders),
                sum.planned)));
        suggestions.sort(Comparator.comparing(Suggestion::month).thenComparing(Suggestion::itemId));
        return suggestions;
    }

    private static Sums sumsOf(Map<Key, Sums> sums, YearMonth month, UUID itemId) {
        return sums.computeIfAbsent(new Key(month, itemId), key -> new Sums());
    }

    private PlanLine locked(UUID id, long expectedVersion) {
        PlanLine line = lines.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(line, expectedVersion);
        return line;
    }

    private PlanLine saved(PlanLine line) {
        PlanLine saved = lines.saveAndFlush(line);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy dòng kế hoạch " + id);
    }
}
