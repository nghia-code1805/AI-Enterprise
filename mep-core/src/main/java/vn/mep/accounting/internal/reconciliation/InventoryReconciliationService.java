package vn.mep.accounting.internal.reconciliation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.posting.InventoryPostings;
import vn.mep.accounting.internal.reconciliation.InventoryReconciliation.InventoryReconciliationAccount;
import vn.mep.accounting.internal.reconciliation.InventoryReconciliation.InventoryReconciliationOrder;
import vn.mep.accounting.internal.reconciliation.InventoryReconciliation.InventoryReconciliationUnit;
import vn.mep.inventory.InventoryApi;
import vn.mep.manufacturing.ManufacturingApi;
import vn.mep.manufacturing.ProductionOrderInfo;
import vn.mep.platform.kernel.Amounts;

/**
 * Đối chiếu tồn kho với sổ cái (thiết kế GĐ 2 mục 8, D-18). So theo tài khoản cấp 1, nên quy tắc hạch toán dùng tài khoản chi tiết
 * (1521, 1561…) vẫn khớp. 154 chứa cả bán thành phẩm trong kho lẫn chi phí dở dang của lệnh sản xuất: dòng dở dang mang
 * lệnh nên bị loại khỏi phép so (thiết kế GĐ 3, TK-14).
 */
@Service
public class InventoryReconciliationService {

    private final InventoryApi inventory;
    private final InventoryPostings postings;
    private final ManufacturingApi manufacturing;
    private final JdbcClient jdbc;

    InventoryReconciliationService(
            InventoryApi inventory, InventoryPostings postings, ManufacturingApi manufacturing, JdbcClient jdbc) {
        this.inventory = inventory;
        this.postings = postings;
        this.manufacturing = manufacturing;
        this.jdbc = jdbc;
    }

    private record Pair(BigDecimal stock, BigDecimal ledger) {

        static final Pair ZERO = new Pair(BigDecimal.ZERO, BigDecimal.ZERO);

        Pair plus(Pair other) {
            return new Pair(stock.add(other.stock), ledger.add(other.ledger));
        }

        BigDecimal difference() {
            return stock.subtract(ledger);
        }
    }

    /** Đối chiếu ở cuối ngày {@code date}. Không {@code readOnly}: đọc kho kèm khóa chia sẻ. */
    @PreAuthorize("hasAuthority('accounting.inventory-reconciliation:read')")
    @Transactional
    public InventoryReconciliation at(LocalDate date) {
        Map<String, Map<UUID, Pair>> byAccount = new TreeMap<>();
        InventoryPostings.accounts().forEach(account -> byAccount.put(account, new TreeMap<>()));
        for (InventoryApi.StockValue value : inventory.valuation(date)) {
            String account = value.consignment()
                    ? InventoryPostings.CONSIGNMENT_ACCOUNT
                    : InventoryPostings.accountOf(value.accountingGroup());
            add(byAccount, account, value.orgUnitId(), new Pair(value.value(), BigDecimal.ZERO));
        }
        jdbc.sql("""
                        select l.system_code, coalesce(l.org_unit_id, e.org_unit_id) as unit,
                            sum(l.debit) - sum(l.credit) as balance
                        from acc.journal_line l
                        join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id
                        where e.entry_date <= :date and l.system_code = any(:accounts)
                            and l.production_order_id is null
                        group by l.system_code, coalesce(l.org_unit_id, e.org_unit_id)
                        """)
                .param("date", date)
                .param("accounts", InventoryPostings.accounts().toArray(String[]::new))
                .query(rs -> {
                    add(
                            byAccount,
                            rs.getString("system_code"),
                            rs.getObject("unit", UUID.class),
                            new Pair(BigDecimal.ZERO, rs.getBigDecimal("balance")));
                });

        List<InventoryReconciliationAccount> accounts = new ArrayList<>();
        byAccount.forEach((account, units) -> accounts.add(account(account, units)));
        InventoryPostings.Unposted unposted = postings.unposted(date);
        return new InventoryReconciliation(
                date,
                accounts.stream().allMatch(account -> account.difference().signum() == 0),
                unposted.waiting(),
                unposted.errors(),
                unposted.ignored(),
                accounts,
                workInProgress(date));
    }

    private List<InventoryReconciliationOrder> workInProgress(LocalDate date) {
        Map<UUID, BigDecimal> balances = new TreeMap<>();
        jdbc.sql("""
                        select l.production_order_id, sum(l.debit) - sum(l.credit) as balance
                        from acc.journal_line l
                        join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id
                        where e.entry_date <= :date and l.system_code = '154' and l.production_order_id is not null
                        group by l.production_order_id
                        having sum(l.debit) <> sum(l.credit)
                        """).param("date", date).query(rs -> {
            balances.put(rs.getObject("production_order_id", UUID.class), rs.getBigDecimal("balance"));
        });
        if (balances.isEmpty()) {
            return List.of();
        }
        return manufacturing.orders(balances.keySet()).stream()
                .sorted(Comparator.comparing(ProductionOrderInfo::docNo))
                .map(order -> new InventoryReconciliationOrder(
                        order.id(), order.docNo(), Amounts.vnd(balances.getOrDefault(order.id(), BigDecimal.ZERO))))
                .toList();
    }

    private static void add(Map<String, Map<UUID, Pair>> byAccount, String account, UUID unit, Pair pair) {
        byAccount.computeIfAbsent(account, key -> new TreeMap<>()).merge(unit, pair, Pair::plus);
    }

    private static InventoryReconciliationAccount account(String code, Map<UUID, Pair> units) {
        Pair total = units.values().stream().reduce(Pair.ZERO, Pair::plus);
        List<InventoryReconciliationUnit> rows = new ArrayList<>();
        units.forEach((unit, pair) -> {
            if (pair.stock().signum() != 0 || pair.ledger().signum() != 0) {
                rows.add(new InventoryReconciliationUnit(
                        unit, Amounts.vnd(pair.stock()), Amounts.vnd(pair.ledger()), Amounts.vnd(pair.difference())));
            }
        });
        return new InventoryReconciliationAccount(
                code, Amounts.vnd(total.stock()), Amounts.vnd(total.ledger()), Amounts.vnd(total.difference()), rows);
    }
}
