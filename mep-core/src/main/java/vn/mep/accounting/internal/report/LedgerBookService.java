package vn.mep.accounting.internal.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.accounting.internal.report.LedgerBook.LedgerBookAccount;
import vn.mep.accounting.internal.report.LedgerBook.LedgerBookAmounts;
import vn.mep.accounting.internal.report.LedgerBook.LedgerBookLine;
import vn.mep.accounting.internal.report.LedgerBook.LedgerBookPartner;
import vn.mep.masterdata.LegalEntityInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CursorPage;
import vn.mep.platform.kernel.CursorQuery;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Lập sổ kế toán theo mẫu Thông tư 99 từ sổ cái lúc xem, không lưu bản (thiết kế GĐ 5 mục 10). Không ghi gì; mọi câu đọc của một sổ thấy cùng
 * một ảnh dữ liệu, nên cộng các dòng luôn khớp dòng tổng.
 */
@Service
public class LedgerBookService {

    /** Số dòng của một trang Nhật ký chung: cố định để Sổ Cái dẫn đúng trang mà không cần in Nhật ký chung trước. */
    static final int JOURNAL_PAGE_LINES = 30;

    private final LedgerBookReader reader;
    private final FinancialStatementReader statements;
    private final MasterDataApi masterData;
    private final PlatformApi platform;

    LedgerBookService(
            LedgerBookReader reader,
            FinancialStatementReader statements,
            MasterDataApi masterData,
            PlatformApi platform) {
        this.reader = reader;
        this.statements = statements;
        this.masterData = masterData;
        this.platform = platform;
    }

    /**
     * Điều kiện của một sổ.
     *
     * @param accountCode bắt buộc ở S03b, S38; S07a, S08, S31 không nêu thì lấy 111, 112, 131 hoặc 331; S03a, S06 không nhận
     * @param partnerId   bắt buộc ở S31, tùy chọn ở S38, mẫu khác không nhận
     */
    public record LedgerBookQuery(
            LedgerBookForm form,
            LocalDate from,
            LocalDate to,
            @Nullable String accountCode,
            @Nullable UUID partnerId) {}

    /**
     * @throws BusinessException {@code MEP-API-VALIDATION} khi khoảng ngày, tài khoản hoặc đối tượng không hợp với mẫu sổ
     */
    @PreAuthorize("hasAuthority('accounting.ledger-book:read')")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LedgerBook read(LedgerBookQuery query, CursorQuery page) {
        return build(query, page.after(), page.size());
    }

    /**
     * Cả sổ, cho việc xuất tệp.
     *
     * @throws BusinessException như {@link #read}, và {@code MEP-ACC-LEDGER-BOOK-TOO-LARGE} khi sổ có hơn {@code maxLines} dòng
     */
    @PreAuthorize("hasAuthority('accounting.ledger-book:export')")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LedgerBook readForExport(LedgerBookQuery query, int maxLines) {
        LedgerBook book = build(query, null, maxLines);
        if (book.lines().nextCursor() != null || book.lines().items().size() > maxLines) {
            throw new BusinessException(
                    AccountingErrorCode.LEDGER_BOOK_TOO_LARGE,
                    "Sổ có hơn " + maxLines + " dòng. Hãy chia nhỏ khoảng ngày"
                            + (maxLines < LedgerBookController.MAX_XLSX_LINES ? " hoặc xuất Excel." : "."));
        }
        return book;
    }

    private LedgerBook build(LedgerBookQuery query, @Nullable UUID after, int size) {
        LedgerBookForm form = query.form();
        LocalDate from = query.from();
        LocalDate to = query.to();
        Subject subject = subject(query);
        LedgerBookReader.Filter filter = new LedgerBookReader.Filter(
                subject.account() == null ? null : subject.account().code(),
                subject.partner() == null ? null : subject.partner().id());

        boolean twoSided = form == LedgerBookForm.S03B || form == LedgerBookForm.S06;
        List<LedgerBook.TrialBalanceRow> accounts =
                form == LedgerBookForm.S06 ? reader.trialBalance(from, to) : List.of();
        LedgerBookReader.Summary summary =
                form == LedgerBookForm.S06 ? total(accounts) : reader.summary(from, to, filter, twoSided);
        CursorPage<LedgerBookLine> lines = form == LedgerBookForm.S06
                ? new CursorPage<>(List.of(), null)
                : lines(query, filter, summary.opening().net(), after, size);
        boolean journal = form == LedgerBookForm.S03A;
        return new LedgerBook(
                form,
                form.formCode(),
                form.title(),
                platform.tenantName(),
                masterData.onlyLegalEntity().map(LegalEntityInfo::address).orElse(null),
                from,
                to,
                statements.allPeriodsClosed(from.getYear(), from.getMonthValue(), to.getMonthValue()),
                subject.account(),
                subject.partner(),
                journal ? null : summary.opening(),
                summary.turnover(),
                journal ? null : summary.closing(),
                journal ? reader.turnover(from.withDayOfYear(1), from.minusDays(1), filter) : null,
                form == LedgerBookForm.S03B ? reader.turnover(quarterStart(to), to, filter) : null,
                lines,
                accounts);
    }

    private static LedgerBookReader.Summary total(List<LedgerBook.TrialBalanceRow> accounts) {
        LedgerBookAmounts opening = LedgerBookAmounts.ZERO;
        LedgerBookAmounts turnover = LedgerBookAmounts.ZERO;
        LedgerBookAmounts closing = LedgerBookAmounts.ZERO;
        for (LedgerBook.TrialBalanceRow row : accounts) {
            opening = opening.plus(row.opening());
            turnover = turnover.plus(row.turnover());
            closing = closing.plus(row.closing());
        }
        return new LedgerBookReader.Summary(opening, turnover, closing);
    }

    private CursorPage<LedgerBookLine> lines(
            LedgerBookQuery query,
            LedgerBookReader.Filter filter,
            BigDecimal openingNet,
            @Nullable UUID after,
            int size) {
        LedgerBookForm form = query.form();
        CursorPage<LedgerBookReader.Line> page = CursorPage.of(
                reader.lines(
                        query.from(),
                        query.to(),
                        filter,
                        form.showsJournalNumbers(),
                        form != LedgerBookForm.S03A,
                        after,
                        size + 1),
                size,
                LedgerBookReader.Line::id);
        List<LedgerBookLine> lines = new ArrayList<>();
        for (LedgerBookReader.Line line : page.items()) {
            lines.addAll(split(form, line, openingNet.add(line.movedBefore())));
        }
        return new CursorPage<>(lines, page.nextCursor());
    }

    /**
     * Tài khoản đối ứng của một dòng (TK-14): dòng đứng một mình ở bên của nó thì tách theo từng tài khoản bên kia; cả hai bên nhiều dòng thì
     * liệt kê số hiệu và giữ nguyên tiền, vì bút toán không nói phần nào ứng với phần nào.
     */
    static List<LedgerBookLine> split(LedgerBookForm form, LedgerBookReader.Line line, BigDecimal balanceBefore) {
        boolean split = line.sameSide() == 1 && line.counterAccounts().size() > 1;
        boolean debit = line.debit().signum() > 0;
        BigDecimal balance = balanceBefore;
        List<LedgerBookLine> result = new ArrayList<>();
        for (int i = 0; i < (split ? line.counterAccounts().size() : 1); i++) {
            BigDecimal amount =
                    split ? line.counterAmounts().get(i) : line.debit().add(line.credit());
            balance = debit ? balance.add(amount) : balance.subtract(amount);
            result.add(new LedgerBookLine(
                    line.id(),
                    line.entryId(),
                    line.entryDate(),
                    line.docType(),
                    line.docId(),
                    line.docNo(),
                    line.description(),
                    line.accountCode(),
                    split ? List.of(line.counterAccounts().get(i)) : line.counterAccounts(),
                    form.showsJournalNumbers() ? Math.ceilDiv(line.journalNo(), (long) JOURNAL_PAGE_LINES) : null,
                    form.showsJournalNumbers() ? line.journalNo() : null,
                    debit ? amount : BigDecimal.ZERO,
                    debit ? BigDecimal.ZERO : amount,
                    form.showsRunningBalance() ? LedgerBookAmounts.ofNet(balance) : null));
        }
        return result;
    }

    private record Subject(
            @Nullable LedgerBookAccount account, @Nullable LedgerBookPartner partner) {}

    private Subject subject(LedgerBookQuery query) {
        List<FieldViolation> violations = new ArrayList<>();
        if (query.to().isBefore(query.from())) {
            violations.add(new FieldViolation("to", "Không được trước from"));
        } else if (query.from().getYear() != query.to().getYear()) {
            violations.add(new FieldViolation("to", "Phải cùng năm với from"));
        }
        LedgerBookPartner partner = partner(query, violations);
        LedgerBookAccount account = account(query, partner, violations);
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Điều kiện không hợp với mẫu sổ " + query.form().formCode(),
                    violations);
        }
        return new Subject(account, partner);
    }

    private @Nullable LedgerBookPartner partner(LedgerBookQuery query, List<FieldViolation> violations) {
        UUID id = query.partnerId();
        LedgerBookForm form = query.form();
        if (id == null) {
            if (form == LedgerBookForm.S31) {
                violations.add(
                        new FieldViolation("partnerId", "Bắt buộc: sổ này lập cho từng khách hàng hoặc nhà cung cấp"));
            }
            return null;
        }
        if (form != LedgerBookForm.S31 && form != LedgerBookForm.S38) {
            violations.add(new FieldViolation("partnerId", "Mẫu sổ này không lọc theo đối tượng"));
            return null;
        }
        LedgerBookPartner partner = masterData
                .customer(id)
                .map(found -> new LedgerBookPartner(PartnerType.CUSTOMER, id, found.code(), found.name()))
                .or(() -> masterData
                        .supplier(id)
                        .map(found -> new LedgerBookPartner(PartnerType.SUPPLIER, id, found.code(), found.name())))
                .orElse(null);
        if (partner == null) {
            violations.add(new FieldViolation("partnerId", "Không có khách hàng hay nhà cung cấp này"));
        }
        return partner;
    }

    private @Nullable LedgerBookAccount account(
            LedgerBookQuery query, @Nullable LedgerBookPartner partner, List<FieldViolation> violations) {
        String root = switch (query.form()) {
            case S03A, S06, S03B, S38 -> null;
            case S07A -> "111";
            case S08 -> "112";
            case S31 -> partner == null ? null : partner.type() == PartnerType.CUSTOMER ? "131" : "331";
        };
        String code = query.accountCode() == null || query.accountCode().isBlank()
                ? root
                : query.accountCode().strip();
        if (query.form() == LedgerBookForm.S03A || query.form() == LedgerBookForm.S06) {
            if (code != null) {
                violations.add(new FieldViolation("accountCode", "Mẫu sổ này gồm mọi tài khoản, không lọc"));
            }
            return null;
        }
        if (code == null) {
            // S31 thiếu đối tượng thì lỗi đã nêu ở partnerId.
            if (query.form() != LedgerBookForm.S31) {
                violations.add(new FieldViolation("accountCode", "Bắt buộc: sổ này lập cho từng tài khoản"));
            }
            return null;
        }
        if (root != null && !code.startsWith(root)) {
            violations.add(new FieldViolation("accountCode", "Mẫu sổ này chỉ dùng cho tài khoản " + root));
            return null;
        }
        LedgerBookAccount account = reader.account(code).orElse(null);
        if (account == null) {
            violations.add(new FieldViolation("accountCode", "Không có tài khoản này"));
        }
        return account;
    }

    private static LocalDate quarterStart(LocalDate day) {
        return LocalDate.of(day.getYear(), (day.getMonthValue() - 1) / 3 * 3 + 1, 1);
    }
}
