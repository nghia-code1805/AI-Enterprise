package vn.mep.integration.bank;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import vn.mep.contracts.integration.BankStatementFetchRequest;
import vn.mep.contracts.integration.BankStatementFetched;
import vn.mep.contracts.integration.BankStatementFetched.CashFlow;

/**
 * Ngân hàng giả lập cho dev và test. Mỗi ngày có một khoản vào 1.500.000 và một khoản ra 500.000, số tham chiếu theo ngày; số dư đầu ngày
 * suy từ chính ngày đó. Hỏi lại ra đúng sao kê cũ, và hai khoảng ngày liền nhau có số dư nối tiếp.
 */
@Component
@ConditionalOnProperty(name = "mep.bank.provider", havingValue = BankProviderGuard.SIMULATED)
class SimulatedBankProvider implements BankProvider {

    private static final BigDecimal IN = new BigDecimal("1500000");
    private static final BigDecimal OUT = new BigDecimal("500000");
    private static final LocalDate OPENED = LocalDate.of(2020, 1, 1);

    private final BankProperties.Simulated properties;

    SimulatedBankProvider(BankProperties properties) {
        this.properties = properties.simulated();
    }

    @Override
    public Outcome fetchStatement(UUID tenantId, BankStatementFetchRequest request) {
        return switch (properties.mode()) {
            case UNAVAILABLE -> throw new BankUnavailableException("Bản giả lập đang được đặt là không trả lời");
            case REJECT -> new Outcome.Rejected("Bản giả lập đang được đặt là từ chối mọi yêu cầu.");
            case OK -> new Outcome.Fetched(statement(request.periodFrom(), request.periodTo()));
        };
    }

    private static BankStatementFetched statement(LocalDate from, LocalDate to) {
        List<BankStatementFetched.BankTransaction> lines = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            String ref = "GL" + day.format(DateTimeFormatter.BASIC_ISO_DATE);
            lines.add(new BankStatementFetched.BankTransaction(
                    day, CashFlow.IN, IN, "GIA LAP khach hang tra tien", ref + "01"));
            lines.add(new BankStatementFetched.BankTransaction(day, CashFlow.OUT, OUT, "GIA LAP chi tien", ref + "02"));
        }
        return new BankStatementFetched(balanceBefore(from), balanceBefore(to.plusDays(1)), lines);
    }

    private static BigDecimal balanceBefore(LocalDate day) {
        return IN.subtract(OUT).multiply(BigDecimal.valueOf(day.toEpochDay() - OPENED.toEpochDay()));
    }
}
