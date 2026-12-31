package vn.mep.accounting.internal.netting;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.accounting.internal.openitem.OpenItemBook;
import vn.mep.accounting.internal.openitem.OpenItemBook.NettingItem;
import vn.mep.accounting.internal.openitem.OpenItemBook.Part;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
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
 * Chứng từ bù trừ công nợ ACC-NET (ADR 0034, mục 3 của đặc tả): lập, sửa, xóa nháp, trình và đảo
 * ({@code accounting.netting:create}), duyệt và trả về ({@code :approve}), xem ({@code :read}).
 * <ul>
 *   <li>Chỉ cho cặp khách hàng – nhà cung cấp có liên kết bù trừ {@code ACTIVE} hiệu lực từ ngày chứng từ trở về trước
 *       ({@link MasterDataApi#customerSupplierLinked}).</li>
 *   <li>Mỗi dòng chọn một khoản mở: phải thu 131 bên Nợ của khách hàng, hoặc phải trả 331 bên Có của nhà cung cấp; tổng hai
 *       bên bằng nhau, không vượt số còn mở của từng khoản và không vượt số nhỏ hơn giữa phải thu và phải trả.</li>
 *   <li>Duyệt đủ cấp thì cùng transaction: ghi bút toán {@code MANUAL} (mỗi dòng chứng từ một dòng: Có tài khoản 131 của khoản
 *       phải thu, Nợ tài khoản 331 của khoản phải trả), khớp {@code NETTING} từng dòng với khoản đã chọn
 *       ({@link OpenItemBook#applyNetting}, kiểm lại dưới khóa), rồi {@code POSTED}. Lỗi nào cũng hỏng cả lần duyệt.</li>
 *   <li>Sai thì phiếu đảo: cùng dòng, bút toán đổi bên; ghi sổ phiếu đảo trả số đã bù trừ về các khoản mở
 *       ({@code OpenItemBook} hủy các lần khớp {@code NETTING} của bút toán gốc).</li>
 * </ul>
 */
@Service
public class NettingVoucherService {

    static final String TOPIC = "acc.netting_voucher";

    private static final String READ = "accounting.netting:read";
    private static final String CREATE = "accounting.netting:create";
    private static final String APPROVE = "accounting.netting:approve";

    private final NettingVoucherRepository vouchers;
    private final DocumentLifecycle lifecycle;
    private final GeneralLedger ledger;
    private final OpenItemBook book;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final Clock clock;
    private final StepUp stepUp;
    private final DataScopes scopes;

    NettingVoucherService(
            NettingVoucherRepository vouchers,
            DocumentLifecycle lifecycle,
            GeneralLedger ledger,
            OpenItemBook book,
            MasterDataApi masterData,
            PlatformApi platform,
            Clock clock,
            StepUp stepUp,
            DataScopes scopes) {
        this.vouchers = vouchers;
        this.lifecycle = lifecycle;
        this.ledger = ledger;
        this.book = book;
        this.masterData = masterData;
        this.platform = platform;
        this.clock = clock;
        this.stepUp = stepUp;
        this.scopes = scopes;
    }

    /** Nội dung của chứng từ nháp khi lập hoặc sửa; dòng chỉ gồm khoản mở và số bù trừ. */
    public record VoucherContent(
            UUID orgUnitId,
            LocalDate docDate,
            UUID customerId,
            UUID supplierId,
            String minutesNo,
            LocalDate minutesDate,
            String description,
            List<Part> lines) {

        public VoucherContent {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(customerId, "customerId");
            Objects.requireNonNull(supplierId, "supplierId");
            Objects.requireNonNull(minutesNo, "minutesNo");
            Objects.requireNonNull(minutesDate, "minutesDate");
            Objects.requireNonNull(description, "description");
            lines = List.copyOf(lines);
        }
    }

    /** Điều kiện lọc danh sách; trường trống là không lọc. */
    public record Filter(
            @Nullable String q,
            @Nullable DocumentStatus status,
            @Nullable UUID orgUnitId,
            @Nullable UUID customerId,
            @Nullable UUID supplierId) {}

    /**
     * Chứng từ có ngày trong {@code [from, to]}, ở phạm vi của người xem.
     *
     * @throws BusinessException {@code INVALID_PARAMETER} khi {@code from} sau {@code to}
     */
    @PreAuthorize("hasAuthority('accounting.netting:read')")
    @Transactional(readOnly = true)
    public Page<NettingVoucher> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        Specification<NettingVoucher> inRange = (root, query, cb) -> cb.between(root.get("docDate"), from, to);
        Page<NettingVoucher> page = vouchers.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(TextSearch.equal("customerId", filter.customerId()))
                        .and(TextSearch.equal("supplierId", filter.supplierId()))
                        .and(TextSearch.of(filter.q()).in("docNo", "minutesNo", "description")),
                pageable);
        List<UUID> ids = page.map(NettingVoucher::requireId).getContent();
        Map<UUID, UUID> reversed = new HashMap<>();
        vouchers.findByReversalOfIdIn(ids)
                .forEach(reversal ->
                        reversed.put(Objects.requireNonNull(reversal.getReversalOfId()), reversal.requireId()));
        page.forEach(document -> document.showReversedBy(reversed.get(document.requireId())));
        return page;
    }

    @PreAuthorize("hasAuthority('accounting.netting:read')")
    @Transactional(readOnly = true)
    public NettingVoucher get(UUID id) {
        return loaded(withReversal(readable(id)));
    }

    /**
     * Lập chứng từ nháp; kiểm liên kết và nội dung ngay để người lập biết lỗi sớm (kiểm lại lúc trình và dưới khóa lúc duyệt).
     *
     * @throws BusinessException {@code VALIDATION}, {@code NETTING_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.netting:create')")
    @Transactional
    public NettingVoucher create(VoucherContent content) {
        requireScope(CREATE, content.orgUnitId());
        List<NettingVoucherLine.Content> lines = checkedLines(content);
        NettingVoucher saved = vouchers.saveAndFlush(new NettingVoucher(header(content), lines));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Sửa chứng từ nháp (thay phần đầu và cả bộ dòng). Phiếu đảo không sửa được.
     *
     * @throws BusinessException {@code VALIDATION}, {@code NETTING_INVALID}, {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.netting:create')")
    @Transactional
    public NettingVoucher update(UUID id, long expectedVersion, VoucherContent content) {
        NettingVoucher voucher = vouchers.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, voucher.getOrgUnitId());
        // findForLineEdit đã tăng version của gốc một lần (xem SampleVoucherService.editLine).
        ETags.requireVersion(voucher, expectedVersion + 1);
        requireScope(CREATE, content.orgUnitId());
        if (voucher.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không sửa được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        if (voucher.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa được chứng từ bù trừ còn nháp.");
        }
        List<NettingVoucherLine.Content> lines = checkedLines(content);
        voucher.changeHeader(header(content));
        voucher.replaceLines(lines);
        NettingVoucher saved = vouchers.saveAndFlush(voucher);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Xóa chứng từ nháp (database cũng chặn xóa chứng từ khác nháp, {@code MEP01}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.netting:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        NettingVoucher voucher = writable(id, CREATE);
        ETags.requireVersion(voucher, expectedVersion);
        if (voucher.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ xóa được chứng từ bù trừ còn nháp.");
        }
        vouchers.delete(voucher);
        vouchers.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình duyệt: kiểm lại liên kết và nội dung theo số còn mở hiện tại (chứng từ thường), rồi kiểm như lúc ghi sổ (tài khoản,
     * đối tượng, kỳ đang mở), rồi chuyển sang chờ duyệt.
     *
     * @throws BusinessException {@code NETTING_INVALID}, các lỗi của sổ cái, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.netting:create')")
    @Transactional
    public NettingVoucher submit(UUID id, @Nullable String comment) {
        NettingVoucher voucher = loaded(writable(id, CREATE));
        if (voucher.getReversalOfId() == null) {
            requireValid(voucher);
        }
        ledger.check(
                voucher.getOrgUnitId(), voucher.getDocDate(), ledgerLines(voucher), voucher.getReversalOfId() != null);
        lifecycle.submit(voucher, comment);
        NettingVoucher saved = vouchers.saveAndFlush(voucher);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp thì ghi bút toán, khớp {@code NETTING} (chứng từ thường) và chuyển {@code POSTED} trong cùng
     * transaction. Duyệt <b>phiếu đảo</b> đòi đăng nhập hai lớp ở mỗi cấp (ADR 0023, "ghi đảo chứng từ đã ghi sổ"; như phiếu
     * kế toán, không có quyền riêng cho việc đảo).
     *
     * @throws BusinessException {@code CONFLICT}, {@code NETTING_INVALID}, các lỗi của khung chứng từ và của sổ cái
     */
    @PreAuthorize("hasAuthority('accounting.netting:approve')")
    @Transactional
    public NettingVoucher approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        NettingVoucher voucher = writable(id, APPROVE);
        ETags.requireVersion(voucher, expectedVersion);
        if (voucher.getReversalOfId() != null) {
            stepUp.require();
        }
        DocumentStatus status = lifecycle.approve(voucher, comment, exceptionReason);
        NettingVoucher saved = vouchers.saveAndFlush(voucher);
        if (status == DocumentStatus.APPROVED) {
            boolean reversal = saved.getReversalOfId() != null;
            if (!reversal) {
                requireLinked(saved);
            }
            UUID entry = ledger.post(posting(saved));
            if (!reversal) {
                book.applyNetting(
                        entry, saved.getCustomerId(), saved.getSupplierId(), saved.getDocDate(), parts(saved));
            }
            lifecycle.markPosted(saved);
            saved = vouchers.saveAndFlush(saved);
        }
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Trả chứng từ đang chờ duyệt về nháp; ý kiến bắt buộc (ADR 0026).
     *
     * @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.netting:approve')")
    @Transactional
    public NettingVoucher returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        NettingVoucher voucher = writable(id, APPROVE);
        ETags.requireVersion(voucher, expectedVersion);
        lifecycle.returnToDraft(voucher, comment);
        NettingVoucher saved = vouchers.saveAndFlush(voucher);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Lập phiếu đảo nháp của chứng từ đã ghi sổ: cùng dòng, ngày {@code docDate} (mặc định hôm nay), diễn giải mặc định "Đảo
     * chứng từ bù trừ …". Ghi sổ phiếu đảo thì bút toán đổi bên và số đã bù trừ trở về các khoản mở.
     *
     * @throws BusinessException {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}
     */
    @PreAuthorize("hasAuthority('accounting.netting:create')")
    @Transactional
    public NettingVoucher reverse(UUID id, @Nullable LocalDate docDate, @Nullable String description) {
        NettingVoucher original = vouchers.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, original.getOrgUnitId());
        if (original.getStatus() != DocumentStatus.POSTED) {
            throw new BusinessException(AccountingErrorCode.NOT_REVERSIBLE, "Chỉ đảo được chứng từ bù trừ đã ghi sổ.");
        }
        if (original.getReversalOfId() != null) {
            throw new BusinessException(
                    AccountingErrorCode.NOT_REVERSIBLE,
                    "Chứng từ " + original.getDocNo() + " là phiếu đảo; không đảo phiếu đảo.");
        }
        vouchers.findByReversalOfId(id).ifPresent(existing -> {
            throw new BusinessException(
                    AccountingErrorCode.ALREADY_REVERSED,
                    "Chứng từ " + original.getDocNo() + " đã có phiếu đảo " + existing.requireId() + ".");
        });
        String text = description == null || description.isBlank()
                ? "Đảo chứng từ bù trừ " + original.getDocNo()
                : description.strip();
        NettingVoucher saved = vouchers.saveAndFlush(
                NettingVoucher.reversalOf(original, docDate == null ? LocalDate.now(clock) : docDate, text));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('accounting.netting:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    /** Kiểm dạng, liên kết và nội dung; trả dòng kèm loại đối tượng và tài khoản của khoản mở. */
    private List<NettingVoucherLine.Content> checkedLines(VoucherContent content) {
        List<FieldViolation> violations = new ArrayList<>();
        if (content.minutesDate().isAfter(content.docDate())) {
            violations.add(
                    new FieldViolation("minutesDate", "Ngày biên bản đối chiếu phải trước hoặc bằng ngày chứng từ."));
        }
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < content.lines().size(); i++) {
            Part part = content.lines().get(i);
            if (!seen.add(part.openItemId())) {
                violations.add(new FieldViolation("lines[" + i + "].openItemId", "Khoản mở đã có ở dòng khác."));
            }
            if (part.amount().signum() <= 0
                    || part.amount().stripTrailingZeros().scale() > 0) {
                violations.add(new FieldViolation("lines[" + i + "].amount", "Số bù trừ là số VND nguyên dương."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Chứng từ bù trừ không hợp lệ.", violations);
        }
        List<Part> parts = content.lines().stream()
                .map(part -> new Part(part.openItemId(), Amounts.vnd(part.amount())))
                .toList();
        requireLinked(content.customerId(), content.supplierId(), content.docDate());
        requireNone(book.nettingProblems(content.customerId(), content.supplierId(), content.docDate(), parts));
        Map<UUID, NettingItem> items = book.nettingItems(parts);
        return parts.stream()
                .map(part -> {
                    NettingItem item = Objects.requireNonNull(items.get(part.openItemId()));
                    return new NettingVoucherLine.Content(
                            part.openItemId(), item.partnerType(), item.accountCode(), part.amount());
                })
                .toList();
    }

    private void requireValid(NettingVoucher voucher) {
        requireLinked(voucher);
        requireNone(book.nettingProblems(
                voucher.getCustomerId(), voucher.getSupplierId(), voucher.getDocDate(), parts(voucher)));
    }

    private void requireLinked(NettingVoucher voucher) {
        requireLinked(voucher.getCustomerId(), voucher.getSupplierId(), voucher.getDocDate());
    }

    private void requireLinked(UUID customerId, UUID supplierId, LocalDate docDate) {
        if (!masterData.customerSupplierLinked(customerId, supplierId, docDate)) {
            throw new BusinessException(
                    AccountingErrorCode.NETTING_INVALID,
                    "Khách hàng và nhà cung cấp chưa có liên kết bù trừ đang hiệu lực ở ngày chứng từ.",
                    List.of(new FieldViolation("supplierId", "Chưa liên kết bù trừ với khách hàng của chứng từ.")));
        }
    }

    private static void requireNone(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.NETTING_INVALID, "Chứng từ bù trừ không hợp lệ.", violations);
        }
    }

    private static List<Part> parts(NettingVoucher voucher) {
        return voucher.sortedLines().stream()
                .map(line -> new Part(line.getOpenItemId(), line.getAmount()))
                .toList();
    }

    /**
     * Dòng bút toán theo thứ tự dòng chứng từ: phải thu thì Có 131 của khách hàng, phải trả thì Nợ 331 của nhà cung cấp; phiếu
     * đảo đổi bên. {@code OpenItemBook.applyNetting} dựa vào thứ tự này.
     */
    private static List<LedgerLine> ledgerLines(NettingVoucher voucher) {
        boolean reversal = voucher.getReversalOfId() != null;
        return voucher.sortedLines().stream()
                .map(line -> {
                    boolean receivable = line.getPartnerType() == PartnerType.CUSTOMER;
                    UUID partner = receivable ? voucher.getCustomerId() : voucher.getSupplierId();
                    BigDecimal amount = line.getAmount();
                    LedgerLine ledgerLine = new LedgerLine(
                            line.getAccountCode(),
                            receivable ? BigDecimal.ZERO : amount,
                            receivable ? amount : BigDecimal.ZERO,
                            voucher.getDescription(),
                            line.getPartnerType(),
                            partner,
                            null);
                    return reversal ? ledgerLine.reversed() : ledgerLine;
                })
                .toList();
    }

    private LedgerPosting posting(NettingVoucher voucher) {
        UUID reversalOfEntry = null;
        UUID originalVoucher = voucher.getReversalOfId();
        if (originalVoucher != null) {
            reversalOfEntry = ledger.manualEntryOf(NettingVoucher.DOCUMENT_TYPE, originalVoucher)
                    .orElseThrow(() -> new IllegalStateException(
                            "Chứng từ bù trừ gốc " + originalVoucher + " đã ghi sổ mà không có bút toán."));
        }
        return new LedgerPosting(
                voucher.getOrgUnitId(),
                voucher.getDocDate(),
                LedgerSource.MANUAL,
                NettingVoucher.DOCUMENT_TYPE,
                voucher.requireId(),
                voucher.getDocNo(),
                null,
                reversalOfEntry,
                voucher.getDescription(),
                ledgerLines(voucher));
    }

    private static NettingVoucher.Header header(VoucherContent content) {
        return new NettingVoucher.Header(
                content.orgUnitId(),
                content.docDate(),
                content.customerId(),
                content.supplierId(),
                content.minutesNo(),
                content.minutesDate(),
                content.description());
    }

    private void requireScope(String permission, UUID orgUnitId) {
        scopes.requireWriteScope(permission, orgUnitId, "chứng từ bù trừ");
    }

    private NettingVoucher readable(UUID id) {
        NettingVoucher document = find(id);
        if (!scopes.of(READ).contains(document.getOrgUnitId())) {
            throw notFound(id);
        }
        return document;
    }

    private NettingVoucher writable(UUID id, String permission) {
        NettingVoucher document = find(id);
        requireScope(permission, document.getOrgUnitId());
        return document;
    }

    /** Điền phiếu đảo để màn hình biết còn đảo được không. */
    private NettingVoucher withReversal(NettingVoucher document) {
        document.showReversedBy(vouchers.findByReversalOfId(document.requireId())
                .map(NettingVoucher::requireId)
                .orElse(null));
        return document;
    }

    private NettingVoucher find(UUID id) {
        return vouchers.findById(id).orElseThrow(() -> notFound(id));
    }

    private static NettingVoucher loaded(NettingVoucher voucher) {
        voucher.sortedLines();
        return voucher;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ bù trừ " + id);
    }
}
