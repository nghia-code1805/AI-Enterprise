package vn.mep.hr;

import java.math.BigDecimal;
import java.util.function.BinaryOperator;
import java.util.stream.Stream;

/** Năm khoản nộp thay người lao động và phần doanh nghiệp, VND: BHXH (gồm tai nạn lao động), BHYT, BHTN, kinh phí công đoàn, thuế TNCN. */
public record ContributionAmounts(
        BigDecimal socialInsurance,
        BigDecimal healthInsurance,
        BigDecimal unemploymentInsurance,
        BigDecimal unionFee,
        BigDecimal incomeTax) {

    public static final ContributionAmounts ZERO = new ContributionAmounts(
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

    public BigDecimal total() {
        return amounts().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public ContributionAmounts minus(ContributionAmounts other) {
        return combine(other, BigDecimal::subtract);
    }

    public boolean hasNegative() {
        return amounts().anyMatch(amount -> amount.signum() < 0);
    }

    private ContributionAmounts combine(ContributionAmounts other, BinaryOperator<BigDecimal> operator) {
        return new ContributionAmounts(
                operator.apply(socialInsurance, other.socialInsurance),
                operator.apply(healthInsurance, other.healthInsurance),
                operator.apply(unemploymentInsurance, other.unemploymentInsurance),
                operator.apply(unionFee, other.unionFee),
                operator.apply(incomeTax, other.incomeTax));
    }

    private Stream<BigDecimal> amounts() {
        return Stream.of(socialInsurance, healthInsurance, unemploymentInsurance, unionFee, incomeTax);
    }
}
