package vn.mep.accounting.internal.voucher;

import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.StepUp;
import vn.mep.platform.kernel.TextSearch;

/**
 * Phiếu kế toán (ADR 0032): lập, sửa và xóa nháp ({@code accounting.journal:create}), trình ({@code :create}), duyệt và trả về
 * ({@code :approve}), đảo ({@code :create}), xem ({@code :read}). Duyệt đủ cấp thì trong cùng transaction ghi bút toán
 * {@code MANUAL} vào sổ cái ({@link GeneralLedger#post}) rồi chuyển phiếu sang {@code POSTED}: lỗi ghi sổ (kỳ đã khóa, tài khoản
 * vừa ngừng dùng…) làm hỏng cả lần duyệt, phiếu vẫn chờ duyệt.
 */
@Service
public class JournalVoucherService {

    static final String TOPIC = "acc.journal_voucher";

    private static final String READ = "accounting.journal:read";
    private static final String CREATE = "accounting.journal:create";
    private static final String APPROVE = "accounting.journal:approve";

    private final JournalVoucherRepository vouchers;
    private final DocumentLifecycle lifecycle;
    private final GeneralLedger ledger;
    private final PlatformApi platform;
    private final Clock clock;
    private final StepUp stepUp;
    private final DataScopes scopes;

    JournalVoucherService(
            JournalVoucherRepository vouchers,
            DocumentLifecycle lifecycle,
            GeneralLedger ledger,
            PlatformApi platform,
            Clock clock,
            StepUp stepUp,
            DataScopes scopes) {
        this.vouchers = vouchers;
        this.lifecycle = lifecycle;
        this.ledger = ledger;
        this.platform = platform;
        this.clock = clock;
        this.stepUp = stepUp;
        this.scopes = scopes;
    }

    /** Nội dung của phiếu nháp khi lập hoặc sửa. */
    public record VoucherContent(UUID orgUnitId, LocalDate docDate, String description, List<LedgerLine> lines) {

        public VoucherContent {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(description, "description");
            lines = List.copyOf(lines);
        }
    }

    /** Điều kiện lọc danh sách; trường trống là không lọc. {@code partnerId} và {@code accountCode} (số hiệu bắt đầu bằng) phải cùng khớp ở một dòng. */
    public record Filter(
            @Nullable String q,
            @Nullable DocumentStatus status,
            @Nullable UUID orgUnitId,
            @Nullable UUID partnerId,
            @Nullable String accountCode) {}

    /** Phiếu trong danh sách kèm tổng Nợ. */
    public record Listed(JournalVoucher voucher, BigDecimal totalDebit) {}

    /**
     * Chứng từ có ngày trong {@code [from, to]}, ở phạm vi của người xem.
     *
     * @throws BusinessException {@code INVALID_PARAMETER} khi {@code from} sau {@code to}
     */
    @PreAuthorize("hasAuthority('accounting.journal:read')")
    @Transactional(readOnly = true)
    public Page<Listed> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        Specification<JournalVoucher> inRange = (root, query, cb) -> cb.between(root.get("docDate"), from, to);
        Page<JournalVoucher> page = vouchers.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(withLine(filter.partnerId(), filter.accountCode()))
                        .and(TextSearch.of(filter.q()).in("docNo", "description")),
                pageable);
        List<UUID> ids = page.map(JournalVoucher::requireId).getContent();
        Map<UUID, UUID> reversed = new HashMap<>();
        vouchers.findByReversalOfIdIn(ids)
                .forEach(reversal ->
                        reversed.put(Objects.requireNonNull(reversal.getReversalOfId()), reversal.requireId()));
        page.forEach(document -> document.showReversedBy(reversed.get(document.requireId())));
        Map<UUID, BigDecimal> totals = new HashMap<>();
        vouchers.totalsOf(ids).forEach(total -> totals.put(total.getVoucherId(), total.getTotalDebit()));
        return page.map(voucher -> new Listed(voucher, totals.getOrDefault(voucher.requireId(), BigDecimal.ZERO)));
    }

    /** Phiếu có một dòng khớp cả đối tượng lẫn số hiệu đã hỏi. */
    private static Specification<JournalVoucher> withLine(@Nullable UUID partnerId, @Nullable String accountCode) {
        return (root, query, cb) -> {
            if (partnerId == null && accountCode == null) {
                return cb.conjunction();
            }
            Subquery<Integer> lines = Objects.requireNonNull(query).subquery(Integer.class);
            Root<JournalVoucherLine> line = lines.from(JournalVoucherLine.class);
            Predicate matches = cb.equal(line.get("journalVoucher"), root);
            if (partnerId != null) {
                matches = cb.and(matches, cb.equal(line.get("partnerId"), partnerId));
            }
            if (accountCode != null) {
                String code = accountCode.strip();
                matches = cb.and(matches, cb.equal(cb.substring(line.get("accountCode"), 1, code.length()), code));
            }
            return cb.exists(lines.select(cb.literal(1)).where(matches));
        };
    }

    /** Phiếu kèm dòng (đã nạp trong transaction, vì {@code GET} không lazy-load được ở controller). */
    @PreAuthorize("hasAuthority('accounting.journal:read')")
    @Transactional(readOnly = true)
    public JournalVoucher get(UUID id) {
        return loaded(withReversal(readable(id)));
    }

    /**
     * Lập phiếu nháp. Dòng phải đúng dạng (một bên dương, VND nguyên); cân, tài khoản và kỳ kiểm lúc trình và lúc duyệt.
     *
     * @throws BusinessException {@code VALIDATION}
     */
    @PreAuthorize("hasAuthority('accounting.journal:create')")
    @Transactional
    public JournalVoucher create(VoucherContent content) {
        requireScope(CREATE, content.orgUnitId());
        GeneralLedger.requireWellFormed(content.lines());
        JournalVoucher saved = vouchers.saveAndFlush(
                new JournalVoucher(content.orgUnitId(), content.docDate(), content.description(), content.lines()));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Sửa phiếu nháp (thay phần đầu và cả bộ dòng). Phiếu đảo không sửa được.
     *
     * @throws BusinessException {@code VALIDATION}, {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.journal:create')")
    @Transactional
    public JournalVoucher update(UUID id, long expectedVersion, VoucherContent content) {
        JournalVoucher voucher = vouchers.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, voucher.getOrgUnitId());
        // findForLineEdit đã tăng version của gốc một lần (xem SampleVoucherService.editLine).
        ETags.requireVersion(voucher, expectedVersion + 1);
        requireScope(CREATE, content.orgUnitId());
        if (voucher.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không sửa được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        GeneralLedger.requireWellFormed(content.lines());
        voucher.changeHeader(content.orgUnitId(), content.docDate(), content.description());
        voucher.replaceLines(content.lines());
        JournalVoucher saved = vouchers.saveAndFlush(voucher);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Xóa phiếu nháp (database cũng chặn xóa phiếu khác nháp, {@code MEP01}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.journal:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        JournalVoucher voucher = writable(id, CREATE);
        ETags.requireVersion(voucher, expectedVersion);
        if (voucher.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ xóa được phiếu kế toán còn nháp.");
        }
        vouchers.delete(voucher);
        vouchers.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình duyệt: kiểm trước như lúc ghi sổ (cân, tài khoản hạch toán được, đơn vị và đối tượng dùng được, kỳ đang mở) để
     * người lập biết lỗi ngay, rồi chuyển sang chờ duyệt.
     *
     * @throws BusinessException {@code VALIDATION}, {@code UNBALANCED}, {@code ACCOUNT_NOT_POSTABLE}, {@code PERIOD_NOT_OPEN},
     *     {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.journal:create')")
    @Transactional
    public JournalVoucher submit(UUID id, @Nullable String comment) {
        JournalVoucher voucher = writable(id, CREATE);
        ledger.check(
                voucher.getOrgUnitId(), voucher.getDocDate(), voucher.ledgerLines(), voucher.getReversalOfId() != null);
        lifecycle.submit(voucher, comment);
        JournalVoucher saved = vouchers.saveAndFlush(voucher);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp thì ghi bút toán vào sổ cái và chuyển phiếu sang {@code POSTED} trong cùng transaction.
     * Duyệt <b>phiếu đảo</b> (đảo phiếu đã ghi sổ, ADR 0023 nhóm "ghi đảo chứng từ đã ghi sổ") đòi đăng nhập hai lớp ở mỗi cấp,
     * vì không có quyền riêng cho việc đảo (ADR 0032): mã quyền {@code :approve} chung với phiếu thường nên không cờ hóa được.
     *
     * @throws BusinessException {@code CONFLICT}, các lỗi của khung chứng từ ({@code SELF_APPROVAL}…) và của sổ cái
     */
    @PreAuthorize("hasAuthority('accounting.journal:approve')")
    @Transactional
    public JournalVoucher approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        JournalVoucher voucher = writable(id, APPROVE);
        ETags.requireVersion(voucher, expectedVersion);
        if (voucher.getReversalOfId() != null) {
            stepUp.require();
        }
        DocumentStatus status = lifecycle.approve(voucher, comment, exceptionReason);
        JournalVoucher saved = vouchers.saveAndFlush(voucher);
        if (status == DocumentStatus.APPROVED) {
            ledger.post(posting(saved));
            lifecycle.markPosted(saved);
            saved = vouchers.saveAndFlush(saved);
        }
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Trả phiếu đang chờ duyệt về nháp; ý kiến bắt buộc (ADR 0026).
     *
     * @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.journal:approve')")
    @Transactional
    public JournalVoucher returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        JournalVoucher voucher = writable(id, APPROVE);
        ETags.requireVersion(voucher, expectedVersion);
        lifecycle.returnToDraft(voucher, comment);
        JournalVoucher saved = vouchers.saveAndFlush(voucher);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Lập phiếu đảo nháp của phiếu đã ghi sổ: dòng đổi bên, ngày {@code docDate} (mặc định hôm nay), diễn giải mặc định
     * "Đảo phiếu …". Phiếu đảo đi hết vòng duyệt như phiếu thường.
     *
     * @throws BusinessException {@code NOT_REVERSIBLE} (chưa ghi sổ, hoặc chính nó là phiếu đảo), {@code ALREADY_REVERSED}
     */
    @PreAuthorize("hasAuthority('accounting.journal:create')")
    @Transactional
    public JournalVoucher reverse(UUID id, @Nullable LocalDate docDate, @Nullable String description) {
        JournalVoucher original = vouchers.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, original.getOrgUnitId());
        if (original.getStatus() != DocumentStatus.POSTED) {
            throw new BusinessException(AccountingErrorCode.NOT_REVERSIBLE, "Chỉ đảo được phiếu kế toán đã ghi sổ.");
        }
        if (original.getReversalOfId() != null) {
            throw new BusinessException(
                    AccountingErrorCode.NOT_REVERSIBLE,
                    "Phiếu " + original.getDocNo() + " là phiếu đảo; không đảo phiếu đảo.");
        }
        vouchers.findByReversalOfId(id).ifPresent(existing -> {
            throw new BusinessException(
                    AccountingErrorCode.ALREADY_REVERSED,
                    "Phiếu " + original.getDocNo() + " đã có phiếu đảo " + existing.requireId() + ".");
        });
        String text =
                description == null || description.isBlank() ? "Đảo phiếu " + original.getDocNo() : description.strip();
        JournalVoucher saved = vouchers.saveAndFlush(
                JournalVoucher.reversalOf(original, docDate == null ? LocalDate.now(clock) : docDate, text));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /** Lịch sử sửa, trình, trả về và duyệt của phiếu. */
    @PreAuthorize("hasAuthority('accounting.journal:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    private LedgerPosting posting(JournalVoucher voucher) {
        UUID reversalOfEntry = null;
        UUID originalVoucher = voucher.getReversalOfId();
        if (originalVoucher != null) {
            reversalOfEntry = ledger.manualEntryOf(JournalVoucher.DOCUMENT_TYPE, originalVoucher)
                    .orElseThrow(() -> new IllegalStateException(
                            "Phiếu gốc " + originalVoucher + " đã ghi sổ mà không có bút toán."));
        }
        return new LedgerPosting(
                voucher.getOrgUnitId(),
                voucher.getDocDate(),
                LedgerSource.MANUAL,
                JournalVoucher.DOCUMENT_TYPE,
                voucher.requireId(),
                voucher.getDocNo(),
                null,
                reversalOfEntry,
                voucher.getDescription(),
                voucher.ledgerLines());
    }

    private void requireScope(String permission, UUID orgUnitId) {
        scopes.requireWriteScope(permission, orgUnitId, "phiếu kế toán");
    }

    private JournalVoucher readable(UUID id) {
        JournalVoucher document = find(id);
        if (!scopes.of(READ).contains(document.getOrgUnitId())) {
            throw notFound(id);
        }
        return document;
    }

    private JournalVoucher writable(UUID id, String permission) {
        JournalVoucher document = find(id);
        requireScope(permission, document.getOrgUnitId());
        return document;
    }

    /** Điền phiếu đảo để màn hình biết còn đảo được không. */
    private JournalVoucher withReversal(JournalVoucher document) {
        document.showReversedBy(vouchers.findByReversalOfId(document.requireId())
                .map(JournalVoucher::requireId)
                .orElse(null));
        return document;
    }

    private JournalVoucher find(UUID id) {
        return vouchers.findById(id).orElseThrow(() -> notFound(id));
    }

    /** Chạm vào dòng để chúng được nạp trước khi transaction đóng. */
    private static JournalVoucher loaded(JournalVoucher voucher) {
        voucher.sortedLines();
        return voucher;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy phiếu kế toán " + id);
    }
}
