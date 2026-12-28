package vn.mep.accounting.internal.asset;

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
 * Chứng từ chạy khấu hao ACC-DEP của một tháng, ánh xạ {@code acc.depreciation_run} (ADR 0038): chứng từ loại
 * {@value #DOCUMENT_TYPE}, số {@code KH-<năm>-<6 chữ số>} cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt
 * theo tổng khấu hao. Ngày chứng từ là ngày cuối tháng của kỳ. Dòng do hệ thống tính từ thẻ ({@link #replaceLines}), người dùng
 * không nhập số; phiếu đảo lập bằng {@link #reversalOf} và không sửa được.
 */
@Entity
@Table(schema = "acc", name = "depreciation_run")
@AuditTrail
public class DepreciationRun extends DocumentEntity {

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "DEPRECIATION_RUN";

    @Column(name = "period_year", nullable = false, updatable = false)
    private int periodYear;

    @Column(name = "period_month", nullable = false, updatable = false)
    private int periodMonth;

    @Column(name = "total_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalAmount;

    @Column(name = "description", nullable = false)
    private String description;

    /** Dòng của chứng từ; nạp lười, lưu và xóa theo chứng từ. */
    @OneToMany(mappedBy = "depreciationRun", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<DepreciationRunLine> lines = new ArrayList<>();

    /** Dành cho JPA. */
    protected DepreciationRun() {
        this.totalAmount = BigDecimal.ZERO;
        this.description = "";
    }

    /** Chứng từ nháp mới cho {@code period}, ngày chứng từ là ngày cuối tháng. */
    DepreciationRun(UUID orgUnitId, YearMonth period, String description, List<DepreciationRunLine.Content> lines) {
        super(orgUnitId, period.atEndOfMonth(), RetentionClass.R10);
        this.periodYear = period.getYear();
        this.periodMonth = period.getMonthValue();
        this.description = description;
        this.totalAmount = BigDecimal.ZERO;
        replaceLines(lines);
    }

    private DepreciationRun(
            UUID orgUnitId,
            LocalDate docDate,
            YearMonth period,
            String description,
            List<DepreciationRunLine.Content> lines) {
        super(orgUnitId, docDate, RetentionClass.R10);
        this.periodYear = period.getYear();
        this.periodMonth = period.getMonthValue();
        this.description = description;
        this.totalAmount = BigDecimal.ZERO;
        replaceLines(lines);
    }

    /**
     * Phiếu đảo nháp của {@code original}: cùng dòng, ngày {@code docDate}. Hao mòn lũy kế "trước" của mỗi dòng là số mà thẻ phải
     * đang có khi đảo, tức số trước của chứng từ gốc cộng khấu hao của nó. Người gọi đã kiểm phiếu gốc.
     */
    static DepreciationRun reversalOf(DepreciationRun original, LocalDate docDate, String description) {
        DepreciationRun reversal = new DepreciationRun(
                original.getOrgUnitId(),
                docDate,
                YearMonth.of(original.periodYear, original.periodMonth),
                description,
                original.sortedLines().stream()
                        .map(line -> new DepreciationRunLine.Content(
                                line.getFixedAssetId(),
                                line.getAmount(),
                                line.getAccumulatedBefore().add(line.getAmount()),
                                line.getExpenseAccount(),
                                line.getAccumulatedAccount(),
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
        return "KH";
    }

    @Override
    public String permissionBase() {
        return "accounting.depreciation";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    /** Giá trị chọn luồng duyệt theo hạn mức: tổng khấu hao. */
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
                sortedLines().stream().map(DepreciationRunLine::contentForHash).toList());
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
    public List<DepreciationRunLine> sortedLines() {
        List<DepreciationRunLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(DepreciationRunLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    /**
     * Thay cả bộ dòng của chứng từ nháp và tính lại tổng khấu hao. Dòng số {@code i} đã có thì sửa tại chỗ, thiếu thì thêm, thừa
     * thì xóa (như phiếu kế toán).
     */
    void replaceLines(List<DepreciationRunLine.Content> newLines) {
        requireDraft();
        List<DepreciationRunLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new DepreciationRunLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
        this.totalAmount = Amounts.vnd(
                newLines.stream().map(DepreciationRunLine.Content::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    /** Tháng khấu hao của chứng từ. */
    YearMonth period() {
        return YearMonth.of(periodYear, periodMonth);
    }
}
