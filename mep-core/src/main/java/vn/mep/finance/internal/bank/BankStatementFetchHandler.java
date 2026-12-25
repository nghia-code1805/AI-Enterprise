package vn.mep.finance.internal.bank;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.contracts.integration.BankStatementFetched;
import vn.mep.contracts.integration.IntegrationJobTypes;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.IntegrationResultHandler;

/**
 * Nhập sao kê ngân hàng trả về qua đúng đường nạp sao kê, nên mọi luật chống trùng vẫn áp dụng. Lỗi nghiệp vụ (sao kê đã có, số dư không
 * khớp) ghi vào yêu cầu để người dùng đọc được. Kết quả về muộn, sau khi yêu cầu đã báo không gửi được, vẫn được nhập.
 */
@Component
public class BankStatementFetchHandler implements IntegrationResultHandler<BankStatementFetched> {

    static final String UNDELIVERED_MESSAGE =
            "Chưa gửi được yêu cầu tới cổng tích hợp sau nhiều lần thử. Yêu cầu lại sau, hoặc nạp sao kê từ tệp.";

    private static final int MAX_REASONS = 3;

    private final BankStatementRequestRepository requests;
    private final BankStatementImporter importer;
    private final PlatformApi platform;

    BankStatementFetchHandler(
            BankStatementRequestRepository requests, BankStatementImporter importer, PlatformApi platform) {
        this.requests = requests;
        this.importer = importer;
        this.platform = platform;
    }

    @Override
    public String jobType() {
        return IntegrationJobTypes.BANK_STATEMENT_FETCH;
    }

    @Override
    public Class<BankStatementFetched> dataType() {
        return BankStatementFetched.class;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(Result<BankStatementFetched> result) {
        UUID id = result.sourceDocId();
        BankStatementRequest request = requests.findForUpdate(id)
                .orElseThrow(() -> new IllegalStateException("Không có yêu cầu lấy sao kê " + id));
        if (request.getStatus() == BankStatementRequestStatus.DONE) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "Yêu cầu lấy sao kê đã xong từ trước.");
        }
        switch (result.outcome()) {
            case SUCCEEDED -> importStatement(request, result.data());
            case REJECTED -> request.failed(Objects.requireNonNullElse(result.error(), "Ngân hàng từ chối yêu cầu."));
            case UNDELIVERED -> request.failed(UNDELIVERED_MESSAGE);
        }
        requests.saveAndFlush(request);
        platform.notifyChange(BankStatementRequestService.TOPIC, id);
    }

    private void importStatement(BankStatementRequest request, @Nullable BankStatementFetched fetched) {
        try {
            List<BankStatementImport.Line> lines = linesOf(fetched);
            if (fetched == null || lines.isEmpty()) {
                request.done(null);
                return;
            }
            request.done(importer.importStatement(new BankStatementImport(
                            request.getCashAccountId(),
                            statementNo(request.getPeriodFrom(), request.getPeriodTo()),
                            request.getPeriodFrom(),
                            request.getPeriodTo(),
                            fetched.openingBalance(),
                            fetched.closingBalance(),
                            lines,
                            null,
                            BankStatementImport.Source.BANK))
                    .requireId());
        } catch (BusinessException e) {
            request.failed(describe(e));
        }
    }

    /** Ngân hàng không trả số hiệu sao kê; đặt theo khoảng ngày để lấy lại cùng khoảng thì bị nhận ra là trùng. */
    private static String statementNo(LocalDate from, LocalDate to) {
        return "NH-" + from.format(DateTimeFormatter.BASIC_ISO_DATE) + "-"
                + to.format(DateTimeFormatter.BASIC_ISO_DATE);
    }

    /** Dữ liệu từ ngoài vào: thiếu trường thì báo như một sao kê sai, không để thành lỗi kỹ thuật thử lại mãi. */
    @SuppressWarnings("NullAway") // Jackson dựng record từ JSON nên trường không @Nullable vẫn có thể null.
    private static List<BankStatementImport.Line> linesOf(@Nullable BankStatementFetched fetched) {
        if (fetched == null
                || fetched.openingBalance() == null
                || fetched.closingBalance() == null
                || fetched.lines() == null) {
            throw invalid("thiếu số dư hoặc danh sách giao dịch");
        }
        return fetched.lines().stream().map(BankStatementFetchHandler::line).toList();
    }

    @SuppressWarnings("NullAway") // Như trên.
    private static BankStatementImport.Line line(BankStatementFetched.@Nullable BankTransaction line) {
        if (line == null
                || line.txDate() == null
                || line.direction() == null
                || line.amount() == null
                || line.description() == null) {
            throw invalid("có giao dịch thiếu ngày, chiều, số tiền hoặc nội dung");
        }
        String description = line.description().strip();
        String ref = line.bankRef() == null || line.bankRef().isBlank()
                ? null
                : line.bankRef().strip();
        if (description.isEmpty()
                || description.length() > StatementFileReader.MAX_DESCRIPTION
                || (ref != null && ref.length() > StatementFileReader.MAX_REF)) {
            throw invalid("có giao dịch với nội dung trống, hoặc nội dung hay số tham chiếu quá dài");
        }
        return new BankStatementImport.Line(
                line.txDate(),
                line.direction() == BankStatementFetched.CashFlow.IN ? BankDirection.IN : BankDirection.OUT,
                line.amount(),
                description,
                ref);
    }

    private static BusinessException invalid(String reason) {
        return new BusinessException(
                FinanceErrorCode.STATEMENT_INVALID, "Sao kê ngân hàng trả về không dùng được: " + reason + ".");
    }

    private static String describe(BusinessException e) {
        String reasons = e.violations().stream()
                .limit(MAX_REASONS)
                .map(FieldViolation::message)
                .distinct()
                .collect(Collectors.joining(" "));
        return e.getMessage() + (reasons.isEmpty() ? "" : " " + reasons);
    }
}
