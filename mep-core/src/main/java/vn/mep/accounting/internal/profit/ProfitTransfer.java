package vn.mep.accounting.internal.profit;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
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
 * Chứng từ chuyển lợi nhuận đầu năm, ánh xạ {@code acc.profit_transfer} (ADR 0071): loại {@value #DOCUMENT_TYPE}, số {@code CLN-<năm>-<6 chữ số>} cấp
 * khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, ngày luôn là 01/01. Dòng do hệ thống tính ({@link #replaceLines}); phiếu đảo không sửa được.
 */
@Entity
@Table(schema = "acc", name = "profit_transfer")
@AuditTrail
public class ProfitTransfer extends DocumentEntity {

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "PROFIT_TRANSFER";

    @Column(name = "fiscal_year", nullable = false, updatable = false)
    private int fiscalYear;

    @Column(name = "target_account", nullable = false, updatable = false, length = 20)
    private String targetAccount;

    @Column(name = "total_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalAmount;

    @Column(name = "description", nullable = false)
    private String description;

    /** Dòng của chứng từ; nạp lười, lưu và xóa theo chứng từ. */
    @OneToMany(mappedBy = "profitTransfer", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ProfitTransferLine> lines = new ArrayList<>();

    /** Dành cho JPA. */
    protected ProfitTransfer() {
        this.targetAccount = "";
        this.totalAmount = BigDecimal.ZERO;
        this.description = "";
    }

    ProfitTransfer(
            UUID orgUnitId,
            int fiscalYear,
            String targetAccount,
            String description,
            List<ProfitTransferLine.Content> lines) {
        super(orgUnitId, LocalDate.of(fiscalYear, 1, 1), RetentionClass.R10);
        this.fiscalYear = fiscalYear;
        this.targetAccount = targetAccount;
        this.totalAmount = BigDecimal.ZERO;
        this.description = description;
        replaceLines(lines);
    }

    /** Phiếu đảo nháp của {@code original}: cùng ngày, cùng dòng. Người gọi đã kiểm phiếu gốc. */
    static ProfitTransfer reversalOf(ProfitTransfer original, String description) {
        ProfitTransfer reversal = new ProfitTransfer(
                original.getOrgUnitId(),
                original.fiscalYear,
                original.targetAccount,
                description,
                original.sortedLines().stream().map(ProfitTransferLine::content).toList());
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "CLN";
    }

    @Override
    public String permissionBase() {
        return "accounting.profit-transfer";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    /** Giá trị chọn luồng duyệt theo hạn mức: tổng giá trị tuyệt đối của các dòng. */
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
        content.put("fiscalYear", fiscalYear);
        content.put("targetAccount", targetAccount);
        content.put("totalAmount", totalAmount);
        content.put("description", description);
        content.put("reversalOfId", getReversalOfId());
        content.put(
                "lines",
                sortedLines().stream().map(ProfitTransferLine::contentForHash).toList());
        return content;
    }

    public int getFiscalYear() {
        return fiscalYear;
    }

    public String getTargetAccount() {
        return targetAccount;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public String getDescription() {
        return description;
    }

    /** Dòng theo số dòng (chỉ đọc). */
    public List<ProfitTransferLine> sortedLines() {
        List<ProfitTransferLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(ProfitTransferLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    /** Thay cả bộ dòng của chứng từ nháp: dòng đã có thì sửa tại chỗ, thiếu thì thêm, thừa thì xóa. */
    void replaceLines(List<ProfitTransferLine.Content> newLines) {
        requireDraft();
        List<ProfitTransferLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new ProfitTransferLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
        this.totalAmount = newLines.stream().map(line -> line.amount().abs()).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
