package vn.mep.finance.internal.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.ContributionAmounts;
import vn.mep.platform.kernel.Amounts;

/** Phần riêng của phiếu chi lương, bảo hiểm, thuế; mọi cột trống với phiếu chi nhà cung cấp. */
@Embeddable
class PaymentPayroll {

    /** Đợt chi lương hoặc tạm ứng ở {@code hr}. */
    @Column(name = "payable_id")
    private @Nullable UUID payableId;

    @Column(name = "late_reason", length = 500)
    private @Nullable String lateReason;

    /** Tháng lương của khoản nộp. */
    @Column(name = "period_month")
    private @Nullable LocalDate periodMonth;

    @Column(name = "social_insurance", precision = 19, scale = 0)
    private @Nullable BigDecimal socialInsurance;

    @Column(name = "health_insurance", precision = 19, scale = 0)
    private @Nullable BigDecimal healthInsurance;

    @Column(name = "unemployment_insurance", precision = 19, scale = 0)
    private @Nullable BigDecimal unemploymentInsurance;

    @Column(name = "union_fee", precision = 19, scale = 0)
    private @Nullable BigDecimal unionFee;

    @Column(name = "income_tax", precision = 19, scale = 0)
    private @Nullable BigDecimal incomeTax;

    /** Dành cho JPA. */
    protected PaymentPayroll() {}

    /** Khoản nộp của một tháng lương. */
    record Contribution(YearMonth month, ContributionAmounts amounts) {}

    PaymentPayroll(@Nullable UUID payableId, @Nullable String lateReason, @Nullable Contribution contribution) {
        this.payableId = payableId;
        this.lateReason = lateReason;
        if (contribution != null) {
            ContributionAmounts amounts = contribution.amounts();
            this.periodMonth = contribution.month().atDay(1);
            this.socialInsurance = Amounts.vnd(amounts.socialInsurance());
            this.healthInsurance = Amounts.vnd(amounts.healthInsurance());
            this.unemploymentInsurance = Amounts.vnd(amounts.unemploymentInsurance());
            this.unionFee = Amounts.vnd(amounts.unionFee());
            this.incomeTax = Amounts.vnd(amounts.incomeTax());
        }
    }

    @Nullable
    UUID payableId() {
        return payableId;
    }

    @Nullable
    String lateReason() {
        return lateReason;
    }

    @Nullable
    Contribution contribution() {
        if (periodMonth == null
                || socialInsurance == null
                || healthInsurance == null
                || unemploymentInsurance == null
                || unionFee == null
                || incomeTax == null) {
            return null;
        }
        return new Contribution(
                YearMonth.from(periodMonth),
                new ContributionAmounts(socialInsurance, healthInsurance, unemploymentInsurance, unionFee, incomeTax));
    }

    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("payableId", payableId);
        content.put("lateReason", lateReason);
        content.put("periodMonth", periodMonth);
        content.put("socialInsurance", socialInsurance);
        content.put("healthInsurance", healthInsurance);
        content.put("unemploymentInsurance", unemploymentInsurance);
        content.put("unionFee", unionFee);
        content.put("incomeTax", incomeTax);
        return content;
    }
}
