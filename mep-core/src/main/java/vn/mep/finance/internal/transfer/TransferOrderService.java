package vn.mep.finance.internal.transfer;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.events.SupplierPaymentMade;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.finance.internal.FinanceLocks;
import vn.mep.finance.internal.cash.CashAccount;
import vn.mep.finance.internal.cash.CashAccountRepository;
import vn.mep.finance.internal.cash.CashAccountStatus;
import vn.mep.finance.internal.cash.CashKind;
import vn.mep.finance.internal.cash.CashScopes;
import vn.mep.finance.internal.payment.Payment;
import vn.mep.finance.internal.payment.PaymentKind;
import vn.mep.finance.internal.payment.PaymentRepository;
import vn.mep.finance.internal.transfer.TransferOrder.TransferKind;
import vn.mep.finance.internal.transfer.TransferOrder.TransferStatus;
import vn.mep.hr.HrApi;
import vn.mep.hr.PayableKind;
import vn.mep.hr.SalaryPayee;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.StepUp;
import vn.mep.platform.kernel.TextSearch;

/**
 * Lệnh chuyển tiền (ADR 0061): lập từ phiếu chi đã duyệt, xuất tệp, hủy, ghi phiếu ngân hàng chưa trả. Mọi thao tác xếp hàng ở
 * {@link FinanceLocks#BANK_SETTLEMENT} cùng việc khớp sao kê, nên một phiếu không vào hai lệnh và không vừa vào lệnh vừa được khớp riêng.
 */
@Service
public class TransferOrderService {

    static final String TOPIC = "fin.transfer_order";
    static final Duration DOWNLOAD_WINDOW = Duration.ofMinutes(15);

    private static final String READ = "finance.transfer-order:read";
    private static final String EXPORT = "finance.transfer-order:export";
    private static final String CASH_ACCOUNT = "cashAccountId";
    private static final String CREATE = "finance.transfer-order:create";
    private static final String CANCEL = "finance.transfer-order:cancel";
    private static final int REASON_MIN = 10;
    private static final int REASON_MAX = 500;

    private final TransferOrderRepository orders;
    private final TransferOrderLineRepository lines;
    private final TransferOrderExportRepository exports;
    private final TransferablePayments transferable;
    private final TransferLayoutService layouts;
    private final CashAccountRepository cashAccounts;
    private final PaymentRepository payments;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final HrApi hr;
    private final PlatformApi platform;
    private final FinanceLocks locks;
    private final StepUp stepUp;
    private final CashScopes scopes;
    private final Clock clock;

    TransferOrderService(
            TransferOrderRepository orders,
            TransferOrderLineRepository lines,
            TransferOrderExportRepository exports,
            TransferablePayments transferable,
            TransferLayoutService layouts,
            CashAccountRepository cashAccounts,
            PaymentRepository payments,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            HrApi hr,
            PlatformApi platform,
            FinanceLocks locks,
            StepUp stepUp,
            CashScopes scopes,
            Clock clock) {
        this.orders = orders;
        this.lines = lines;
        this.exports = exports;
        this.transferable = transferable;
        this.layouts = layouts;
        this.cashAccounts = cashAccounts;
        this.payments = payments;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.hr = hr;
        this.platform = platform;
        this.locks = locks;
        this.stepUp = stepUp;
        this.scopes = scopes;
        this.clock = clock;
    }

    /** Lệnh kèm phiếu chi và các lần xuất. */
    public record Detail(
            TransferOrder order, List<DetailLine> lines, List<TransferOrderExport> exports, Blocked blocked) {}

    /**
     * Vì sao người đang xem không làm được từng việc với lệnh còn hiệu lực; {@code null} là không vướng gì. Chỉ để hiển thị và không nói
     * về quyền: mỗi thao tác tự kiểm lại dưới khóa.
     */
    public record Blocked(
            @Nullable String export,
            @Nullable String cancel,
            @Nullable String fail) {}

    public record DetailLine(
            TransferOrderLine line, @Nullable String paymentNo, String payeeName) {}

    /** Lệnh kèm số phiếu và tổng tiền còn hiệu lực. */
    public record Summary(TransferOrder order, int paymentCount, BigDecimal total) {}

    /** @param changedAccounts số phiếu chi có tài khoản nhận đã đổi hoặc ngừng dùng trong danh mục sau khi duyệt */
    public record Exported(TransferOrderExport export, List<String> changedAccounts) {}

    /** Tệp đã dựng để trả về; không lưu ở đâu. */
    record Download(TransferFile file, String fileName) {}

    @PreAuthorize("hasAuthority('finance.transfer-order:read')")
    @Transactional(readOnly = true)
    public Page<Summary> page(
            @Nullable String q, @Nullable UUID cashAccountId, @Nullable TransferStatus status, Pageable pageable) {
        List<TransferKind> kinds = visibleKinds();
        Specification<TransferOrder> visible =
                (root, query, cb) -> root.get("kind").in(kinds);
        Page<TransferOrder> page = orders.findAll(
                visible.and(scopes.in(READ, CASH_ACCOUNT))
                        .and(TextSearch.equal(CASH_ACCOUNT, cashAccountId))
                        .and(TextSearch.equal("status", status))
                        .and(TextSearch.of(q).in("code")),
                pageable);
        Map<UUID, List<TransferOrderLine>> byOrder =
                lines
                        .findByTransferOrderIdIn(page.getContent().stream()
                                .map(TransferOrder::requireId)
                                .toList())
                        .stream()
                        .filter(TransferOrderLine::isActive)
                        .collect(Collectors.groupingBy(TransferOrderLine::getTransferOrderId));
        return page.map(order -> {
            List<TransferOrderLine> active = byOrder.getOrDefault(order.requireId(), List.of());
            return new Summary(order, active.size(), total(active));
        });
    }

    @PreAuthorize("hasAuthority('finance.transfer-order:read')")
    @Transactional(readOnly = true)
    public Detail get(UUID id) {
        TransferOrder order = orders.findById(id)
                .filter(found -> scopes.visible(READ, found.getCashAccountId()).isPresent())
                .orElseThrow(() -> notFound(id));
        requireVisible(order);
        return detail(order);
    }

    /** Phiếu chi của quỹ đưa vào lệnh được: đã duyệt, chưa khớp sao kê, chưa ở lệnh khác. */
    @PreAuthorize("hasAuthority('finance.transfer-order:create')")
    @Transactional(readOnly = true)
    List<TransferablePayments.Candidate> candidates(UUID cashAccountId) {
        scopes.requireWrite(CREATE, cashAccountId);
        return transferable.candidates(cashAccountId);
    }

    /**
     * Lập lệnh từ các phiếu chi đã duyệt của một quỹ ngân hàng: nhiều phiếu trả nhà cung cấp, khách hàng, hoặc đúng một phiếu lương hay tạm ứng.
     *
     * @throws BusinessException {@code REFERENCE_INVALID}, {@code TRANSFER_ORDER_INVALID}
     */
    @PreAuthorize("hasAuthority('finance.transfer-order:create')")
    @Transactional
    public Detail create(UUID cashAccountId, LocalDate orderDate, List<UUID> paymentIds) {
        scopes.requireWrite(CREATE, cashAccountId);
        locks.lock(FinanceLocks.BANK_SETTLEMENT);
        requireUsableBank(cashAccountId);
        List<Payment> chosen = lockedPayments(cashAccountId, paymentIds);
        TransferKind kind = kindOf(chosen);
        if (kind == TransferKind.SUPPLIER) {
            requireRows(chosen.size(), layouts.formatOf(cashAccountId));
            requireDistinctAccounts(chosen);
        }
        String prefix = "LCT-" + orderDate.getYear() + "-";
        String last = orders.lastCode(prefix);
        int next = last == null ? 1 : Integer.parseInt(last.substring(prefix.length())) + 1;
        TransferOrder order = orders.saveAndFlush(
                new TransferOrder(prefix + String.format("%06d", next), cashAccountId, kind, orderDate));
        List<TransferOrderLine> added = new ArrayList<>();
        for (Payment payment : chosen) {
            added.add(new TransferOrderLine(
                    order.requireId(), added.size() + 1, payment.requireId(), payment.getAmount()));
        }
        lines.saveAllAndFlush(added);
        platform.notifyChange(TOPIC, order.requireId());
        return detail(order);
    }

    /**
     * Ghi nhận một lần xuất tệp. Không trả tệp: phản hồi của {@code POST} nằm lại trong bảng chống gửi trùng, còn tệp thì chỉ được đi qua
     * {@link #download}.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT}, {@code TRANSFER_ORDER_INVALID}, {@code TRANSFER_ORDER_INVALID_STATE},
     *     {@code TRANSFER_ORDER_STALE}, {@code TRANSFER_ORDER_SEPARATION}
     */
    @PreAuthorize("hasAuthority('finance.transfer-order:export')")
    @Transactional
    public Exported export(UUID id, long expectedVersion) {
        TransferOrder order = lockedOrder(id, expectedVersion);
        scopes.requireWrite(EXPORT, order.getCashAccountId());
        requireStatus(order, "xuất tệp", TransferStatus.OPEN, TransferStatus.EXPORTED);
        List<TransferOrderLine> active = activeLines(id);
        requireUnsettled(order, active, "xuất tệp");
        Map<UUID, Payment> paid = paymentsOf(active);
        requireNotApprover(paid.values());
        TransferFile file = build(order, active, paid);
        TransferOrderExport saved = exports.saveAndFlush(new TransferOrderExport(
                id,
                exports.findByTransferOrderIdOrderByExportNo(id).size() + 1,
                file.rowCount(),
                file.total(),
                file.sha256()));
        order.markExported();
        orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, id);
        return new Exported(saved, changedAccounts(active, paid));
    }

    /**
     * Dựng lại tệp của một lần xuất, cho chính người đã xuất trong {@link #DOWNLOAD_WINDOW}.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code TRANSFER_ORDER_INVALID_STATE} khi quá hạn hoặc lệnh đã hủy,
     *     {@code TRANSFER_ORDER_STALE} khi nội dung đã khác lúc xuất
     */
    @PreAuthorize("hasAuthority('finance.transfer-order:export')")
    @Transactional(readOnly = true)
    Download download(UUID id, UUID exportId) {
        TransferOrder order = orders.findById(id).orElseThrow(() -> notFound(id));
        requireVisible(order);
        scopes.requireWrite(EXPORT, order.getCashAccountId());
        TransferOrderExport export = exports.findByIdAndTransferOrderId(exportId, id)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không tìm thấy lần xuất " + exportId + " của lệnh chuyển tiền"));
        if (!CurrentUser.require().userId().equals(export.getCreatedBy())) {
            throw new AccessDeniedException("Chỉ người đã xuất mới tải được tệp");
        }
        requireStatus(order, "tải tệp", TransferStatus.EXPORTED);
        Instant exportedAt = Objects.requireNonNull(export.getCreatedAt(), "createdAt");
        if (Instant.now(clock).isAfter(exportedAt.plus(DOWNLOAD_WINDOW))) {
            throw new BusinessException(
                    FinanceErrorCode.TRANSFER_ORDER_INVALID_STATE,
                    "Tệp chỉ tải được trong " + DOWNLOAD_WINDOW.toMinutes() + " phút sau khi xuất; hãy xuất lại.");
        }
        List<TransferOrderLine> active = activeLines(id);
        TransferFile file = build(order, active, paymentsOf(active));
        if (!file.sha256().equals(export.getFileSha256())) {
            throw stale("Nội dung tệp đã khác lúc xuất; hãy xuất lại.");
        }
        return new Download(file, order.getCode() + "-" + export.getExportNo() + "." + file.extension());
    }

    /**
     * Hủy lệnh, nhả các phiếu để đưa vào lệnh khác. Lệnh đã xuất thì tiền có thể đã đi, nên phải là người khác người xuất, có lý do và
     * đăng nhập hai lớp.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT}, {@code VALIDATION}, {@code TRANSFER_ORDER_INVALID_STATE},
     *     {@code TRANSFER_ORDER_SEPARATION}
     */
    @PreAuthorize("hasAnyAuthority('finance.transfer-order:create', 'finance.transfer-order:cancel')")
    @Transactional
    public Detail cancel(UUID id, long expectedVersion, @Nullable String reason) {
        TransferOrder order = lockedOrder(id, expectedVersion);
        requireStatus(order, "hủy", TransferStatus.OPEN, TransferStatus.EXPORTED);
        List<TransferOrderLine> active = activeLines(id);
        if (order.getStatus() == TransferStatus.OPEN) {
            requirePermission(CREATE);
            scopes.requireWrite(CREATE, order.getCashAccountId());
        } else {
            requirePermission(CANCEL);
            scopes.requireWrite(CANCEL, order.getCashAccountId());
            stepUp.require();
            requireReason(reason);
            requireNotExporter(id);
        }
        requireUnsettled(order, active, "hủy");
        active.forEach(TransferOrderLine::cancel);
        lines.saveAllAndFlush(active);
        order.cancel(reason);
        TransferOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, id);
        return detail(saved);
    }

    /**
     * Ghi rằng ngân hàng chưa trả một phiếu của lệnh đã xuất; phiếu đó vào được lệnh khác.
     *
     * @throws BusinessException như {@link #cancel}
     */
    @PreAuthorize("hasAuthority('finance.transfer-order:cancel')")
    @Transactional
    public Detail fail(UUID id, UUID lineId, long expectedVersion, String reason) {
        TransferOrder order = lockedOrder(id, expectedVersion);
        scopes.requireWrite(CANCEL, order.getCashAccountId());
        requireStatus(order, "ghi phiếu chưa trả", TransferStatus.EXPORTED);
        TransferOrderLine line = lines.findByTransferOrderIdOrderByLineNo(id).stream()
                .filter(candidate -> candidate.requireId().equals(lineId))
                .findFirst()
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không tìm thấy dòng " + lineId + " của lệnh chuyển tiền"));
        if (!line.isActive()) {
            throw invalidState("Phiếu này không còn hiệu lực trong lệnh.");
        }
        requireReason(reason);
        requireNotExporter(id);
        requireUnsettled(order, List.of(line), "ghi phiếu chưa trả");
        line.fail(reason);
        lines.saveAndFlush(line);
        TransferOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, id);
        return detail(saved);
    }

    // ---- Lập

    private void requireUsableBank(UUID cashAccountId) {
        CashAccount cash = cashAccounts
                .findForShare(cashAccountId)
                .orElseThrow(() -> new BusinessException(
                        FinanceErrorCode.REFERENCE_INVALID, "Quỹ " + cashAccountId + " không có trong doanh nghiệp"));
        if (cash.getKind() != CashKind.BANK || cash.getStatus() != CashAccountStatus.ACTIVE) {
            throw new BusinessException(
                    FinanceErrorCode.REFERENCE_INVALID,
                    "Quỹ \"" + cash.getName() + "\" phải là tài khoản ngân hàng đang dùng");
        }
    }

    /** Khóa các phiếu theo thứ tự id rồi kiểm từng phiếu; kết quả theo thứ tự người dùng chọn. */
    private List<Payment> lockedPayments(UUID cashAccountId, List<UUID> paymentIds) {
        if (new HashSet<>(paymentIds).size() != paymentIds.size()) {
            throw invalid("Một phiếu chi được chọn hai lần.", List.of());
        }
        Map<UUID, Payment> found = new HashMap<>();
        for (UUID paymentId : new TreeSet<>(paymentIds)) {
            payments.findForUpdate(paymentId).ifPresent(payment -> found.put(paymentId, payment));
        }
        Set<UUID> inOrder = transferable.inOrder(paymentIds);
        Set<UUID> settled = transferable.settled(paymentIds);
        Set<UUID> reversed = transferable.reversed(paymentIds);
        List<FieldViolation> violations = new ArrayList<>();
        List<Payment> chosen = new ArrayList<>();
        for (int i = 0; i < paymentIds.size(); i++) {
            Payment payment = found.get(paymentIds.get(i));
            String problem = payment == null
                    ? "Phiếu chi không có trong doanh nghiệp."
                    : problemOf(payment, cashAccountId, inOrder, settled, reversed);
            if (payment == null || problem != null) {
                violations.add(new FieldViolation("paymentIds[" + i + "]", Objects.requireNonNull(problem)));
            } else {
                chosen.add(payment);
            }
        }
        if (!violations.isEmpty()) {
            throw invalid("Có phiếu chi không đưa vào lệnh được.", violations);
        }
        return chosen;
    }

    private static @Nullable String problemOf(
            Payment payment, UUID cashAccountId, Set<UUID> inOrder, Set<UUID> settled, Set<UUID> reversed) {
        UUID id = payment.requireId();
        if (payment.getStatus() != DocumentStatus.APPROVED && payment.getStatus() != DocumentStatus.POSTED) {
            return "Phiếu chi chưa duyệt.";
        }
        if (!payment.getCashAccountId().equals(cashAccountId)) {
            return "Phiếu " + payment.getDocNo() + " chi từ quỹ khác.";
        }
        if (!payment.getKind().toPartner() && payment.getKind().payable() == null) {
            return "Phiếu " + payment.getDocNo() + " nộp bảo hiểm hoặc thuế nên không đi bằng lệnh chuyển tiền.";
        }
        if (reversed.contains(id)) {
            return "Phiếu " + payment.getDocNo() + " là phiếu đảo hoặc đã có phiếu đảo.";
        }
        if (inOrder.contains(id)) {
            return "Phiếu " + payment.getDocNo() + " đã nằm trong một lệnh chuyển tiền khác.";
        }
        return settled.contains(id) ? "Phiếu " + payment.getDocNo() + " đã khớp với sao kê ngân hàng." : null;
    }

    private static TransferKind kindOf(List<Payment> chosen) {
        if (chosen.stream().allMatch(payment -> payment.getKind().toPartner())) {
            return TransferKind.SUPPLIER;
        }
        if (chosen.size() > 1) {
            throw invalid("Phiếu chi lương hoặc tạm ứng phải đứng riêng, mỗi lệnh một phiếu.", List.of());
        }
        return TransferKind.PAYROLL;
    }

    /** Có ngân hàng từ chối cả tệp khi một tài khoản nhận xuất hiện hai lần. */
    private static void requireDistinctAccounts(List<Payment> chosen) {
        Map<String, Payment> seen = new HashMap<>();
        List<FieldViolation> violations = new ArrayList<>();
        for (int i = 0; i < chosen.size(); i++) {
            Payment payment = chosen.get(i);
            Payment other = seen.putIfAbsent(compact(payment.getPayeeAccountNo()), payment);
            if (other != null) {
                violations.add(new FieldViolation(
                        "paymentIds[" + i + "]",
                        "Phiếu " + payment.getDocNo() + " cùng số tài khoản nhận với phiếu " + other.getDocNo() + "."));
            }
        }
        if (!violations.isEmpty()) {
            throw invalid("Mỗi tài khoản nhận chỉ được có một phiếu trong lệnh.", violations);
        }
    }

    // ---- Tệp

    private TransferFile build(TransferOrder order, List<TransferOrderLine> active, Map<UUID, Payment> paid) {
        if (active.isEmpty()) {
            throw invalid("Lệnh không còn phiếu nào có hiệu lực.", List.of());
        }
        TransferFormat format = layouts.formatOf(order.getCashAccountId());
        List<TransferFile.Row> rows = new ArrayList<>();
        if (order.getKind() == TransferKind.SUPPLIER) {
            Set<PaymentKind> kinds = active.stream()
                    .map(line -> Objects.requireNonNull(paid.get(line.getPaymentId()), "payment")
                            .getKind())
                    .collect(Collectors.toSet());
            if (kinds.contains(PaymentKind.SUPPLIER)) {
                requirePermission("masterdata.supplier-bank-account:read");
            }
            if (kinds.contains(PaymentKind.CUSTOMER_REFUND)) {
                requirePermission("masterdata.customer-bank-account:read");
            }
        }
        for (TransferOrderLine line : active) {
            Payment payment = Objects.requireNonNull(paid.get(line.getPaymentId()), "payment");
            String content = TransferFile.content(
                    Objects.requireNonNull(payment.getDocNo(), "docNo"),
                    order.getCode(),
                    payment.getDescription(),
                    format.contentMaxLength());
            for (SalaryPayee payee : payeesOf(payment)) {
                rows.add(row(payee, content));
            }
        }
        requireRows(rows.size(), format);
        requireBankCodes(rows, format);
        TransferFile file = new TransferFile(format, rows);
        if (file.total().compareTo(total(active)) != 0) {
            throw stale("Tổng danh sách người nhận khác số tiền phiếu chi đã duyệt.");
        }
        return file;
    }

    /** Người nhận của phiếu: nhà cung cấp theo bản chụp trên phiếu đã duyệt, người lao động do {@code hr} trả sau khi tự kiểm quyền. */
    private List<SalaryPayee> payeesOf(Payment payment) {
        PayableKind payable = payment.getKind().payable();
        if (payable == null) {
            return List.of(new SalaryPayee(
                    payment.getPayeeBankName(),
                    payment.getPayeeAccountNo(),
                    payment.getPayeeAccountHolder(),
                    payment.getAmount()));
        }
        return hr.salaryPayees(payable, Objects.requireNonNull(payment.getPayableId(), "payableId"));
    }

    private static TransferFile.Row row(SalaryPayee payee, String content) {
        String accountNo = compact(payee.accountNo());
        String holder = TransferFile.plain(Objects.requireNonNullElse(payee.accountHolder(), ""));
        String bankName = Objects.requireNonNullElse(payee.bankName(), "").strip();
        if (accountNo.isEmpty() || holder.isEmpty() || bankName.isEmpty()) {
            throw invalid("Có người nhận thiếu ngân hàng, số tài khoản hoặc chủ tài khoản.", List.of());
        }
        return new TransferFile.Row(accountNo, holder, bankName, payee.amount(), content);
    }

    private static void requireRows(int rows, TransferFormat format) {
        if (rows > format.maxRows()) {
            throw invalid("Lệnh có " + rows + " dòng, vượt " + format.maxRows() + " dòng của mẫu tệp.", List.of());
        }
    }

    private static void requireBankCodes(List<TransferFile.Row> rows, TransferFormat format) {
        if (!format.needsBankCode()) {
            return;
        }
        List<FieldViolation> missing = rows.stream()
                .map(TransferFile.Row::bankName)
                .filter(name -> !format.bankCodes().containsKey(name))
                .distinct()
                .sorted()
                .map(name -> new FieldViolation("bankCodes", "Ngân hàng \"" + name + "\" chưa có mã."))
                .toList();
        if (!missing.isEmpty()) {
            throw invalid("Mẫu tệp chuyển tiền thiếu mã của một số ngân hàng nhận.", missing);
        }
    }

    /** Danh mục đổi sau khi duyệt không đổi tệp: người duyệt đã đồng ý với số trên phiếu. Chỉ báo để người xuất hỏi lại. */
    private List<String> changedAccounts(List<TransferOrderLine> active, Map<UUID, Payment> paid) {
        List<String> changed = new ArrayList<>();
        for (TransferOrderLine line : active) {
            Payment payment = Objects.requireNonNull(paid.get(line.getPaymentId()), "payment");
            UUID accountId = payment.getPayeeAccountId();
            if (accountId != null && !isUnchanged(payment, accountId)) {
                changed.add(Objects.requireNonNull(payment.getDocNo(), "docNo"));
            }
        }
        return changed;
    }

    private boolean isUnchanged(Payment payment, UUID accountId) {
        UUID supplierId = payment.getSupplierId();
        UUID customerId = payment.getCustomerId();
        if (supplierId != null) {
            return masterData
                    .supplierBankAccount(supplierId, accountId)
                    .filter(account ->
                            account.active() && account.detailsChangedAt().equals(payment.getPayeeChangedAt()))
                    .isPresent();
        }
        return customerId != null
                && masterData
                        .customerBankAccount(customerId, accountId)
                        .filter(account ->
                                account.active() && account.detailsChangedAt().equals(payment.getPayeeChangedAt()))
                        .isPresent();
    }

    // ---- Điều kiện chung

    private TransferOrder lockedOrder(UUID id, long expectedVersion) {
        locks.lock(FinanceLocks.BANK_SETTLEMENT);
        TransferOrder order = orders.findForChange(id).orElseThrow(() -> notFound(id));
        requireVisible(order);
        // Khóa PESSIMISTIC_FORCE_INCREMENT đã tăng version một lần.
        ETags.requireVersion(order, expectedVersion + 1);
        return order;
    }

    /** Người không xem được phiếu chi (nhân sự) chỉ thấy lệnh lương. */
    private static List<TransferKind> visibleKinds() {
        return CurrentUser.require().hasPermission("finance.payment:read")
                ? List.of(TransferKind.values())
                : List.of(TransferKind.PAYROLL);
    }

    private static void requireVisible(TransferOrder order) {
        if (!visibleKinds().contains(order.getKind())) {
            throw notFound(order.requireId());
        }
    }

    private static void requirePermission(String permission) {
        if (!CurrentUser.require().hasPermission(permission)) {
            throw new AccessDeniedException("Thiếu quyền " + permission);
        }
    }

    private static void requireStatus(TransferOrder order, String action, TransferStatus... allowed) {
        if (!List.of(allowed).contains(order.getStatus())) {
            throw invalidState("Lệnh " + order.getCode() + " đang ở trạng thái " + order.getStatus() + " nên không "
                    + action + " được.");
        }
    }

    private static void requireReason(@Nullable String reason) {
        if (reason == null || reason.length() < REASON_MIN || reason.length() > REASON_MAX) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Lý do không hợp lệ.",
                    List.of(new FieldViolation(
                            "reason", "Lý do phải dài từ " + REASON_MIN + " đến " + REASON_MAX + " ký tự.")));
        }
    }

    private void requireNotApprover(Collection<Payment> paid) {
        requireSeparate(approverProblem(paid));
    }

    private void requireNotExporter(UUID orderId) {
        requireSeparate(exporterProblem(exports.findByTransferOrderIdOrderByExportNo(orderId)));
    }

    private static void requireSeparate(@Nullable String problem) {
        if (problem != null) {
            throw new BusinessException(FinanceErrorCode.TRANSFER_ORDER_SEPARATION, problem);
        }
    }

    private void requireUnsettled(TransferOrder order, List<TransferOrderLine> affected, String action) {
        String problem = settledProblem(order, affected, action);
        if (problem != null) {
            throw invalidState(problem);
        }
    }

    private @Nullable String approverProblem(Collection<Payment> paid) {
        Set<UUID> approved = lifecycle.approvedBy(
                CurrentUser.require().userId(),
                SupplierPaymentMade.DOCUMENT_TYPE,
                paid.stream().map(Payment::requireId).toList());
        return paid.stream()
                .filter(payment -> approved.contains(payment.requireId()))
                .findFirst()
                .map(payment -> "Bạn đã duyệt phiếu " + payment.getDocNo() + " nên người khác phải xuất tệp.")
                .orElse(null);
    }

    private static @Nullable String exporterProblem(List<TransferOrderExport> done) {
        UUID user = CurrentUser.require().userId();
        return done.stream().anyMatch(export -> user.equals(export.getCreatedBy()))
                ? "Bạn đã xuất tệp của lệnh nên người khác phải làm việc này."
                : null;
    }

    private @Nullable String settledProblem(TransferOrder order, List<TransferOrderLine> affected, String action) {
        List<UUID> ids = affected.stream().map(TransferOrderLine::getPaymentId).toList();
        return transferable.orderSettled(order.requireId())
                        || !transferable.settled(ids).isEmpty()
                ? "Ngân hàng đã trả (sao kê đã khớp) nên không " + action + " được."
                : null;
    }

    private Blocked blocked(
            TransferOrder order, List<TransferOrderLine> all, Map<UUID, Payment> paid, List<TransferOrderExport> done) {
        if (order.getStatus() == TransferStatus.CANCELLED) {
            return new Blocked(null, null, null);
        }
        List<TransferOrderLine> active =
                all.stream().filter(TransferOrderLine::isActive).toList();
        List<Payment> inForce = active.stream()
                .map(line -> Objects.requireNonNull(paid.get(line.getPaymentId()), "payment"))
                .toList();
        String exporter = order.getStatus() == TransferStatus.OPEN ? null : exporterProblem(done);
        return new Blocked(
                first(settledProblem(order, active, "xuất tệp"), () -> approverProblem(inForce)),
                first(exporter, () -> settledProblem(order, active, "hủy")),
                first(exporter, () -> settledProblem(order, List.of(), "ghi phiếu chưa trả")));
    }

    private static @Nullable String first(@Nullable String problem, Supplier<@Nullable String> next) {
        return problem != null ? problem : next.get();
    }

    private List<TransferOrderLine> activeLines(UUID orderId) {
        return lines.findByTransferOrderIdOrderByLineNo(orderId).stream()
                .filter(TransferOrderLine::isActive)
                .toList();
    }

    private Map<UUID, Payment> paymentsOf(List<TransferOrderLine> of) {
        return payments
                .findAllById(of.stream().map(TransferOrderLine::getPaymentId).toList())
                .stream()
                .collect(Collectors.toMap(Payment::requireId, Function.identity()));
    }

    private Detail detail(TransferOrder order) {
        List<TransferOrderLine> all = lines.findByTransferOrderIdOrderByLineNo(order.requireId());
        Map<UUID, Payment> paid = paymentsOf(all);
        List<TransferOrderExport> done = exports.findByTransferOrderIdOrderByExportNo(order.requireId());
        return new Detail(
                order,
                all.stream()
                        .map(line -> {
                            Payment payment = Objects.requireNonNull(paid.get(line.getPaymentId()), "payment");
                            return new DetailLine(line, payment.getDocNo(), payment.getPayeeName());
                        })
                        .toList(),
                done,
                blocked(order, all, paid, done));
    }

    static BigDecimal total(List<TransferOrderLine> of) {
        return of.stream().map(TransferOrderLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String compact(@Nullable String accountNo) {
        return accountNo == null ? "" : accountNo.replaceAll("[^A-Za-z0-9]", "");
    }

    private static BusinessException invalid(String detail, List<FieldViolation> violations) {
        return new BusinessException(FinanceErrorCode.TRANSFER_ORDER_INVALID, detail, violations);
    }

    private static BusinessException invalidState(String detail) {
        return new BusinessException(FinanceErrorCode.TRANSFER_ORDER_INVALID_STATE, detail);
    }

    private static BusinessException stale(String detail) {
        return new BusinessException(FinanceErrorCode.TRANSFER_ORDER_STALE, detail);
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy lệnh chuyển tiền " + id);
    }
}
