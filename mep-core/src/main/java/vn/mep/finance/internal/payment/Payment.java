package vn.mep.finance.internal.payment;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.finance.PartnerBalances;
import vn.mep.finance.events.SupplierPaymentMade;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Phiếu chi trả tiền nhà cung cấp, trả lại tiền khách hàng (ADR 0069), và trả lương, bảo hiểm, thuế theo {@link PaymentKind} (ADR 0059), nộp thuế (ADR 0071); ánh xạ {@code fin.payment} (ADR 0036): chứng từ loại {@value SupplierPaymentMade#DOCUMENT_TYPE},
 * số {@code PC-<năm>-<6 chữ số>} cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt theo số tiền chi. Phiếu
 * còn nháp chính là đề nghị chi. Số tiền là số thực chi; các dòng chỉ đích danh chứng từ công nợ mà phiếu đóng, phần còn lại là
 * tiền ứng trước cho nhà cung cấp.
 * <p>
 * Tài khoản nhận tiền chép thành bản chụp ({@link PayeeAccount}) lúc lập; tài khoản đổi sau đó thì phiếu không trình hay duyệt
 * được cho tới khi lập lại. Tài khoản nhận mới thêm hoặc mới đổi trong 7 ngày trước lúc trình đòi thêm một cấp duyệt
 * ({@link #extraApprovalLevels()}, mục 10.3), đặt một lần lúc trình.
 */
@Entity
@Table(schema = "fin", name = "payment")
@AuditTrail
public class Payment extends DocumentEntity {

    @Column(name = "cash_account_id", nullable = false)
    private UUID cashAccountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false)
    private PaymentKind kind = PaymentKind.SUPPLIER;

    /** Bắt buộc với phiếu chi nhà cung cấp, trống với các loại khác. */
    @Column(name = "supplier_id")
    private @Nullable UUID supplierId;

    /** Bắt buộc với phiếu trả tiền khách hàng, trống với các loại khác. */
    @Column(name = "customer_id")
    private @Nullable UUID customerId;

    @Embedded
    private @Nullable PaymentPayroll payroll;

    @Column(name = "payee_name", nullable = false, length = 200)
    private String payeeName;

    @Column(name = "supplier_bank_account_id")
    private @Nullable UUID supplierBankAccountId;

    @Column(name = "customer_bank_account_id")
    private @Nullable UUID customerBankAccountId;

    @Column(name = "payee_bank_name", length = 200)
    private @Nullable String payeeBankName;

    @Column(name = "payee_account_no", length = 50)
    private @Nullable String payeeAccountNo;

    @Column(name = "payee_account_holder", length = 200)
    private @Nullable String payeeAccountHolder;

    @Column(name = "payee_changed_at")
    private @Nullable Instant payeeChangedAt;

    @Column(name = "extra_approval_levels", nullable = false)
    private int extraApprovalLevels;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "description", nullable = false)
    private String description;

    /** Dòng phân bổ; nạp lười, lưu và xóa theo phiếu. */
    @OneToMany(mappedBy = "payment", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<PaymentLine> lines = new ArrayList<>();

    /** Dòng của phiếu nộp thuế; rỗng với loại khác. */
    @OneToMany(mappedBy = "payment", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<PaymentTaxLine> taxLines = new ArrayList<>();

    /** Phiếu đảo của phiếu này, kể cả còn nháp; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private @Nullable UUID reversedById;

    /** Service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private List<String> warnings = List.of();

    @Transient
    private Map<UUID, PartnerBalances.Source> openItems = Map.of();

    /** Bản chụp tài khoản ngân hàng nhận tiền của nhà cung cấp hoặc khách hàng lúc lập phiếu. */
    record PayeeAccount(UUID accountId, String bankName, String accountNo, String accountHolder, Instant changedAt) {

        PayeeAccount {
            Objects.requireNonNull(accountId, "accountId");
            Objects.requireNonNull(bankName, "bankName");
            Objects.requireNonNull(accountNo, "accountNo");
            Objects.requireNonNull(accountHolder, "accountHolder");
            Objects.requireNonNull(changedAt, "changedAt");
        }
    }

    /** Phần đầu của phiếu khi lập hoặc sửa. */
    record Header(
            UUID orgUnitId,
            LocalDate docDate,
            UUID cashAccountId,
            PaymentKind kind,
            @Nullable UUID supplierId,
            @Nullable UUID customerId,
            String payeeName,
            @Nullable PayeeAccount payeeAccount,
            BigDecimal amount,
            String description,
            @Nullable PaymentPayroll payroll) {

        Header {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(cashAccountId, "cashAccountId");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(payeeName, "payeeName");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(description, "description");
        }
    }

    /** Dành cho JPA. */
    protected Payment() {
        this.cashAccountId = new UUID(0, 0);
        this.payeeName = "";
        this.amount = BigDecimal.ZERO;
        this.description = "";
    }

    /** Phiếu chi nháp mới với các dòng {@code lines} (đánh số từ 1). */
    Payment(Header header, List<PaymentLine.Content> lines) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        this.kind = header.kind();
        this.cashAccountId = header.cashAccountId();
        this.supplierId = header.supplierId();
        this.customerId = header.customerId();
        this.payeeName = header.payeeName();
        this.amount = Amounts.vnd(header.amount());
        this.description = header.description();
        this.payroll = header.payroll();
        applyPayee(header.payeeAccount());
        replaceLines(lines);
    }

    /** Phiếu đảo nháp của {@code original}: chép nguyên nội dung, cả bản chụp tài khoản nhận (ADR 0067). */
    static Payment reversalOf(Payment original, LocalDate docDate, String description) {
        Payment reversal = new Payment(
                new Header(
                        original.getOrgUnitId(),
                        docDate,
                        original.cashAccountId,
                        original.kind,
                        original.supplierId,
                        original.customerId,
                        original.payeeName,
                        original.payeeAccount(),
                        original.amount,
                        description,
                        original.payroll),
                original.sortedLines().stream()
                        .map(line -> new PaymentLine.Content(
                                line.getSettleDocType(), line.getSettleDocId(), line.getAmount()))
                        .toList());
        reversal.replaceTaxLines(
                original.sortedTaxLines().stream().map(PaymentTaxLine::content).toList());
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    @Override
    public String documentType() {
        return SupplierPaymentMade.DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "PC";
    }

    @Override
    public String permissionBase() {
        return "finance.payment";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    @Override
    public @Nullable DocumentParty documentParty() {
        if (supplierId != null) {
            return new DocumentParty(DocumentParty.SUPPLIER, supplierId);
        }
        return customerId == null ? null : new DocumentParty(DocumentParty.CUSTOMER, customerId);
    }

    /** Giá trị chọn luồng duyệt theo hạn mức: số tiền chi. */
    @Override
    public BigDecimal approvalAmount() {
        return amount;
    }

    /** Số cấp duyệt thêm sau luồng (0 hoặc 1), đặt lúc trình bởi {@link #decideExtraApprovalLevels}. */
    @Override
    public int extraApprovalLevels() {
        return extraApprovalLevels;
    }

    /** Nội dung băm lúc ghi sổ: cột của phiếu, số chứng từ, bản chụp tài khoản nhận và các dòng theo số dòng. */
    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("cashAccountId", cashAccountId);
        content.put("supplierId", supplierId);
        content.put("payeeName", payeeName);
        content.put("supplierBankAccountId", supplierBankAccountId);
        content.put("payeeBankName", payeeBankName);
        content.put("payeeAccountNo", payeeAccountNo);
        content.put("payeeAccountHolder", payeeAccountHolder);
        content.put("amount", amount);
        content.put("description", description);
        content.put(
                "lines", sortedLines().stream().map(PaymentLine::contentForHash).toList());
        // Chỉ thêm khóa cho loại mới: mã băm của phiếu chi nhà cung cấp đã ghi sổ giữ nguyên.
        if (kind != PaymentKind.SUPPLIER) {
            content.put("kind", kind);
            content.put("payroll", payroll().contentForHash());
        }
        if (kind == PaymentKind.CUSTOMER_REFUND) {
            content.put("customerId", customerId);
            content.put("customerBankAccountId", customerBankAccountId);
        }
        if (kind == PaymentKind.TAX) {
            content.put(
                    "taxLines",
                    sortedTaxLines().stream()
                            .map(PaymentTaxLine::contentForHash)
                            .toList());
        }
        if (getReversalOfId() != null) {
            content.put("reversalOfId", getReversalOfId());
        }
        return content;
    }

    public UUID getCashAccountId() {
        return cashAccountId;
    }

    public PaymentKind getKind() {
        return kind;
    }

    public @Nullable UUID getSupplierId() {
        return supplierId;
    }

    public @Nullable UUID getCustomerId() {
        return customerId;
    }

    /** Đợt chi lương hoặc tạm ứng ở {@code hr} mà phiếu này trả; trống với loại khác. */
    public @Nullable UUID getPayableId() {
        return payroll().payableId();
    }

    /** Phần riêng của phiếu chi lương, bảo hiểm, thuế; rỗng với phiếu chi nhà cung cấp. */
    PaymentPayroll payroll() {
        return payroll == null ? new PaymentPayroll(null, null, null) : payroll;
    }

    public String getPayeeName() {
        return payeeName;
    }

    public @Nullable UUID getSupplierBankAccountId() {
        return supplierBankAccountId;
    }

    public @Nullable UUID getCustomerBankAccountId() {
        return customerBankAccountId;
    }

    /** Tài khoản nhận tiền trong dữ liệu chủ, của nhà cung cấp hoặc khách hàng theo loại phiếu; trống khi chi tiền mặt. */
    public @Nullable UUID getPayeeAccountId() {
        return kind == PaymentKind.CUSTOMER_REFUND ? customerBankAccountId : supplierBankAccountId;
    }

    public @Nullable String getPayeeBankName() {
        return payeeBankName;
    }

    public @Nullable String getPayeeAccountNo() {
        return payeeAccountNo;
    }

    public @Nullable String getPayeeAccountHolder() {
        return payeeAccountHolder;
    }

    public @Nullable Instant getPayeeChangedAt() {
        return payeeChangedAt;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getDescription() {
        return description;
    }

    public @Nullable UUID getReversedById() {
        return reversedById;
    }

    void showReversedBy(@Nullable UUID reversalId) {
        this.reversedById = reversalId;
    }

    /** Điều người lập và người duyệt nên biết nhưng không chặn. */
    public List<String> getWarnings() {
        return warnings;
    }

    void showWarnings(List<String> found) {
        this.warnings = List.copyOf(found);
    }

    /** Khoản công nợ mở mà một dòng chỉ đích danh; trống khi dòng nêu chứng từ. */
    PartnerBalances.@Nullable Source openItemOf(PaymentLine line) {
        return openItems.get(line.getSettleDocId());
    }

    void showOpenItems(Map<UUID, PartnerBalances.Source> found) {
        this.openItems = Map.copyOf(found);
    }

    /** Dòng theo số dòng (chỉ đọc). */
    public List<PaymentLine> sortedLines() {
        List<PaymentLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(PaymentLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    public List<PaymentTaxLine> sortedTaxLines() {
        List<PaymentTaxLine> sorted = new ArrayList<>(taxLines);
        sorted.sort(Comparator.comparingInt(PaymentTaxLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    /** Tổng đã phân bổ vào chứng từ công nợ. */
    public BigDecimal allocatedAmount() {
        return lines.stream().map(PaymentLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Phần chưa phân bổ: tiền ứng trước cho nhà cung cấp; loại khác thì luôn 0. */
    public BigDecimal unallocatedAmount() {
        return kind == PaymentKind.SUPPLIER ? amount.subtract(allocatedAmount()) : BigDecimal.ZERO;
    }

    /** Bản chụp tài khoản nhận tiền; {@code null} khi chi tiền mặt. */
    @Nullable
    PayeeAccount payeeAccount() {
        UUID accountId = getPayeeAccountId();
        if (accountId == null
                || payeeBankName == null
                || payeeAccountNo == null
                || payeeAccountHolder == null
                || payeeChangedAt == null) {
            return null;
        }
        return new PayeeAccount(accountId, payeeBankName, payeeAccountNo, payeeAccountHolder, payeeChangedAt);
    }

    /** Sửa phần đầu của phiếu nháp; số cấp duyệt thêm về 0 (tính lại lúc trình). */
    void changeHeader(Header header) {
        requireDraft();
        changeOrgUnit(header.orgUnitId());
        changeDocDate(header.docDate());
        this.cashAccountId = header.cashAccountId();
        this.supplierId = header.supplierId();
        this.customerId = header.customerId();
        this.payeeName = header.payeeName();
        this.amount = Amounts.vnd(header.amount());
        this.description = header.description();
        this.payroll = header.payroll();
        this.extraApprovalLevels = 0;
        applyPayee(header.payeeAccount());
    }

    /** Đặt số cấp duyệt thêm lúc trình (0 hoặc 1); chỉ khi còn nháp, đứng yên cho tới lần trả về. */
    void decideExtraApprovalLevels(int levels) {
        requireDraft();
        if (levels < 0 || levels > 1) {
            throw new IllegalArgumentException("Số cấp duyệt thêm là 0 hoặc 1, nhận " + levels + ".");
        }
        this.extraApprovalLevels = levels;
    }

    private void applyPayee(@Nullable PayeeAccount payee) {
        UUID accountId = payee == null ? null : payee.accountId();
        this.supplierBankAccountId = kind == PaymentKind.CUSTOMER_REFUND ? null : accountId;
        this.customerBankAccountId = kind == PaymentKind.CUSTOMER_REFUND ? accountId : null;
        this.payeeBankName = payee == null ? null : payee.bankName();
        this.payeeAccountNo = payee == null ? null : payee.accountNo();
        this.payeeAccountHolder = payee == null ? null : payee.accountHolder();
        this.payeeChangedAt = payee == null ? null : payee.changedAt();
    }

    /**
     * Thay cả bộ dòng của phiếu nháp. Dòng số {@code i} đã có thì sửa tại chỗ, thiếu thì thêm, thừa thì xóa (như phiếu kế toán:
     * không vừa xóa vừa thêm cùng số dòng trong một lần).
     */
    void replaceLines(List<PaymentLine.Content> newLines) {
        requireDraft();
        List<PaymentLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new PaymentLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
    }

    /** Thay cả bộ dòng thuế của phiếu nháp, như {@link #replaceLines}. */
    void replaceTaxLines(List<PaymentTaxLine.Content> newLines) {
        requireDraft();
        List<PaymentTaxLine> current = new ArrayList<>(sortedTaxLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                taxLines.add(new PaymentTaxLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            taxLines.remove(current.get(i));
        }
    }
}
