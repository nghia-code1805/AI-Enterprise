package vn.mep.finance.internal.bank;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * Sao kê ngân hàng và đối chiếu (ADR 0037): nhập sao kê của một tài khoản ngân hàng, khớp một–một từng dòng với phiếu thu (tiền
 * vào) hoặc phiếu chi (tiền ra) đã duyệt của cùng quỹ và cùng số tiền, bỏ qua dòng ngoài hệ thống kèm lý do, bỏ khớp. Không tạo
 * bút toán và không đổi phiếu: kế toán lập phiếu kế toán cho dòng bỏ qua (phí, lãi) nếu cần ghi sổ.
 */
@Service
public class BankStatementService {

    static final String LOCK = "fin.bank_statement";

    static final String MATCH_LOCK = "fin.bank_statement_line.match";

    static final String TOPIC = "fin.bank_statement";

    /** Số dòng tối đa của một sao kê nhập qua API (thân yêu cầu tối đa 1 MiB, ADR 0014). */
    static final int MAX_LINES = 2000;

    private static final int SUGGESTION_LIMIT = 10;

    private final BankStatementRepository statements;
    private final BankStatementLineRepository lines;
    private final CashAccountRepository cashAccounts;
    private final FinanceLocks locks;
    private final PlatformApi platform;
    private final JdbcClient jdbc;
    private final Clock clock;

    BankStatementService(
            BankStatementRepository statements,
            BankStatementLineRepository lines,
            CashAccountRepository cashAccounts,
            FinanceLocks locks,
            PlatformApi platform,
            JdbcClient jdbc,
            Clock clock) {
        this.statements = statements;
        this.lines = lines;
        this.cashAccounts = cashAccounts;
        this.locks = locks;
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
                request.closingBalance()));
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
        BankMatchDocType docType = line.getDirection().docType();
        return jdbc.sql("select d.id, d.doc_no, d.doc_date, d.amount, d.description from " + docType.table() + " d"
                        + " where d.cash_account_id = :cash and d.amount = :amount and d.status in ('APPROVED', 'POSTED')"
                        + " and not exists (select 1 from fin.bank_statement_line l where l.matched_doc_type = :type"
                        + " and l.matched_doc_id = d.id)"
                        + " order by abs(d.doc_date - cast(:txDate as date)), d.doc_date, d.id limit "
                        + SUGGESTION_LIMIT)
                .param("cash", statement.getCashAccountId())
                .param("amount", line.getAmount())
                .param("type", docType.name())
                .param("txDate", line.getTxDate())
                .query((rs, i) -> new MatchSuggestion(
                        docType,
                        rs.getObject("id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getObject("doc_date", LocalDate.class),
                        rs.getBigDecimal("amount"),
                        Objects.requireNonNull(rs.getString("description"))))
                .list();
    }

    /**
     * Khớp một dòng chưa xử lý với phiếu thu (dòng tiền vào) hoặc phiếu chi (tiền ra): cùng quỹ, cùng số tiền, phiếu đã duyệt và
     * chưa khớp dòng nào khác.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT}, {@code MATCH_INVALID}
     */
    @PreAuthorize("hasAuthority('finance.bank-statement:update')")
    @Transactional
    public BankStatementLine match(UUID statementId, UUID lineId, long expectedVersion, UUID docId) {
        locks.lock(MATCH_LOCK);
        BankStatement statement = get(statementId);
        requireDocumentRead(lines.findByIdAndStatementId(lineId, statementId)
                .orElseThrow(() -> notFound("dòng sao kê", lineId))
                .getDirection());
        BankStatementLine line = lockedLine(statementId, lineId, expectedVersion);
        requireUnmatched(line, "khớp");
        BankMatchDocType docType = line.getDirection().docType();
        String label = docType == BankMatchDocType.RECEIPT ? "Phiếu thu" : "Phiếu chi";
        String lowerLabel = docType == BankMatchDocType.RECEIPT ? "phiếu thu" : "phiếu chi";
        DocRow doc = jdbc.sql(
                        "select cash_account_id, amount, status from " + docType.table() + " where id = :id for share")
                .param("id", docId)
                .query((rs, i) -> new DocRow(
                        rs.getObject("cash_account_id", UUID.class),
                        rs.getBigDecimal("amount"),
                        Objects.requireNonNull(rs.getString("status"))))
                .optional()
                .orElseThrow(() -> new BusinessException(
                        FinanceErrorCode.MATCH_INVALID, lowerLabel + " " + docId + " không có trong doanh nghiệp"));
        if (!doc.cashAccountId().equals(statement.getCashAccountId())) {
            throw new BusinessException(
                    FinanceErrorCode.MATCH_INVALID, label + " thuộc quỹ khác với tài khoản ngân hàng của sao kê");
        }
        if (!"APPROVED".equals(doc.status()) && !"POSTED".equals(doc.status())) {
            throw new BusinessException(
                    FinanceErrorCode.MATCH_INVALID, label + " chưa được duyệt nên chưa khớp được với sao kê");
        }
        if (doc.amount().compareTo(line.getAmount()) != 0) {
            throw new BusinessException(
                    FinanceErrorCode.MATCH_INVALID,
                    "Số tiền " + lowerLabel + " (" + doc.amount().toPlainString() + ") khác số tiền dòng sao kê ("
                            + line.getAmount().toPlainString() + ")");
        }
        if (lines.existsByMatchedDocTypeAndMatchedDocId(docType, docId)) {
            throw new BusinessException(
                    FinanceErrorCode.MATCH_INVALID, label + " đã được khớp với một dòng sao kê khác");
        }
        line.match(docType, docId, CurrentUser.require().userId(), Instant.now(clock));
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

    /**
     * Gợi ý và khớp cho thấy số chứng từ, ngày, số tiền và diễn giải của phiếu, nên người gọi phải được xem loại phiếu đó
     * ({@code finance.receipt:read} cho dòng tiền vào, {@code finance.payment:read} cho dòng tiền ra); hai quyền này không cần MFA.
     */
    private static void requireDocumentRead(BankDirection direction) {
        String permission = direction == BankDirection.IN ? "finance.receipt:read" : "finance.payment:read";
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

    private record DocRow(UUID cashAccountId, BigDecimal amount, String status) {}
}
