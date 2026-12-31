package vn.mep.finance.internal.receipt;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.math.BigDecimal;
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
import vn.mep.finance.events.CustomerPaymentReceived;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Phiếu thu tiền khách hàng, lương ngân hàng trả lại hoặc tiền nhà cung cấp hoàn ({@link ReceiptKind}), ánh xạ {@code fin.receipt} (ADR 0035): chứng từ loại {@value CustomerPaymentReceived#DOCUMENT_TYPE},
 * số {@code PT-<năm>-<6 chữ số>} cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt theo số tiền thu. Số
 * tiền là số thực nhận; các dòng chỉ đích danh chứng từ công nợ mà phiếu đóng, phần còn lại là tiền ứng trước. Dòng chỉ đổi qua
 * {@link #replaceLines} khi còn nháp.
 */
@Entity
@Table(schema = "fin", name = "receipt")
@AuditTrail
public class Receipt extends DocumentEntity {

    @Column(name = "cash_account_id", nullable = false)
    private UUID cashAccountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false)
    private ReceiptKind kind = ReceiptKind.CUSTOMER;

    /** Chỉ có ở phiếu thu tiền khách hàng. */
    @Column(name = "customer_id")
    private @Nullable UUID customerId;

    /** Chỉ có ở phiếu nhà cung cấp hoàn tiền. */
    @Column(name = "supplier_id")
    private @Nullable UUID supplierId;

    @Column(name = "payer_name", nullable = false, length = 200)
    private String payerName;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "description", nullable = false)
    private String description;

    /** Số tham chiếu giao dịch trên báo có của ngân hàng; dấu hiệu tự khớp với sao kê. */
    @Column(name = "bank_ref", length = 100)
    private @Nullable String bankRef;

    /** Dòng phân bổ; nạp lười, lưu và xóa theo phiếu. */
    @OneToMany(mappedBy = "receipt", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ReceiptLine> lines = new ArrayList<>();

    /** Khoản lương bị trả lại; chỉ có ở phiếu hoàn lương. */
    @OneToMany(mappedBy = "receipt", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ReceiptSalaryLine> salaryLines = new ArrayList<>();

    /** Phiếu đảo của phiếu này, kể cả còn nháp; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private @Nullable UUID reversedById;

    /** Service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private List<String> warnings = List.of();

    @Transient
    private Map<UUID, PartnerBalances.Source> openItems = Map.of();

    /** Phần đầu của phiếu khi lập hoặc sửa. */
    record Header(
            UUID orgUnitId,
            LocalDate docDate,
            UUID cashAccountId,
            ReceiptKind kind,
            @Nullable UUID customerId,
            @Nullable UUID supplierId,
            String payerName,
            BigDecimal amount,
            String description,
            @Nullable String bankRef) {

        Header {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(cashAccountId, "cashAccountId");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(payerName, "payerName");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(description, "description");
        }
    }

    /** Dành cho JPA. */
    protected Receipt() {
        this.cashAccountId = new UUID(0, 0);
        this.payerName = "";
        this.amount = BigDecimal.ZERO;
        this.description = "";
    }

    /** Phiếu thu nháp mới với các dòng {@code lines} hoặc các khoản {@code salaryLines} tùy loại (đánh số từ 1). */
    Receipt(Header header, List<ReceiptLine.Content> lines, List<ReceiptSalaryLine.Content> salaryLines) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        this.cashAccountId = header.cashAccountId();
        this.kind = header.kind();
        this.customerId = header.customerId();
        this.supplierId = header.supplierId();
        this.payerName = header.payerName();
        this.amount = Amounts.vnd(header.amount());
        this.description = header.description();
        this.bankRef = header.bankRef();
        replaceLines(lines);
        replaceSalaryLines(salaryLines);
    }

    /** Phiếu đảo nháp của {@code original}: chép nguyên nội dung, trừ số tham chiếu ngân hàng (ADR 0067). */
    static Receipt reversalOf(Receipt original, LocalDate docDate, String description) {
        Receipt reversal = new Receipt(
                new Header(
                        original.getOrgUnitId(),
                        docDate,
                        original.cashAccountId,
                        original.kind,
                        original.customerId,
                        original.supplierId,
                        original.payerName,
                        original.amount,
                        description,
                        null),
                original.sortedLines().stream()
                        .map(line -> new ReceiptLine.Content(
                                line.getSettleDocType(), line.getSettleDocId(), line.getAmount()))
                        .toList(),
                original.sortedSalaryLines().stream()
                        .map(ReceiptSalaryLine::content)
                        .toList());
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    @Override
    public String documentType() {
        return CustomerPaymentReceived.DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "PT";
    }

    @Override
    public String permissionBase() {
        return "finance.receipt";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    @Override
    public @Nullable DocumentParty documentParty() {
        if (customerId != null) {
            return new DocumentParty(DocumentParty.CUSTOMER, customerId);
        }
        return supplierId == null ? null : new DocumentParty(DocumentParty.SUPPLIER, supplierId);
    }

    /** Giá trị chọn luồng duyệt theo hạn mức: số tiền thu. */
    @Override
    public BigDecimal approvalAmount() {
        return amount;
    }

    /** Nội dung băm lúc ghi sổ: cột của phiếu, số chứng từ và các dòng theo số dòng. */
    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("cashAccountId", cashAccountId);
        content.put("customerId", customerId);
        content.put("payerName", payerName);
        content.put("amount", amount);
        content.put("description", description);
        // Chỉ có khi dùng tới: phiếu ghi sổ trước khi có trường này giữ nguyên mã băm.
        if (bankRef != null) {
            content.put("bankRef", bankRef);
        }
        if (kind != ReceiptKind.CUSTOMER) {
            content.put("kind", kind.name());
            content.put(
                    "salaryLines",
                    sortedSalaryLines().stream()
                            .map(ReceiptSalaryLine::contentForHash)
                            .toList());
        }
        if (supplierId != null) {
            content.put("supplierId", supplierId);
        }
        if (getReversalOfId() != null) {
            content.put("reversalOfId", getReversalOfId());
        }
        content.put(
                "lines", sortedLines().stream().map(ReceiptLine::contentForHash).toList());
        return content;
    }

    public UUID getCashAccountId() {
        return cashAccountId;
    }

    public ReceiptKind getKind() {
        return kind;
    }

    public @Nullable UUID getCustomerId() {
        return customerId;
    }

    public @Nullable UUID getSupplierId() {
        return supplierId;
    }

    public String getPayerName() {
        return payerName;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getDescription() {
        return description;
    }

    public @Nullable String getBankRef() {
        return bankRef;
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
    PartnerBalances.@Nullable Source openItemOf(ReceiptLine line) {
        return openItems.get(line.getSettleDocId());
    }

    void showOpenItems(Map<UUID, PartnerBalances.Source> found) {
        this.openItems = Map.copyOf(found);
    }

    /** Dòng theo số dòng (chỉ đọc). */
    public List<ReceiptLine> sortedLines() {
        List<ReceiptLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(ReceiptLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    /** Khoản lương bị trả lại theo số dòng (chỉ đọc). */
    public List<ReceiptSalaryLine> sortedSalaryLines() {
        return salaryLines.stream()
                .sorted(Comparator.comparingInt(ReceiptSalaryLine::getLineNo))
                .toList();
    }

    /** Tổng đã phân bổ vào chứng từ công nợ. */
    public BigDecimal allocatedAmount() {
        return lines.stream().map(ReceiptLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Phần chưa phân bổ: tiền ứng trước của khách hàng, hoặc tiền nhà cung cấp hoàn chưa chỉ đích danh; phiếu hoàn lương không có. */
    public BigDecimal unallocatedAmount() {
        return kind == ReceiptKind.SALARY_RETURN ? BigDecimal.ZERO : amount.subtract(allocatedAmount());
    }

    /** Sửa phần đầu của phiếu nháp. */
    void changeHeader(Header header) {
        requireDraft();
        changeOrgUnit(header.orgUnitId());
        changeDocDate(header.docDate());
        this.cashAccountId = header.cashAccountId();
        this.customerId = header.customerId();
        this.supplierId = header.supplierId();
        this.payerName = header.payerName();
        this.amount = Amounts.vnd(header.amount());
        this.description = header.description();
        this.bankRef = header.bankRef();
    }

    /**
     * Thay cả bộ dòng của phiếu nháp. Dòng số {@code i} đã có thì sửa tại chỗ, thiếu thì thêm, thừa thì xóa (như phiếu kế toán:
     * không vừa xóa vừa thêm cùng số dòng trong một lần).
     */
    void replaceLines(List<ReceiptLine.Content> newLines) {
        requireDraft();
        List<ReceiptLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new ReceiptLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
    }

    /** Thay cả bộ khoản lương của phiếu nháp, cùng cách với {@link #replaceLines}. */
    void replaceSalaryLines(List<ReceiptSalaryLine.Content> newLines) {
        requireDraft();
        List<ReceiptSalaryLine> current = sortedSalaryLines();
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                salaryLines.add(new ReceiptSalaryLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            salaryLines.remove(current.get(i));
        }
    }
}
