package vn.mep.accounting.internal.allocation;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Chứng từ chạy phân bổ ACC-ALLOC của một tháng, ánh xạ {@code acc.allocation_run} (ADR 0039): chứng từ loại
 * {@value #DOCUMENT_TYPE}, số {@code PBCP-<năm>-<6 chữ số>} cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt
 * theo tổng phân bổ. Ngày chứng từ là ngày cuối tháng của kỳ. Dòng do hệ thống tính từ thẻ ({@link #replaceLines}), người dùng
 * không nhập số; phiếu đảo lập bằng {@link #reversalOf} và không sửa được.
 */
@Entity
@Table(schema = "acc", name = "allocation_run")
@AuditTrail
public class AllocationRun extends DocumentEntity {

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "ALLOCATION_RUN";

    @Column(name = "period_year", nullable = false, updatable = false)
    private int periodYear;

    @Column(name = "period_month", nullable = false, updatable = false)
    private int periodMonth;

    @Column(name = "total_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalAmount;

    @Column(name = "description", nullable = false)
    private String description;

    /** Dòng của chứng từ; nạp lười, lưu và xóa theo chứng từ. */
    @OneToMany(mappedBy = "allocationRun", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<AllocationRunLine> lines = new ArrayList<>();

    /** Dành cho JPA. */
    protected AllocationRun() {
        this.totalAmount = BigDecimal.ZERO;
        this.description = "";
    }

    /** Chứng từ nháp mới cho {@code period}, ngày chứng từ là ngày cuối tháng. */
    AllocationRun(UUID orgUnitId, YearMonth period, String description, List<AllocationRunLine.Content> lines) {
        super(orgUnitId, period.atEndOfMonth(), RetentionClass.R10);
        this.periodYear = period.getYear();
        this.periodMonth = period.getMonthValue();
        this.description = description;
        this.totalAmount = BigDecimal.ZERO;
        replaceLines(lines);
    }

    private AllocationRun(
            UUID orgUnitId,
            LocalDate docDate,
            YearMonth period,
            String description,
            List<AllocationRunLine.Content> lines) {
        super(orgUnitId, docDate, RetentionClass.R10);
        this.periodYear = period.getYear();
        this.periodMonth = period.getMonthValue();
        this.description = description;
        this.totalAmount = BigDecimal.ZERO;
        replaceLines(lines);
    }

    /**
     * Phiếu đảo nháp của {@code original}: cùng dòng, ngày {@code docDate}. Số đã phân bổ "trước" của mỗi dòng là số mà thẻ phải
     * đang có khi đảo, tức số trước của chứng từ gốc cộng phân bổ của nó. Người gọi đã kiểm phiếu gốc.
     */
    static AllocationRun reversalOf(AllocationRun original, LocalDate docDate, String description) {
        AllocationRun reversal = new AllocationRun(
                original.getOrgUnitId(),
                docDate,
                YearMonth.of(original.periodYear, original.periodMonth),
                description,
                original.sortedLines().stream()
                        .map(line -> new AllocationRunLine.Content(
                                line.getDeferredExpenseId(),
                                line.getAmount(),
                                line.getAllocatedBefore().add(line.getAmount()),
                                line.getExpenseAccount(),
                                line.getDeferredAccount(),
                                line.getOrgUnitId()))
                        .toList());
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "PBCP";
    }

    @Override
    public String permissionBase() {
        return "accounting.allocation";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    /** Giá trị chọn luồng duyệt theo hạn mức: tổng phân bổ. */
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
        content.put("periodYear", periodYear);
        content.put("periodMonth", periodMonth);
        content.put("totalAmount", totalAmount);
        content.put("description", description);
        content.put("reversalOfId", getReversalOfId());
        content.put(
                "lines",
                sortedLines().stream().map(AllocationRunLine::contentForHash).toList());
        return content;
    }

    public int getPeriodYear() {
        return periodYear;
    }

    public int getPeriodMonth() {
        return periodMonth;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public String getDescription() {
        return description;
    }

    /** Dòng theo số dòng (chỉ đọc). */
    public List<AllocationRunLine> sortedLines() {
        List<AllocationRunLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(AllocationRunLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    /**
     * Thay cả bộ dòng của chứng từ nháp và tính lại tổng phân bổ. Dòng số {@code i} đã có thì sửa tại chỗ, thiếu thì thêm, thừa
     * thì xóa (như phiếu kế toán).
     */
    void replaceLines(List<AllocationRunLine.Content> newLines) {
        requireDraft();
        List<AllocationRunLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new AllocationRunLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
        this.totalAmount = Amounts.vnd(
                newLines.stream().map(AllocationRunLine.Content::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    /** Tháng phân bổ của chứng từ. */
    YearMonth period() {
        return YearMonth.of(periodYear, periodMonth);
    }
}
