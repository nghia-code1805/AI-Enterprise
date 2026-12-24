package vn.mep.accounting.internal.costing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.posting.PostingAccounts;
import vn.mep.inventory.InventoryApi;
import vn.mep.inventory.InventoryApi.ProductionFlow;
import vn.mep.manufacturing.ManufacturingApi;
import vn.mep.manufacturing.ProductionActivity;
import vn.mep.manufacturing.ProductionOrderInfo;
import vn.mep.masterdata.MasterDataApi;

/** Gom số liệu của một tháng từ sổ cái, sản xuất và kho cho {@link Costing}. Chỉ đọc; chạy trong transaction của người gọi. */
@Component
class CostingInputs {

    private final CostingLedgerReader ledger;
    private final CostAllocationBasisRepository bases;
    private final ManufacturingApi manufacturing;
    private final InventoryApi inventory;
    private final MasterDataApi masterData;
    private final PostingAccounts accounts;

    CostingInputs(
            CostingLedgerReader ledger,
            CostAllocationBasisRepository bases,
            ManufacturingApi manufacturing,
            InventoryApi inventory,
            MasterDataApi masterData,
            PostingAccounts accounts) {
        this.ledger = ledger;
        this.bases = bases;
        this.manufacturing = manufacturing;
        this.inventory = inventory;
        this.masterData = masterData;
        this.accounts = accounts;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    Costing.Input read(
            YearMonth month,
            WipMethod method,
            List<CostingExclusion.Entry> exclusions,
            List<CostingWipOverride.Entry> overrides) {
        LocalDate end = month.atEndOfMonth();
        List<Costing.LedgerCost> costs = ledger.costs(end);
        Map<UUID, CostingLedgerReader.OrderWip> wip = ledger.workInProgress(end);
        // Lệnh đang làm đầu kỳ chưa có bảng giá thành nào: ba phần lấy từ chứng từ số dư đầu kỳ.
        Map<UUID, Costing.Parts> last = new HashMap<>(ledger.openingBalance());
        last.putAll(ledger.lastClosing(month.atDay(1)));

        List<ProductionActivity> activity = manufacturing.activity(month);
        Set<UUID> madeItems = new HashSet<>();
        Set<UUID> active = new HashSet<>();
        for (ProductionActivity order : activity) {
            active.add(order.order().id());
            if (order.receivedInMonth().signum() > 0) {
                madeItems.add(order.order().itemId());
            }
        }
        List<ProductionFlow> flows = inventory.productionFlows(month, madeItems);
        String wipAccount = accounts.workInProgress(end);

        List<Costing.OrderInput> orders = new ArrayList<>();
        for (ProductionActivity order : activity) {
            orders.add(input(order, wip, wipAccount, last));
        }
        // Lệnh đóng từ trước mà sổ cái còn chi phí (phiếu kế toán ghi thêm): vẫn phải có bảng để xử lý hết số đó.
        for (ProductionOrderInfo order : manufacturing.orders(missing(active, costs, wip, flows))) {
            LocalDate closedOn = order.closedOn();
            orders.add(input(
                    new ProductionActivity(
                            order,
                            closedOn != null && !closedOn.isAfter(end),
                            BigDecimal.ZERO,
                            BigDecimal.ZERO,
                            BigDecimal.ZERO,
                            List.of(),
                            BigDecimal.ZERO,
                            BigDecimal.ZERO,
                            BigDecimal.ZERO,
                            BigDecimal.ZERO,
                            BigDecimal.ZERO),
                    wip,
                    wipAccount,
                    last));
        }
        return new Costing.Input(
                method,
                accounts.material(end),
                orders,
                costs,
                allocationBases(),
                masterData.orgUnitsWithin(sharingUnits(costs)),
                exclusions.stream().map(CostingExclusion.Entry::toInput).toList(),
                overrides.stream().map(CostingWipOverride.Entry::toInput).toList(),
                flows);
    }

    private static Set<UUID> missing(
            Set<UUID> active,
            List<Costing.LedgerCost> costs,
            Map<UUID, CostingLedgerReader.OrderWip> wip,
            List<ProductionFlow> flows) {
        Set<UUID> ids = new TreeSet<>(wip.keySet());
        costs.stream().map(Costing.LedgerCost::orderId).filter(Objects::nonNull).forEach(ids::add);
        flows.stream()
                .flatMap(flow -> flow.issued().stream())
                .map(InventoryApi.Issued::productionOrderId)
                .filter(Objects::nonNull)
                .forEach(ids::add);
        ids.removeAll(active);
        return ids;
    }

    private static Costing.OrderInput input(
            ProductionActivity order,
            Map<UUID, CostingLedgerReader.OrderWip> wip,
            String wipAccount,
            Map<UUID, Costing.Parts> lastClosing) {
        UUID id = order.order().id();
        CostingLedgerReader.OrderWip balance =
                wip.getOrDefault(id, new CostingLedgerReader.OrderWip(wipAccount, BigDecimal.ZERO));
        // Phiếu nhập sản phẩm và phế liệu trong tháng đã ghi Có 154: cộng lại để ra dở dang đầu tháng, kể cả bút toán
        // đầu kỳ và phiếu
        // kế toán ghi thẳng vào 154 của lệnh trong tháng.
        BigDecimal opening = balance.amount().add(order.receivedAmountInMonth()).add(order.scrapAmountInMonth());
        return new Costing.OrderInput(
                id,
                order.order().docNo(),
                order.order().orgUnitId(),
                order.order().itemId(),
                order.closed(),
                balance.accountCode(),
                split(opening, lastClosing.getOrDefault(id, Costing.Parts.ZERO)),
                order.laborHours(),
                order.machineHours(),
                order.pieceworkAmount(),
                order.receivedInMonth(),
                order.receivedAmountInMonth(),
                order.scrapAmountInMonth(),
                WorkInProgress.of(order));
    }

    /** Ba phần của dở dang đầu theo bảng giá thành trước; phần sổ cái có thêm là nguyên vật liệu. */
    private static Costing.Parts split(BigDecimal opening, Costing.Parts last) {
        BigDecimal material = opening.subtract(last.labor()).subtract(last.overhead());
        return material.signum() < 0
                ? new Costing.Parts(opening, BigDecimal.ZERO, BigDecimal.ZERO)
                : new Costing.Parts(material, last.labor(), last.overhead());
    }

    private Map<Costing.BasisKey, AllocationBasis> allocationBases() {
        Map<Costing.BasisKey, AllocationBasis> result = new HashMap<>();
        bases.findAll()
                .forEach(basis ->
                        result.put(new Costing.BasisKey(basis.getOrgUnitId(), basis.getElement()), basis.getBasis()));
        return result;
    }

    private static Set<UUID> sharingUnits(List<Costing.LedgerCost> costs) {
        Set<UUID> units = new TreeSet<>();
        for (Costing.LedgerCost cost : costs) {
            if (cost.orderId() == null) {
                units.add(cost.orgUnitId());
            }
        }
        return units;
    }
}
