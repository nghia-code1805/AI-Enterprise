package vn.mep.finance.internal.bank;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;

/** Mẫu tệp sao kê của một quỹ ngân hàng. Quyền kiểm ở {@link StatementLayoutService}. */
@RestController
@Profile("api")
@RequestMapping("/api/cash-accounts/{cashAccountId}/statement-layout")
public class StatementLayoutController {

    private final StatementLayoutService service;

    StatementLayoutController(StatementLayoutService service) {
        this.service = service;
    }

    /** Quỹ chưa khai mẫu thì 404. */
    @GetMapping
    public ResponseEntity<StatementLayoutView> get(@PathVariable UUID cashAccountId) {
        return response(service.get(cashAccountId));
    }

    /** Khai hoặc thay cả mẫu; lần khai đầu gửi {@code If-Match: "0"}. */
    @PutMapping
    public ResponseEntity<StatementLayoutView> update(
            @PathVariable UUID cashAccountId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody StatementLayoutWriteRequest request) {
        return response(service.change(
                cashAccountId,
                ETags.parseIfMatch(ifMatch),
                new StatementColumns(
                        request.dateColumn().strip(),
                        request.descriptionColumns().stream().map(String::strip).toList(),
                        blankToNull(request.refColumn()),
                        blankToNull(request.balanceColumn()),
                        blankToNull(request.debitColumn()),
                        blankToNull(request.creditColumn()),
                        blankToNull(request.amountColumn()),
                        request.dateFormat(),
                        request.thousandsSeparator(),
                        request.csvDelimiter())));
    }

    private static ResponseEntity<StatementLayoutView> response(StatementLayoutService.Declared declared) {
        StatementColumns columns = declared.columns();
        return ResponseEntity.ok()
                .eTag(ETags.of(declared.revision()))
                .body(new StatementLayoutView(
                        columns.date(),
                        columns.descriptions(),
                        columns.bankRef(),
                        columns.balance(),
                        columns.debit(),
                        columns.credit(),
                        columns.amount(),
                        columns.dateFormat(),
                        columns.thousandsSeparator(),
                        columns.csvDelimiter()));
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    public record StatementLayoutWriteRequest(
            @NotBlank @Size(max = 200) String dateColumn,

            @NotEmpty @Size(max = 5) List<@NotBlank @Size(max = 200) String> descriptionColumns,

            @Nullable @Size(max = 200) String refColumn,
            @Nullable @Size(max = 200) String balanceColumn,
            @Nullable @Size(max = 200) String debitColumn,
            @Nullable @Size(max = 200) String creditColumn,
            @Nullable @Size(max = 200) String amountColumn,
            @NotNull StatementColumns.DateFormat dateFormat,
            @NotNull StatementColumns.ThousandsSeparator thousandsSeparator,
            @NotNull StatementColumns.CsvDelimiter csvDelimiter) {}

    public record StatementLayoutView(
            String dateColumn,
            List<String> descriptionColumns,
            @Nullable String refColumn,
            @Nullable String balanceColumn,
            @Nullable String debitColumn,
            @Nullable String creditColumn,
            @Nullable String amountColumn,
            StatementColumns.DateFormat dateFormat,
            StatementColumns.ThousandsSeparator thousandsSeparator,
            StatementColumns.CsvDelimiter csvDelimiter) {}
}
