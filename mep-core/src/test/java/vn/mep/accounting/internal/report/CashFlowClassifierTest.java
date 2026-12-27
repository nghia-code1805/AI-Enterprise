package vn.mep.accounting.internal.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.mep.accounting.internal.account.AccountReportTag;

/** Lưu chuyển tiền tệ trực tiếp suy từ đối ứng của bút toán (ADR 0043, mục 6). */
class CashFlowClassifierTest {

    private final List<LedgerRows.EntryLine> lines = new ArrayList<>();

    @Test
    void collectionNetOfBankFeeSplitsByCounterAccount() {
        // Thu 100 của khách hàng, ngân hàng giữ 2 phí: Nợ 112 98, Nợ 6427 2 / Có 131 100.
        UUID entry = entry("JOURNAL_VOUCHER", "112", 98, 0, "6427", 2, 0, "131", 0, 100);
        CashFlowClassifier.Result result = CashFlowClassifier.classify(lines, ReportTags.none());
        assertThat(result.flows()).containsOnlyKeys("01", "02");
        assertThat(result.flows().get("01")).isEqualByComparingTo("100");
        assertThat(result.flows().get("02")).isEqualByComparingTo("-2");
        assertThat(result.unclassifiedEntries()).isEmpty();
        assertThat(entry).isNotNull();
    }

    @Test
    void transferBetweenCashAccountsIsNotACashFlow() {
        entry("JOURNAL_VOUCHER", "1111", 50, 0, "112", 0, 50);
        assertThat(CashFlowClassifier.classify(lines, ReportTags.none()).flows())
                .isEmpty();
    }

    @Test
    void cashEquivalentDepositCountsAsCash() {
        ReportTags tags = new ReportTags(Map.of("12811", AccountReportTag.CASH_EQUIVALENT));
        entry("JOURNAL_VOUCHER", "12811", 300, 0, "112", 0, 300);
        entry("JOURNAL_VOUCHER", "12812", 200, 0, "112", 0, 200);
        Map<String, BigDecimal> flows = CashFlowClassifier.classify(lines, tags).flows();
        // Gửi có kỳ hạn tới 3 tháng là chuyển tiền nội bộ; khoản không mang nhãn là đầu tư (chỉ tiêu 23).
        assertThat(flows).containsOnlyKeys("23");
        assertThat(flows.get("23")).isEqualByComparingTo("-200");
    }

    @Test
    void entriesWithoutARealCashLineAreSkippedEvenWhenTheDatabaseFilterLetThemThrough() {
        // Tài khoản con dài hạn dưới tài khoản tương đương tiền không phải tiền; "_" trong số hiệu là ký tự thường.
        ReportTags tags = new ReportTags(Map.of(
                "12811", AccountReportTag.CASH_EQUIVALENT,
                "12811DH", AccountReportTag.LONG_TERM,
                "1288_A", AccountReportTag.CASH_EQUIVALENT));
        entry("JOURNAL_VOUCHER", "12811DH", 40, 0, "515", 0, 40);
        entry("JOURNAL_VOUCHER", "1288XA", 15, 0, "515", 0, 15);
        CashFlowClassifier.Result result = CashFlowClassifier.classify(lines, tags);
        assertThat(result.flows()).isEmpty();
        assertThat(result.unclassifiedEntries()).isEmpty();
    }

    @Test
    void interestTagWinsOverTheSamePrefixWithoutTag() {
        ReportTags tags = new ReportTags(Map.of("6351", AccountReportTag.INTEREST));
        entry("JOURNAL_VOUCHER", "6351", 25, 0, "112", 0, 25);
        entry("JOURNAL_VOUCHER", "6358", 5, 0, "112", 0, 5);
        Map<String, BigDecimal> flows = CashFlowClassifier.classify(lines, tags).flows();
        assertThat(flows.get("04")).isEqualByComparingTo("-25");
        assertThat(flows.get("07")).isEqualByComparingTo("-5");
    }

    @Test
    void corporateIncomeTaxPaidAndLongestPrefixWins() {
        entry("JOURNAL_VOUCHER", "3334", 31, 0, "112", 0, 31);
        entry("JOURNAL_VOUCHER", "112", 11, 0, "33311", 0, 11);
        entry("JOURNAL_VOUCHER", "3335", 4, 0, "112", 0, 4);
        Map<String, BigDecimal> flows =
                CashFlowClassifier.classify(lines, ReportTags.none()).flows();
        assertThat(flows.get("05")).isEqualByComparingTo("-31");
        assertThat(flows.get("01")).isEqualByComparingTo("11");
        assertThat(flows.get("07")).isEqualByComparingTo("-4");
    }

    @Test
    void taxPaidByAPaymentVoucherAndItsReversalShareOneItem() {
        entry("PAYMENT", "33311", 20, 0, "3339", 1, 0, "112", 0, 21);
        entry("PAYMENT", "3334", 31, 0, "112", 0, 31);
        entry("PAYMENT", "112", 20, 0, "33311", 0, 20);
        entry("PAYMENT", "112", 30, 0, "3334", 0, 30);
        Map<String, BigDecimal> flows =
                CashFlowClassifier.classify(lines, ReportTags.none()).flows();
        assertThat(flows).containsOnlyKeys("05", "07");
        assertThat(flows.get("07")).isEqualByComparingTo("-1");
        assertThat(flows.get("05")).isEqualByComparingTo("-1");
    }

    @Test
    void fixedAssetPurchaseIncludesItsInputVat() {
        entry("JOURNAL_VOUCHER", "211", 240, 0, "1332", 24, 0, "112", 0, 264);
        Map<String, BigDecimal> flows =
                CashFlowClassifier.classify(lines, ReportTags.none()).flows();
        assertThat(flows).containsOnlyKeys("21");
        assertThat(flows.get("21")).isEqualByComparingTo("-264");
    }

    @Test
    void fxRevaluationGoesWhollyToTheExchangeEffect() {
        entry("FX_REVALUATION_RUN", "1122", 7, 0, "413", 0, 7, "413", 7, 0, "515", 0, 7);
        Map<String, BigDecimal> flows =
                CashFlowClassifier.classify(lines, ReportTags.none()).flows();
        assertThat(flows).containsOnlyKeys("61");
        assertThat(flows.get("61")).isEqualByComparingTo("7");
    }

    @Test
    void unmappedCounterAccountFallsToOtherAndIsReported() {
        UUID entry = entry("JOURNAL_VOUCHER", "112", 9, 0, "347", 0, 9);
        CashFlowClassifier.Result result = CashFlowClassifier.classify(lines, ReportTags.none());
        assertThat(result.flows().get("06")).isEqualByComparingTo("9");
        assertThat(result.unclassifiedEntries()).containsExactly(entry);
    }

    @Test
    void contributionsOfAnEntryAlwaysSumToItsCashMovement() {
        // Bút toán gộp thu tiền và ghi giá vốn: 632 và 156 cùng vào 02 nên tự triệt tiêu.
        entry("JOURNAL_VOUCHER", "111", 11, 0, "632", 6, 0, "511", 0, 10, "33311", 0, 1, "156", 0, 6);
        Map<String, BigDecimal> flows =
                CashFlowClassifier.classify(lines, ReportTags.none()).flows();
        assertThat(flows.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("11");
        assertThat(flows.get("01")).isEqualByComparingTo("11");
        assertThat(flows.get("02")).isEqualByComparingTo("0");
    }

    /** Một bút toán: lần lượt (số hiệu, Nợ, Có). */
    private UUID entry(String docType, Object... parts) {
        UUID id = UUID.randomUUID();
        for (int i = 0; i < parts.length; i += 3) {
            lines.add(new LedgerRows.EntryLine(
                    id,
                    docType,
                    (String) parts[i],
                    BigDecimal.valueOf(((Number) parts[i + 1]).longValue()),
                    BigDecimal.valueOf(((Number) parts[i + 2]).longValue())));
        }
        return id;
    }
}
