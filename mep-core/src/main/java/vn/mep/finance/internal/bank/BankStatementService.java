package vn.mep.finance.internal.bank;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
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
import vn.mep.finance.internal.cash.CashAccount;
import vn.mep.finance.internal.cash.CashAccountRepository;
import vn.mep.finance.internal.cash.CashAccountStatus;
import vn.mep.finance.internal.cash.CashKind;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Sao kê ngân hàng và đối chiếu (ADR 0037): nhập sao kê của một tài khoản ngân hàng, khớp từng dòng với phiếu thu (tiền vào) hoặc
 * phiếu chi (tiền ra) đã duyệt của cùng quỹ và cùng số tiền (phiếu chi lương nhận nhiều dòng), bỏ qua dòng ngoài hệ thống kèm lý do, bỏ khớp. Không tạo
 * bút toán và không đổi phiếu: kế toán lập phiếu kế toán cho dòng bỏ qua (phí, lãi) nếu cần ghi sổ.
 */
@Service
public class BankStatementService {

    static final String LOCK = "fin.bank_statement";

    static final String TOPIC = "fin.bank_statement";

    /** Số dòng tối đa của một sao kê nhập qua API (thân yêu cầu tối đa 1 MiB, ADR 0014). */
    static final int MAX_LINES = 2000;

    private static final int SUGGESTION_LIMIT = 10;

    private final BankStatementRepository statements;
    private final BankStatementLineRepository lines;
    private final CashAccountRepository cashAccounts;
    private final FinanceLocks locks;
    private final MatchableDocuments documents;
    private final PlatformApi platform;
    private final JdbcClient jdbc;
    private final Clock clock;

    BankStatementService(
            BankStatementRepository statements,
            BankStatementLineRepository lines,
            CashAccountRepository cashAccounts,
            FinanceLocks locks,
            MatchableDocuments documents,
            PlatformApi platform,
            JdbcClient jdbc,
            Clock clock) {
        this.statements = statements;
        this.lines = lines;
        this.cashAccounts = cashAccounts;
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
        return cashAccountId == null
                ? statements.findAll(pageable)
                : statements.findByCashAccountId(cashAccountId, pageable);
    }

    @PreAuthorize("hasAuthority('finance.bank-statement:read')")
    @Transactional(readOnly = true)
    public BankStatement get(UUID id) {
        return statements.findById(id).orElseThrow(() -> notFound("sao kê", id));
    }

    /** Số dòng theo trạng thái đối chiếu của sao kê {@code id}. */
    @PreAuthorize("hasAuthority('finance.bank-statement:read')")
    @Transactional(readOnly = true)
    public StatusCounts counts(UUID id) {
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
        return lines.findByIdAndStatementId(lineId, statementId).orElseThrow(() -> notFound("dòng sao kê", lineId));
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
        locks.lock(LOCK);
        CashAccount cash = cashAccounts
                .findForShare(request.cashAccountId())
                .orElseThrow(() -> new BusinessException(
                        FinanceErrorCode.REFERENCE_INVALID, "Tài khoản ngân hàng không có trong doanh nghiệp"));
        if (cash.getKind() != CashKind.BANK || cash.getStatus() != CashAccountStatus.ACTIVE) {
            throw new BusinessException(
                    FinanceErrorCode.REFERENCE_INVALID,
                    "Sao kê chỉ nhập cho tài khoản ngân hàng đang dùng (quỹ \"" + cash.getName() + "\" không phải)");
        }
        validateShape(request);
        BigDecimal net = BigDecimal.ZERO;
        Set<String> refs = new HashSet<>();
        for (BankStatementImport.Line line : request.lines()) {
            net = line.direction() == BankDirection.IN ? net.add(line.amount()) : net.subtract(line.amount());
            String ref = line.bankRef();
            if (ref != null && !refs.add(ref)) {
                throw new BusinessException(
                        FinanceErrorCode.STATEMENT_INVALID,
                        "Số tham chiếu ngân hàng \"" + ref + "\" xuất hiện hai lần trong sao kê");
            }
        }
        BigDecimal expected = request.openingBalance().add(net);
        if (expected.compareTo(request.closingBalance()) != 0) {
            throw new BusinessException(
                    FinanceErrorCode.STATEMENT_INVALID,
                    "Số dư cuối kỳ " + request.closingBalance().toPlainString()
                            + " không khớp số dư đầu kỳ cộng tiền vào trừ tiền ra (" + expected.toPlainString() + ")");
        }
        if (request.fileSha256() != null) {
            requireNewFile(request, request.fileSha256());
        }
        if (statements.existsByCashAccountIdAndStatementNoIgnoreCase(request.cashAccountId(), request.statementNo())) {
            throw new BusinessException(
                    FinanceErrorCode.STATEMENT_DUPLICATE,
                    "Sao kê số \"" + request.statementNo() + "\" của tài khoản này đã được nhập");
        }
        if (!refs.isEmpty()) {
            List<String> known = jdbc.sql("""
                            select distinct l.bank_ref from fin.bank_statement_line l
                            join fin.bank_statement s on s.tenant_id = l.tenant_id and s.id = l.statement_id
                            where s.cash_account_id = :cash and l.bank_ref in (:refs)
                            order by l.bank_ref limit 5
                            """)
                    .param("cash", request.cashAccountId())
                    .param("refs", List.copyOf(refs))
                    .query(String.class)
                    .list();
            if (!known.isEmpty()) {
                throw new BusinessException(
                        FinanceErrorCode.STATEMENT_DUPLICATE,
                        "Giao dịch có số tham chiếu " + String.join(", ", known)
                                + " đã có ở sao kê đã nhập của tài khoản này");
            }
        }
        BankStatement statement = statements.saveAndFlush(new BankStatement(
                request.cashAccountId(),
                request.statementNo(),
                request.periodFrom(),
                request.periodTo(),
                request.openingBalance(),
                request.closingBalance(),
                request.fileSha256()));
        List<BankStatementLine> saved = new ArrayList<>(request.lines().size());
        int lineNo = 1;
        for (BankStatementImport.Line line : request.lines()) {
            saved.add(new BankStatementLine(
                    statement.requireId(),
                    lineNo++,
                    line.txDate(),
                    line.direction(),
                    line.amount(),
                    line.description(),
                    line.bankRef()));
        }
        lines.saveAllAndFlush(saved);
        platform.notifyChange(TOPIC, statement.requireId());
        return statement;
    }

    /**
     * Chống nạp trùng từ tệp. Dòng không có số tham chiếu thì không phân biệt được hai giao dịch giống nhau, nên chỉ cần một trong hai sao kê có
     * dòng như vậy là kỳ của chúng không được chồng nhau.
     */
    private void requireNewFile(BankStatementImport request, String fileSha256) {
        if (statements.existsByCashAccountIdAndFileSha256(request.cashAccountId(), fileSha256)) {
            throw new BusinessException(
                    FinanceErrorCode.STATEMENT_DUPLICATE, "Tệp này đã được nạp cho tài khoản ngân hàng này");
        }
        boolean missingRef = request.lines().stream().anyMatch(line -> line.bankRef() == null);
        jdbc.sql("""
                        select s.statement_no from fin.bank_statement s
                        where s.cash_account_id = :cash and s.period_from <= :to and s.period_to >= :from
                          and (:missingRef or exists (select 1 from fin.bank_statement_line l
                               where l.tenant_id = s.tenant_id and l.statement_id = s.id and l.bank_ref is null))
                        order by s.period_from limit 1
                        """)
                .param("cash", request.cashAccountId())
                .param("from", request.periodFrom())
                .param("to", request.periodTo())
                .param("missingRef", missingRef)
                .query(String.class)
                .optional()
                .ifPresent(overlapping -> {
                    throw new BusinessException(
                            FinanceErrorCode.STATEMENT_DUPLICATE,
                            "Kỳ của tệp chồng lên sao kê \"" + overlapping
                                    + "\" mà có giao dịch thiếu số tham chiếu nên không biết giao dịch nào đã nhập. Xuất lại tệp với"
                                    + " kỳ nối tiếp.");
                });
    }

    /** Gợi ý phiếu khớp cho một dòng chưa xử lý: ngày chứng từ gần ngày giao dịch nhất đứng trước. */
    @PreAuthorize("hasAuthority('finance.bank-statement:read')")
    @Transactional(readOnly = true)
    public List<MatchSuggestion> suggestions(UUID statementId, UUID lineId) {
        BankStatement statement = get(statementId);
        BankStatementLine line = line(statementId, lineId);
        requireDocumentRead(line.getDirection());
        if (line.getMatchStatus() != BankMatchStatus.UNMATCHED) {
            return List.of();
        }
        Set<String> numbers = DocumentNumbers.in(line.getDescription());
        return line.getDirection().docTypes().stream()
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
                        document.description()))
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
                || numbers.contains(document.docNo());
    }

    /**
     * Khớp một dòng chưa xử lý với phiếu thu (dòng tiền vào), phiếu chi hoặc lệnh chuyển tiền (tiền ra): cùng quỹ, cùng số tiền, phiếu đã duyệt và
     * chưa khớp dòng nào khác. Phiếu chi lương, tạm ứng nhận nhiều dòng miễn tổng không vượt số tiền phiếu.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT}, {@code MATCH_INVALID}
     */
    @PreAuthorize("hasAuthority('finance.bank-statement:update')")
    @Transactional
    public BankStatementLine match(UUID statementId, UUID lineId, long expectedVersion, UUID docId) {
        locks.lock(FinanceLocks.BANK_SETTLEMENT);
        BankStatement statement = get(statementId);
        requireDocumentRead(lines.findByIdAndStatementId(lineId, statementId)
                .orElseThrow(() -> notFound("dòng sao kê", lineId))
                .getDirection());
        BankStatementLine line = lockedLine(statementId, lineId, expectedVersion);
        requireUnmatched(line, "khớp");
        MatchableDocuments.Document document = line.getDirection().docTypes().stream()
                .flatMap(type -> documents.find(type, docId).stream())
                .findFirst()
                .orElseThrow(() -> new BusinessException(
                        FinanceErrorCode.MATCH_INVALID,
                        "Không có " + line.getDirection().docTypes().get(0).label() + " " + docId
                                + " trong doanh nghiệp"));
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
        get(statementId);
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
        get(statementId);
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

    /** Quyền xem loại phiếu ứng với chiều của dòng. */
    static String readPermission(BankDirection direction) {
        return direction == BankDirection.IN ? "finance.receipt:read" : "finance.payment:read";
    }

    /**
     * Gợi ý và khớp cho thấy số chứng từ, ngày, số tiền và diễn giải của phiếu, nên người gọi phải được xem loại phiếu đó
     * ({@code finance.receipt:read} cho dòng tiền vào, {@code finance.payment:read} cho dòng tiền ra); hai quyền này không cần MFA.
     */
    private static void requireDocumentRead(BankDirection direction) {
        String permission = readPermission(direction);
        if (!CurrentUser.require().hasPermission(permission)) {
            throw new AccessDeniedException("Thiếu quyền " + permission);
        }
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
    private static void validateShape(BankStatementImport request) {
        List<FieldViolation> violations = new ArrayList<>();
        if (request.periodFrom().isAfter(request.periodTo())) {
            violations.add(new FieldViolation("periodTo", "Ngày kết thúc kỳ phải không trước ngày bắt đầu."));
        }
        requireWhole("openingBalance", request.openingBalance(), violations);
        requireWhole("closingBalance", request.closingBalance(), violations);
        if (request.lines().isEmpty() || request.lines().size() > MAX_LINES) {
            violations.add(new FieldViolation("lines", "Sao kê phải có từ 1 đến " + MAX_LINES + " dòng."));
        }
        int index = 0;
        for (BankStatementImport.Line line : request.lines()) {
            String prefix = "lines[" + index++ + "].";
            if (line.amount().signum() <= 0) {
                violations.add(new FieldViolation(prefix + "amount", "Số tiền phải lớn hơn 0."));
            }
            requireWhole(prefix + "amount", line.amount(), violations);
            if (line.txDate().isBefore(request.periodFrom()) || line.txDate().isAfter(request.periodTo())) {
                violations.add(new FieldViolation(prefix + "txDate", "Ngày giao dịch nằm ngoài kỳ của sao kê."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Sao kê không hợp lệ.", violations);
        }
    }

    private static void requireWhole(String field, BigDecimal value, List<FieldViolation> violations) {
        if (value.stripTrailingZeros().scale() > 0) {
            violations.add(new FieldViolation(field, "Số tiền VND phải là số nguyên."));
        }
    }

    private static BusinessException notFound(String what, UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy " + what + " " + id);
    }
}
