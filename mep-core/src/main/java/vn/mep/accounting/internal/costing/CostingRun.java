package vn.mep.accounting.internal.costing;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Chứng từ giá thành của một tháng, ánh xạ {@code acc.costing_run} (ADR 0052): loại {@value #DOCUMENT_TYPE}, số
 * {@code GT-<năm>-<6 chữ số>} cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt theo tổng giá thành cộng phần
 * vượt mức. Ngày chứng từ là ngày cuối tháng. Người lập chọn cách tính dở dang, nhập phần vượt mức và dở dang theo kiểm kê; mọi số còn
 * lại do {@link Costing} tính và thay cả bộ qua {@link #replaceResult}.
 */
@Entity
@Table(schema = "acc", name = "costing_run")
@AuditTrail
public class CostingRun extends DocumentEntity {

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "COSTING_RUN";

    @Column(name = "period_year", nullable = false, updatable = false)
    private int periodYear;

    @Column(name = "period_month", nullable = false, updatable = false)
    private int periodMonth;

    @Enumerated(EnumType.STRING)
    @Column(name = "wip_method", nullable = false)
    private WipMethod wipMethod;

    @Column(name = "total_cost", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalCost;

    @Column(name = "total_excluded", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalExcluded;

    @Column(name = "total_variance", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalVariance;

    @Column(name = "description", nullable = false)
    private String description;

    @OneToMany(mappedBy = "costingRun", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<CostingExclusion> exclusions = new ArrayList<>();

    @OneToMany(mappedBy = "costingRun", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<CostingWipOverride> wipOverrides = new ArrayList<>();

    @OneToMany(mappedBy = "costingRun", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<CostSheet> sheets = new ArrayList<>();

    @OneToMany(mappedBy = "costingRun", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<CostingAllocation> allocations = new ArrayList<>();

    @OneToMany(mappedBy = "costingRun", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<CostingVariance> variances = new ArrayList<>();

    /** Dành cho JPA. */
    protected CostingRun() {
        this.wipMethod = WipMethod.MATERIAL;
        this.totalCost = BigDecimal.ZERO;
        this.totalExcluded = BigDecimal.ZERO;
        this.totalVariance = BigDecimal.ZERO;
        this.description = "";
    }

    /** Chứng từ nháp mới cho {@code period}, chưa có số. */
    CostingRun(UUID orgUnitId, YearMonth period, WipMethod wipMethod, String description) {
        super(orgUnitId, period.atEndOfMonth(), RetentionClass.R10);
        this.periodYear = period.getYear();
        this.periodMonth = period.getMonthValue();
        this.wipMethod = wipMethod;
        this.description = description;
        this.totalCost = BigDecimal.ZERO;
        this.totalExcluded = BigDecimal.ZERO;
        this.totalVariance = BigDecimal.ZERO;
    }

    /** Phiếu đảo nháp của {@code original}: cùng tháng, cùng bảng số. */
    static CostingRun reversalOf(CostingRun original, String description) {
        CostingRun reversal =
                new CostingRun(original.getOrgUnitId(), original.period(), original.wipMethod, description);
        reversal.changeInputs(original.wipMethod, description, original.exclusions(), original.wipOverrides());
        reversal.changeResult(original.sheets(), original.allocations(), original.variances(), original.totalExcluded);
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "GT";
    }

    @Override
    public String permissionBase() {
        return "accounting.costing";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    @Override
    public String amountPermission() {
        return "accounting.costing:read";
    }

    /** Giá trị chọn luồng duyệt theo hạn mức: tổng giá thành cộng phần vượt mức vào giá vốn. */
    @Override
    public BigDecimal approvalAmount() {
        return totalCost.add(totalExcluded);
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("periodYear", periodYear);
        content.put("periodMonth", periodMonth);
        content.put("wipMethod", wipMethod.name());
        content.put("totalCost", totalCost);
        content.put("totalExcluded", totalExcluded);
        content.put("totalVariance", totalVariance);
        content.put("description", description);
        content.put("reversalOfId", getReversalOfId());
        content.put("exclusions", hashed(exclusions));
        content.put("wipOverrides", hashed(wipOverrides));
        content.put("sheets", hashed(sheets));
        content.put("allocations", hashed(allocations));
        content.put("variances", hashed(variances));
        return content;
    }

    public int getPeriodYear() {
        return periodYear;
    }

    public int getPeriodMonth() {
        return periodMonth;
    }

    public WipMethod getWipMethod() {
        return wipMethod;
    }

    public BigDecimal getTotalCost() {
        return totalCost;
    }

    public BigDecimal getTotalExcluded() {
        return totalExcluded;
    }

    public BigDecimal getTotalVariance() {
        return totalVariance;
    }

    public String getDescription() {
        return description;
    }

    /** Tháng tính giá của chứng từ. */
    YearMonth period() {
        return YearMonth.of(periodYear, periodMonth);
    }

    List<CostingExclusion.Entry> exclusions() {
        return contents(exclusions);
    }

    List<CostingWipOverride.Entry> wipOverrides() {
        return contents(wipOverrides);
    }

    List<Costing.Sheet> sheets() {
        return contents(sheets);
    }

    List<Costing.Allocation> allocations() {
        return contents(allocations);
    }

    List<Costing.Variance> variances() {
        return contents(variances);
    }

    /** Đổi phần người lập nhập của chứng từ nháp; người gọi tính lại rồi {@link #replaceResult}. */
    void changeInputs(
            WipMethod method,
            String text,
            List<CostingExclusion.Entry> newExclusions,
            List<CostingWipOverride.Entry> newOverrides) {
        requireDraft();
        this.wipMethod = method;
        this.description = text;
        replace(exclusions, newExclusions, (no, entry) -> new CostingExclusion(this, no, entry));
        replace(wipOverrides, newOverrides, (no, entry) -> new CostingWipOverride(this, no, entry));
    }

    /** Thay cả bộ số hệ thống tính của chứng từ nháp. */
    void replaceResult(Costing.Result result) {
        changeResult(result.sheets(), result.allocations(), result.variances(), result.excluded());
    }

    private void changeResult(
            List<Costing.Sheet> newSheets,
            List<Costing.Allocation> newAllocations,
            List<Costing.Variance> newVariances,
            BigDecimal excluded) {
        requireDraft();
        replace(sheets, newSheets, (no, sheet) -> new CostSheet(this, no, sheet));
        replace(allocations, newAllocations, (no, part) -> new CostingAllocation(this, no, part));
        replace(variances, newVariances, (no, part) -> new CostingVariance(this, no, part));
        this.totalCost = sum(newSheets.stream().map(Costing.Sheet::totalCost).toList());
        this.totalVariance = sum(newSheets.stream().map(Costing.Sheet::variance).toList());
        this.totalExcluded = excluded;
    }

    private interface Maker<C, L> {
        L make(int lineNo, C content);
    }

    /** Dòng số {@code i} đã có thì sửa tại chỗ, thiếu thì thêm, thừa thì xóa: không bao giờ trùng số dòng giữa chừng lúc flush. */
    private static <C, L extends CostingRunLine<C>> void replace(List<L> lines, List<C> contents, Maker<C, L> maker) {
        List<L> current = sorted(lines);
        for (int i = 0; i < contents.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(contents.get(i));
            } else {
                lines.add(maker.make(i + 1, contents.get(i)));
            }
        }
        for (int i = contents.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
    }

    private static <L extends CostingRunLine<?>> List<L> sorted(List<L> lines) {
        List<L> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(CostingRunLine::getLineNo));
        return sorted;
    }

    private static <C> List<C> contents(List<? extends CostingRunLine<C>> lines) {
        return sorted(lines).stream().map(CostingRunLine::content).toList();
    }

    private static List<Map<String, @Nullable Object>> hashed(List<? extends CostingRunLine<?>> lines) {
        return sorted(lines).stream().map(CostingRunLine::contentForHash).toList();
    }

    private static BigDecimal sum(List<BigDecimal> values) {
        return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
