package vn.mep.accounting.internal.costing;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.InventoryApi.ClosingStock;
import vn.mep.inventory.InventoryApi.Issued;
import vn.mep.inventory.InventoryApi.ProductionFlow;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.Shares;

/**
 * Bộ tính giá thành của một tháng (mục 7, thiết kế GĐ 3 mục 9.3 và 9.4), thuần Java: nhận số đã đọc, trả bảng giá thành từng lệnh, cách
 * chia 622 và 627, cách chia chênh lệch so với giá tạm. Cùng đầu vào luôn ra cùng kết quả, nên lúc trình và duyệt chỉ cần tính lại rồi
 * so. Lỗi của số liệu không ném mà gom vào {@link Result#problems}, để kế toán thấy hết một lần.
 */
final class Costing {

    /** Tài khoản cấp 1 của chi phí dở dang; phần vượt mức ghi ở đây là lấy ra khỏi dở dang đầu tháng. */
    static final String WIP_ACCOUNT = "154";

    // ---- đầu vào ----

    /** Ba phần của một khoản dở dang. */
    record Parts(BigDecimal material, BigDecimal labor, BigDecimal overhead) {

        static final Parts ZERO = new Parts(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

        BigDecimal total() {
            return material.add(labor).add(overhead);
        }
    }

    /**
     * Một lệnh trong tháng.
     *
     * @param wipAccount     số hiệu 154 đang mang dở dang của lệnh
     * @param opening        dở dang đầu tháng
     * @param received       số nhập kho trong tháng
     * @param receivedAmount giá tạm của số đó
     * @param scrap          phế liệu thu hồi trong tháng (VND)
     */
    record OrderInput(
            UUID orderId,
            String docNo,
            UUID workshopId,
            UUID itemId,
            boolean closed,
            String wipAccount,
            Parts opening,
            BigDecimal laborHours,
            BigDecimal machineHours,
            BigDecimal piecework,
            BigDecimal received,
            BigDecimal receivedAmount,
            BigDecimal scrap,
            WorkInProgress wip) {}

    /** Số dư 621, 622 hoặc 627 trên sổ cái; {@code orderId} trống là chi phí chung của đơn vị, phải chia. */
    record LedgerCost(
            String accountCode, UUID orgUnitId, @Nullable UUID orderId, BigDecimal amount) {}

    record BasisKey(UUID orgUnitId, CostElement element) {}

    /** Chi phí vượt mức bình thường kế toán nhập: của một lệnh hoặc của một đơn vị, đúng một trong hai. */
    record Exclusion(@Nullable UUID orderId, @Nullable UUID orgUnitId, String accountCode, BigDecimal amount) {}

    /** Dở dang theo kiểm kê: số lượng hoặc tiền nguyên vật liệu, đúng một trong hai. */
    record WipOverride(
            UUID orderId,
            @Nullable BigDecimal quantity,
            @Nullable BigDecimal materialAmount) {}

    /**
     * @param materialAccount số hiệu 621 nhận chênh lệch của bán thành phẩm đã dùng
     * @param unitsWithin     mỗi đơn vị có chi phí phải chia kèm chính nó và các đơn vị bên dưới
     */
    record Input(
            WipMethod method,
            String materialAccount,
            List<OrderInput> orders,
            List<LedgerCost> costs,
            Map<BasisKey, AllocationBasis> bases,
            Map<UUID, Set<UUID>> unitsWithin,
            List<Exclusion> exclusions,
            List<WipOverride> overrides,
            List<ProductionFlow> flows) {}

    // ---- kết quả ----

    /**
     * Bảng giá thành của một lệnh. Tiền là VND scale 0, số lượng scale 4, chuẩn hóa ở hàm dựng nên hai bảng cùng số thì {@code equals}.
     *
     * @param level        cấp tính: 0 là lệnh không dùng bán thành phẩm nào làm trong tháng
     * @param varianceIn   chênh lệch giá của bán thành phẩm đã dùng, cộng vào nguyên vật liệu
     * @param excluded     phần vượt mức đã loại ra
     * @param totalCost    tổng giá thành của hàng nhập trong tháng
     * @param unitCost     giá thành một đơn vị; trống khi tháng không nhập
     * @param provisional  giá tạm đã nhập kho
     * @param variance     {@code totalCost − provisional}
     */
    record Sheet(
            UUID orderId,
            UUID workshopId,
            UUID itemId,
            int level,
            boolean closed,
            BigDecimal openingMaterial,
            BigDecimal openingLabor,
            BigDecimal openingOverhead,
            BigDecimal materialCost,
            BigDecimal varianceIn,
            BigDecimal laborCost,
            BigDecimal overheadCost,
            BigDecimal excluded,
            BigDecimal scrap,
            BigDecimal closingMaterial,
            BigDecimal closingLabor,
            BigDecimal closingOverhead,
            BigDecimal received,
            BigDecimal wipQuantity,
            BigDecimal equivalentQuantity,
            BigDecimal totalCost,
            @Nullable BigDecimal unitCost,
            BigDecimal provisional,
            BigDecimal variance) {

        Sheet {
            openingMaterial = vnd(openingMaterial);
            openingLabor = vnd(openingLabor);
            openingOverhead = vnd(openingOverhead);
            materialCost = vnd(materialCost);
            varianceIn = vnd(varianceIn);
            laborCost = vnd(laborCost);
            overheadCost = vnd(overheadCost);
            excluded = vnd(excluded);
            scrap = vnd(scrap);
            closingMaterial = vnd(closingMaterial);
            closingLabor = vnd(closingLabor);
            closingOverhead = vnd(closingOverhead);
            received = inUnits(received);
            wipQuantity = inUnits(wipQuantity);
            equivalentQuantity = inUnits(equivalentQuantity);
            totalCost = vnd(totalCost);
            unitCost = unitCost == null ? null : Amounts.unitPrice(unitCost);
            provisional = vnd(provisional);
            variance = vnd(variance);
        }

        Parts closing() {
            return new Parts(closingMaterial, closingLabor, closingOverhead);
        }

        /** Bảng không có số nào: lệnh mở mà chưa phát sinh gì. */
        private boolean blank() {
            return openingMaterial.signum() == 0
                    && openingLabor.signum() == 0
                    && openingOverhead.signum() == 0
                    && materialCost.signum() == 0
                    && varianceIn.signum() == 0
                    && laborCost.signum() == 0
                    && overheadCost.signum() == 0
                    && scrap.signum() == 0
                    && received.signum() == 0
                    && provisional.signum() == 0;
        }
    }

    /** Một phần 622 hoặc 627 chung của đơn vị chia cho một lệnh. {@code weight} là số của tiêu thức. */
    record Allocation(
            String accountCode,
            UUID orgUnitId,
            UUID orderId,
            AllocationBasis basis,
            BigDecimal weight,
            BigDecimal amount) {

        Allocation {
            weight = inUnits(weight);
            amount = vnd(amount);
        }
    }

    /** Nơi nhận chênh lệch giá. */
    enum VarianceTarget {
        /** Hàng còn tồn cuối tháng ở một kho. */
        STOCK,
        /** Bán thành phẩm đã dùng cho lệnh khác. */
        ORDER,
        /** Hàng đã bán, xuất dùng chung hoặc hao hụt. */
        COGS
    }

    /**
     * Một phần chênh lệch của một mặt hàng.
     *
     * @param warehouseId kho giữ hàng, chỉ với {@code STOCK}
     * @param consignment kho hàng gửi bán (tài khoản 157)
     * @param orderId     lệnh đã dùng, chỉ với {@code ORDER}
     * @param quantity    số lượng làm trọng số
     */
    record Variance(
            UUID itemId,
            VarianceTarget target,
            @Nullable UUID warehouseId,
            boolean consignment,
            @Nullable UUID orderId,
            BigDecimal quantity,
            BigDecimal amount) {

        Variance {
            quantity = inUnits(quantity);
            amount = vnd(amount);
        }
    }

    /**
     * Một khoản chi phí rời tài khoản đang mang nó: sang 154 của lệnh {@code toOrderId}, hoặc sang giá vốn khi trống (phần vượt mức). Mọi
     * khoản cộng lại đưa 621, 622, 627 về 0. Không lưu trên chứng từ, chỉ dùng để dựng bút toán.
     *
     * @param accountCode tài khoản đang mang chi phí
     * @param orderId     lệnh ghi trên dòng sổ cái đó; trống với chi phí chung của đơn vị
     */
    record Settlement(
            String accountCode,
            UUID orgUnitId,
            @Nullable UUID orderId,
            @Nullable UUID toOrderId,
            BigDecimal amount) {}

    record Result(
            List<Sheet> sheets,
            List<Allocation> allocations,
            List<Variance> variances,
            List<Settlement> settlements,
            BigDecimal excluded,
            List<FieldViolation> problems) {

        /** Hai kết quả cùng số (không so lỗi). */
        boolean sameFiguresAs(List<Sheet> sheets, List<Allocation> allocations, List<Variance> variances) {
            return this.sheets.equals(sheets)
                    && this.allocations.equals(allocations)
                    && this.variances.equals(variances);
        }
    }

    static Result calculate(Input input) {
        return new Costing(input).run();
    }

    // ---- cài đặt ----

    /** Một khoản chi phí đang tính, số tiền giảm dần khi trừ phần vượt mức. */
    private static final class Cost {

        private final String accountCode;
        private final UUID orgUnitId;
        /** Lệnh ghi trên sổ cái; trống với phần được chia từ chi phí chung. */
        private final @Nullable UUID ledgerOrderId;

        private BigDecimal amount;

        private Cost(String accountCode, UUID orgUnitId, @Nullable UUID ledgerOrderId, BigDecimal amount) {
            this.accountCode = accountCode;
            this.orgUnitId = orgUnitId;
            this.ledgerOrderId = ledgerOrderId;
            this.amount = amount;
        }

        private CostElement element() {
            return CostElement.of(accountCode)
                    .orElseThrow(() -> new IllegalArgumentException(accountCode + " không phải tài khoản chi phí."));
        }
    }

    private final class Order {

        private final OrderInput input;
        /** Chi phí trên sổ cái và phần được chia, đã trừ phần vượt mức. */
        private final List<Cost> costs = new ArrayList<>();
        /** Tổng theo khoản mục trước khi trừ phần vượt mức, để hiện trên bảng. */
        private final Map<CostElement, BigDecimal> gross = new HashMap<>();

        private Parts opening;
        private BigDecimal excluded = BigDecimal.ZERO;
        private BigDecimal varianceIn = BigDecimal.ZERO;
        /** Phần vượt mức 621 chưa đủ chi phí trên sổ để trừ, chờ chênh lệch của bán thành phẩm cấp dưới; kèm chỉ số dòng nhập. */
        private BigDecimal awaitingVariance = BigDecimal.ZERO;

        private int awaitingIndex;

        private Order(OrderInput input) {
            this.input = input;
            this.opening = input.opening();
        }

        private void add(Cost cost) {
            costs.add(cost);
            gross.merge(cost.element(), cost.amount, BigDecimal::add);
        }

        private BigDecimal gross(CostElement element) {
            return gross.getOrDefault(element, BigDecimal.ZERO);
        }

        private BigDecimal net(CostElement element) {
            return costs.stream()
                    .filter(cost -> cost.element() == element)
                    .map(cost -> cost.amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    private final Input input;
    private final List<Order> orders;
    private final Map<UUID, Order> byId = new HashMap<>();
    private final List<FieldViolation> problems = new ArrayList<>();
    private final List<Settlement> settlements = new ArrayList<>();
    private BigDecimal excluded = BigDecimal.ZERO;

    private Costing(Input input) {
        this.input = input;
        this.orders = input.orders().stream()
                .sorted(Comparator.comparing(OrderInput::docNo))
                .map(Order::new)
                .toList();
        orders.forEach(order -> byId.put(order.input.orderId(), order));
    }

    private Result run() {
        List<Cost> shared = new ArrayList<>();
        for (LedgerCost cost : input.costs()) {
            Cost item = new Cost(cost.accountCode(), cost.orgUnitId(), cost.orderId(), cost.amount());
            if (cost.orderId() == null) {
                shared.add(item);
            } else {
                Objects.requireNonNull(byId.get(cost.orderId()), "lệnh của chi phí")
                        .add(item);
            }
        }
        shared.sort(Comparator.comparing((Cost cost) -> cost.accountCode).thenComparing(cost -> cost.orgUnitId));
        excludeFromUnits(shared);
        List<Allocation> allocations = allocate(shared);
        excludeFromOrders();
        Map<UUID, WipOverride> overrides = overrides();

        Map<UUID, Integer> levels = levels();
        Map<UUID, ProductionFlow> flows = new HashMap<>();
        input.flows().forEach(flow -> flows.put(flow.itemId(), flow));
        List<Sheet> sheets = new ArrayList<>();
        List<Variance> variances = new ArrayList<>();
        int highest = levels.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        for (int level = 0; level <= highest; level++) {
            Map<UUID, List<Sheet>> byItem = new LinkedHashMap<>();
            for (Order order : orders) {
                UUID item = order.input.itemId();
                if (levels.getOrDefault(item, 0) == level) {
                    Sheet sheet = sheet(order, level, overrides.get(order.input.orderId()));
                    if (!sheet.blank()) {
                        sheets.add(sheet);
                        byItem.computeIfAbsent(item, key -> new ArrayList<>()).add(sheet);
                    }
                }
            }
            byItem.forEach((item, made) -> variances.addAll(distribute(item, made, flows.get(item))));
        }
        for (Order order : orders) {
            for (Cost cost : order.costs) {
                settle(cost.accountCode, cost.orgUnitId, cost.ledgerOrderId, order.input.orderId(), cost.amount);
            }
        }
        return new Result(
                List.copyOf(sheets),
                allocations,
                List.copyOf(variances),
                List.copyOf(settlements),
                vnd(excluded),
                List.copyOf(problems));
    }

    /** Trừ phần vượt mức ghi cho đơn vị khỏi chi phí chung trước khi chia (Q-13). */
    private void excludeFromUnits(List<Cost> shared) {
        for (int i = 0; i < input.exclusions().size(); i++) {
            Exclusion exclusion = input.exclusions().get(i);
            if (exclusion.orgUnitId() != null) {
                take(
                        i,
                        exclusion.accountCode(),
                        exclusion.amount(),
                        shared.stream()
                                .filter(cost -> cost.orgUnitId.equals(exclusion.orgUnitId()))
                                .toList());
            }
        }
    }

    private void excludeFromOrders() {
        for (int i = 0; i < input.exclusions().size(); i++) {
            Exclusion exclusion = input.exclusions().get(i);
            if (exclusion.orderId() == null) {
                continue;
            }
            Order order = byId.get(exclusion.orderId());
            if (order == null) {
                problem("exclusions[" + i + "].productionOrderId", "Lệnh không có chi phí trong tháng.");
            } else if (exclusion.accountCode().startsWith(WIP_ACCOUNT)) {
                excludeFromOpening(i, exclusion, order);
            } else {
                BigDecimal available = available(order.costs, exclusion.accountCode());
                BigDecimal now = exclusion.amount();
                if (now.compareTo(available) > 0
                        && CostElement.of(exclusion.accountCode()).orElse(null) == CostElement.MATERIAL
                        && order.awaitingVariance.signum() == 0) {
                    order.awaitingVariance = now.subtract(available);
                    order.awaitingIndex = i;
                    now = available;
                }
                if (take(i, exclusion.accountCode(), now, order.costs)) {
                    order.excluded = order.excluded.add(now);
                }
            }
        }
    }

    /** Lấy phần vượt mức ra khỏi dở dang đầu tháng: nguyên vật liệu trước, rồi nhân công, rồi chi phí chung. */
    private void excludeFromOpening(int index, Exclusion exclusion, Order order) {
        Parts opening = order.opening;
        if (exclusion.amount().compareTo(opening.total()) > 0) {
            tooMuch(index, opening.total());
            return;
        }
        BigDecimal left = exclusion.amount();
        BigDecimal material = left.min(opening.material().max(BigDecimal.ZERO));
        left = left.subtract(material);
        BigDecimal labor = left.min(opening.labor().max(BigDecimal.ZERO));
        left = left.subtract(labor);
        order.opening = new Parts(
                opening.material().subtract(material),
                opening.labor().subtract(labor),
                opening.overhead().subtract(left));
        order.excluded = order.excluded.add(exclusion.amount());
        excluded = excluded.add(exclusion.amount());
        settle(order.input.wipAccount(), order.input.workshopId(), order.input.orderId(), null, exclusion.amount());
    }

    /** Trừ {@code amount} khỏi các khoản cùng số hiệu tài khoản, lần lượt từ khoản đầu. */
    private boolean take(int index, String accountCode, BigDecimal amount, List<Cost> from) {
        BigDecimal available = available(from, accountCode);
        if (amount.compareTo(available) > 0) {
            tooMuch(index, available);
            return false;
        }
        BigDecimal left = amount;
        for (Cost cost : from) {
            if (cost.accountCode.equals(accountCode)) {
                BigDecimal part = left.min(cost.amount.max(BigDecimal.ZERO));
                cost.amount = cost.amount.subtract(part);
                left = left.subtract(part);
                settle(cost.accountCode, cost.orgUnitId, cost.ledgerOrderId, null, part);
            }
        }
        excluded = excluded.add(amount);
        return true;
    }

    private static BigDecimal available(List<Cost> costs, String accountCode) {
        return costs.stream()
                .filter(cost -> cost.accountCode.equals(accountCode))
                .map(cost -> cost.amount.max(BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private void tooMuch(int index, BigDecimal available) {
        problem(
                "exclusions[" + index + "].amount",
                "Phần vượt mức lớn hơn chi phí đang có ở tài khoản này (" + available.toPlainString() + ").");
    }

    /** Chia 622, 627 chung của từng đơn vị cho các lệnh ở đơn vị đó và đơn vị bên dưới (TK-6). */
    private List<Allocation> allocate(List<Cost> shared) {
        List<Allocation> allocations = new ArrayList<>();
        // Tiêu thức nguyên vật liệu dùng 621 trên sổ, chưa có chênh lệch bán thành phẩm và chưa trừ phần vượt mức.
        Map<UUID, BigDecimal> materials = new HashMap<>();
        orders.forEach(order -> materials.put(order.input.orderId(), order.gross(CostElement.MATERIAL)));
        for (Cost cost : shared) {
            if (cost.amount.signum() == 0) {
                continue;
            }
            String where = "Tài khoản " + cost.accountCode + " của đơn vị " + cost.orgUnitId + " còn "
                    + cost.amount.toPlainString();
            CostElement element = cost.element();
            if (element == CostElement.MATERIAL) {
                problem("costs", where + " không ghi cho lệnh nào; chuyển sang đúng lệnh hoặc đưa vào phần vượt mức.");
                continue;
            }
            AllocationBasis basis =
                    input.bases().getOrDefault(new BasisKey(cost.orgUnitId, element), AllocationBasis.LABOR_HOURS);
            Set<UUID> units = input.unitsWithin().getOrDefault(cost.orgUnitId, Set.of(cost.orgUnitId));
            List<Order> sharing = new ArrayList<>();
            List<BigDecimal> weights = new ArrayList<>();
            for (Order order : orders) {
                BigDecimal weight = weight(order.input, basis, materials);
                if (weight.signum() > 0 && units.contains(order.input.workshopId())) {
                    sharing.add(order);
                    weights.add(weight);
                }
            }
            if (sharing.isEmpty()) {
                problem(
                        "costs",
                        where + " nhưng không lệnh nào có số theo tiêu thức " + basis
                                + "; đổi tiêu thức hoặc đưa vào phần vượt mức.");
                continue;
            }
            List<BigDecimal> shares = Shares.split(cost.amount, weights);
            for (int i = 0; i < sharing.size(); i++) {
                Order order = sharing.get(i);
                if (shares.get(i).signum() != 0) {
                    order.add(new Cost(cost.accountCode, cost.orgUnitId, null, shares.get(i)));
                    allocations.add(new Allocation(
                            cost.accountCode,
                            cost.orgUnitId,
                            order.input.orderId(),
                            basis,
                            weights.get(i),
                            shares.get(i)));
                }
            }
        }
        return List.copyOf(allocations);
    }

    private static BigDecimal weight(OrderInput order, AllocationBasis basis, Map<UUID, BigDecimal> materials) {
        return switch (basis) {
            case LABOR_HOURS -> order.laborHours();
            case MACHINE_HOURS -> order.machineHours();
            case PIECEWORK -> order.piecework();
            case MATERIAL_COST -> materials.getOrDefault(order.orderId(), BigDecimal.ZERO);
        };
    }

    /** Dở dang nhập tay theo lệnh; dòng không áp được thành lỗi. */
    private Map<UUID, WipOverride> overrides() {
        Map<UUID, WipOverride> overrides = new HashMap<>();
        for (int i = 0; i < input.overrides().size(); i++) {
            WipOverride override = input.overrides().get(i);
            String field = "wipOverrides[" + i + "].productionOrderId";
            Order order = byId.get(override.orderId());
            if (order == null) {
                problem(field, "Lệnh không có chi phí trong tháng.");
            } else if (order.input.closed()) {
                problem(field, "Lệnh " + order.input.docNo() + " đã đóng nên không còn dở dang.");
            } else if (order.input.received().signum() <= 0) {
                problem(
                        field,
                        "Lệnh " + order.input.docNo()
                                + " chưa nhập sản phẩm nào trong tháng nên mọi chi phí nằm lại dở dang.");
            } else {
                overrides.put(override.orderId(), override);
            }
        }
        return overrides;
    }

    /**
     * Cấp tính của từng mặt hàng: lệnh làm ra bán thành phẩm phải tính xong trước lệnh dùng nó. Suy từ số đã xuất thật trong tháng, không
     * từ BOM, vì định mức của lệnh sửa được khi lập.
     */
    private Map<UUID, Integer> levels() {
        Map<UUID, Set<UUID>> usedBy = new HashMap<>();
        for (ProductionFlow flow : input.flows()) {
            for (Issued issued : flow.issued()) {
                UUID orderId = issued.productionOrderId();
                if (orderId != null && issued.quantity().signum() > 0) {
                    Order user = Objects.requireNonNull(byId.get(orderId), "lệnh đã nhận bán thành phẩm");
                    usedBy.computeIfAbsent(user.input.itemId(), item -> new HashSet<>())
                            .add(flow.itemId());
                }
            }
        }
        Map<UUID, Integer> levels = new HashMap<>();
        List<UUID> open = new ArrayList<>(
                orders.stream().map(order -> order.input.itemId()).distinct().toList());
        Set<UUID> known = new HashSet<>(open);
        while (!open.isEmpty()) {
            List<UUID> ready = open.stream()
                    .filter(item -> usedBy.getOrDefault(item, Set.of()).stream()
                            .allMatch(part -> levels.containsKey(part) || !known.contains(part)))
                    .toList();
            if (ready.isEmpty()) {
                problem("costs", "Các lệnh trong tháng dùng bán thành phẩm của nhau thành vòng nên không tính được.");
                open.forEach(item -> levels.put(item, 0));
                return levels;
            }
            for (UUID item : ready) {
                int below = usedBy.getOrDefault(item, Set.of()).stream()
                        .mapToInt(part -> levels.getOrDefault(part, -1))
                        .max()
                        .orElse(-1);
                levels.put(item, below + 1);
            }
            open.removeAll(ready);
        }
        return levels;
    }

    private Sheet sheet(Order order, int level, @Nullable WipOverride override) {
        OrderInput in = order.input;
        BigDecimal fromVariance = takeFromVariance(order);
        BigDecimal material =
                order.opening.material().add(order.net(CostElement.MATERIAL)).add(fromVariance);
        BigDecimal labor = order.opening.labor().add(order.net(CostElement.LABOR));
        BigDecimal overhead = order.opening.overhead().add(order.net(CostElement.OVERHEAD));
        BigDecimal wipQuantity = in.wip().quantity();
        BigDecimal equivalent = in.wip().equivalent();
        Parts closing;
        BigDecimal total;
        if (in.received().signum() > 0) {
            closing = Parts.ZERO;
            if (!in.closed()) {
                BigDecimal enteredQuantity = override == null ? null : override.quantity();
                BigDecimal enteredAmount = override == null ? null : override.materialAmount();
                if (enteredQuantity != null) {
                    equivalent = wipQuantity.signum() == 0
                            ? enteredQuantity
                            : Amounts.divide(enteredQuantity.multiply(equivalent), wipQuantity, Amounts.QUANTITY_SCALE);
                    wipQuantity = enteredQuantity;
                }
                closing = new Parts(
                        enteredAmount != null ? enteredAmount : remaining(material, wipQuantity, in.received()),
                        input.method() == WipMethod.MATERIAL
                                ? BigDecimal.ZERO
                                : remaining(labor, equivalent, in.received()),
                        input.method() == WipMethod.MATERIAL
                                ? BigDecimal.ZERO
                                : remaining(overhead, equivalent, in.received()));
                if (enteredAmount != null && enteredAmount.compareTo(material) > 0) {
                    problem(
                            "wipOverrides",
                            "Dở dang nhập tay của lệnh " + in.docNo() + " lớn hơn nguyên vật liệu của lệnh ("
                                    + material.toPlainString() + ").");
                }
            }
            total = material.add(labor).add(overhead).subtract(in.scrap()).subtract(closing.total());
        } else {
            // Không nhập gì (hoặc chỉ đảo phiếu nhập): không có sản phẩm nào gánh, chi phí nằm lại dở dang.
            total = in.receivedAmount();
            closing = new Parts(material.subtract(in.scrap()).subtract(total), labor, overhead);
            if (in.closed()) {
                if (closing.total().signum() != 0) {
                    problem(
                            "exclusions",
                            "Lệnh " + in.docNo() + " đã đóng mà tháng này không nhập sản phẩm nào, còn chi phí "
                                    + closing.total().toPlainString() + " (" + describe(order)
                                    + "); "
                                    + (closing.total().signum() > 0
                                            ? "đưa hết vào phần vượt mức."
                                            : "ghi phiếu kế toán chuyển số âm đó sang giá vốn."));
                }
                closing = Parts.ZERO;
            }
        }
        if (total.signum() < 0
                || closing.material().signum() < 0
                || closing.labor().signum() < 0
                || closing.overhead().signum() < 0) {
            problem(
                    "costs",
                    "Lệnh " + in.docNo() + " có giá thành hoặc dở dang âm (giá thành " + total.toPlainString()
                            + ", dở dang " + closing.total().toPlainString() + "); kiểm lại chi phí của lệnh.");
        }
        return new Sheet(
                in.orderId(),
                in.workshopId(),
                in.itemId(),
                level,
                in.closed(),
                in.opening().material(),
                in.opening().labor(),
                in.opening().overhead(),
                order.gross(CostElement.MATERIAL),
                order.varianceIn,
                order.gross(CostElement.LABOR),
                order.gross(CostElement.OVERHEAD),
                order.excluded,
                in.scrap(),
                closing.material(),
                closing.labor(),
                closing.overhead(),
                in.received(),
                wipQuantity,
                equivalent,
                total,
                in.received().signum() > 0 ? Amounts.divide(total, in.received(), Amounts.UNIT_PRICE_SCALE) : null,
                in.receivedAmount(),
                total.subtract(in.receivedAmount()));
    }

    /** Chênh lệch bán thành phẩm còn vào giá thành của lệnh, sau khi trừ phần vượt mức 621 vượt quá chi phí trên sổ. */
    private BigDecimal takeFromVariance(Order order) {
        BigDecimal excess = order.awaitingVariance;
        if (excess.signum() == 0) {
            settleVariance(order, order.input.orderId(), order.varianceIn);
            return order.varianceIn;
        }
        if (excess.compareTo(order.varianceIn) > 0) {
            tooMuch(order.awaitingIndex, order.gross(CostElement.MATERIAL).add(order.varianceIn.max(BigDecimal.ZERO)));
            return order.varianceIn;
        }
        order.excluded = order.excluded.add(excess);
        excluded = excluded.add(excess);
        settleVariance(order, null, excess);
        BigDecimal kept = order.varianceIn.subtract(excess);
        settleVariance(order, order.input.orderId(), kept);
        return kept;
    }

    private void settleVariance(Order order, @Nullable UUID toOrderId, BigDecimal amount) {
        settle(input.materialAccount(), order.input.workshopId(), order.input.orderId(), toOrderId, amount);
    }

    private void settle(
            String accountCode, UUID orgUnitId, @Nullable UUID orderId, @Nullable UUID toOrderId, BigDecimal amount) {
        if (amount.signum() != 0) {
            settlements.add(new Settlement(accountCode, orgUnitId, orderId, toOrderId, amount));
        }
    }

    /** Phần chi phí nằm lại dở dang: {@code cost × open / (received + open)}. */
    private static BigDecimal remaining(BigDecimal cost, BigDecimal open, BigDecimal received) {
        return Amounts.divide(cost.multiply(open), received.add(open), Amounts.VND_SCALE);
    }

    /** Chi phí của lệnh theo số hiệu tài khoản, để kế toán biết nhập phần vượt mức ở đâu. */
    private static String describe(Order order) {
        Map<String, BigDecimal> byAccount = new LinkedHashMap<>();
        if (order.opening.total().signum() != 0) {
            byAccount.put(order.input.wipAccount(), order.opening.total());
        }
        order.costs.forEach(cost -> byAccount.merge(cost.accountCode, cost.amount, BigDecimal::add));
        if (order.varianceIn.signum() != 0) {
            byAccount.merge(CostElement.MATERIAL.account(), order.varianceIn, BigDecimal::add);
        }
        List<String> parts = new ArrayList<>();
        byAccount.forEach((account, amount) -> {
            if (amount.signum() != 0) {
                parts.add(account + ": " + amount.toPlainString());
            }
        });
        return String.join(", ", parts);
    }

    /**
     * Chia chênh lệch của một mặt hàng (mục 9.4): hàng làm trong tháng coi như còn tồn trước, phần vượt quá tồn cuối tháng chia theo nơi
     * đã xuất. Phần vào lệnh khác cộng ngay vào nguyên vật liệu của lệnh đó.
     */
    private List<Variance> distribute(UUID item, List<Sheet> made, @Nullable ProductionFlow flow) {
        BigDecimal variance = made.stream().map(Sheet::variance).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (variance.signum() == 0) {
            return List.of();
        }
        BigDecimal received = made.stream()
                .map(sheet -> sheet.received().max(BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<ClosingStock> closing = flow == null ? List.of() : flow.closing();
        BigDecimal onHand = closing.stream().map(ClosingStock::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal toStock = Amounts.divide(variance.multiply(onHand.min(received)), received, Amounts.VND_SCALE);
        List<Variance> result = new ArrayList<>();
        if (toStock.signum() != 0) {
            List<BigDecimal> shares = Shares.split(
                    toStock, closing.stream().map(ClosingStock::quantity).toList());
            for (int i = 0; i < closing.size(); i++) {
                ClosingStock stock = closing.get(i);
                result.add(new Variance(
                        item,
                        VarianceTarget.STOCK,
                        stock.warehouseId(),
                        stock.consignment(),
                        null,
                        stock.quantity(),
                        shares.get(i)));
            }
        }
        BigDecimal gone = variance.subtract(toStock);
        if (gone.signum() != 0) {
            List<Issued> issued = flow == null
                    ? List.of()
                    : flow.issued().stream()
                            .filter(to -> to.quantity().signum() > 0)
                            .toList();
            if (issued.isEmpty()) {
                // Tồn thiếu mà không thấy nơi đi (mọi lần xuất đã được trả lại): coi như giá vốn.
                issued = List.of(new Issued(null, received));
            }
            List<BigDecimal> shares =
                    Shares.split(gone, issued.stream().map(Issued::quantity).toList());
            for (int i = 0; i < issued.size(); i++) {
                Issued to = issued.get(i);
                UUID orderId = to.productionOrderId();
                if (orderId != null) {
                    Order user = Objects.requireNonNull(byId.get(orderId), "lệnh đã nhận bán thành phẩm");
                    user.varianceIn = user.varianceIn.add(shares.get(i));
                }
                result.add(new Variance(
                        item,
                        orderId == null ? VarianceTarget.COGS : VarianceTarget.ORDER,
                        null,
                        false,
                        orderId,
                        to.quantity(),
                        shares.get(i)));
            }
        }
        return result.stream().filter(part -> part.amount().signum() != 0).toList();
    }

    private void problem(String field, String message) {
        problems.add(new FieldViolation(field, message));
    }

    /** Số VND đã nguyên về scale 0; số lẻ là lỗi lập trình ({@code ArithmeticException}). */
    private static BigDecimal vnd(BigDecimal value) {
        return value.setScale(Amounts.VND_SCALE);
    }

    private static BigDecimal inUnits(BigDecimal value) {
        return value.setScale(Amounts.QUANTITY_SCALE);
    }
}
