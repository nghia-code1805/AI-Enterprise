package vn.mep.accounting.internal.tax;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.FinanceApi;
import vn.mep.platform.LegalParamValue;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;

/** Bảng theo dõi thuế thu nhập doanh nghiệp của một năm: đã ghi, đã nộp, mức tạm nộp tối thiểu và lỗ còn được chuyển (ADR 0071). */
@Service
public class IncomeTaxSummaryService {

    private final IncomeTaxRunRepository runs;
    private final IncomeTaxLedgerReader ledger;
    private final TaxLosses losses;
    private final FinanceApi finance;
    private final PlatformApi platform;

    IncomeTaxSummaryService(
            IncomeTaxRunRepository runs,
            IncomeTaxLedgerReader ledger,
            TaxLosses losses,
            FinanceApi finance,
            PlatformApi platform) {
        this.runs = runs;
        this.ledger = ledger;
        this.losses = losses;
        this.finance = finance;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('accounting.income-tax:read')")
    @Transactional(readOnly = true)
    public IncomeTaxSummary summary(int year) {
        Map<Integer, BigDecimal> booked = ledger.bookedByQuarter(year);
        List<FinanceApi.IncomeTaxPayment> payments = finance.corporateIncomeTaxPayments(year);
        Map<Integer, BigDecimal> paid = new HashMap<>();
        payments.forEach(payment -> paid.merge(payment.quarter(), payment.amount(), BigDecimal::add));

        List<IncomeTaxSummary.IncomeTaxSummaryPeriod> periods = new ArrayList<>();
        BigDecimal remaining = BigDecimal.ZERO;
        for (int quarter : new int[] {1, 2, 3, 4, 0}) {
            BigDecimal bookedNow = booked.getOrDefault(quarter, BigDecimal.ZERO);
            BigDecimal paidNow = paid.getOrDefault(quarter, BigDecimal.ZERO);
            remaining = remaining.add(bookedNow).subtract(paidNow);
            periods.add(new IncomeTaxSummary.IncomeTaxSummaryPeriod(
                    quarter == 0 ? null : quarter, bookedNow, paidNow, remaining));
        }
        return new IncomeTaxSummary(year, periods, provisional(year, payments), knownLosses(year));
    }

    private IncomeTaxSummary.@Nullable IncomeTaxProvisionalCheck provisional(
            int year, List<FinanceApi.IncomeTaxPayment> payments) {
        List<IncomeTaxRun> effective = runs.findEffective(year, year);
        if (effective.isEmpty() || effective.getLast().getQuarter() != null) {
            return null;
        }
        IncomeTaxRun annual = effective.getLast();
        LegalParamValue minimum = platform.legalParam("cit.provisional.min", null, annual.getDocDate());
        LocalDate deadline = LocalDate.of(year + 1, 1, 31);
        BigDecimal required = Amounts.vndPercentOf(annual.getCumulativeTax(), minimum.value());
        BigDecimal paid = payments.stream()
                .filter(payment -> payment.quarter() != 0 && !payment.paidOn().isAfter(deadline))
                .map(FinanceApi.IncomeTaxPayment::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new IncomeTaxSummary.IncomeTaxProvisionalCheck(
                minimum.value(),
                deadline,
                annual.getCumulativeTax(),
                required,
                paid,
                required.subtract(paid).max(BigDecimal.ZERO));
    }

    private List<IncomeTaxSummary.IncomeTaxSummaryLoss> knownLosses(int year) {
        int carry = losses.carryYears(LocalDate.of(year, 12, 31));
        List<IncomeTaxSummary.IncomeTaxSummaryLoss> result = new ArrayList<>();
        losses.known(year - carry, year, year + carry)
                .forEach((lossYear, loss) -> result.add(new IncomeTaxSummary.IncomeTaxSummaryLoss(
                        lossYear, loss.amount(), loss.used(), loss.remaining(), lossYear + carry)));
        return result;
    }
}
