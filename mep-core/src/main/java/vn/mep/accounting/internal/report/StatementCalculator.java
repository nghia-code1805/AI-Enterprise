package vn.mep.accounting.internal.report;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Tính số của từng chỉ tiêu một cột báo cáo từ dữ liệu sổ cái đã đọc (ADR 0043, mục 3). Logic thuần, không đọc database: dữ liệu vào
 * là {@link Column}.
 */
final class StatementCalculator {

    /**
     * Dữ liệu sổ cái của một cột.
     *
     * @param balances số dư lũy kế đến ngày của cột (B01), rỗng với B02, B03
     * @param turnover phát sinh trong kỳ của cột (B02), rỗng với B01, B03
     * @param cashFlows số theo chỉ tiêu lưu chuyển tiền tệ (B03)
     * @param specials chỉ tiêu tính riêng
     */
    record Column(
            List<LedgerRows.Balance> balances,
            List<LedgerRows.Turnover> turnover,
            Map<String, BigDecimal> cashFlows,
            Map<StatementFormula.SpecialKind, BigDecimal> specials,
            ReportTags tags) {

        Column {
            balances = List.copyOf(balances);
            turnover = List.copyOf(turnover);
            cashFlows = Map.copyOf(cashFlows);
            specials = Map.copyOf(specials);
        }
    }

    private StatementCalculator() {}

    /** Số theo mã chỉ tiêu (theo thứ tự mẫu); dòng tiêu đề không có mặt. */
    static Map<String, BigDecimal> evaluate(List<StatementLine> lines, Column column) {
        Map<String, StatementLine> byCode = new HashMap<>();
        for (StatementLine line : lines) {
            if (!line.isHeading() && byCode.put(line.code(), line) != null) {
                throw new IllegalStateException("Mã chỉ tiêu trùng " + line.code());
            }
        }
        Map<String, BigDecimal> memo = new HashMap<>();
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        for (StatementLine line : lines) {
            if (!line.isHeading()) {
                result.put(line.code(), value(line.code(), byCode, column, memo, 0));
            }
        }
        return result;
    }

    private static BigDecimal value(
            String code, Map<String, StatementLine> byCode, Column column, Map<String, BigDecimal> memo, int depth) {
        BigDecimal known = memo.get(code);
        if (known != null) {
            return known;
        }
        if (depth > byCode.size()) {
            throw new IllegalStateException("Công thức vòng quanh ở chỉ tiêu " + code);
        }
        StatementLine line = byCode.get(code);
        if (line == null) {
            throw new IllegalStateException("Chỉ tiêu không có trong mẫu: " + code);
        }
        BigDecimal amount = switch (line.formula()) {
            case StatementFormula.Ledger ledger -> ledger(ledger, column);
            case StatementFormula.Sum sum -> {
                BigDecimal total = BigDecimal.ZERO;
                for (StatementFormula.Ref ref : sum.refs()) {
                    BigDecimal part = value(ref.code(), byCode, column, memo, depth + 1);
                    total = ref.sign() < 0 ? total.subtract(part) : total.add(part);
                }
                yield total;
            }
            case StatementFormula.Cash cash -> column.cashFlows().getOrDefault(cash.flowCode(), BigDecimal.ZERO);
            case StatementFormula.Special special -> column.specials().getOrDefault(special.kind(), BigDecimal.ZERO);
            case StatementFormula.Heading heading -> throw new IllegalStateException("Tiêu đề không có số");
        };
        memo.put(code, amount);
        return amount;
    }

    private static BigDecimal ledger(StatementFormula.Ledger ledger, Column column) {
        BigDecimal total = BigDecimal.ZERO;
        for (StatementFormula.Term term : ledger.terms()) {
            BigDecimal part = term(term, column);
            total = term.sign() < 0 ? total.subtract(part) : total.add(part);
        }
        return total;
    }

    /** Một phép đọc. {@code DR}/{@code CR} gom theo số hiệu trước khi lấy phần dư; {@code PDR}/{@code PCR} theo cặp số hiệu, đối tượng. */
    static BigDecimal term(StatementFormula.Term term, Column column) {
        Selector selector = term.selector();
        return switch (term.measure()) {
            case NET -> netOf(selector, column);
            case CNET -> netOf(selector, column).negate();
            case DR, CR -> {
                Map<String, BigDecimal> byAccount = new HashMap<>();
                for (LedgerRows.Balance balance : column.balances()) {
                    if (matches(selector, balance.accountCode(), column)) {
                        byAccount.merge(balance.accountCode(), balance.net(), BigDecimal::add);
                    }
                }
                yield sideTotal(byAccount.values(), term.measure() == StatementFormula.Measure.DR);
            }
            case PDR, PCR ->
                sideTotal(
                        column.balances().stream()
                                .filter(b -> matches(selector, b.accountCode(), column))
                                .map(LedgerRows.Balance::net)
                                .toList(),
                        term.measure() == StatementFormula.Measure.PDR);
            case PL ->
                column.turnover().stream()
                        .filter(t -> matches(selector, t.accountCode(), column))
                        .map(LedgerRows.Turnover::net)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
        };
    }

    private static BigDecimal netOf(Selector selector, Column column) {
        return column.balances().stream()
                .filter(b -> matches(selector, b.accountCode(), column))
                .map(LedgerRows.Balance::net)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static boolean matches(Selector selector, String accountCode, Column column) {
        return selector.matches(accountCode, column.tags().of(accountCode));
    }

    private static BigDecimal sideTotal(Iterable<BigDecimal> nets, boolean debitSide) {
        BigDecimal total = BigDecimal.ZERO;
        for (BigDecimal net : nets) {
            if (debitSide && net.signum() > 0) {
                total = total.add(net);
            } else if (!debitSide && net.signum() < 0) {
                total = total.add(net.negate());
            }
        }
        return total;
    }

    /** Tổng Có trừ Nợ lũy kế của mọi số hiệu bắt đầu bằng một trong các tiền tố (dùng cho 421a, 421b). */
    static BigDecimal creditNet(List<LedgerRows.Balance> balances, List<String> prefixes) {
        BigDecimal total = BigDecimal.ZERO;
        for (LedgerRows.Balance balance : balances) {
            if (prefixes.stream().anyMatch(balance.accountCode()::startsWith)) {
                total = total.subtract(balance.net());
            }
        }
        return total;
    }

    /** Số dư tiền (111, 112, 113, tương đương tiền) trong các số dư đã đọc. */
    static BigDecimal cash(List<LedgerRows.Balance> balances, ReportTags tags) {
        return balances.stream()
                .filter(b -> tags.isCash(b.accountCode()))
                .map(LedgerRows.Balance::net)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    static BigDecimal require(Map<String, BigDecimal> values, String code) {
        return Objects.requireNonNull(values.get(code), code);
    }
}
