package vn.mep.manufacturing.internal.mrp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.manufacturing.internal.bom.BomLine;
import vn.mep.manufacturing.internal.planning.ProcurementType;
import vn.mep.platform.kernel.Amounts;

/**
 * Bộ tính MRP (thiết kế GĐ 3 mục 7, ADR 0053), thuần Java, không đọc database. Đi từ cấp BOM cao xuống thấp nên khi tới một mặt hàng thì mọi
 * nhu cầu của nó đã có. Với từng mặt hàng, đi theo ngày: tồn cộng hàng về trừ nhu cầu; dưới tồn an toàn thì đề xuất phần thiếu, làm tròn lên
 * theo bội số lô. Đề xuất tự làm nổ thành nhu cầu vật tư ở ngày bắt đầu của nó.
 * <ul>
 *   <li>Nhu cầu từ lệnh và hàng về trước {@code from} tính vào {@code from}; mọi thứ sau {@code to} bỏ qua.</li>
 *   <li>Dòng kế hoạch trước {@code from} bỏ qua: không ai xóa dòng cũ sau khi đã làm xong.</li>
 *   <li>Ngày bắt đầu đã qua thì vẫn đề xuất, đánh dấu trễ, và vật tư cần ngay ở {@code from}.</li>
 * </ul>
 * Không tính năng lực máy, không gộp nhu cầu nhiều ngày ngoài bội số lô, không trừ phế liệu thu hồi.
 */
final class MrpCalculator {

    /** Số lượng từ mức này trở lên không lưu được ({@code numeric(19,4)}). */
    private static final BigDecimal LIMIT = BigDecimal.TEN.pow(15);

    private static final Planning NO_PLANNING = new Planning(null, 0, BigDecimal.ZERO, null);

    /** Nguồn của một nhu cầu độc lập với các đề xuất. */
    enum DemandSource {
        PLAN,
        ORDER
    }

    record Demand(UUID itemId, LocalDate date, BigDecimal quantity, DemandSource source) {}

    /** @param date ngày về; trống là về ngay */
    record Supply(UUID itemId, @Nullable LocalDate date, BigDecimal quantity) {}

    /** @param procurement trống khi mặt hàng không có dòng thông số: có BOM hiệu lực thì tự làm, không thì mua */
    record Planning(
            @Nullable ProcurementType procurement,
            int leadTimeDays,
            BigDecimal safetyStock,
            @Nullable BigDecimal lotMultiple) {}

    record Material(UUID itemId, BigDecimal baseQuantity, BigDecimal scrapPercent) {}

    /** Một phiên bản BOM đang dùng. */
    record BomVersion(LocalDate effectiveFrom, BigDecimal outputQuantity, List<Material> materials) {}

    record Input(
            LocalDate from,
            LocalDate to,
            Map<UUID, BigDecimal> stock,
            List<Demand> demands,
            List<Supply> supplies,
            Map<UUID, Planning> plannings,
            Map<UUID, List<BomVersion>> boms) {}

    /** Ba số cuối là nhu cầu của ngày cần theo nguồn; phần còn lại của đề xuất là bù tồn an toàn, thiếu dồn và làm tròn lô. */
    record Suggested(
            ProcurementType kind,
            UUID itemId,
            BigDecimal quantity,
            LocalDate startDate,
            LocalDate needDate,
            boolean late,
            BigDecimal planDemand,
            BigDecimal orderDemand,
            BigDecimal dependentDemand) {}

    record Issue(UUID itemId, String message) {}

    record Result(List<Suggested> suggestions, List<Issue> issues) {}

    private static final class Day {
        private BigDecimal plan = BigDecimal.ZERO;
        private BigDecimal order = BigDecimal.ZERO;
        private BigDecimal dependent = BigDecimal.ZERO;
        private BigDecimal supply = BigDecimal.ZERO;

        private BigDecimal demand() {
            return plan.add(order).add(dependent);
        }
    }

    private final Input input;
    private final Map<UUID, TreeMap<LocalDate, Day>> days = new HashMap<>();
    private final List<Suggested> suggestions = new ArrayList<>();
    private final List<Issue> issues = new ArrayList<>();

    private MrpCalculator(Input input) {
        this.input = input;
    }

    static Result calculate(Input input) {
        return new MrpCalculator(input).run();
    }

    private Result run() {
        for (Demand demand : input.demands()) {
            boolean plan = demand.source() == DemandSource.PLAN;
            if (demand.date().isAfter(input.to()) || (plan && demand.date().isBefore(input.from()))) {
                continue;
            }
            Day day = day(demand.itemId(), demand.date());
            if (plan) {
                day.plan = day.plan.add(demand.quantity());
            } else {
                day.order = day.order.add(demand.quantity());
            }
        }
        for (Supply supply : input.supplies()) {
            LocalDate date = supply.date() == null ? input.from() : supply.date();
            if (!date.isAfter(input.to())) {
                Day day = day(supply.itemId(), date);
                day.supply = day.supply.add(supply.quantity());
            }
        }
        input.plannings().forEach((itemId, planning) -> {
            if (planning.safetyStock().signum() > 0) {
                day(itemId, input.from());
            }
        });
        for (UUID itemId : fromTopLevelDown()) {
            plan(itemId);
        }
        suggestions.sort(Comparator.comparing(Suggested::kind)
                .thenComparing(Suggested::startDate)
                .thenComparing(Suggested::itemId)
                .thenComparing(Suggested::needDate));
        return new Result(List.copyOf(suggestions), List.copyOf(issues));
    }

    private Day day(UUID itemId, LocalDate date) {
        return days.computeIfAbsent(itemId, key -> new TreeMap<>())
                .computeIfAbsent(date.isBefore(input.from()) ? input.from() : date, key -> new Day());
    }

    /**
     * Mọi mặt hàng, cha trước con, theo mọi phiên bản BOM đang dùng. Kích hoạt BOM đã chặn vòng, nên mặt hàng nào không xếp được thì dữ liệu
     * đã hỏng: báo vấn đề và bỏ qua, không làm hỏng cả lần chạy.
     */
    private List<UUID> fromTopLevelDown() {
        Map<UUID, Set<UUID>> children = new HashMap<>();
        Map<UUID, Integer> parents = new HashMap<>();
        days.keySet().forEach(itemId -> parents.put(itemId, 0));
        input.boms().forEach((itemId, versions) -> {
            parents.putIfAbsent(itemId, 0);
            Set<UUID> materials = new HashSet<>();
            versions.forEach(version -> version.materials().forEach(material -> materials.add(material.itemId())));
            materials.forEach(material -> parents.merge(material, 1, Integer::sum));
            children.put(itemId, materials);
        });
        Deque<UUID> ready = new ArrayDeque<>();
        parents.forEach((itemId, count) -> {
            if (count == 0) {
                ready.add(itemId);
            }
        });
        List<UUID> ordered = new ArrayList<>();
        while (!ready.isEmpty()) {
            UUID itemId = ready.remove();
            ordered.add(itemId);
            for (UUID child : children.getOrDefault(itemId, Set.of())) {
                if (parents.merge(child, -1, Integer::sum) == 0) {
                    ready.add(child);
                }
            }
        }
        parents.forEach((itemId, count) -> {
            if (count > 0) {
                issues.add(new Issue(itemId, "BOM của mặt hàng nằm trong một vòng, không tính được nhu cầu."));
            }
        });
        return ordered;
    }

    private void plan(UUID itemId) {
        TreeMap<LocalDate, Day> timeline = days.get(itemId);
        if (timeline == null) {
            return;
        }
        Planning planning = input.plannings().getOrDefault(itemId, NO_PLANNING);
        BigDecimal balance = input.stock().getOrDefault(itemId, BigDecimal.ZERO);
        boolean bomMissing = false;
        for (Map.Entry<LocalDate, Day> entry : timeline.entrySet()) {
            Day day = entry.getValue();
            balance = balance.add(day.supply).subtract(day.demand());
            BigDecimal shortage = planning.safetyStock().subtract(balance);
            if (shortage.signum() <= 0) {
                continue;
            }
            BigDecimal quantity = lots(shortage, planning.lotMultiple());
            if (quantity.max(day.demand()).compareTo(LIMIT) >= 0) {
                issues.add(new Issue(itemId, "Số lượng cần vượt mức hệ thống lưu được: kiểm lại kế hoạch và BOM."));
                return;
            }
            balance = balance.add(quantity);
            LocalDate needDate = entry.getKey();
            LocalDate startDate = needDate.minusDays(planning.leadTimeDays());
            boolean late = startDate.isBefore(input.from());
            LocalDate workDate = late ? input.from() : startDate;
            BomVersion bom = effective(itemId, workDate);
            ProcurementType kind = planning.procurement();
            if (kind == null) {
                kind = bom == null ? ProcurementType.BUY : ProcurementType.MAKE;
            }
            suggestions.add(new Suggested(
                    kind, itemId, quantity, startDate, needDate, late, day.plan, day.order, day.dependent));
            if (kind != ProcurementType.MAKE) {
                continue;
            }
            if (bom != null) {
                explode(bom, quantity, workDate);
            } else if (!bomMissing) {
                bomMissing = true;
                issues.add(new Issue(
                        itemId,
                        "Mặt hàng tự làm chưa có BOM hiệu lực ở ngày " + workDate + ": chưa tính được vật tư của nó."));
            }
        }
    }

    private void explode(BomVersion bom, BigDecimal quantity, LocalDate workDate) {
        for (Material material : bom.materials()) {
            Day day = day(material.itemId(), workDate);
            day.dependent = day.dependent.add(
                    BomLine.required(quantity, bom.outputQuantity(), material.baseQuantity(), material.scrapPercent()));
        }
    }

    private @Nullable BomVersion effective(UUID itemId, LocalDate onDate) {
        return input.boms().getOrDefault(itemId, List.of()).stream()
                .filter(version -> !version.effectiveFrom().isAfter(onDate))
                .max(Comparator.comparing(BomVersion::effectiveFrom))
                .orElse(null);
    }

    private static BigDecimal lots(BigDecimal shortage, @Nullable BigDecimal multiple) {
        BigDecimal quantity = Amounts.quantity(shortage);
        if (multiple == null) {
            return quantity;
        }
        BigDecimal rest = quantity.remainder(multiple);
        return rest.signum() == 0 ? quantity : quantity.subtract(rest).add(multiple);
    }
}
