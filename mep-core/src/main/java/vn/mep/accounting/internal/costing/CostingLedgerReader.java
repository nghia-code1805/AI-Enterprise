package vn.mep.accounting.internal.costing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.gl.LedgerLine;

/** Đọc 621, 622, 627 và 154 theo lệnh từ sổ cái cho giá thành. Chỉ đọc; chạy trong transaction của người gọi. */
@Component
class CostingLedgerReader {

    private final JdbcClient jdbc;

    CostingLedgerReader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Số dư 154 của một lệnh và số hiệu đang mang phần lớn nhất của nó. */
    record OrderWip(String accountCode, BigDecimal amount) {}

    /** Số dư lũy kế (Nợ trừ Có) khác 0 của 621, 622, 627 tới {@code asOf}, theo số hiệu, đơn vị và lệnh. */
    @Transactional(propagation = Propagation.MANDATORY)
    List<Costing.LedgerCost> costs(LocalDate asOf) {
        return jdbc.sql("""
                        select l.account_code, coalesce(l.org_unit_id, e.org_unit_id) as unit_id, l.production_order_id,
                            sum(l.debit) - sum(l.credit) as net
                        from acc.journal_line l
                        join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id
                        where l.system_code in ('621', '622', '627') and e.entry_date <= :asOf
                        group by l.account_code, coalesce(l.org_unit_id, e.org_unit_id), l.production_order_id
                        having sum(l.debit) - sum(l.credit) <> 0
                        order by l.account_code, unit_id, l.production_order_id nulls last
                        """)
                .param("asOf", asOf)
                .query((rs, row) -> new Costing.LedgerCost(
                        rs.getString("account_code"),
                        rs.getObject("unit_id", UUID.class),
                        rs.getObject("production_order_id", UUID.class),
                        rs.getBigDecimal("net")))
                .list();
    }

    /** Số dư 154 lũy kế khác 0 tới {@code asOf} của từng lệnh. */
    @Transactional(propagation = Propagation.MANDATORY)
    Map<UUID, OrderWip> workInProgress(LocalDate asOf) {
        Map<UUID, OrderWip> result = new HashMap<>();
        jdbc.sql("""
                        select production_order_id, sum(net) as net,
                            (array_agg(account_code order by abs(net) desc, account_code))[1] as account_code
                        from (
                            select l.production_order_id, l.account_code, sum(l.debit) - sum(l.credit) as net
                            from acc.journal_line l
                            join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id
                            where l.system_code = '154' and l.production_order_id is not null and e.entry_date <= :asOf
                            group by l.production_order_id, l.account_code) a
                        group by production_order_id
                        having sum(net) <> 0
                        """).param("asOf", asOf).query(rs -> {
            result.put(
                    rs.getObject("production_order_id", UUID.class),
                    new OrderWip(rs.getString("account_code"), rs.getBigDecimal("net")));
        });
        return result;
    }

    /** Dòng của một bút toán giá thành theo thứ tự ghi, để lập bút toán đảo. */
    @Transactional(propagation = Propagation.MANDATORY)
    List<LedgerLine> linesOf(UUID entryId) {
        return jdbc.sql("""
                        select account_code, debit, credit, description, org_unit_id, production_order_id
                        from acc.journal_line where journal_entry_id = :entry order by line_no
                        """)
                .param("entry", entryId)
                .query((rs, row) -> new LedgerLine(
                        rs.getString("account_code"),
                        rs.getBigDecimal("debit"),
                        rs.getBigDecimal("credit"),
                        rs.getString("description"),
                        null,
                        null,
                        rs.getObject("org_unit_id", UUID.class),
                        null,
                        null,
                        rs.getObject("production_order_id", UUID.class)))
                .list();
    }

    /** Ngày của bút toán đầu tiên có chi phí sản xuất hoặc dở dang theo lệnh. */
    @Transactional(propagation = Propagation.MANDATORY)
    Optional<LocalDate> firstCostDate() {
        return jdbc.sql("""
                        select e.entry_date
                        from acc.journal_line l
                        join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id
                        where l.system_code in ('621', '622', '627')
                            or (l.system_code = '154' and l.production_order_id is not null)
                        order by e.entry_date limit 1
                        """).query(LocalDate.class).optional();
    }

    /** Chi phí dở dang đầu kỳ theo lệnh của chứng từ số dư đầu kỳ đã ghi sổ (thiết kế GĐ 3 mục 10). */
    @Transactional(propagation = Propagation.MANDATORY)
    Map<UUID, Costing.Parts> openingBalance() {
        Map<UUID, Costing.Parts> result = new HashMap<>();
        jdbc.sql("""
                        select l.production_order_id, l.material_amount, l.labor_amount, l.overhead_amount
                        from acc.opening_balance_wip_line l
                        join acc.opening_balance b on b.tenant_id = l.tenant_id and b.id = l.opening_balance_id
                        where b.status = 'POSTED'
                        """).query(rs -> {
            result.put(
                    rs.getObject("production_order_id", UUID.class),
                    new Costing.Parts(
                            rs.getBigDecimal("material_amount"),
                            rs.getBigDecimal("labor_amount"),
                            rs.getBigDecimal("overhead_amount")));
        });
        return result;
    }

    /** Dở dang cuối trên bảng giá thành đã ghi sổ còn hiệu lực gần nhất trước {@code date}, theo lệnh. */
    @Transactional(propagation = Propagation.MANDATORY)
    Map<UUID, Costing.Parts> lastClosing(LocalDate date) {
        Map<UUID, Costing.Parts> result = new HashMap<>();
        jdbc.sql("""
                        select s.production_order_id, s.closing_material, s.closing_labor, s.closing_overhead
                        from acc.cost_sheet s
                        where s.costing_run_id = (
                            select r.id from acc.costing_run r
                            where r.status = 'POSTED' and r.reversal_of_id is null and r.doc_date < :date
                                and not exists (select 1 from acc.costing_run x
                                    where x.tenant_id = r.tenant_id and x.reversal_of_id = r.id and x.status = 'POSTED')
                            order by r.doc_date desc limit 1)
                        """).param("date", date).query(rs -> {
            result.put(
                    rs.getObject("production_order_id", UUID.class),
                    new Costing.Parts(
                            rs.getBigDecimal("closing_material"),
                            rs.getBigDecimal("closing_labor"),
                            rs.getBigDecimal("closing_overhead")));
        });
        return result;
    }
}
