package vn.mep.sales.internal.quotation;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;
import vn.mep.sales.internal.pricelist.SalesLinePricing;

/**
 * Báo giá, ánh xạ {@code sal.quotation}: chứng từ loại {@value #DOCUMENT_TYPE}, số {@code BG-…} cấp khi duyệt, lưu {@code R5},
 * tách nhiệm {@code FULL}, chọn luồng theo tổng sau thuế. Không bút toán; dừng ở {@code APPROVED}.
 */
@Entity
@Table(schema = "sal", name = "quotation")
@AuditTrail
public class Quotation extends DocumentEntity {

    /** Loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "QUOTATION";

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "valid_until")
    private @Nullable LocalDate validUntil;

    @Column(name = "description", nullable = false)
    private String description;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "vat_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal vatAmount;

    @Column(name = "total_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalAmount;

    /** Đơn bán lập từ báo giá này, nếu có; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private @Nullable UUID salesOrderId;

    @OneToMany(mappedBy = "quotation", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<QuotationLine> lines = new ArrayList<>();

    /** Phần đầu của báo giá khi lập hoặc sửa. */
    record Header(
            UUID orgUnitId,
            LocalDate docDate,
            UUID customerId,
            @Nullable LocalDate validUntil,
            String description) {

        Header {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(customerId, "customerId");
            Objects.requireNonNull(description, "description");
        }
    }

    protected Quotation() {
        this.customerId = new UUID(0, 0);
        this.description = "";
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
    }

    Quotation(Header header, List<SalesLinePricing.Computed> lines) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R5);
        this.customerId = header.customerId();
        this.validUntil = header.validUntil();
        this.description = header.description();
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
        replaceLines(lines);
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "BG";
    }

    @Override
    public String permissionBase() {
        return "sales.quote";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    @Override
    public DocumentParty documentParty() {
        return new DocumentParty(DocumentParty.CUSTOMER, customerId);
    }

    @Override
    public BigDecimal approvalAmount() {
        return totalAmount;
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("customerId", customerId);
        content.put("validUntil", validUntil);
        content.put("description", description);
        content.put("amount", amount);
        content.put("vatAmount", vatAmount);
        content.put("totalAmount", totalAmount);
        content.put(
                "lines",
                sortedLines().stream().map(QuotationLine::contentForHash).toList());
        return content;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public @Nullable LocalDate getValidUntil() {
        return validUntil;
    }

    public String getDescription() {
        return description;
    }

    public @Nullable UUID getSalesOrderId() {
        return salesOrderId;
    }

    void showSalesOrder(@Nullable UUID orderId) {
        this.salesOrderId = orderId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getVatAmount() {
        return vatAmount;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public List<QuotationLine> sortedLines() {
        List<QuotationLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(QuotationLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    void changeHeader(Header header) {
        requireDraft();
        changeOrgUnit(header.orgUnitId());
        changeDocDate(header.docDate());
        this.customerId = header.customerId();
        this.validUntil = header.validUntil();
        this.description = header.description();
    }

    /** Thay cả bộ dòng của bản nháp rồi tính lại tổng. */
    void replaceLines(List<SalesLinePricing.Computed> newLines) {
        requireDraft();
        List<QuotationLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new QuotationLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
        this.amount = newLines.stream().map(SalesLinePricing.Computed::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.vatAmount =
                newLines.stream().map(SalesLinePricing.Computed::vatAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.totalAmount = amount.add(vatAmount);
    }
}
