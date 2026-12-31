package vn.mep.accounting.internal.allocation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Chứng từ ghi nhận chi phí chờ phân bổ, ánh xạ {@code acc.deferred_expense_recognition} (ADR 0039): chứng từ loại
 * {@value #DOCUMENT_TYPE}, số {@code CPCPB-<năm>-<6 chữ số>} cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng
 * duyệt theo tổng thanh toán (số tiền cộng thuế). Một chứng từ một thẻ; duyệt đủ cấp thì ghi Nợ 242 (và thuế) / Có 331 và tạo thẻ.
 */
@Entity
@Table(schema = "acc", name = "deferred_expense_recognition")
@AuditTrail
public class DeferredExpenseRecognition extends DocumentEntity {

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "DEFERRED_EXPENSE_RECOGNITION";

    /** Nội dung chứng từ khi lập hoặc sửa; {@code allocationStart} là ngày bất kỳ trong tháng phân bổ đầu tiên. */
    public record Content(
            UUID orgUnitId,
            LocalDate docDate,
            UUID supplierId,
            @Nullable String invoiceNo,
            @Nullable LocalDate invoiceDate,
            String cardCode,
            String cardName,
            UUID cardOrgUnitId,
            String deferredAccount,
            String expenseAccount,
            @Nullable String vatAccount,
            BigDecimal amount,
            BigDecimal vatAmount,
            int periods,
            LocalDate allocationStart,
            String description) {

        public Content {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(supplierId, "supplierId");
            Objects.requireNonNull(cardCode, "cardCode");
            Objects.requireNonNull(cardName, "cardName");
            Objects.requireNonNull(cardOrgUnitId, "cardOrgUnitId");
            Objects.requireNonNull(deferredAccount, "deferredAccount");
            Objects.requireNonNull(expenseAccount, "expenseAccount");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(vatAmount, "vatAmount");
            Objects.requireNonNull(allocationStart, "allocationStart");
            Objects.requireNonNull(description, "description");
        }
    }

    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;

    @Column(name = "invoice_no", length = 50)
    private @Nullable String invoiceNo;

    @Column(name = "invoice_date")
    private @Nullable LocalDate invoiceDate;

    @Column(name = "card_code", nullable = false, length = 30)
    private String cardCode;

    @Column(name = "card_name", nullable = false, length = 200)
    private String cardName;

    @Column(name = "card_org_unit_id", nullable = false)
    private UUID cardOrgUnitId;

    @Column(name = "deferred_account", nullable = false, length = 20)
    private String deferredAccount;

    @Column(name = "expense_account", nullable = false, length = 20)
    private String expenseAccount;

    @Column(name = "vat_account", length = 20)
    private @Nullable String vatAccount;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "vat_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal vatAmount;

    @Column(name = "periods", nullable = false)
    private int periods;

    @Column(name = "allocation_start", nullable = false)
    private LocalDate allocationStart;

    @Column(name = "description", nullable = false)
    private String description;

    /** Phiếu đảo của chứng từ này, kể cả còn nháp; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private @Nullable UUID reversedById;

    /** Dành cho JPA. */
    protected DeferredExpenseRecognition() {
        this.supplierId = new UUID(0, 0);
        this.cardCode = "";
        this.cardName = "";
        this.cardOrgUnitId = new UUID(0, 0);
        this.deferredAccount = "";
        this.expenseAccount = "";
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.allocationStart = LocalDate.EPOCH;
        this.description = "";
    }

    DeferredExpenseRecognition(Content content) {
        super(content.orgUnitId(), content.docDate(), RetentionClass.R10);
        this.supplierId = content.supplierId();
        apply(content);
    }

    /** Phiếu đảo nháp của {@code original}: cùng nội dung, khác ngày và diễn giải. Người gọi đã kiểm chứng từ gốc. */
    static DeferredExpenseRecognition reversalOf(
            DeferredExpenseRecognition original, LocalDate docDate, String description) {
        DeferredExpenseRecognition reversal = new DeferredExpenseRecognition(new Content(
                original.getOrgUnitId(),
                docDate,
                original.supplierId,
                original.invoiceNo,
                original.invoiceDate,
                original.cardCode,
                original.cardName,
                original.cardOrgUnitId,
                original.deferredAccount,
                original.expenseAccount,
                original.vatAccount,
                original.amount,
                original.vatAmount,
                original.periods,
                original.allocationStart,
                description));
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "CPCPB";
    }

    @Override
    public String permissionBase() {
        return "accounting.expense-recognition";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    @Override
    public DocumentParty documentParty() {
        return new DocumentParty(DocumentParty.SUPPLIER, supplierId);
    }

    /** Giá trị chọn luồng duyệt theo hạn mức: tổng thanh toán cho nhà cung cấp (số tiền cộng thuế). */
    @Override
    public BigDecimal approvalAmount() {
        return payable();
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("supplierId", supplierId);
        content.put("invoiceNo", invoiceNo);
        content.put("invoiceDate", invoiceDate);
        content.put("cardCode", cardCode);
        content.put("cardName", cardName);
        content.put("cardOrgUnitId", cardOrgUnitId);
        content.put("deferredAccount", deferredAccount);
        content.put("expenseAccount", expenseAccount);
        content.put("vatAccount", vatAccount);
        content.put("amount", amount);
        content.put("vatAmount", vatAmount);
        content.put("periods", periods);
        content.put("allocationStart", allocationStart);
        content.put("description", description);
        // Chỉ thêm với phiếu đảo: chứng từ đã ghi sổ trước ADR 0070 phải băm ra đúng mã cũ.
        if (getReversalOfId() != null) {
            content.put("reversalOfId", getReversalOfId());
        }
        return content;
    }

    /** Sửa chứng từ nháp. */
    void change(Content content) {
        requireDraft();
        changeOrgUnit(content.orgUnitId());
        changeDocDate(content.docDate());
        this.supplierId = content.supplierId();
        apply(content);
    }

    private void apply(Content content) {
        this.invoiceNo = content.invoiceNo();
        this.invoiceDate = content.invoiceDate();
        this.cardCode = content.cardCode();
        this.cardName = content.cardName();
        this.cardOrgUnitId = content.cardOrgUnitId();
        this.deferredAccount = content.deferredAccount();
        this.expenseAccount = content.expenseAccount();
        this.vatAccount = content.vatAccount();
        this.amount = Amounts.vnd(content.amount());
        this.vatAmount = Amounts.vnd(content.vatAmount());
        this.periods = content.periods();
        this.allocationStart = YearMonth.from(content.allocationStart()).atDay(1);
        this.description = content.description();
    }

    /** Tổng phải trả nhà cung cấp: số tiền cộng thuế GTGT. */
    BigDecimal payable() {
        return amount.add(vatAmount);
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public @Nullable String getInvoiceNo() {
        return invoiceNo;
    }

    public @Nullable LocalDate getInvoiceDate() {
        return invoiceDate;
    }

    public String getCardCode() {
        return cardCode;
    }

    public String getCardName() {
        return cardName;
    }

    public UUID getCardOrgUnitId() {
        return cardOrgUnitId;
    }

    public String getDeferredAccount() {
        return deferredAccount;
    }

    public String getExpenseAccount() {
        return expenseAccount;
    }

    public @Nullable String getVatAccount() {
        return vatAccount;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getVatAmount() {
        return vatAmount;
    }

    public int getPeriods() {
        return periods;
    }

    public LocalDate getAllocationStart() {
        return allocationStart;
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
}
