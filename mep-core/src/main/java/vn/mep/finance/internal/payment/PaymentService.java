package vn.mep.finance.internal.payment;

import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
import vn.mep.finance.events.CustomerRefunded;
import vn.mep.finance.events.PaymentReversed;
import vn.mep.finance.events.SalaryPaid;
import vn.mep.finance.events.SupplierPaymentMade;
import vn.mep.finance.events.SupplierPaymentMade.SettledLine;
import vn.mep.finance.events.TaxPaid;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.finance.internal.FinanceLocks;
import vn.mep.finance.internal.PartnerDebts;
import vn.mep.finance.internal.PartnerDebts.Debt;
import vn.mep.finance.internal.Reversals;
import vn.mep.finance.internal.cash.CashAccount;
import vn.mep.finance.internal.cash.CashAccountRepository;
import vn.mep.finance.internal.cash.CashAccountStatus;
import vn.mep.finance.internal.cash.CashKind;
import vn.mep.hr.ContributionAmounts;
import vn.mep.hr.HrApi;
import vn.mep.hr.PayableKind;
import vn.mep.hr.SalaryPayable;
import vn.mep.masterdata.CustomerBankAccountInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.SupplierBankAccountInfo;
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
 * Phiếu chi trả tiền nhà cung cấp FIN-PAY (ADR 0036, mục 4.2 và 6 của đặc tả): lập (đề nghị chi), sửa, xóa nháp, trình
 * ({@code finance.payment:create}), duyệt và trả về ({@code :approve}), xem ({@code :read}).
 * <ul>
 *   <li>Quỹ chi tiền đang dùng và cùng đơn vị với phiếu; nhà cung cấp đang dùng. Quỹ là tài khoản ngân hàng thì phải chọn tài
 *       khoản ngân hàng của nhà cung cấp (đang dùng): phiếu chép bản chụp tài khoản đó, và lúc trình và lúc duyệt kiểm lại tài
 *       khoản chưa đổi kể từ bản chụp ({@code PAYEE_CHANGED}). Quỹ tiền mặt thì không có tài khoản nhận.</li>
 *   <li>Tài khoản nhận mới thêm hoặc mới đổi trong {@value #RECENT_CHANGE_DAYS} ngày trước lúc trình đòi thêm một cấp duyệt
 *       sau luồng (mục 10.3): quyết định một lần lúc trình, lưu vào phiếu, nên đứng yên suốt lượt duyệt; người duyệt thêm phải
 *       khác mọi người đã duyệt (tách nhiệm {@code FULL}).</li>
 *   <li>Các dòng chỉ đích danh chứng từ công nợ mà phiếu đóng (mỗi chứng từ một dòng, tổng không vượt số chi); phần còn lại là
 *       tiền ứng trước cho nhà cung cấp.</li>
 *   <li>Duyệt đủ cấp thì phiếu {@code APPROVED}, được cấp số và cùng transaction phát sự kiện {@link SupplierPaymentMade}. Bút
 *       toán do bộ hạch toán của {@code accounting} ghi sau đó (outbox); phiếu sang {@code POSTED} qua
 *       {@link PaymentPostingTarget}. Module này không ghi sổ cái. Chi sai thì lập phiếu đảo
 *       ({@link #reverse}, ADR 0067).</li>
 *   <li>Trả tiền khách hàng ({@code CUSTOMER_REFUND}, ADR 0069) cùng luật về quỹ và tài khoản nhận, nhưng mỗi dòng trỏ một khoản doanh nghiệp đang nợ
 *       khách và tổng phải bằng số chi ({@link CustomerRefundRules}); phát {@link CustomerRefunded}.</li>
 *   <li>Bốn loại trả lương, tạm ứng, bảo hiểm, thuế ({@link PaymentKind}, ADR 0059) theo {@link PayrollPaymentRules} thay cho luật nhà cung cấp ở
 *       trên, và phát {@link SalaryPaid} (FIN-SAL).</li>
 *   <li>Nộp thuế ({@code TAX}, ADR 0071) theo {@link TaxPaymentRules}: dòng là tài khoản thuế và kỳ thuế; phát {@link TaxPaid}.</li>
 * </ul>
 */
@Service
public class PaymentService {

    static final String TOPIC = "fin.payment";

    /** Số ngày sau khi tài khoản nhận được thêm hoặc đổi mà phiếu chi trả vào đó đòi thêm một cấp duyệt (mục 10.3). */
    static final int RECENT_CHANGE_DAYS = 7;

    /** Loại chứng từ công nợ mà phiếu chi được đóng: phiếu kế toán (công nợ nhập tay). */
    static final String JOURNAL_VOUCHER = "JOURNAL_VOUCHER";

    /** Hóa đơn mua hàng (GĐ 2 lát 2): mỗi hóa đơn một khoản mở 331 mang hạn thanh toán. */
    static final String SUPPLIER_INVOICE = "SUPPLIER_INVOICE";

    private static final String READ = "finance.payment:read";
    private static final String CREATE = "finance.payment:create";
    private static final String APPROVE = "finance.payment:approve";

    private final PaymentRepository payments;
    private final CashAccountRepository cashAccounts;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final PayrollPaymentRules payrollRules;
    private final CustomerRefundRules refundRules;
    private final TaxPaymentRules taxRules;
    private final HrApi hr;
    private final PlatformApi platform;
    private final Clock clock;
    private final Reversals reversals;
    private final PendingTransfers transfers;
    private final FinanceLocks locks;
    private final StepUp stepUp;
    private final PartnerDebts debts;
    private final DataScopes scopes;

    PaymentService(
            PaymentRepository payments,
            CashAccountRepository cashAccounts,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            PayrollPaymentRules payrollRules,
            CustomerRefundRules refundRules,
            TaxPaymentRules taxRules,
            HrApi hr,
            PlatformApi platform,
            Clock clock,
            Reversals reversals,
            PendingTransfers transfers,
            FinanceLocks locks,
            StepUp stepUp,
            PartnerDebts debts,
            DataScopes scopes) {
        this.payments = payments;
        this.cashAccounts = cashAccounts;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.payrollRules = payrollRules;
        this.refundRules = refundRules;
        this.taxRules = taxRules;
        this.hr = hr;
        this.platform = platform;
        this.clock = clock;
        this.reversals = reversals;
        this.transfers = transfers;
        this.locks = locks;
        this.stepUp = stepUp;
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

    /** Một dòng của phiếu nộp thuế; {@code accountCode} trống là tài khoản mặc định của loại thuế. */
    public record TaxAllocation(TaxType taxType, @Nullable String accountCode, String period, BigDecimal amount) {

        public TaxAllocation {
            Objects.requireNonNull(taxType, "taxType");
            Objects.requireNonNull(period, "period");
            Objects.requireNonNull(amount, "amount");
        }
    }

    /**
     * Nội dung của phiếu nháp khi lập hoặc sửa.
     *
     * @param supplierId   nhà cung cấp, chỉ với phiếu trả nhà cung cấp
     * @param customerId   khách hàng, chỉ với phiếu trả tiền khách hàng
     * @param payableId    đợt chi lương hoặc tạm ứng, với loại trả người lao động
     * @param lateReason   lý do chi lương sau tháng trả dự kiến
     * @param contribution tháng và số nộp, với loại nộp bảo hiểm, thuế TNCN
     * @param taxLines     dòng thuế, chỉ với phiếu nộp thuế
     */
    public record PaymentContent(
            UUID orgUnitId,
            LocalDate docDate,
            UUID cashAccountId,
            PaymentKind kind,
            @Nullable UUID supplierId,
            @Nullable UUID customerId,
            String payeeName,
            @Nullable UUID supplierBankAccountId,
            @Nullable UUID customerBankAccountId,
            BigDecimal amount,
            String description,
            List<Allocation> lines,
            @Nullable UUID payableId,
            @Nullable String lateReason,
            PaymentPayroll.@Nullable Contribution contribution,
            List<TaxAllocation> taxLines) {

        public PaymentContent {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(cashAccountId, "cashAccountId");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(payeeName, "payeeName");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(description, "description");
            lines = List.copyOf(lines);
            taxLines = List.copyOf(taxLines);
        }

        /** Nhà cung cấp hoặc khách hàng nhận tiền, theo loại phiếu. */
        @Nullable
        UUID partnerId() {
            return kind == PaymentKind.CUSTOMER_REFUND ? customerId : supplierId;
        }

        @Nullable
        UUID payeeAccountId() {
            return kind == PaymentKind.CUSTOMER_REFUND ? customerBankAccountId : supplierBankAccountId;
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
            @Nullable PaymentKind kind,
            @Nullable UUID supplierId,
            @Nullable UUID customerId,
            @Nullable UUID cashAccountId,
            @Nullable UUID orgUnitId,
            @Nullable UUID settleDocId) {}

    /**
     * Phiếu có ngày trong {@code [from, to]}, ở phạm vi của người xem.
     *
     * @throws BusinessException {@code INVALID_PARAMETER} khi {@code from} sau {@code to}
     */
    @PreAuthorize("hasAuthority('finance.payment:read')")
    @Transactional(readOnly = true)
    public Page<Payment> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        Specification<Payment> inRange = (root, query, cb) -> cb.between(root.get("docDate"), from, to);
        Page<Payment> page = payments.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("kind", filter.kind()))
                        .and(TextSearch.equal("supplierId", filter.supplierId()))
                        .and(TextSearch.equal("customerId", filter.customerId()))
                        .and(TextSearch.equal("cashAccountId", filter.cashAccountId()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(settling(filter.settleDocId()))
                        .and(TextSearch.of(filter.q()).in("docNo", "payeeName", "description")),
                pageable);
        Map<UUID, UUID> reversed = new HashMap<>();
        payments.findByReversalOfIdIn(page.map(Payment::requireId).getContent())
                .forEach(reversal ->
                        reversed.put(Objects.requireNonNull(reversal.getReversalOfId()), reversal.requireId()));
        page.forEach(payment -> payment.showReversedBy(reversed.get(payment.requireId())));
        return page;
    }

    /** Phiếu có dòng đóng một chứng từ, kể cả khi dòng nêu khoản công nợ mở. */
    private static Specification<Payment> settling(@Nullable UUID settleDocId) {
        return (root, query, cb) -> {
            if (settleDocId == null) {
                return cb.conjunction();
            }
            Subquery<Integer> lines = Objects.requireNonNull(query).subquery(Integer.class);
            Root<PaymentLine> line = lines.from(PaymentLine.class);
            lines.select(cb.literal(1))
                    .where(cb.equal(line.get("payment"), root), cb.equal(line.get("settleDocId"), settleDocId));
            return cb.exists(lines);
        };
    }

    @PreAuthorize("hasAuthority('finance.payment:read')")
    @Transactional(readOnly = true)
    public Payment get(UUID id) {
        return loaded(readable(id));
    }

    /**
     * Lập phiếu nháp; kiểm nội dung và tham chiếu ngay để người lập biết lỗi sớm (kiểm lại lúc trình và lúc duyệt).
     *
     * @throws BusinessException {@code VALIDATION}, {@code PAYMENT_INVALID}, {@code REFERENCE_INVALID}
     */
    @PreAuthorize("hasAuthority('finance.payment:create')")
    @Transactional
    public Payment create(PaymentContent content) {
        requireScope(CREATE, content.orgUnitId());
        List<PaymentLine.Content> lines = checked(content);
        List<PaymentTaxLine.Content> taxLines = checkedTaxLines(content);
        Payment payment = new Payment(header(content), lines);
        payment.replaceTaxLines(taxLines);
        Payment saved = payments.saveAndFlush(payment);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Sửa phiếu nháp (thay phần đầu, bản chụp tài khoản nhận và cả bộ dòng).
     *
     * @throws BusinessException {@code VALIDATION}, {@code PAYMENT_INVALID}, {@code REFERENCE_INVALID}, {@code CONFLICT},
     *     {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('finance.payment:create')")
    @Transactional
    public Payment update(UUID id, long expectedVersion, PaymentContent content) {
        Payment payment = payments.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, payment.getOrgUnitId());
        requireScope(CREATE, content.orgUnitId());
        // findForLineEdit đã tăng version của gốc một lần (xem SampleVoucherService.editLine).
        ETags.requireVersion(payment, expectedVersion + 1);
        if (payment.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa được phiếu chi còn nháp.");
        }
        if (payment.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không sửa được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        if (payment.getKind() != content.kind()) {
            throw new BusinessException(
                    FinanceErrorCode.PAYMENT_INVALID,
                    "Phiếu chi không hợp lệ.",
                    List.of(new FieldViolation(
                            "kind", "Loại phiếu chi không đổi sau khi lập; xóa rồi lập phiếu khác.")));
        }
        List<PaymentLine.Content> lines = checked(content);
        List<PaymentTaxLine.Content> taxLines = checkedTaxLines(content);
        payment.changeHeader(header(content));
        payment.replaceLines(lines);
        payment.replaceTaxLines(taxLines);
        Payment saved = payments.saveAndFlush(payment);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Xóa phiếu nháp (database cũng chặn xóa phiếu khác nháp, {@code MEP01}).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('finance.payment:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        Payment payment = writable(id, CREATE);
        ETags.requireVersion(payment, expectedVersion);
        if (payment.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ xóa được phiếu chi còn nháp.");
        }
        payments.delete(payment);
        payments.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình duyệt: kiểm lại quỹ, nhà cung cấp và tài khoản nhận còn dùng được và chưa đổi, quyết định số cấp duyệt thêm, rồi
     * chuyển sang chờ duyệt.
     *
     * @throws BusinessException {@code REFERENCE_INVALID}, {@code PAYEE_CHANGED}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('finance.payment:create')")
    @Transactional
    public Payment submit(UUID id, @Nullable String comment) {
        Payment payment = loaded(writable(id, CREATE));
        UUID original = payment.getReversalOfId();
        if (original != null) {
            requireReversible(original);
        } else if (payment.getKind().toPartner()) {
            Payment.PayeeAccount payee = requirePayable(payment);
            payment.decideExtraApprovalLevels(isRecentlyChanged(payee) ? 1 : 0);
        } else {
            requireOwed(payment);
        }
        lifecycle.submit(payment, comment);
        Payment saved = payments.saveAndFlush(payment);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp (kể cả cấp thêm của tài khoản nhận mới đổi) thì phiếu được cấp số và cùng transaction phát
     * sự kiện FIN-PAY; ghi sổ cái là việc của bộ hạch toán.
     *
     * @throws BusinessException {@code CONFLICT}, {@code REFERENCE_INVALID}, {@code PAYEE_CHANGED}, các lỗi của khung chứng từ
     */
    @PreAuthorize("hasAuthority('finance.payment:approve')")
    @Transactional
    public Payment approve(UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        Payment payment = writable(id, APPROVE);
        ETags.requireVersion(payment, expectedVersion);
        loaded(payment);
        UUID original = payment.getReversalOfId();
        boolean toPartner = payment.getKind().toPartner();
        if (original != null) {
            stepUp.require();
            requireReversible(original);
        } else if (toPartner) {
            requirePayable(payment);
        } else {
            requireOwed(payment);
        }
        DocumentStatus status = lifecycle.approve(payment, comment, exceptionReason);
        Payment saved = payments.saveAndFlush(payment);
        if (status == DocumentStatus.APPROVED) {
            if (original != null) {
                if (saved.getKind().fromPayroll()) {
                    payrollRules.reverse(saved, original);
                }
                platform.publish(PaymentReversed.EVENT_TYPE, TOPIC, id, reversalEvent(saved, original));
            } else if (payment.getKind() == PaymentKind.CUSTOMER_REFUND) {
                platform.publish(
                        CustomerRefunded.EVENT_TYPE, TOPIC, id, refundRules.event(saved, cashAccountOf(saved)));
            } else if (toPartner) {
                platform.publish(SupplierPaymentMade.EVENT_TYPE, TOPIC, id, event(saved));
            } else if (payment.getKind() == PaymentKind.TAX) {
                platform.publish(TaxPaid.EVENT_TYPE, TOPIC, id, taxRules.event(saved, cashAccountOf(saved)));
            } else {
                payrollRules.settle(saved);
                platform.publish(SalaryPaid.EVENT_TYPE, TOPIC, id, payrollRules.event(saved, cashAccountOf(saved)));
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
    @PreAuthorize("hasAuthority('finance.payment:approve')")
    @Transactional
    public Payment returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        Payment payment = writable(id, APPROVE);
        ETags.requireVersion(payment, expectedVersion);
        lifecycle.returnToDraft(payment, comment);
        if (payment.getReversalOfId() == null) {
            payrollRules.release(payment);
        }
        Payment saved = payments.saveAndFlush(payment);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Lập phiếu đảo nháp của phiếu chi đã ghi sổ (ADR 0067): chép nguyên nội dung, chỉ khác ngày và diễn giải. Xếp hàng
     * cùng khóa với việc lập lệnh chuyển tiền, nên một phiếu không vừa bị đảo vừa được gửi đi.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code VALIDATION}, {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}
     */
    @PreAuthorize("hasAuthority('finance.payment:create')")
    @Transactional
    public Payment reverse(UUID id, @Nullable LocalDate docDate, @Nullable String reason) {
        locks.lock(FinanceLocks.BANK_SETTLEMENT);
        Payment original = payments.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, original.getOrgUnitId());
        ReversalRequest request = reversals.checked(original, docDate, reason);
        requireReversible(original);
        payments.findByReversalOfId(id).ifPresent(existing -> {
            throw Reversals.alreadyReversed(original, existing.requireId());
        });
        Payment saved = payments.saveAndFlush(Payment.reversalOf(
                original, request.docDate(), "Đảo phiếu chi " + original.getDocNo() + ": " + request.reason()));
        platform.notifyChange(TOPIC, id);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    private void requireReversible(UUID originalId) {
        locks.lock(FinanceLocks.BANK_SETTLEMENT);
        requireReversible(find(originalId));
    }

    /** Gọi dưới khóa {@code BANK_SETTLEMENT}: lệnh chuyển tiền và sao kê không đổi giữa lúc kiểm và lúc ghi. */
    private void requireReversible(Payment original) {
        reversals.requireReversible(original);
        transfers.of(original.requireId()).ifPresent(transfer -> {
            throw Reversals.notReversible("Phiếu " + original.getDocNo() + " nằm trong lệnh chuyển tiền "
                    + transfer.orderCode()
                    + (transfer.exported()
                            ? " đã xuất tệp mà sao kê chưa khớp. Nạp sao kê để biết tiền đã đi hay chưa, hoặc ghi ngân hàng"
                                    + " chưa trả phiếu này."
                            : " chưa xuất tệp. Hủy lệnh đó trước."));
        });
        if (original.getKind().fromPayroll()) {
            payrollRules.requireReversible(original);
        }
    }

    private static PaymentReversed reversalEvent(Payment payment, UUID original) {
        return new PaymentReversed(
                SupplierPaymentMade.DOCUMENT_TYPE,
                payment.requireId(),
                payment.getDocNo(),
                payment.getDocDate(),
                payment.getOrgUnitId(),
                original);
    }

    @PreAuthorize("hasAuthority('finance.payment:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    /** Đợt chi lương và tạm ứng đang chờ chi, để chọn khi lập phiếu. */
    @PreAuthorize("hasAuthority('finance.payment:create')")
    @Transactional(readOnly = true)
    public List<SalaryPayable> openPayables() {
        DataScope scope = scopes.of(CREATE);
        return hr.openPayables().stream()
                .filter(payable -> scope.contains(payable.orgUnitId()))
                .toList();
    }

    /** Từng khoản doanh nghiệp đang nợ khách hàng và số còn trả lại được, để chọn khi lập phiếu (ADR 0069). */
    @PreAuthorize("hasAuthority('finance.payment:create')")
    @Transactional(readOnly = true)
    public List<Debt> customerCredits(UUID customerId) {
        return debts.open(Side.CUSTOMER_CREDIT, customerId, null);
    }

    /** Từng khoản doanh nghiệp đang nợ nhà cung cấp và số còn trả được, để chọn khi lập phiếu. */
    @PreAuthorize("hasAuthority('finance.payment:create')")
    @Transactional(readOnly = true)
    public List<Debt> openDebts(UUID supplierId) {
        return debts.open(Side.SUPPLIER_DEBT, supplierId, null);
    }

    /** Số thuế còn phải nộp của một kỳ theo từng tài khoản, để chọn khi lập phiếu nộp thuế (ADR 0071). */
    @PreAuthorize("hasAuthority('finance.payment:create')")
    @Transactional(readOnly = true)
    public TaxPaymentRules.Dues taxDues(String period) {
        if (!scopes.of(CREATE).isAll()) {
            throw new BusinessException(
                    CommonErrorCode.FORBIDDEN,
                    "Số thuế còn phải nộp tính trên cả doanh nghiệp nên quyền lập phiếu chi phải được giao ở toàn doanh nghiệp");
        }
        return taxRules.dues(period);
    }

    /** Khoản phải trả của phiếu chi lương hoặc tạm ứng, đọc lại từ {@code hr}: cho người duyệt thấy số tài khoản nhận mới đổi. */
    @PreAuthorize("hasAuthority('finance.payment:read')")
    @Transactional(readOnly = true)
    public SalaryPayable payable(UUID id) {
        Payment payment = readable(id);
        PayableKind kind = payment.getKind().payable();
        UUID payableId = payment.payroll().payableId();
        return (kind == null || payableId == null ? Optional.<SalaryPayable>empty() : hr.salaryPayable(kind, payableId))
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Phiếu chi " + id + " không trả lương hay tạm ứng."));
    }

    /** Số bảo hiểm, thuế còn phải nộp trong một tháng lương của pháp nhân chứa đơn vị này; quyền phải bao trùm cả pháp nhân. */
    @PreAuthorize("hasAuthority('finance.payment:create')")
    @Transactional(readOnly = true)
    public ContributionAmounts contributionsDue(UUID orgUnitId, YearMonth month) {
        UUID legalEntityId = payrollRules.legalEntity(orgUnitId);
        requireScope(CREATE, legalEntityId);
        return hr.contributionsDue(legalEntityId, month);
    }

    /** Kiểm dạng và tham chiếu của nội dung; trả các dòng đã chuẩn hóa. */
    private List<PaymentLine.Content> checked(PaymentContent content) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!isPositiveVnd(content.amount())) {
            violations.add(new FieldViolation("amount", "Số tiền chi là số VND nguyên dương."));
        }
        boolean refund = content.kind() == PaymentKind.CUSTOMER_REFUND;
        if (content.kind() == PaymentKind.SUPPLIER && content.supplierId() == null) {
            violations.add(new FieldViolation("supplierId", "Phiếu chi nhà cung cấp phải chọn nhà cung cấp."));
        }
        if (refund && content.customerId() == null) {
            violations.add(new FieldViolation("customerId", "Phiếu trả tiền khách hàng phải chọn khách hàng."));
        }
        if (refund && (content.supplierId() != null || content.supplierBankAccountId() != null)) {
            violations.add(new FieldViolation("supplierId", "Phiếu trả tiền khách hàng không có nhà cung cấp."));
        }
        if (!refund && (content.customerId() != null || content.customerBankAccountId() != null)) {
            violations.add(new FieldViolation("customerId", "Chỉ phiếu trả tiền khách hàng mới có khách hàng."));
        }
        if (content.kind().toPartner()
                && (content.payableId() != null || content.lateReason() != null || content.contribution() != null)) {
            violations.add(new FieldViolation("kind", "Phiếu chi cho đối tác không mang khoản lương hay khoản nộp."));
        }
        if (content.kind() != PaymentKind.TAX && !content.taxLines().isEmpty()) {
            violations.add(new FieldViolation("taxLines", "Chỉ phiếu nộp thuế mới có dòng thuế."));
        }
        Set<String> seen = new HashSet<>();
        BigDecimal allocated = BigDecimal.ZERO;
        for (int i = 0; i < content.lines().size(); i++) {
            Allocation line = content.lines().get(i);
            String field = "lines[" + i + "]";
            if (!PartnerDebts.accepts(refund ? Side.CUSTOMER_CREDIT : Side.SUPPLIER_DEBT, line.settleDocType())) {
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
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Phiếu chi không hợp lệ.", violations);
        }
        if (!content.kind().toPartner()) {
            return List.of();
        }
        if (refund && allocated.compareTo(content.amount()) != 0) {
            throw new BusinessException(
                    FinanceErrorCode.PAYMENT_INVALID,
                    "Phiếu trả tiền khách hàng phải chỉ rõ từng khoản được trả.",
                    List.of(new FieldViolation("lines", "Tổng các dòng phải bằng đúng số tiền chi.")));
        }
        if (allocated.compareTo(content.amount()) > 0) {
            throw new BusinessException(
                    FinanceErrorCode.PAYMENT_INVALID,
                    "Tổng số tiền đóng vào chứng từ công nợ vượt số tiền chi.",
                    List.of(new FieldViolation("lines", "Tổng phân bổ không được vượt số tiền chi.")));
        }
        requireUsable(
                content.orgUnitId(),
                content.cashAccountId(),
                content.kind(),
                Objects.requireNonNull(content.partnerId(), "partnerId"),
                content.payeeAccountId(),
                null);
        return content.lines().stream()
                .map(line -> new PaymentLine.Content(line.settleDocType(), line.settleDocId(), line.amount()))
                .toList();
    }

    private List<PaymentTaxLine.Content> checkedTaxLines(PaymentContent content) {
        return content.kind() == PaymentKind.TAX ? taxRules.checked(content) : List.of();
    }

    /** Lúc trình và mỗi lần duyệt phiếu không trả cho đối tác. */
    private void requireOwed(Payment payment) {
        if (payment.getKind() == PaymentKind.TAX) {
            taxRules.requireUsable(payment);
        } else {
            payrollRules.claim(payment);
        }
    }

    /** Phần đầu của phiếu kèm bản chụp tài khoản nhận lấy lại từ dữ liệu chủ (đã kiểm ở {@link #checked}). */
    private Payment.Header header(PaymentContent content) {
        PaymentPayroll payroll = content.kind().fromPayroll() ? payrollRules.checked(content) : null;
        Payment.PayeeAccount payee = null;
        UUID accountId = content.payeeAccountId();
        UUID partnerId = content.partnerId();
        if (accountId != null && partnerId != null) {
            payee = activeAccount(content.kind(), partnerId, accountId)
                    .orElseThrow(() -> new IllegalStateException("Tài khoản nhận " + accountId + " vừa kiểm đã mất."));
        }
        return new Payment.Header(
                content.orgUnitId(),
                content.docDate(),
                content.cashAccountId(),
                content.kind(),
                content.supplierId(),
                content.customerId(),
                content.payeeName(),
                payee,
                content.amount(),
                content.description(),
                payroll);
    }

    /**
     * Kiểm lại phiếu đã lập: tham chiếu còn dùng được, tài khoản nhận chưa đổi so với bản chụp, và không dòng nào vượt số còn nợ của
     * khoản nó đóng.
     *
     * @return tài khoản nhận hiện tại, hoặc {@code null} khi chi tiền mặt
     */
    private Payment.@Nullable PayeeAccount requirePayable(Payment payment) {
        PaymentKind kind = payment.getKind();
        UUID partnerId = Objects.requireNonNull(
                kind == PaymentKind.CUSTOMER_REFUND ? payment.getCustomerId() : payment.getSupplierId(), "partnerId");
        Payment.PayeeAccount payee = requireUsable(
                payment.getOrgUnitId(),
                payment.getCashAccountId(),
                kind,
                partnerId,
                payment.getPayeeAccountId(),
                payment.payeeAccount());
        debts.requireCovered(
                kind == PaymentKind.CUSTOMER_REFUND ? Side.CUSTOMER_CREDIT : Side.SUPPLIER_DEBT,
                partnerId,
                payment.requireId(),
                debtLines(payment));
        return payee;
    }

    /**
     * Quỹ đang dùng (giữ khóa chia sẻ tới hết transaction) và cùng đơn vị với phiếu; đơn vị và nhà cung cấp đang dùng (khách hàng đã ngừng giao
     * dịch vẫn được trả lại tiền); tài khoản nhận đúng như loại quỹ (ngân hàng thì phải có tài khoản đang dùng của chính đối tác này, tiền mặt
     * thì không có). Có {@code snapshot} thì tài khoản còn phải y nguyên bản chụp.
     */
    private Payment.@Nullable PayeeAccount requireUsable(
            UUID orgUnitId,
            UUID cashAccountId,
            PaymentKind kind,
            UUID partnerId,
            @Nullable UUID payeeAccountId,
            Payment.@Nullable PayeeAccount snapshot) {
        boolean refund = kind == PaymentKind.CUSTOMER_REFUND;
        String accountField = refund ? "customerBankAccountId" : "supplierBankAccountId";
        List<FieldViolation> violations = new ArrayList<>();
        if (!orgUnits.existsActive(orgUnitId)) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
        if (refund && !masterData.customerExists(partnerId)) {
            violations.add(new FieldViolation("customerId", "Khách hàng không có trong doanh nghiệp."));
        }
        if (!refund && !masterData.supplierUsable(partnerId)) {
            violations.add(
                    new FieldViolation("supplierId", "Nhà cung cấp chưa được duyệt, đã ngừng dùng hoặc không có."));
        }
        CashAccount cashAccount = cashAccounts.findForShare(cashAccountId).orElse(null);
        Payment.PayeeAccount payee = null;
        if (cashAccount == null || cashAccount.getStatus() != CashAccountStatus.ACTIVE) {
            violations.add(new FieldViolation("cashAccountId", "Quỹ đã ngừng dùng hoặc không có trong doanh nghiệp."));
        } else if (!cashAccount.getOrgUnitId().equals(orgUnitId)) {
            violations.add(new FieldViolation("cashAccountId", "Quỹ thuộc đơn vị khác với đơn vị lập phiếu."));
        } else if (cashAccount.getKind() == CashKind.BANK) {
            if (payeeAccountId == null) {
                violations.add(new FieldViolation(
                        accountField, "Chi qua tài khoản ngân hàng thì phải chọn tài khoản nhận tiền."));
            } else {
                payee = activeAccount(kind, partnerId, payeeAccountId).orElse(null);
                if (payee == null) {
                    violations.add(new FieldViolation(
                            accountField,
                            "Tài khoản nhận tiền đã ngừng dùng hoặc không phải của "
                                    + (refund ? "khách hàng" : "nhà cung cấp") + " này."));
                }
            }
        } else if (payeeAccountId != null) {
            violations.add(
                    new FieldViolation(accountField, "Chi tiền mặt thì không chọn tài khoản ngân hàng nhận tiền."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    FinanceErrorCode.REFERENCE_INVALID, "Phiếu chi có tham chiếu không dùng được.", violations);
        }
        if (payee != null && snapshot != null && !snapshot.equals(payee)) {
            throw new BusinessException(
                    FinanceErrorCode.PAYEE_CHANGED,
                    "Tài khoản nhận tiền của " + (refund ? "khách hàng" : "nhà cung cấp")
                            + " đã đổi từ lúc lập phiếu chi. Hãy trả phiếu về nháp, chọn lại tài khoản để lấy thông tin mới rồi"
                            + " trình lại.");
        }
        return payee;
    }

    /** Tài khoản đang dùng của đối tác nhận tiền, đọc từ dữ liệu chủ kèm khóa chia sẻ. */
    private Optional<Payment.PayeeAccount> activeAccount(PaymentKind kind, UUID partnerId, UUID accountId) {
        if (kind == PaymentKind.CUSTOMER_REFUND) {
            return masterData
                    .customerBankAccount(partnerId, accountId)
                    .filter(CustomerBankAccountInfo::active)
                    .map(info -> new Payment.PayeeAccount(
                            info.id(),
                            info.bankName(),
                            info.accountNo(),
                            info.accountHolder(),
                            info.detailsChangedAt()));
        }
        return masterData
                .supplierBankAccount(partnerId, accountId)
                .filter(SupplierBankAccountInfo::active)
                .map(info -> new Payment.PayeeAccount(
                        info.id(), info.bankName(), info.accountNo(), info.accountHolder(), info.detailsChangedAt()));
    }

    /** Tài khoản nhận mới thêm hoặc mới đổi trong {@value #RECENT_CHANGE_DAYS} ngày trước lúc này. */
    private boolean isRecentlyChanged(Payment.@Nullable PayeeAccount payee) {
        if (payee == null) {
            return false;
        }
        Instant threshold = clock.instant().minus(Duration.ofDays(RECENT_CHANGE_DAYS));
        return payee.changedAt().isAfter(threshold);
    }

    private static UUID supplierOf(Payment payment) {
        return Objects.requireNonNull(payment.getSupplierId(), "supplierId");
    }

    private CashAccount cashAccountOf(Payment payment) {
        return cashAccounts
                .findById(payment.getCashAccountId())
                .orElseThrow(
                        () -> new IllegalStateException("Phiếu chi " + payment.requireId() + " trỏ tới quỹ không có."));
    }

    private SupplierPaymentMade event(Payment payment) {
        CashAccount cashAccount = cashAccountOf(payment);
        return new SupplierPaymentMade(
                SupplierPaymentMade.DOCUMENT_TYPE,
                payment.requireId(),
                payment.getDocNo(),
                payment.getDocDate(),
                payment.getOrgUnitId(),
                supplierOf(payment),
                payment.getCashAccountId(),
                cashAccount.getLedgerAccountCode(),
                payment.getAmount(),
                payment.unallocatedAmount(),
                settled(payment, JOURNAL_VOUCHER),
                settled(payment, SUPPLIER_INVOICE),
                settled(payment, PartnerBalances.OPEN_ITEM));
    }

    /** Dòng đóng chứng từ của một loại: dòng quy tắc chỉ định loại cố định nên mỗi loại một danh sách trong sự kiện. */
    static List<SettledLine> settled(Payment payment, String settleDocType) {
        return payment.sortedLines().stream()
                .filter(line -> line.getSettleDocType().equals(settleDocType))
                .map(line -> new SettledLine(line.getSettleDocId(), line.getAmount()))
                .toList();
    }

    private static List<PartnerDebts.Line> debtLines(Payment payment) {
        return payment.sortedLines().stream()
                .map(line -> new PartnerDebts.Line(line.getSettleDocType(), line.getSettleDocId(), line.getAmount()))
                .toList();
    }

    static boolean isPositiveVnd(BigDecimal value) {
        return value.signum() > 0 && value.stripTrailingZeros().scale() <= 0;
    }

    private void requireScope(String permission, UUID orgUnitId) {
        scopes.requireWriteScope(permission, orgUnitId, "phiếu chi");
    }

    private Payment readable(UUID id) {
        Payment payment = find(id);
        if (!scopes.of(READ).contains(payment.getOrgUnitId())) {
            throw notFound(id);
        }
        return payment;
    }

    private Payment writable(UUID id, String permission) {
        Payment payment = find(id);
        requireScope(permission, payment.getOrgUnitId());
        return payment;
    }

    private Payment find(UUID id) {
        return payments.findById(id).orElseThrow(() -> notFound(id));
    }

    private Payment loaded(Payment payment) {
        payment.sortedLines();
        payment.sortedTaxLines();
        payment.showOpenItems(debts.sourcesOf(debtLines(payment)));
        payment.showReversedBy(payments.findByReversalOfId(payment.requireId())
                .map(Payment::requireId)
                .orElse(null));
        if (payment.getReversalOfId() == null && payment.getStatus() != DocumentStatus.POSTED) {
            if (payment.getKind() == PaymentKind.CUSTOMER_REFUND) {
                payment.showWarnings(refundRules.warningsOf(payment));
            } else if (payment.getKind() == PaymentKind.SUPPLIER) {
                payment.showWarnings(debts.warnings(debtLines(payment)));
            } else if (payment.getKind() == PaymentKind.TAX) {
                payment.showWarnings(taxRules.warningsOf(payment));
            }
        }
        return payment;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy phiếu chi " + id);
    }
}
