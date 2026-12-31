package vn.mep.finance.internal.bank;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.finance.internal.FinanceLocks;
import vn.mep.finance.internal.cash.CashScopes;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.TextSearch;

/**
 * Sao kê ngân hàng và đối chiếu (ADR 0037): nhập sao kê của một tài khoản ngân hàng, khớp từng dòng với phiếu thu (tiền vào) hoặc
 * phiếu chi (tiền ra) đã duyệt của cùng quỹ và cùng số tiền (phiếu chi lương nhận nhiều dòng), bỏ qua dòng ngoài hệ thống kèm lý do, bỏ khớp. Không tạo
 * bút toán và không đổi phiếu: kế toán lập phiếu kế toán cho dòng bỏ qua (phí, lãi) nếu cần ghi sổ.
 */
@Service
public class BankStatementService {

    static final String TOPIC = "fin.bank_statement";

    private static final String READ = "finance.bank-statement:read";
    private static final String CREATE = "finance.bank-statement:create";
    private static final String UPDATE = "finance.bank-statement:update";
    private static final String CASH_ACCOUNT = "cashAccountId";

    private static final int SUGGESTION_LIMIT = 10;

    private final BankStatementImporter importer;
    private final BankStatementRepository statements;
    private final BankStatementLineRepository lines;
    private final CashScopes scopes;
    private final FinanceLocks locks;
    private final MatchableDocuments documents;
    private final PlatformApi platform;
    private final JdbcClient jdbc;
    private final Clock clock;

    BankStatementService(
            BankStatementImporter importer,
            BankStatementRepository statements,
            BankStatementLineRepository lines,
            CashScopes scopes,
            FinanceLocks locks,
            MatchableDocuments documents,
            PlatformApi platform,
            JdbcClient jdbc,
            Clock clock) {
        this.importer = importer;
        this.statements = statements;
        this.lines = lines;
        this.scopes = scopes;
        this.locks = locks;
        this.documents = documents;
        this.platform = platform;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Số dòng theo trạng thái đối chiếu của một sao kê. */
    public record StatusCounts(long unmatched, long matched, long ignored) {

        public long total() {
            return unmatched + matched + ignored;
        }
    }

    /** Sao kê của doanh nghiệp, lọc theo tài khoản ngân hàng nếu có. */
    @PreAuthorize("hasAuthority('finance.bank-statement:read')")
    @Transactional(readOnly = true)
    public Page<BankStatement> page(@Nullable UUID cashAccountId, Pageable pageable) {
        return statements.findAll(
                scopes.<BankStatement>in(READ, CASH_ACCOUNT).and(TextSearch.equal(CASH_ACCOUNT, cashAccountId)),
                pageable);
    }

    @PreAuthorize("hasAuthority('finance.bank-statement:read')")
    @Transactional(readOnly = true)
    public BankStatement get(UUID id) {
        return statements
                .findById(id)
                .filter(statement ->
                        scopes.visible(READ, statement.getCashAccountId()).isPresent())
                .orElseThrow(() -> notFound("sao kê", id));
    }

    /** Nạp để đối chiếu: quyền sửa phải có hiệu lực ở đơn vị giữ quỹ. */
    BankStatement writable(UUID id) {
        BankStatement statement = statements.findById(id).orElseThrow(() -> notFound("sao kê", id));
        scopes.requireWrite(UPDATE, statement.getCashAccountId());
        return statement;
    }

    /** Số dòng theo trạng thái đối chiếu của sao kê {@code id}. */
    @PreAuthorize("hasAuthority('finance.bank-statement:read')")
    @Transactional(readOnly = true)
    public StatusCounts counts(UUID id) {
        get(id);
        Map<BankMatchStatus, Long> byStatus = new EnumMap<>(BankMatchStatus.class);
        for (Object[] row : lines.countByStatus(id)) {
            byStatus.put((BankMatchStatus) row[0], (Long) row[1]);
        }
        return new StatusCounts(
                byStatus.getOrDefault(BankMatchStatus.UNMATCHED, 0L),
                byStatus.getOrDefault(BankMatchStatus.MATCHED, 0L),
                byStatus.getOrDefault(BankMatchStatus.IGNORED, 0L));
    }

    @PreAuthorize("hasAuthority('finance.bank-statement:read')")
    @Transactional(readOnly = true)
    public Page<BankStatementLine> linesOf(UUID statementId, @Nullable BankMatchStatus status, Pageable pageable) {
        get(statementId);
        return status == null
                ? lines.findByStatementId(statementId, pageable)
                : lines.findByStatementIdAndMatchStatus(statementId, status, pageable);
    }

    @PreAuthorize("hasAuthority('finance.bank-statement:read')")
    @Transactional(readOnly = true)
    public BankStatementLine line(UUID statementId, UUID lineId) {
        get(statementId);
        return lines.findByIdAndStatementId(lineId, statementId).orElseThrow(() -> notFound("dòng sao kê", lineId));
    }

    /** Số chứng từ mà các dòng đã khớp tới, theo id chứng từ; dòng chưa khớp thì không có. */
    @PreAuthorize("hasAuthority('finance.bank-statement:read')")
    @Transactional(readOnly = true)
    public Map<UUID, String> matchedNumbers(Collection<BankStatementLine> of) {
        Map<BankMatchDocType, List<UUID>> byType = new EnumMap<>(BankMatchDocType.class);
        for (BankStatementLine line : of) {
            BankMatchDocType type = line.getMatchedDocType();
            UUID docId = line.getMatchedDocId();
            if (type != null && docId != null) {
                byType.computeIfAbsent(type, key -> new ArrayList<>()).add(docId);
            }
        }
        Map<UUID, String> numbers = new HashMap<>();
        byType.forEach((type, ids) -> numbers.putAll(documents.numbers(type, ids)));
        return numbers;
    }

    /**
     * Nhập một sao kê. Tài khoản ngân hàng phải là quỹ loại {@code BANK} đang dùng; số dư cuối phải bằng số dư đầu cộng tiền vào
     * trừ tiền ra; số hiệu sao kê và số tham chiếu của ngân hàng không trùng sao kê đã nhập của cùng tài khoản.
     *
     * @throws BusinessException {@code REFERENCE_INVALID}, {@code VALIDATION}, {@code STATEMENT_INVALID},
     *     {@code STATEMENT_DUPLICATE}
     */
    @PreAuthorize("hasAuthority('finance.bank-statement:create')")
    @Transactional
    public BankStatement importStatement(BankStatementImport request) {
        scopes.requireWrite(CREATE, request.cashAccountId());
        return importer.importStatement(request);
    }

    /** Gợi ý phiếu khớp cho một dòng chưa xử lý: ngày chứng từ gần ngày giao dịch nhất đứng trước. */
    @PreAuthorize("hasAuthority('finance.bank-statement:read')")
    @Transactional(readOnly = true)
    public List<MatchSuggestion> suggestions(UUID statementId, UUID lineId) {
        BankStatement statement = get(statementId);
        BankStatementLine line = line(statementId, lineId);
        List<BankMatchDocType> readable = readableTypes(line.getDirection());
        if (line.getMatchStatus() != BankMatchStatus.UNMATCHED) {
            return List.of();
        }
        Set<String> numbers = DocumentNumbers.in(line.getDescription());
        return readable.stream()
                .flatMap(type ->
                        documents
                                .candidates(type, statement.getCashAccountId(), line.getAmount(), line.getTxDate())
                                .stream())
                .filter(document -> isPlausible(document, line, numbers))
                .sorted(Comparator.comparingLong(
                        document -> Math.abs(ChronoUnit.DAYS.between(document.docDate(), line.getTxDate()))))
                .limit(SUGGESTION_LIMIT)
                .map(document -> new MatchSuggestion(
                        document.type(),
                        document.id(),
                        document.docNo(),
                        document.docDate(),
                        document.amount(),
                        document.description(),
                        document.reversed()))
                .toList();
    }

    /**
     * Phiếu nhận nhiều dòng thì dòng nào nhỏ hơn cũng vừa, kể cả dòng phí: chỉ gợi ý khi số tiền đúng bằng phần còn lại, phiếu đã có dòng
     * khớp, hoặc nội dung có số phiếu.
     */
    private static boolean isPlausible(
            MatchableDocuments.Document document, BankStatementLine line, Set<String> numbers) {
        return !document.shared()
                || document.remaining().compareTo(line.getAmount()) == 0
                || document.matched().signum() > 0
                || document.isNamedIn(numbers);
    }

    /**
     * Khớp một dòng chưa xử lý với phiếu thu hoặc phiếu chi đảo (dòng tiền vào), phiếu chi, lệnh chuyển tiền hoặc phiếu thu đảo (tiền ra): cùng quỹ, cùng số tiền, phiếu đã duyệt và
     * chưa khớp dòng nào khác. Phiếu chi lương, tạm ứng nhận nhiều dòng miễn tổng không vượt số tiền phiếu.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT}, {@code MATCH_INVALID}
     */
    @PreAuthorize("hasAuthority('finance.bank-statement:update')")
    @Transactional
    public BankStatementLine match(UUID statementId, UUID lineId, long expectedVersion, UUID docId) {
        locks.lock(FinanceLocks.BANK_SETTLEMENT);
        BankStatement statement = writable(statementId);
        List<BankMatchDocType> readable = readableTypes(lines.findByIdAndStatementId(lineId, statementId)
                .orElseThrow(() -> notFound("dòng sao kê", lineId))
                .getDirection());
        BankStatementLine line = lockedLine(statementId, lineId, expectedVersion);
        requireUnmatched(line, "khớp");
        MatchableDocuments.Document document = readable.stream()
                .flatMap(type -> documents.find(type, docId).stream())
                .findFirst()
                .orElseThrow(() -> missing(line.getDirection(), readable, docId));
        AutoMatchReason problem = document.problem(statement.getCashAccountId(), line.getAmount());
        if (problem != null) {
            throw new BusinessException(FinanceErrorCode.MATCH_INVALID, explain(problem, document, line));
        }
        line.match(
                document.type(),
                docId,
                document.shared(),
                BankMatchMethod.MANUAL,
                CurrentUser.require().userId(),
                Instant.now(clock));
        BankStatementLine saved = lines.saveAndFlush(line);
        platform.notifyChange(TOPIC, statementId);
        return saved;
    }

    /**
     * Bỏ qua một dòng chưa xử lý (phí, lãi, giao dịch ngoài hệ thống), ghi lý do.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT}, {@code MATCH_INVALID}
     */
    @PreAuthorize("hasAuthority('finance.bank-statement:update')")
    @Transactional
    public BankStatementLine ignore(UUID statementId, UUID lineId, long expectedVersion, String reason) {
        if (reason.length() < 10 || reason.length() > 500) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Lý do bỏ qua không hợp lệ.",
                    List.of(new FieldViolation("reason", "Lý do phải dài từ 10 đến 500 ký tự.")));
        }
        writable(statementId);
        BankStatementLine line = lockedLine(statementId, lineId, expectedVersion);
        requireUnmatched(line, "bỏ qua");
        line.ignore(reason, CurrentUser.require().userId(), Instant.now(clock));
        BankStatementLine saved = lines.saveAndFlush(line);
        platform.notifyChange(TOPIC, statementId);
        return saved;
    }

    /**
     * Đưa dòng đã khớp hoặc đã bỏ qua về chưa xử lý.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT}, {@code MATCH_INVALID}
     */
    @PreAuthorize("hasAuthority('finance.bank-statement:update')")
    @Transactional
    public BankStatementLine reset(UUID statementId, UUID lineId, long expectedVersion) {
        writable(statementId);
        BankStatementLine line = lockedLine(statementId, lineId, expectedVersion);
        if (line.getMatchStatus() == BankMatchStatus.UNMATCHED) {
            throw new BusinessException(FinanceErrorCode.MATCH_INVALID, "Dòng sao kê chưa được khớp hay bỏ qua");
        }
        line.reset();
        BankStatementLine saved = lines.saveAndFlush(line);
        platform.notifyChange(TOPIC, statementId);
        return saved;
    }

    private static String explain(
            AutoMatchReason problem, MatchableDocuments.Document document, BankStatementLine line) {
        String label = document.type().label();
        return switch (problem) {
            case OTHER_CASH_ACCOUNT -> "Quỹ của " + label + " khác với tài khoản ngân hàng của sao kê";
            case NOT_APPROVED ->
                document.type() == BankMatchDocType.TRANSFER_ORDER
                        ? "Lệnh chuyển tiền chưa xuất tệp hoặc đã hủy nên chưa khớp được với sao kê"
                        : "Chưa duyệt " + label + " nên chưa khớp được với sao kê";
            case ALREADY_MATCHED ->
                document.settledElsewhere()
                        ? (document.type() == BankMatchDocType.TRANSFER_ORDER
                                ? "Trong lệnh có phiếu chi đã khớp riêng với sao kê"
                                : "Phiếu chi nằm trong lệnh " + document.orderCode() + " đã khớp với sao kê")
                        : "Dòng sao kê khác đã khớp " + label + " này";
            default ->
                document.shared()
                        ? "Số tiền dòng sao kê (" + line.getAmount().toPlainString() + ") vượt phần còn lại của "
                                + label + " (" + document.remaining().toPlainString() + ")"
                        : "Số tiền " + label + " (" + document.amount().toPlainString()
                                + ") khác số tiền dòng sao kê ("
                                + line.getAmount().toPlainString() + ")";
        };
    }

    /**
     * Loại chứng từ khớp được với chiều này mà người gọi được xem: gợi ý và khớp cho thấy số chứng từ, ngày, số tiền và diễn giải của phiếu
     * ({@code finance.receipt:read}, {@code finance.payment:read}; hai quyền này không cần MFA).
     *
     * @throws AccessDeniedException khi không xem được loại nào
     */
    private static List<BankMatchDocType> readableTypes(BankDirection direction) {
        List<BankMatchDocType> readable = direction.docTypes().stream()
                .filter(type -> CurrentUser.require().hasPermission(type.readPermission()))
                .toList();
        if (readable.isEmpty()) {
            throw new AccessDeniedException("Thiếu quyền xem phiếu ứng với dòng sao kê");
        }
        return readable;
    }

    /** Phiếu không có trong các loại người gọi được xem; còn loại chưa xem được thì là thiếu quyền chứ không phải không có phiếu. */
    private static RuntimeException missing(BankDirection direction, List<BankMatchDocType> readable, UUID docId) {
        return readable.size() < direction.docTypes().size()
                ? new AccessDeniedException("Thiếu quyền xem phiếu " + docId)
                : new BusinessException(
                        FinanceErrorCode.MATCH_INVALID,
                        "Không có " + direction.docTypes().get(0).label() + " " + docId + " trong doanh nghiệp");
    }

    private BankStatementLine lockedLine(UUID statementId, UUID lineId, long expectedVersion) {
        BankStatementLine line =
                lines.findForUpdate(lineId, statementId).orElseThrow(() -> notFound("dòng sao kê", lineId));
        ETags.requireVersion(line, expectedVersion);
        return line;
    }

    private static void requireUnmatched(BankStatementLine line, String action) {
        if (line.getMatchStatus() != BankMatchStatus.UNMATCHED) {
            throw new BusinessException(
                    FinanceErrorCode.MATCH_INVALID,
                    "Dòng sao kê đã " + (line.getMatchStatus() == BankMatchStatus.MATCHED ? "khớp" : "bỏ qua")
                            + ": đưa về chưa xử lý trước khi " + action);
        }
    }

    /** Kiểm dạng nghiệp vụ của yêu cầu nhập: kỳ, số tiền VND nguyên, ngày trong kỳ, số dòng. */
    private static BusinessException notFound(String what, UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy " + what + " " + id);
    }
}
