package vn.mep.finance.internal.receipt;

import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.math.BigDecimal;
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
import vn.mep.finance.PartnerBalances;
import vn.mep.finance.PartnerBalances.Side;
import vn.mep.finance.events.CustomerPaymentReceived;
import vn.mep.finance.events.CustomerPaymentReceived.SettledLine;
import vn.mep.finance.events.ReceiptReversed;
import vn.mep.finance.events.SalaryReturned;
import vn.mep.finance.events.SupplierRefunded;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.finance.internal.PartnerDebts;
import vn.mep.finance.internal.PartnerDebts.Debt;
import vn.mep.finance.internal.Reversals;
import vn.mep.finance.internal.cash.CashAccount;
import vn.mep.finance.internal.cash.CashAccountRepository;
import vn.mep.finance.internal.cash.CashAccountStatus;
import vn.mep.finance.internal.cash.CashKind;
import vn.mep.hr.HrApi;
import vn.mep.hr.SalaryReturn;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.ReversalRequest;
import vn.mep.platform.kernel.StepUp;
import vn.mep.platform.kernel.TextSearch;

/**
 * Phiếu thu tiền khách hàng FIN-RCV (ADR 0035, mục 4.1 và 6 của đặc tả): lập, sửa, xóa nháp, trình
 * ({@code finance.receipt:create}), duyệt và trả về ({@code :approve}), xem ({@code :read}).
 * <ul>
 *   <li>Quỹ nhận tiền đang dùng và cùng đơn vị với phiếu; khách hàng đang dùng. Các dòng chỉ đích danh chứng từ công nợ mà phiếu
 *       đóng (mỗi chứng từ một dòng, tổng không vượt số thu); phần còn lại là tiền ứng trước của khách hàng.</li>
 *   <li>Duyệt đủ cấp thì phiếu {@code APPROVED}, được cấp số và cùng transaction phát sự kiện
 *       {@link CustomerPaymentReceived}. Bút toán do bộ hạch toán của {@code accounting} ghi sau đó (outbox); phiếu sang
 *       {@code POSTED} khi bút toán ghi xong ({@link ReceiptPostingTarget}). Module này không ghi sổ cái.</li>
 *   <li>Phiếu đã ghi sổ không sửa, không xóa. Sai thì lập phiếu đảo ({@link #reverse}, ADR 0067).</li>
 * </ul>
 */
@Service
public class ReceiptService {

    static final String TOPIC = "fin.receipt";

    private static final String WHAT = "phiếu thu";

    /**
     * Loại chứng từ công nợ mà phiếu thu được đóng. Dòng quy tắc hạch toán chỉ định loại chứng từ cố định nên mỗi loại có một
     * danh sách riêng trong sự kiện. Phiếu kế toán: công nợ nhập tay.
     */
    static final String JOURNAL_VOUCHER = "JOURNAL_VOUCHER";

    /** Hóa đơn bán đã phát hành (GĐ 2 lát 4): mỗi hóa đơn một khoản mở 131 mang hạn thu. */
    static final String SALES_INVOICE = "SALES_INVOICE";

    /** Chứng từ giảm công nợ nhà cung cấp (ADR 0068): khoản 331 bên Nợ mà tiền hoàn đóng lại. */
    static final String SUPPLIER_CREDIT_NOTE = "SUPPLIER_CREDIT_NOTE";

    private static final String READ = "finance.receipt:read";
    private static final String CREATE = "finance.receipt:create";
    private static final String APPROVE = "finance.receipt:approve";

    /** Chỉ lập phiếu thu vào quỹ ngân hàng: người đối chiếu sao kê không giữ tiền mặt (ADR 0035). */
    private static final String CREATE_BANK = "finance.bank-receipt:create";

    private final ReceiptRepository receipts;
    private final CashAccountRepository cashAccounts;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final PlatformApi platform;
    private final Reversals reversals;
    private final StepUp stepUp;
    private final SalaryReturnRules salaryRules;
    private final HrApi hr;
    private final PartnerDebts debts;
    private final DataScopes scopes;

    ReceiptService(
            ReceiptRepository receipts,
            CashAccountRepository cashAccounts,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            PlatformApi platform,
            Reversals reversals,
            StepUp stepUp,
            SalaryReturnRules salaryRules,
            HrApi hr,
            PartnerDebts debts,
            DataScopes scopes) {
        this.receipts = receipts;
        this.cashAccounts = cashAccounts;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.platform = platform;
        this.reversals = reversals;
        this.stepUp = stepUp;
        this.salaryRules = salaryRules;
        this.hr = hr;
        this.debts = debts;
        this.scopes = scopes;
    }

    /** Chứng từ công nợ được đóng bởi một dòng của phiếu. */
    public record Allocation(String settleDocType, UUID settleDocId, BigDecimal amount) {

        public Allocation {
            Objects.requireNonNull(settleDocType, "settleDocType");
            Objects.requireNonNull(settleDocId, "settleDocId");
            Objects.requireNonNull(amount, "amount");
        }
    }

    /**
     * Nội dung của phiếu nháp khi lập hoặc sửa.
     *
     * @param customerId      bắt buộc với phiếu thu tiền khách hàng, trống với loại khác
     * @param supplierId      bắt buộc với phiếu nhà cung cấp hoàn tiền, trống với loại khác
     * @param salaryReturnIds các khoản lương bị trả lại; chỉ có ở phiếu hoàn lương
     */
    public record ReceiptContent(
            UUID orgUnitId,
            LocalDate docDate,
            UUID cashAccountId,
            ReceiptKind kind,
            @Nullable UUID customerId,
            @Nullable UUID supplierId,
            String payerName,
            BigDecimal amount,
            String description,
            @Nullable String bankRef,
            List<Allocation> lines,
            List<UUID> salaryReturnIds) {

        public ReceiptContent {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(cashAccountId, "cashAccountId");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(payerName, "payerName");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(description, "description");
            lines = List.copyOf(lines);
            salaryReturnIds = List.copyOf(salaryReturnIds);
        }
    }

    /**
     * Điều kiện của danh sách; trống là không lọc.
     *
     * @param settleDocId phiếu có dòng đóng chứng từ này
     */
    public record Filter(
            @Nullable String q,
            @Nullable DocumentStatus status,
            @Nullable ReceiptKind kind,
            @Nullable UUID customerId,
            @Nullable UUID supplierId,
            @Nullable UUID cashAccountId,
            @Nullable UUID orgUnitId,
            @Nullable UUID settleDocId) {}

    /**
     * Phiếu có ngày trong {@code [from, to]}, ở phạm vi của người xem.
     *
     * @throws BusinessException {@code INVALID_PARAMETER} khi {@code from} sau {@code to}
     */
    @PreAuthorize("hasAuthority('finance.receipt:read')")
    @Transactional(readOnly = true)
    public Page<Receipt> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        Specification<Receipt> inRange = (root, query, cb) -> cb.between(root.get("docDate"), from, to);
        Page<Receipt> page = receipts.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("kind", filter.kind()))
                        .and(TextSearch.equal("customerId", filter.customerId()))
                        .and(TextSearch.equal("supplierId", filter.supplierId()))
                        .and(TextSearch.equal("cashAccountId", filter.cashAccountId()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(settling(filter.settleDocId()))
                        .and(TextSearch.of(filter.q()).in("docNo", "payerName", "description", "bankRef")),
                pageable);
        Map<UUID, UUID> reversed = new HashMap<>();
        receipts.findByReversalOfIdIn(page.map(Receipt::requireId).getContent())
                .forEach(reversal ->
                        reversed.put(Objects.requireNonNull(reversal.getReversalOfId()), reversal.requireId()));
        page.forEach(receipt -> receipt.showReversedBy(reversed.get(receipt.requireId())));
        return page;
    }

    /** Phiếu có dòng đóng một chứng từ, kể cả khi dòng nêu khoản công nợ mở. */
    private static Specification<Receipt> settling(@Nullable UUID settleDocId) {
        return (root, query, cb) -> {
            if (settleDocId == null) {
                return cb.conjunction();
            }
            Subquery<Integer> lines = Objects.requireNonNull(query).subquery(Integer.class);
            Root<ReceiptLine> line = lines.from(ReceiptLine.class);
            lines.select(cb.literal(1))
                    .where(cb.equal(line.get("receipt"), root), cb.equal(line.get("settleDocId"), settleDocId));
            return cb.exists(lines);
        };
    }

    @PreAuthorize("hasAuthority('finance.receipt:read')")
    @Transactional(readOnly = true)
    public Receipt get(UUID id) {
        return loaded(readable(id));
    }

    /**
     * Lập phiếu nháp; kiểm nội dung và tham chiếu ngay để người lập biết lỗi sớm (kiểm lại lúc trình và lúc duyệt).
     *
     * @throws BusinessException {@code VALIDATION}, {@code RECEIPT_INVALID}, {@code REFERENCE_INVALID}
     */
    @PreAuthorize("hasAnyAuthority('finance.receipt:create', 'finance.bank-receipt:create')")
    @Transactional
    public Receipt create(ReceiptContent content) {
        requireCreate(content.orgUnitId(), content.cashAccountId());
        Lines lines = checked(content);
        Receipt saved = receipts.saveAndFlush(new Receipt(header(content), lines.allocations(), lines.salary()));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Sửa phiếu nháp (thay phần đầu và cả bộ dòng).
     *
     * @throws BusinessException {@code VALIDATION}, {@code RECEIPT_INVALID}, {@code REFERENCE_INVALID}, {@code CONFLICT},
     *     {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAnyAuthority('finance.receipt:create', 'finance.bank-receipt:create')")
    @Transactional
    public Receipt update(UUID id, long expectedVersion, ReceiptContent content) {
        Receipt receipt = receipts.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireCreate(receipt.getOrgUnitId(), receipt.getCashAccountId());
        requireCreate(content.orgUnitId(), content.cashAccountId());
        // findForLineEdit đã tăng version của gốc một lần (xem SampleVoucherService.editLine).
        ETags.requireVersion(receipt, expectedVersion + 1);
        if (receipt.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa được phiếu thu còn nháp.");
        }
        if (receipt.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không sửa được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        if (receipt.getKind() != content.kind()) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Phiếu thu không hợp lệ.",
                    List.of(new FieldViolation(
                            "kind", "Loại phiếu thu không đổi sau khi lập; xóa phiếu nháp rồi lập lại.")));
        }
        Lines lines = checked(content);
        receipt.changeHeader(header(content));
        receipt.replaceLines(lines.allocations());
        receipt.replaceSalaryLines(lines.salary());
        Receipt saved = receipts.saveAndFlush(receipt);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Xóa phiếu nháp (database cũng chặn xóa phiếu khác nháp, {@code MEP01}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAnyAuthority('finance.receipt:create', 'finance.bank-receipt:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        Receipt receipt = find(id);
        requireCreate(receipt.getOrgUnitId(), receipt.getCashAccountId());
        ETags.requireVersion(receipt, expectedVersion);
        if (receipt.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ xóa được phiếu thu còn nháp.");
        }
        receipts.delete(receipt);
        receipts.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình duyệt: kiểm lại quỹ và khách hàng còn dùng được, rồi chuyển sang chờ duyệt.
     *
     * @throws BusinessException {@code REFERENCE_INVALID}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAnyAuthority('finance.receipt:create', 'finance.bank-receipt:create')")
    @Transactional
    public Receipt submit(UUID id, @Nullable String comment) {
        Receipt receipt = loaded(find(id));
        requireCreate(receipt.getOrgUnitId(), receipt.getCashAccountId());
        requireProceedable(receipt);
        lifecycle.submit(receipt, comment);
        Receipt saved = receipts.saveAndFlush(receipt);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp thì phiếu được cấp số và cùng transaction phát sự kiện FIN-RCV; ghi sổ cái là việc của bộ
     * hạch toán.
     *
     * @throws BusinessException {@code CONFLICT}, {@code REFERENCE_INVALID}, các lỗi của khung chứng từ
     */
    @PreAuthorize("hasAuthority('finance.receipt:approve')")
    @Transactional
    public Receipt approve(UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        Receipt receipt = find(id);
        scopes.requireWriteScope(APPROVE, receipt.getOrgUnitId(), WHAT);
        ETags.requireVersion(receipt, expectedVersion);
        loaded(receipt);
        if (receipt.getReversalOfId() != null) {
            stepUp.require();
        }
        requireProceedable(receipt);
        DocumentStatus status = lifecycle.approve(receipt, comment, exceptionReason);
        Receipt saved = receipts.saveAndFlush(receipt);
        if (status == DocumentStatus.APPROVED) {
            UUID original = saved.getReversalOfId();
            if (original != null) {
                if (saved.getKind() == ReceiptKind.SALARY_RETURN) {
                    salaryRules.release(original);
                }
                platform.publish(ReceiptReversed.EVENT_TYPE, TOPIC, id, reversalEvent(saved, original));
            } else if (saved.getKind() == ReceiptKind.SALARY_RETURN) {
                platform.publish(SalaryReturned.EVENT_TYPE, TOPIC, id, salaryEvent(saved));
            } else if (saved.getKind() == ReceiptKind.SUPPLIER_REFUND) {
                platform.publish(SupplierRefunded.EVENT_TYPE, TOPIC, id, refundEvent(saved));
            } else {
                platform.publish(CustomerPaymentReceived.EVENT_TYPE, TOPIC, id, event(saved));
            }
        }
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Trả phiếu đang chờ duyệt về nháp; ý kiến bắt buộc (ADR 0026).
     *
     * @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('finance.receipt:approve')")
    @Transactional
    public Receipt returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        Receipt receipt = find(id);
        scopes.requireWriteScope(APPROVE, receipt.getOrgUnitId(), WHAT);
        ETags.requireVersion(receipt, expectedVersion);
        lifecycle.returnToDraft(receipt, comment);
        if (receipt.getKind() == ReceiptKind.SALARY_RETURN && receipt.getReversalOfId() == null) {
            salaryRules.release(id);
        }
        Receipt saved = receipts.saveAndFlush(receipt);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Lập phiếu đảo nháp của phiếu đã ghi sổ (ADR 0067): chép nguyên nội dung, chỉ khác ngày và diễn giải. Phiếu đảo đi hết đường trình,
     * duyệt như phiếu thường, duyệt thì cần đăng nhập hai lớp.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code VALIDATION}, {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}
     */
    @PreAuthorize("hasAnyAuthority('finance.receipt:create', 'finance.bank-receipt:create')")
    @Transactional
    public Receipt reverse(UUID id, @Nullable LocalDate docDate, @Nullable String reason) {
        Receipt original = receipts.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireCreate(original.getOrgUnitId(), original.getCashAccountId());
        ReversalRequest request = reversals.checked(original, docDate, reason);
        requireReversible(original);
        receipts.findByReversalOfId(id).ifPresent(existing -> {
            throw Reversals.alreadyReversed(original, existing.requireId());
        });
        Receipt saved = receipts.saveAndFlush(Receipt.reversalOf(
                original, request.docDate(), "Đảo phiếu thu " + original.getDocNo() + ": " + request.reason()));
        platform.notifyChange(TOPIC, id);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /** Lương ngân hàng đã trả lại mà chưa có phiếu thu, để chọn khi lập phiếu; không có tên người (ADR 0067). */
    @PreAuthorize("hasAnyAuthority('finance.receipt:create', 'finance.bank-receipt:create')")
    @Transactional(readOnly = true)
    public List<SalaryReturn> openSalaryReturns() {
        DataScope scope = scopes.of(CREATE);
        DataScope bank = scopes.of(CREATE_BANK);
        return hr.openSalaryReturns().stream()
                .filter(found -> scope.contains(found.orgUnitId()) || bank.contains(found.orgUnitId()))
                .toList();
    }

    /**
     * Từng khoản phiếu thu đóng được: khách hàng còn nợ, hoặc nhà cung cấp đang nợ lại doanh nghiệp. Nêu đúng một đối tác.
     *
     * @throws BusinessException {@code INVALID_PARAMETER}
     */
    @PreAuthorize("hasAnyAuthority('finance.receipt:create', 'finance.bank-receipt:create')")
    @Transactional(readOnly = true)
    public List<Debt> openDebts(@Nullable UUID customerId, @Nullable UUID supplierId) {
        if (customerId != null && supplierId == null) {
            return debts.open(Side.CUSTOMER_DEBT, customerId, null);
        }
        if (supplierId != null && customerId == null) {
            return debts.open(Side.SUPPLIER_CREDIT, supplierId, null);
        }
        throw new BusinessException(
                CommonErrorCode.INVALID_PARAMETER,
                "Tham số không hợp lệ.",
                List.of(new FieldViolation("customerId", "Nêu khách hàng hoặc nhà cung cấp, đúng một trong hai.")));
    }

    @PreAuthorize("hasAuthority('finance.receipt:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    /** Dòng của phiếu đã chuẩn hóa: mỗi loại phiếu dùng một danh sách. */
    private record Lines(List<ReceiptLine.Content> allocations, List<ReceiptSalaryLine.Content> salary) {}

    /** Kiểm dạng và tham chiếu của nội dung; trả các dòng đã chuẩn hóa. */
    private Lines checked(ReceiptContent content) {
        if (content.kind() == ReceiptKind.SALARY_RETURN) {
            if (!isPositiveVnd(content.amount())) {
                throw new BusinessException(
                        CommonErrorCode.VALIDATION,
                        "Phiếu thu không hợp lệ.",
                        List.of(new FieldViolation("amount", "Số tiền thu là số VND nguyên dương.")));
            }
            return new Lines(List.of(), salaryRules.checked(content));
        }
        List<FieldViolation> violations = new ArrayList<>();
        boolean refund = content.kind() == ReceiptKind.SUPPLIER_REFUND;
        UUID partnerId = refund ? content.supplierId() : content.customerId();
        if (partnerId == null) {
            violations.add(new FieldViolation(
                    refund ? "supplierId" : "customerId", refund ? "Chọn nhà cung cấp." : "Chọn khách hàng."));
        }
        if (refund && content.customerId() != null) {
            violations.add(new FieldViolation("customerId", "Phiếu nhà cung cấp hoàn tiền không có khách hàng."));
        }
        if (!refund && content.supplierId() != null) {
            violations.add(new FieldViolation("supplierId", "Chỉ phiếu nhà cung cấp hoàn tiền có nhà cung cấp."));
        }
        if (!content.salaryReturnIds().isEmpty()) {
            violations.add(new FieldViolation("salaryReturnIds", "Chỉ phiếu thu hoàn lương mới có khoản lương."));
        }
        if (!isPositiveVnd(content.amount())) {
            violations.add(new FieldViolation("amount", "Số tiền thu là số VND nguyên dương."));
        }
        Set<String> seen = new HashSet<>();
        BigDecimal allocated = BigDecimal.ZERO;
        for (int i = 0; i < content.lines().size(); i++) {
            Allocation line = content.lines().get(i);
            String field = "lines[" + i + "]";
            if (!PartnerDebts.accepts(sideOf(content.kind()), line.settleDocType())) {
                violations.add(new FieldViolation(
                        field + ".settleDocType",
                        "Loại chứng từ được đóng chưa hỗ trợ: " + line.settleDocType() + "."));
            }
            if (!seen.add(line.settleDocType() + ":" + line.settleDocId())) {
                violations.add(new FieldViolation(field + ".settleDocId", "Chứng từ đã có ở dòng khác."));
            }
            if (isPositiveVnd(line.amount())) {
                allocated = allocated.add(line.amount());
            } else {
                violations.add(new FieldViolation(field + ".amount", "Số tiền đóng là số VND nguyên dương."));
            }
        }
        if (partnerId == null || !violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Phiếu thu không hợp lệ.", violations);
        }
        if (allocated.compareTo(content.amount()) > 0) {
            throw new BusinessException(
                    FinanceErrorCode.RECEIPT_INVALID,
                    "Tổng số tiền đóng vào chứng từ công nợ vượt số tiền thu.",
                    List.of(new FieldViolation("lines", "Tổng phân bổ không được vượt số tiền thu.")));
        }
        requireUsable(content.orgUnitId(), content.cashAccountId(), content.kind(), partnerId);
        return new Lines(
                content.lines().stream()
                        .map(line -> new ReceiptLine.Content(line.settleDocType(), line.settleDocId(), line.amount()))
                        .toList(),
                List.of());
    }

    /** Phiếu thường: tham chiếu còn dùng được. Phiếu đảo: phiếu gốc còn đảo được, không xét quỹ và khách hàng (TK-117). */
    private void requireProceedable(Receipt receipt) {
        UUID original = receipt.getReversalOfId();
        if (original == null && receipt.getKind() == ReceiptKind.SALARY_RETURN) {
            salaryRules.claim(receipt);
        } else if (original == null) {
            requireUsable(receipt);
        } else {
            requireReversible(find(original));
        }
    }

    /** Thêm vào luật chung: phần dư của phiếu đã trả lại khách thì đảo phiếu chi đó trước, nếu không tiền đi ra hai lần (ADR 0069). */
    private void requireReversible(Receipt original) {
        reversals.requireReversible(original);
        UUID customerId = original.getCustomerId();
        if (customerId == null) {
            return;
        }
        debts.lock(customerId);
        debts.refundOf(original.requireId()).ifPresent(refund -> {
            throw Reversals.notReversible("Phần dư của phiếu " + original.getDocNo()
                    + " đã trả lại khách hàng bằng phiếu chi " + refund + ". Đảo phiếu chi đó trước.");
        });
    }

    private static ReceiptReversed reversalEvent(Receipt receipt, UUID original) {
        return new ReceiptReversed(
                CustomerPaymentReceived.DOCUMENT_TYPE,
                receipt.requireId(),
                receipt.getDocNo(),
                receipt.getDocDate(),
                receipt.getOrgUnitId(),
                original);
    }

    private void requireUsable(Receipt receipt) {
        UUID partnerId = receipt.getKind() == ReceiptKind.SUPPLIER_REFUND ? supplierOf(receipt) : customerOf(receipt);
        requireUsable(receipt.getOrgUnitId(), receipt.getCashAccountId(), receipt.getKind(), partnerId);
        debts.requireCovered(sideOf(receipt.getKind()), partnerId, receipt.requireId(), debtLines(receipt));
    }

    private static Side sideOf(ReceiptKind kind) {
        return kind == ReceiptKind.SUPPLIER_REFUND ? Side.SUPPLIER_CREDIT : Side.CUSTOMER_DEBT;
    }

    private static List<PartnerDebts.Line> debtLines(Receipt receipt) {
        return receipt.sortedLines().stream()
                .map(line -> new PartnerDebts.Line(line.getSettleDocType(), line.getSettleDocId(), line.getAmount()))
                .toList();
    }

    /**
     * Quyền lập phiếu thu có hiệu lực ở đơn vị của phiếu: {@code finance.receipt:create} cho mọi quỹ, {@code finance.bank-receipt:create} chỉ cho
     * quỹ ngân hàng. Quỹ không có thì để bước kiểm tham chiếu báo lỗi.
     *
     * @throws BusinessException {@code FORBIDDEN}
     */
    private void requireCreate(UUID orgUnitId, UUID cashAccountId) {
        if (scopes.of(CREATE).contains(orgUnitId)) {
            return;
        }
        boolean cash = cashAccounts
                .findById(cashAccountId)
                .filter(account -> account.getKind() == CashKind.CASH)
                .isPresent();
        if (cash && scopes.of(CREATE_BANK).contains(orgUnitId)) {
            throw new BusinessException(
                    CommonErrorCode.FORBIDDEN,
                    "Bạn chỉ lập được phiếu thu vào tài khoản ngân hàng, không phải tiền mặt");
        }
        scopes.requireWriteScope(cash ? CREATE : CREATE_BANK, orgUnitId, WHAT);
    }

    private Receipt readable(UUID id) {
        Receipt receipt = find(id);
        if (!scopes.of(READ).contains(receipt.getOrgUnitId())) {
            throw notFound(id);
        }
        return receipt;
    }

    /**
     * Quỹ đang dùng (giữ khóa chia sẻ tới hết transaction) và cùng đơn vị với phiếu; đơn vị và khách hàng đang dùng. Nhà cung cấp hoàn tiền
     * thì chỉ cần có trong doanh nghiệp: đã ngừng giao dịch vẫn phải thu được tiền.
     */
    private void requireUsable(UUID orgUnitId, UUID cashAccountId, ReceiptKind kind, UUID partnerId) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!orgUnits.existsActive(orgUnitId)) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
        if (kind == ReceiptKind.SUPPLIER_REFUND) {
            if (!masterData.supplierExists(partnerId)) {
                violations.add(new FieldViolation("supplierId", "Không có nhà cung cấp này trong doanh nghiệp."));
            }
        } else if (!masterData.customerUsable(partnerId)) {
            violations.add(
                    new FieldViolation("customerId", "Khách hàng chưa được duyệt, đã ngừng dùng hoặc không có."));
        }
        CashAccount cashAccount = cashAccounts.findForShare(cashAccountId).orElse(null);
        if (cashAccount == null || cashAccount.getStatus() != CashAccountStatus.ACTIVE) {
            violations.add(new FieldViolation("cashAccountId", "Quỹ đã ngừng dùng hoặc không có trong doanh nghiệp."));
        } else if (!cashAccount.getOrgUnitId().equals(orgUnitId)) {
            violations.add(new FieldViolation("cashAccountId", "Quỹ thuộc đơn vị khác với đơn vị lập phiếu."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    FinanceErrorCode.REFERENCE_INVALID, "Phiếu thu có tham chiếu không dùng được.", violations);
        }
    }

    private static UUID customerOf(Receipt receipt) {
        return Objects.requireNonNull(receipt.getCustomerId(), "customerId");
    }

    private static UUID supplierOf(Receipt receipt) {
        return Objects.requireNonNull(receipt.getSupplierId(), "supplierId");
    }

    private CashAccount cashAccountOf(Receipt receipt) {
        return cashAccounts
                .findById(receipt.getCashAccountId())
                .orElseThrow(
                        () -> new IllegalStateException("Phiếu thu " + receipt.requireId() + " trỏ tới quỹ không có."));
    }

    private SalaryReturned salaryEvent(Receipt receipt) {
        return new SalaryReturned(
                CustomerPaymentReceived.DOCUMENT_TYPE,
                receipt.requireId(),
                receipt.getDocNo(),
                receipt.getDocDate(),
                receipt.getOrgUnitId(),
                receipt.getCashAccountId(),
                cashAccountOf(receipt).getLedgerAccountCode(),
                receipt.getAmount());
    }

    private SupplierRefunded refundEvent(Receipt receipt) {
        return new SupplierRefunded(
                CustomerPaymentReceived.DOCUMENT_TYPE,
                receipt.requireId(),
                receipt.getDocNo(),
                receipt.getDocDate(),
                receipt.getOrgUnitId(),
                supplierOf(receipt),
                receipt.getCashAccountId(),
                cashAccountOf(receipt).getLedgerAccountCode(),
                receipt.getAmount(),
                receipt.unallocatedAmount(),
                settled(receipt, SUPPLIER_CREDIT_NOTE),
                settled(receipt, PartnerBalances.OPEN_ITEM));
    }

    private CustomerPaymentReceived event(Receipt receipt) {
        return new CustomerPaymentReceived(
                CustomerPaymentReceived.DOCUMENT_TYPE,
                receipt.requireId(),
                receipt.getDocNo(),
                receipt.getDocDate(),
                receipt.getOrgUnitId(),
                customerOf(receipt),
                receipt.getCashAccountId(),
                cashAccountOf(receipt).getLedgerAccountCode(),
                receipt.getAmount(),
                receipt.unallocatedAmount(),
                settled(receipt, JOURNAL_VOUCHER),
                settled(receipt, SALES_INVOICE),
                settled(receipt, PartnerBalances.OPEN_ITEM));
    }

    /** Dòng đóng chứng từ của một loại: dòng quy tắc chỉ định loại cố định nên mỗi loại một danh sách trong sự kiện. */
    private static List<SettledLine> settled(Receipt receipt, String settleDocType) {
        return receipt.sortedLines().stream()
                .filter(line -> line.getSettleDocType().equals(settleDocType))
                .map(line -> new SettledLine(line.getSettleDocId(), line.getAmount()))
                .toList();
    }

    private static boolean isPositiveVnd(BigDecimal value) {
        return value.signum() > 0 && value.stripTrailingZeros().scale() <= 0;
    }

    private static Receipt.Header header(ReceiptContent content) {
        return new Receipt.Header(
                content.orgUnitId(),
                content.docDate(),
                content.cashAccountId(),
                content.kind(),
                content.customerId(),
                content.supplierId(),
                content.payerName(),
                content.amount(),
                content.description(),
                content.bankRef());
    }

    private Receipt find(UUID id) {
        return receipts.findById(id).orElseThrow(() -> notFound(id));
    }

    private Receipt loaded(Receipt receipt) {
        receipt.sortedLines();
        receipt.sortedSalaryLines();
        receipt.showOpenItems(debts.sourcesOf(debtLines(receipt)));
        receipt.showReversedBy(receipts.findByReversalOfId(receipt.requireId())
                .map(Receipt::requireId)
                .orElse(null));
        boolean open =
                receipt.getStatus() == DocumentStatus.DRAFT || receipt.getStatus() == DocumentStatus.PENDING_APPROVAL;
        if (open && receipt.getReversalOfId() == null && receipt.getKind() != ReceiptKind.SALARY_RETURN) {
            receipt.showWarnings(debts.warnings(debtLines(receipt)));
        }
        return receipt;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy phiếu thu " + id);
    }
}
