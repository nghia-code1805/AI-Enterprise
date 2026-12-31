package vn.mep.accounting.internal.netting;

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
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Chứng từ bù trừ công nợ, ánh xạ {@code acc.netting_voucher} (ADR 0034): chứng từ loại {@value #DOCUMENT_TYPE}, số
 * {@code BTCN-<năm>-<6 chữ số>} cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt theo số bù trừ. Mỗi
 * dòng chọn một khoản mở phải thu (khách hàng) hoặc phải trả (nhà cung cấp); số bù trừ là tổng dòng phải thu. Dòng chỉ đổi qua
 * {@link #replaceLines} khi còn nháp; phiếu đảo lập bằng {@link #reversalOf} và không sửa được.
 */
@Entity
@Table(schema = "acc", name = "netting_voucher")
@AuditTrail
public class NettingVoucher extends DocumentEntity {

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "NETTING_VOUCHER";

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;

    @Column(name = "minutes_no", nullable = false, length = 50)
    private String minutesNo;

    @Column(name = "minutes_date", nullable = false)
    private LocalDate minutesDate;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "description", nullable = false)
    private String description;

    /** Dòng của chứng từ (phía nghịch đảo); nạp lười, lưu và xóa theo chứng từ. */
    @OneToMany(mappedBy = "nettingVoucher", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<NettingVoucherLine> lines = new ArrayList<>();

    /** Phần đầu của chứng từ khi lập hoặc sửa. */
    record Header(
            UUID orgUnitId,
            LocalDate docDate,
            UUID customerId,
            UUID supplierId,
            String minutesNo,
            LocalDate minutesDate,
            String description) {

        Header {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(customerId, "customerId");
            Objects.requireNonNull(supplierId, "supplierId");
            Objects.requireNonNull(minutesNo, "minutesNo");
            Objects.requireNonNull(minutesDate, "minutesDate");
            Objects.requireNonNull(description, "description");
        }
    }

    /** Phiếu đảo của chứng từ này, kể cả còn nháp; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private @Nullable UUID reversedById;

    /** Dành cho JPA. */
    protected NettingVoucher() {
        this.customerId = new UUID(0, 0);
        this.supplierId = new UUID(0, 0);
        this.minutesNo = "";
        this.minutesDate = LocalDate.EPOCH;
        this.amount = BigDecimal.ZERO;
        this.description = "";
    }

    /** Chứng từ nháp mới với các dòng {@code lines} (đánh số từ 1). */
    NettingVoucher(Header header, List<NettingVoucherLine.Content> lines) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        this.customerId = header.customerId();
        this.supplierId = header.supplierId();
        this.minutesNo = header.minutesNo();
        this.minutesDate = header.minutesDate();
        this.description = header.description();
        this.amount = BigDecimal.ZERO;
        replaceLines(lines);
    }

    /** Phiếu đảo nháp của {@code original}: cùng phần đầu và dòng, ngày {@code docDate}. Người gọi đã kiểm phiếu gốc. */
    static NettingVoucher reversalOf(NettingVoucher original, LocalDate docDate, String description) {
        NettingVoucher reversal = new NettingVoucher(
                new Header(
                        original.getOrgUnitId(),
                        docDate,
                        original.customerId,
                        original.supplierId,
                        original.minutesNo,
                        original.minutesDate.isAfter(docDate) ? docDate : original.minutesDate,
                        description),
                original.sortedLines().stream().map(NettingVoucherLine::content).toList());
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "BTCN";
    }

    @Override
    public String permissionBase() {
        return "accounting.netting";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    @Override
    public DocumentParty documentParty() {
        return new DocumentParty(DocumentParty.CUSTOMER, customerId);
    }

    /** Giá trị chọn luồng duyệt theo hạn mức: số bù trừ. */
    @Override
    public BigDecimal approvalAmount() {
        return amount;
    }

    /** Nội dung băm lúc ghi sổ: cột của chứng từ, số chứng từ và các dòng theo số dòng. */
    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("customerId", customerId);
        content.put("supplierId", supplierId);
        content.put("minutesNo", minutesNo);
        content.put("minutesDate", minutesDate);
        content.put("amount", amount);
        content.put("description", description);
        content.put("reversalOfId", getReversalOfId());
        content.put(
                "lines",
                sortedLines().stream().map(NettingVoucherLine::contentForHash).toList());
        return content;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public String getMinutesNo() {
        return minutesNo;
    }

    public LocalDate getMinutesDate() {
        return minutesDate;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getDescription() {
        return description;
    }

    /** Dòng theo số dòng (chỉ đọc). */
    public List<NettingVoucherLine> sortedLines() {
        List<NettingVoucherLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(NettingVoucherLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    /** Sửa phần đầu của chứng từ nháp. */
    void changeHeader(Header header) {
        requireDraft();
        changeOrgUnit(header.orgUnitId());
        changeDocDate(header.docDate());
        this.customerId = header.customerId();
        this.supplierId = header.supplierId();
        this.minutesNo = header.minutesNo();
        this.minutesDate = header.minutesDate();
        this.description = header.description();
    }

    /**
     * Thay cả bộ dòng của chứng từ nháp và tính lại số bù trừ (tổng dòng phải thu). Dòng số {@code i} đã có thì sửa tại chỗ,
     * thiếu thì thêm, thừa thì xóa (như phiếu kế toán: không vừa xóa vừa thêm cùng số dòng trong một lần).
     */
    void replaceLines(List<NettingVoucherLine.Content> newLines) {
        requireDraft();
        List<NettingVoucherLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new NettingVoucherLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
        this.amount = Amounts.vnd(newLines.stream()
                .filter(NettingVoucherLine.Content::receivable)
                .map(NettingVoucherLine.Content::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    public @Nullable UUID getReversedById() {
        return reversedById;
    }

    void showReversedBy(@Nullable UUID reversalId) {
        this.reversedById = reversalId;
    }
}
