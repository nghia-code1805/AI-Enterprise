package vn.mep.accounting.internal.opening;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.mep.platform.kernel.FieldViolation;

/** Luật kiểm thẻ TSCĐ đầu kỳ: tài khoản nguyên giá và tài khoản hao mòn phải đi đúng cặp (ADR 0045). */
class OpeningRulesTest {

    private static final LocalDate CONVERSION = LocalDate.of(2027, 2, 1);

    private static OpeningBalance.Asset asset(String assetAccount, String accumulatedAccount) {
        return new OpeningBalance.Asset(
                "TS-001",
                "Máy ép",
                UUID.randomUUID(),
                assetAccount,
                accumulatedAccount,
                "6274",
                new BigDecimal("600000000"),
                new BigDecimal("150000000"),
                45,
                LocalDate.of(2025, 5, 10));
    }

    private static boolean flagsAccumulated(OpeningBalance.Asset asset) {
        return OpeningRules.assetProblems(asset, CONVERSION).stream()
                .map(FieldViolation::field)
                .anyMatch("accumulatedAccount"::equals);
    }

    @Test
    void tangibleAssetGoesWith2141AndIntangibleWith2143() {
        assertThat(flagsAccumulated(asset("211", "2141"))).isFalse();
        assertThat(flagsAccumulated(asset("213", "2143"))).isFalse();
    }

    @Test
    void mismatchedAccumulatedAccountIsRejected() {
        assertThat(flagsAccumulated(asset("211", "2143"))).isTrue();
        assertThat(flagsAccumulated(asset("213", "2141"))).isTrue();
        assertThat(flagsAccumulated(asset("211", "2142"))).isTrue();
    }
}
