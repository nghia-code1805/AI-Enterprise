package vn.mep.accounting.internal.closing;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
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
 * Chứng từ kết chuyển xác định kết quả kinh doanh ACC-CLOSE của một tháng, ánh xạ {@code acc.closing_run} (ADR 0042): chứng từ loại
 * {@value #DOCUMENT_TYPE}, số {@code KC-<năm>-<6 chữ số>} cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt
 * theo giá trị tuyệt đối của lãi hoặc lỗ. Ngày chứng từ là ngày cuối tháng (phiếu đảo cùng ngày). Dòng do hệ thống tính từ sổ cái
 * ({@link #replaceLines}), người dùng chỉ chọn tháng và ba tài khoản nhận 511/911/4212 (hoặc tài khoản chi tiết dưới chúng); phiếu đảo
 * lập bằng {@link #reversalOf} và không sửa được.
 */
@Entity
@Table(schema = "acc", name = "closing_run")
@AuditTrail
public class ClosingRun extends DocumentEntity {

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "CLOSING_RUN";

    @Column(name = "period_year", nullable = false, updatable = false)
    private int periodYear;

    @Column(name = "period_month", nullable = false, updatable = false)
    private int periodMonth;

    @Column(name = "revenue_account", nullable = false, updatable = false, length = 20)
    private String revenueAccount;

    @Column(name = "result_account", nullable = false, updatable = false, length = 20)
    private String resultAccount;

    @Column(name = "retained_account", nullable = false, updatable = false, length = 20)
    private String retainedAccount;

    @Column(name = "net_result", nullable = false, precision = 19, scale = 0)
    private BigDecimal netResult;

    @Column(name = "description", nullable = false)
    private String description;

    /** Dòng của chứng từ; nạp lười, lưu và xóa theo chứng từ. */
    @OneToMany(mappedBy = "closingRun", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ClosingRunLine> lines = new ArrayList<>();

    /** Dành cho JPA. */
    protected ClosingRun() {
        this.revenueAccount = "";
        this.resultAccount = "";
        this.retainedAccount = "";
        this.netResult = BigDecimal.ZERO;
        this.description = "";
    }

    /** Chứng từ nháp mới cho {@code period}, ngày chứng từ là ngày cuối tháng. */
    ClosingRun(
            UUID orgUnitId,
            YearMonth period,
            Closing.Accounts accounts,
            String description,
            List<ClosingRunLine.Content> lines) {
        super(orgUnitId, period.atEndOfMonth(), RetentionClass.R10);
        this.periodYear = period.getYear();
        this.periodMonth = period.getMonthValue();
        this.revenueAccount = accounts.revenue();
        this.resultAccount = accounts.result();
        this.retainedAccount = accounts.retained();
        this.description = description;
        this.netResult = BigDecimal.ZERO;
        replaceLines(lines);
    }

    /** Phiếu đảo nháp của {@code original}: cùng tháng, cùng ngày, cùng tài khoản và cùng dòng. Người gọi đã kiểm phiếu gốc. */
    static ClosingRun reversalOf(ClosingRun original, String description) {
        ClosingRun reversal = new ClosingRun(
                original.getOrgUnitId(),
                original.period(),
                original.accounts(),
                description,
                original.sortedLines().stream().map(ClosingRunLine::content).toList());
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "KC";
    }

    @Override
    public String permissionBase() {
        return "accounting.closing";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    /** Giá trị chọn luồng duyệt theo hạn mức: giá trị tuyệt đối của lãi hoặc lỗ chuyển vào lợi nhuận chưa phân phối. */
    @Override
    public BigDecimal approvalAmount() {
        return netResult.abs();
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("periodYear", periodYear);
        content.put("periodMonth", periodMonth);
        content.put("revenueAccount", revenueAccount);
        content.put("resultAccount", resultAccount);
        content.put("retainedAccount", retainedAccount);
        content.put("netResult", netResult);
        content.put("description", description);
        content.put("reversalOfId", getReversalOfId());
        content.put(
                "lines",
                sortedLines().stream().map(ClosingRunLine::contentForHash).toList());
        return content;
    }

    public int getPeriodYear() {
        return periodYear;
    }

    public int getPeriodMonth() {
        return periodMonth;
    }

    public String getRevenueAccount() {
        return revenueAccount;
    }

    public String getResultAccount() {
        return resultAccount;
    }

    public String getRetainedAccount() {
        return retainedAccount;
    }

    public BigDecimal getNetResult() {
        return netResult;
    }

    public String getDescription() {
        return description;
    }

    /** Dòng theo số dòng (chỉ đọc). */
    public List<ClosingRunLine> sortedLines() {
        List<ClosingRunLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(ClosingRunLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    /**
     * Thay cả bộ dòng của chứng từ nháp và tính lại lãi/lỗ. Dòng số {@code i} đã có thì sửa tại chỗ, thiếu thì thêm, thừa thì xóa (như
     * phiếu kế toán).
     */
    void replaceLines(List<ClosingRunLine.Content> newLines) {
        requireDraft();
        List<ClosingRunLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new ClosingRunLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
        this.netResult = Closing.netResult(newLines);
    }

    /** Tháng kết chuyển của chứng từ. */
    YearMonth period() {
        return YearMonth.of(periodYear, periodMonth);
    }

    Closing.Accounts accounts() {
        return new Closing.Accounts(revenueAccount, resultAccount, retainedAccount);
    }
}
