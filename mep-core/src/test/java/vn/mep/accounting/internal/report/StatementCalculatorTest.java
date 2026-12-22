package vn.mep.accounting.internal.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.mep.accounting.internal.account.AccountReportTag;

/** Các phép đọc sổ cái của công thức chỉ tiêu (ADR 0043, mục 3). */
class StatementCalculatorTest {

    private static final UUID K1 = UUID.randomUUID();
    private static final UUID K2 = UUID.randomUUID();

    private static StatementCalculator.Column column(ReportTags tags, LedgerRows.Balance... balances) {
        return new StatementCalculator.Column(List.of(balances), List.of(), Map.of(), Map.of(), tags);
    }

    private static LedgerRows.Balance balance(String code, UUID partner, long net) {
        return new LedgerRows.Balance(code, partner, BigDecimal.valueOf(net));
    }

    private static BigDecimal read(String formula, StatementCalculator.Column column) {
        StatementFormula.Ledger ledger = (StatementFormula.Ledger) StatementFormula.parse(formula);
        BigDecimal total = BigDecimal.ZERO;
        for (StatementFormula.Term term : ledger.terms()) {
            total = total.add(StatementCalculator.term(term, column).multiply(BigDecimal.valueOf(term.sign())));
        }
        return total;
    }

    @Test
    void partnerSidesAreNotNettedAcrossCustomers() {
        // Khách K1 còn nợ 49,5; khách K2 trả trước 16,5: phải thu và người mua trả trước trình bày riêng (không bù
        // trừ).
        StatementCalculator.Column column =
                column(ReportTags.none(), balance("131", K1, 495), balance("131", K2, -165));
        assertThat(read("PDR:131@S", column)).isEqualByComparingTo("495");
        assertThat(read("PCR:131@S", column)).isEqualByComparingTo("165");
        assertThat(read("NET:131", column)).isEqualByComparingTo("330");
        // Theo số hiệu (không theo đối tượng) thì chỉ còn số ròng.
        assertThat(read("DR:131", column)).isEqualByComparingTo("330");
        assertThat(read("CR:131", column)).isEqualByComparingTo("0");
    }

    @Test
    void tagsSplitShortAndLongTermAndChildAccountsInheritTheTag() {
        ReportTags tags = new ReportTags(Map.of("3411DH", AccountReportTag.LONG_TERM));
        StatementCalculator.Column column =
                column(tags, balance("3411NH", K1, -100), balance("3411DH01", K1, -400), balance("3411DH02", K2, -50));
        assertThat(read("CNET:3411@S", column)).isEqualByComparingTo("100");
        assertThat(read("CNET:3411@L", column)).isEqualByComparingTo("450");
    }

    @Test
    void exclusionsAndNegativeGroups() {
        StatementCalculator.Column column =
                column(ReportTags.none(), balance("3387", K1, -70), balance("3388", K1, -30), balance("3383", K1, 5));
        assertThat(read("CR:338@S!3387", column)).isEqualByComparingTo("30");
        assertThat(read("DR:338@S!3387", column)).isEqualByComparingTo("5");
        assertThat(read("-NET:338", column)).isEqualByComparingTo("95");
    }

    @Test
    void sumsResolveLinesDefinedLaterInTheTemplate() {
        List<StatementLine> lines = List.of(
                StatementLine.of("10", "Tổng", 0, "SUM:01,-02"),
                StatementLine.of("01", "A", 2, "NET:111"),
                StatementLine.of("02", "B", 2, "CNET:331"));
        Map<String, BigDecimal> values = StatementCalculator.evaluate(
                lines, column(ReportTags.none(), balance("111", K1, 70), balance("331", K2, -20)));
        assertThat(values.get("10")).isEqualByComparingTo("50");
    }
}
