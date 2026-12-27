package vn.mep.accounting.internal.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Tổng lợi nhuận kế toán trước thuế của một khoảng ngày: đúng chỉ tiêu 50 của B02, tính bằng cùng mẫu báo cáo (ADR 0071). */
@Component
public class PreTaxProfit {

    private final FinancialStatementReader reader;

    PreTaxProfit(FinancialStatementReader reader) {
        this.reader = reader;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal between(LocalDate from, LocalDate to) {
        StatementCalculator.Column column = new StatementCalculator.Column(
                List.of(), reader.turnover(from, to), Map.of(), Map.of(), ReportTags.none());
        return StatementCalculator.require(StatementCalculator.evaluate(StatementTemplates.B02, column), "50");
    }
}
