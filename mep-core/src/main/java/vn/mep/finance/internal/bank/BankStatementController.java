package vn.mep.finance.internal.bank;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SheetReader;
import vn.mep.platform.kernel.SortableBy;

/**
 * Sao kê ngân hàng và đối chiếu ({@code /api/bank-statements}, ADR 0037). Quyền kiểm ở {@link BankStatementService}; khớp, bỏ qua
 * và bỏ khớp một dòng cần {@code If-Match} lấy từ {@code GET} dòng đó.
 */
@RestController
@Profile("api")
@RequestMapping("/api/bank-statements")
public class BankStatementController {

    private static final String BASE_PATH = "/api/bank-statements";

    static final String XLSX_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    /** Số giao dịch trả về khi đọc thử tệp. */
    private static final int PREVIEW_LINES = 20;

    private final BankStatementService service;
    private final BankStatementFileService files;
    private final BankAutoMatchService autoMatch;

    BankStatementController(
            BankStatementService service, BankStatementFileService files, BankAutoMatchService autoMatch) {
        this.service = service;
        this.files = files;
        this.autoMatch = autoMatch;
    }

    @GetMapping
    public PageResult<BankStatementView> list(
            @RequestParam(required = false) @Nullable UUID cashAccountId,
            @SortableBy(
                            value = {"periodFrom", "statementNo", "createdAt"},
                            defaultSort = "periodFrom,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(cashAccountId, pageQuery.toPageable()))
                .map(statement -> view(statement, service.counts(statement.requireId())));
    }

    @GetMapping("/{id}")
    public BankStatementView get(@PathVariable UUID id) {
        return view(service.get(id), service.counts(id));
    }

    /** Nhập sao kê; phản hồi mang số dòng, tất cả còn chưa xử lý. */
    @PostMapping
    public ResponseEntity<BankStatementView> importStatement(@Valid @RequestBody BankStatementImportRequest request) {
        BankStatement statement = service.importStatement(new BankStatementImport(
                request.cashAccountId(),
                request.statementNo().strip(),
                request.periodFrom(),
                request.periodTo(),
                request.openingBalance(),
                request.closingBalance(),
                request.lines().stream()
                        .map(line -> new BankStatementImport.Line(
                                line.txDate(),
                                line.direction(),
                                line.amount(),
                                line.description().strip(),
                                blankToNull(line.bankRef())))
                        .toList(),
                null,
                BankStatementImport.Source.TYPED));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + statement.requireId()))
                .body(view(
                        statement,
                        new BankStatementService.StatusCounts(request.lines().size(), 0, 0)));
    }

    /**
     * Đọc thử tệp sao kê theo mẫu của quỹ, không ghi gì. Thân là tệp thô, tối đa 1 MiB; tệp sai vẫn 200, chỗ sai nằm ở {@code errors}.
     */
    @PostMapping(
            path = "/file-preview",
            consumes = {"text/csv", XLSX_TYPE})
    public BankStatementFilePreview previewFile(
            @RequestParam UUID cashAccountId,
            @RequestHeader(name = HttpHeaders.CONTENT_TYPE) String contentType,
            @RequestBody byte[] body) {
        StatementFileReader.Result result = files.preview(cashAccountId, file(contentType, body));
        StatementFileReader.Balances balances =
                result.balances().isEmpty() ? null : result.balances().get(0);
        return new BankStatementFilePreview(
                result.transactions().size(),
                result.skippedRows(),
                result.total(BankDirection.IN),
                result.total(BankDirection.OUT),
                balances == null ? null : balances.opening(),
                balances == null ? null : balances.closing(),
                result.transactions().stream()
                        .limit(PREVIEW_LINES)
                        .map(transaction -> new BankStatementFileLine(
                                transaction.row(),
                                transaction.line().txDate(),
                                transaction.line().direction(),
                                transaction.line().amount(),
                                transaction.line().description(),
                                transaction.line().bankRef(),
                                transaction.balance()))
                        .toList(),
                result.problems().stream()
                        .map(BankStatementFileService::violation)
                        .toList());
    }

    /** Nạp sao kê từ tệp. Số dư đầu và cuối chỉ cần gửi khi mẫu của quỹ không có cột số dư. */
    @PostMapping(
            path = "/from-file",
            consumes = {"text/csv", XLSX_TYPE})
    public ResponseEntity<BankStatementView> importFile(
            @RequestParam UUID cashAccountId,
            @RequestParam @NotBlank @Size(max = 50) String statementNo,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate periodFrom,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate periodTo,
            @RequestParam(required = false) @Nullable BigDecimal openingBalance,
            @RequestParam(required = false) @Nullable BigDecimal closingBalance,
            @RequestHeader(name = HttpHeaders.CONTENT_TYPE) String contentType,
            @RequestBody byte[] body) {
        BankStatementFileService.Imported imported = files.importFile(
                new BankStatementFileService.FileHeader(
                        cashAccountId, statementNo.strip(), periodFrom, periodTo, openingBalance, closingBalance),
                file(contentType, body));
        return ResponseEntity.created(
                        URI.create(BASE_PATH + "/" + imported.statement().requireId()))
                .body(view(imported.statement(), new BankStatementService.StatusCounts(imported.lineCount(), 0, 0)));
    }

    /** Tự khớp các dòng chưa xử lý có dấu hiệu chắc chắn; trả lý do của từng dòng còn lại. */
    @PostMapping("/{id}/auto-match")
    public BankAutoMatchView autoMatch(@PathVariable UUID id) {
        BankAutoMatchService.Result result = autoMatch.autoMatch(id);
        return new BankAutoMatchView(
                result.matched(),
                result.remaining().stream()
                        .map(line -> new BankAutoMatchRemaining(line.lineId(), line.lineNo(), line.reason()))
                        .toList());
    }

    @GetMapping("/{id}/lines")
    public PageResult<BankStatementLineView> lines(
            @PathVariable UUID id,
            @RequestParam(required = false) @Nullable BankMatchStatus status,
            @SortableBy(
                            value = {"lineNo", "txDate", "amount"},
                            defaultSort = "lineNo,asc")
                    PageQuery pageQuery) {
        Page<BankStatementLine> page = service.linesOf(id, status, pageQuery.toPageable());
        Map<UUID, String> numbers = service.matchedNumbers(page.getContent());
        return PageResult.of(page).map(line -> lineView(line, numbers));
    }

    @GetMapping("/{id}/lines/{lineId}")
    public ResponseEntity<BankStatementLineView> line(@PathVariable UUID id, @PathVariable UUID lineId) {
        BankStatementLine line = service.line(id, lineId);
        return withETag(line);
    }

    @GetMapping("/{id}/lines/{lineId}/suggestions")
    public List<BankMatchSuggestionView> suggestions(@PathVariable UUID id, @PathVariable UUID lineId) {
        return service.suggestions(id, lineId).stream()
                .map(suggestion -> new BankMatchSuggestionView(
                        suggestion.docType(),
                        suggestion.docId(),
                        suggestion.docNo(),
                        suggestion.docDate(),
                        suggestion.amount(),
                        suggestion.description(),
                        suggestion.reversed()))
                .toList();
    }

    @PostMapping("/{id}/lines/{lineId}/match")
    public ResponseEntity<BankStatementLineView> match(
            @PathVariable UUID id,
            @PathVariable UUID lineId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody BankMatchRequest request) {
        BankStatementLine line = service.match(id, lineId, ETags.parseIfMatch(ifMatch), request.docId());
        return withETag(line);
    }

    @PostMapping("/{id}/lines/{lineId}/ignore")
    public ResponseEntity<BankStatementLineView> ignore(
            @PathVariable UUID id,
            @PathVariable UUID lineId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody BankIgnoreRequest request) {
        BankStatementLine line = service.ignore(
                id, lineId, ETags.parseIfMatch(ifMatch), request.reason().strip());
        return withETag(line);
    }

    /** Đưa dòng đã khớp hoặc đã bỏ qua về chưa xử lý. */
    @PostMapping("/{id}/lines/{lineId}/reset")
    public ResponseEntity<BankStatementLineView> reset(
            @PathVariable UUID id,
            @PathVariable UUID lineId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        BankStatementLine line = service.reset(id, lineId, ETags.parseIfMatch(ifMatch));
        return withETag(line);
    }

    private static BankStatementView view(BankStatement statement, BankStatementService.StatusCounts counts) {
        return new BankStatementView(
                statement.requireId(),
                statement.getCashAccountId(),
                statement.getStatementNo(),
                statement.getPeriodFrom(),
                statement.getPeriodTo(),
                statement.getOpeningBalance(),
                statement.getClosingBalance(),
                counts.total(),
                counts.unmatched(),
                counts.matched(),
                counts.ignored(),
                counts.unmatched() == 0);
    }

    private ResponseEntity<BankStatementLineView> withETag(BankStatementLine line) {
        return ResponseEntity.ok().eTag(ETags.of(line)).body(lineView(line, service.matchedNumbers(List.of(line))));
    }

    private static BankStatementLineView lineView(BankStatementLine line, Map<UUID, String> numbers) {
        UUID docId = line.getMatchedDocId();
        return new BankStatementLineView(
                line.requireId(),
                line.getStatementId(),
                line.getLineNo(),
                line.getTxDate(),
                line.getDirection(),
                line.getAmount(),
                line.getDescription(),
                line.getBankRef(),
                line.getMatchStatus(),
                line.getMatchedDocType(),
                docId,
                docId == null ? null : numbers.get(docId),
                line.getMatchMethod(),
                line.getMatchedAt(),
                line.getMatchedBy(),
                line.getIgnoreReason());
    }

    private static BankStatementFileService.StatementFile file(String contentType, byte[] body) {
        boolean xlsx = MediaType.parseMediaType(XLSX_TYPE).equalsTypeAndSubtype(MediaType.parseMediaType(contentType));
        return new BankStatementFileService.StatementFile(
                body, xlsx ? SheetReader.Format.XLSX : SheetReader.Format.CSV);
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    public record BankStatementImportRequest(
            @NotNull UUID cashAccountId,
            @NotBlank @Size(max = 50) String statementNo,
            @NotNull LocalDate periodFrom,
            @NotNull LocalDate periodTo,
            @NotNull BigDecimal openingBalance,
            @NotNull BigDecimal closingBalance,

            @NotEmpty @Size(max = BankStatementImporter.MAX_LINES)
            List<@Valid @NotNull BankStatementLineRequest> lines) {}

    public record BankStatementLineRequest(
            @NotNull LocalDate txDate,
            @NotNull BankDirection direction,
            @NotNull BigDecimal amount,
            @NotBlank @Size(max = 1000) String description,
            @Nullable @Size(max = 100) String bankRef) {}

    public record BankMatchRequest(@NotNull UUID docId) {}

    public record BankIgnoreRequest(
            @NotBlank @Size(max = 500) String reason) {}

    public record BankStatementView(
            UUID id,
            UUID cashAccountId,
            String statementNo,
            LocalDate periodFrom,
            LocalDate periodTo,
            BigDecimal openingBalance,
            BigDecimal closingBalance,
            long lineCount,
            long unmatchedCount,
            long matchedCount,
            long ignoredCount,
            boolean reconciled) {}

    public record BankStatementLineView(
            UUID id,
            UUID statementId,
            int lineNo,
            LocalDate txDate,
            BankDirection direction,
            BigDecimal amount,
            String description,
            @Nullable String bankRef,
            BankMatchStatus matchStatus,
            @Nullable BankMatchDocType matchedDocType,
            @Nullable UUID matchedDocId,
            @Nullable String matchedDocNo,
            @Nullable BankMatchMethod matchMethod,
            @Nullable Instant matchedAt,
            @Nullable UUID matchedBy,
            @Nullable String ignoreReason) {}

    /** Kết quả đọc thử: tổng của cả tệp, {@code lines} chỉ là các giao dịch đầu. */
    public record BankStatementFilePreview(
            int transactionCount,
            int skippedRows,
            BigDecimal totalIn,
            BigDecimal totalOut,
            @Nullable BigDecimal openingBalance,
            @Nullable BigDecimal closingBalance,
            List<BankStatementFileLine> lines,
            List<FieldViolation> errors) {}

    public record BankStatementFileLine(
            int row,
            LocalDate txDate,
            BankDirection direction,
            BigDecimal amount,
            String description,
            @Nullable String bankRef,
            @Nullable BigDecimal balance) {}

    public record BankAutoMatchView(int matched, List<BankAutoMatchRemaining> remaining) {}

    public record BankAutoMatchRemaining(UUID lineId, int lineNo, AutoMatchReason reason) {}

    public record BankMatchSuggestionView(
            BankMatchDocType docType,
            UUID docId,
            @Nullable String docNo,
            LocalDate docDate,
            BigDecimal amount,
            String description,
            boolean reversed) {}
}
