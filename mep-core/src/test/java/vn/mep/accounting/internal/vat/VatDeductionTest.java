package vn.mep.accounting.internal.vat;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Cách chia số thuế GTGT khấu trừ cuối tháng (mục 6, ACC-VAT; ADR 0040). Số liệu tính tay: số khấu trừ là số nhỏ hơn giữa tổng dư Nợ
 * của 133 và tổng dư Có của 33311, chia cho từng tài khoản theo thứ tự số hiệu.
 */
class VatDeductionTest {

    private static Map<String, BigDecimal> balances(Object... pairs) {
        Map<String, BigDecimal> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], new BigDecimal((String) pairs[i + 1]));
        }
        return map;
    }

    private static String show(List<VatDeductionRunLine.Content> pairs) {
        return pairs.stream()
                .map(p -> p.outputAccount() + "/" + p.inputAccount() + "="
                        + p.amount().toPlainString())
                .toList()
                .toString();
    }

    @Test
    void deductsTheSmallerSideAndSplitsItOverTheInputAccountsInOrder() {
        // Đầu vào 10.000.000 (1331) + 5.000.000 (1332) = 15.000.000; đầu ra phải nộp 12.000.000: khấu trừ 12.000.000.
        List<VatDeductionRunLine.Content> pairs =
                VatDeduction.pairs(balances("1331", "10000000", "1332", "5000000", "33311", "-12000000"));

        assertThat(show(pairs)).isEqualTo("[33311/1331=10000000, 33311/1332=2000000]");
    }

    @Test
    void whenOutputIsLargerTheWholeInputIsDeductedAndTheRestOfOutputStaysPayable() {
        List<VatDeductionRunLine.Content> pairs = VatDeduction.pairs(balances("1331", "7000000", "33311", "-20000000"));

        assertThat(show(pairs)).isEqualTo("[33311/1331=7000000]");
    }

    @Test
    void splitsOverSeveralOutputAccountsToo() {
        // Đầu ra: 33311 = 4.000.000 và tài khoản chi tiết 333111 = 3.000.000; đầu vào 1331 = 6.000.000.
        List<VatDeductionRunLine.Content> pairs =
                VatDeduction.pairs(balances("1331", "6000000", "33311", "-4000000", "333111", "-3000000"));

        assertThat(show(pairs)).isEqualTo("[33311/1331=4000000, 333111/1331=2000000]");
    }

    @Test
    void ignoresBalancesOnTheWrongSideAndTheImportVatAccount() {
        // 1331 dư Có, 33311 dư Nợ: không có gì để khấu trừ; 33312 (thuế hàng nhập khẩu) không thuộc phía đầu ra.
        assertThat(VatDeduction.pairs(balances("1331", "-5000000", "33311", "3000000", "33312", "-9000000")))
                .isEmpty();
        assertThat(VatDeduction.pairs(balances("1331", "5000000", "33312", "-9000000")))
                .isEmpty();
    }

    @Test
    void anInputAccountWithTheWrongSideShrinksTheTotalInsteadOfBeingIgnored() {
        // 1331 dư Nợ 10.000.000, 1332 dư Có 3.000.000: tổng 133 là 7.000.000, đầu ra 20.000.000 nên chỉ khấu trừ
        // 7.000.000.
        List<VatDeductionRunLine.Content> pairs =
                VatDeduction.pairs(balances("1331", "10000000", "1332", "-3000000", "33311", "-20000000"));

        assertThat(show(pairs)).isEqualTo("[33311/1331=7000000]");
    }

    @Test
    void anOutputAccountWithTheWrongSideShrinksTheTotalToo() {
        // 33311 dư Có 5.000.000, 333111 dư Nợ 2.000.000: phải nộp ròng 3.000.000.
        List<VatDeductionRunLine.Content> pairs =
                VatDeduction.pairs(balances("1331", "8000000", "33311", "-5000000", "333111", "2000000"));

        assertThat(show(pairs)).isEqualTo("[33311/1331=3000000]");
    }

    @Test
    void nothingToDeductWhenOneSideIsMissing() {
        assertThat(VatDeduction.pairs(balances("1331", "5000000"))).isEmpty();
        assertThat(VatDeduction.pairs(balances("33311", "-5000000"))).isEmpty();
        assertThat(VatDeduction.pairs(Map.of())).isEmpty();
    }
}
