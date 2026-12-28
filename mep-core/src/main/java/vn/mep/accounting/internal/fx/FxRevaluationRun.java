package vn.mep.accounting.internal.fx;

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
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Chứng từ đánh giá lại số dư ngoại tệ ACC-FX của một tháng, ánh xạ {@code acc.fx_revaluation_run} (ADR 0041, bước 4c): chứng từ loại
 * {@value #DOCUMENT_TYPE}, số {@code DGNT-<năm>-<6 chữ số>} cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt theo
 * tổng chênh lệch tuyệt đối. Ngày chứng từ là ngày cuối tháng của kỳ (phiếu đảo cùng ngày). Dòng do hệ thống tính từ sổ cái và tỷ giá
 * ({@link #replaceLines}), người dùng chỉ chọn tháng và ba tài khoản 413/515/635 (hoặc tài khoản chi tiết dưới chúng); phiếu đảo lập
 * bằng {@link #reversalOf} và không sửa được.
 */
@Entity
@Table(schema = "acc", name = "fx_revaluation_run")
@AuditTrail
public class FxRevaluationRun extends DocumentEntity {

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = GeneralLedger.FX_REVALUATION_DOCUMENT_TYPE;

    /** Ba tài khoản của bút toán: chênh lệch tỷ giá, nhận lãi ròng, nhận lỗ ròng. */
    record Accounts(String difference, String gain, String loss) {}

    @Column(name = "period_year", nullable = false, updatable = false)
    private int periodYear;

    @Column(name = "period_month", nullable = false, updatable = false)
    private int periodMonth;

    @Column(name = "difference_account", nullable = false, updatable = false, length = 20)
    private String differenceAccount;

    @Column(name = "gain_account", nullable = false, updatable = false, length = 20)
    private String gainAccount;

    @Column(name = "loss_account", nullable = false, updatable = false, length = 20)
    private String lossAccount;

    @Column(name = "total_gain", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalGain;

    @Column(name = "total_loss", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalLoss;

    @Column(name = "description", nullable = false)
    private String description;

    /** Dòng của chứng từ; nạp lười, lưu và xóa theo chứng từ. */
    @OneToMany(mappedBy = "fxRevaluationRun", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<FxRevaluationRunLine> lines = new ArrayList<>();

    /** Dành cho JPA. */
    protected FxRevaluationRun() {
        this.differenceAccount = "";
        this.gainAccount = "";
        this.lossAccount = "";
        this.totalGain = BigDecimal.ZERO;
        this.totalLoss = BigDecimal.ZERO;
        this.description = "";
    }

    /** Chứng từ nháp mới cho {@code period}, ngày chứng từ là ngày cuối tháng. */
    FxRevaluationRun(
            UUID orgUnitId,
            YearMonth period,
            Accounts accounts,
            String description,
            List<FxRevaluationRunLine.Content> lines) {
        super(orgUnitId, period.atEndOfMonth(), RetentionClass.R10);
        this.periodYear = period.getYear();
        this.periodMonth = period.getMonthValue();
        this.differenceAccount = accounts.difference();
        this.gainAccount = accounts.gain();
        this.lossAccount = accounts.loss();
        this.description = description;
        this.totalGain = BigDecimal.ZERO;
        this.totalLoss = BigDecimal.ZERO;
        replaceLines(lines);
    }

    /** Phiếu đảo nháp của {@code original}: cùng tháng, cùng ngày, cùng tài khoản và cùng dòng. Người gọi đã kiểm phiếu gốc. */
    static FxRevaluationRun reversalOf(FxRevaluationRun original, String description) {
        FxRevaluationRun reversal = new FxRevaluationRun(
                original.getOrgUnitId(),
                original.period(),
                original.accounts(),
                description,
                original.sortedLines().stream()
                        .map(FxRevaluationRunLine::content)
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
        return "DGNT";
    }

    @Override
    public String permissionBase() {
        return "accounting.fx-revaluation";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    /** Giá trị chọn luồng duyệt theo hạn mức: tổng chênh lệch tuyệt đối (lãi cộng lỗ). */
    @Override
    public BigDecimal approvalAmount() {
        return totalGain.add(totalLoss);
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("periodYear", periodYear);
        content.put("periodMonth", periodMonth);
        content.put("differenceAccount", differenceAccount);
        content.put("gainAccount", gainAccount);
        content.put("lossAccount", lossAccount);
        content.put("totalGain", totalGain);
        content.put("totalLoss", totalLoss);
        content.put("description", description);
        content.put("reversalOfId", getReversalOfId());
        content.put(
                "lines",
                sortedLines().stream().map(FxRevaluationRunLine::contentForHash).toList());
        return content;
    }

    public int getPeriodYear() {
        return periodYear;
    }

    public int getPeriodMonth() {
        return periodMonth;
    }

    public String getDifferenceAccount() {
        return differenceAccount;
    }

    public String getGainAccount() {
        return gainAccount;
    }

    public String getLossAccount() {
        return lossAccount;
    }

    public BigDecimal getTotalGain() {
        return totalGain;
    }

    public BigDecimal getTotalLoss() {
        return totalLoss;
    }

    public String getDescription() {
        return description;
    }

    /** Dòng theo số dòng (chỉ đọc). */
    public List<FxRevaluationRunLine> sortedLines() {
        List<FxRevaluationRunLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(FxRevaluationRunLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    /**
     * Thay cả bộ dòng của chứng từ nháp và tính lại tổng lãi, tổng lỗ. Dòng số {@code i} đã có thì sửa tại chỗ, thiếu thì thêm, thừa
     * thì xóa (như phiếu kế toán).
     */
    void replaceLines(List<FxRevaluationRunLine.Content> newLines) {
        requireDraft();
        List<FxRevaluationRunLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new FxRevaluationRunLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
        BigDecimal gain = BigDecimal.ZERO;
        BigDecimal loss = BigDecimal.ZERO;
        for (FxRevaluationRunLine.Content line : newLines) {
            if (line.difference().signum() > 0) {
                gain = gain.add(line.difference());
            } else {
                loss = loss.subtract(line.difference());
            }
        }
        this.totalGain = gain;
        this.totalLoss = loss;
    }

    /** Tháng đánh giá lại của chứng từ. */
    YearMonth period() {
        return YearMonth.of(periodYear, periodMonth);
    }

    Accounts accounts() {
        return new Accounts(differenceAccount, gainAccount, lossAccount);
    }
}
