package vn.mep.accounting.internal.disposal;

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
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Chứng từ ghi giảm tài sản cố định và chi phí chờ phân bổ, ánh xạ {@code acc.asset_disposal} (ADR 0070): loại {@value #DOCUMENT_TYPE}, số
 * {@code GGTS-<năm>-<6 chữ số>}, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt theo tổng giá trị ban đầu của các thẻ. Số trên dòng
 * do hệ thống tính ({@link #replaceLines}); phiếu đảo lập bằng {@link #reversalOf} và không sửa được.
 */
@Entity
@Table(schema = "acc", name = "asset_disposal")
@AuditTrail
public class AssetDisposal extends DocumentEntity {

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "ASSET_DISPOSAL";

    /** Phần người lập nhập, ngoài danh sách thẻ. */
    record Header(
            UUID orgUnitId,
            LocalDate docDate,
            AssetDisposalKind kind,
            String reason,
            String minutesNo,
            LocalDate minutesDate) {}

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 10)
    private AssetDisposalKind kind;

    @Column(name = "reason", nullable = false, length = 1000)
    private String reason;

    @Column(name = "minutes_no", nullable = false, length = 50)
    private String minutesNo;

    @Column(name = "minutes_date", nullable = false)
    private LocalDate minutesDate;

    @Column(name = "total_initial", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalInitial = BigDecimal.ZERO;

    @Column(name = "total_depreciation", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalDepreciation = BigDecimal.ZERO;

    @Column(name = "total_written_off", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalWrittenOff = BigDecimal.ZERO;

    /** Dòng của chứng từ; nạp lười, lưu và xóa theo chứng từ. */
    @OneToMany(mappedBy = "assetDisposal", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<AssetDisposalLine> lines = new ArrayList<>();

    /** Phiếu đảo của chứng từ này, kể cả còn nháp; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private @Nullable UUID reversedById;

    /** Dành cho JPA. */
    protected AssetDisposal() {
        this.kind = AssetDisposalKind.SCRAP;
        this.reason = "";
        this.minutesNo = "";
        this.minutesDate = LocalDate.EPOCH;
    }

    AssetDisposal(Header header, List<AssetDisposalLine.Content> lines) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        this.kind = header.kind();
        this.reason = header.reason();
        this.minutesNo = header.minutesNo();
        this.minutesDate = header.minutesDate();
        replaceLines(lines);
    }

    /**
     * Phiếu đảo nháp của {@code original}: cùng dòng. Số "trước" của mỗi dòng là số mà thẻ phải đang có khi đảo, tức số trước của chứng từ gốc
     * cộng khấu hao còn thiếu. Người gọi đã kiểm chứng từ gốc.
     */
    static AssetDisposal reversalOf(AssetDisposal original, LocalDate docDate, String reason) {
        AssetDisposal reversal = new AssetDisposal(
                new Header(
                        original.getOrgUnitId(),
                        docDate,
                        original.kind,
                        reason,
                        original.minutesNo,
                        original.minutesDate),
                original.sortedLines().stream()
                        .map(AssetDisposalLine::content)
                        .map(line -> new AssetDisposalLine.Content(
                                line.fixedAssetId(),
                                line.deferredExpenseId(),
                                line.initialAmount(),
                                line.accumulatedBefore().add(line.depreciation()),
                                line.depreciation(),
                                line.writtenOff(),
                                line.writeOffAccount(),
                                line.cardAccount(),
                                line.accumulatedAccount(),
                                line.expenseAccount(),
                                line.orgUnitId()))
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
        return "GGTS";
    }

    @Override
    public String permissionBase() {
        return "accounting.asset-disposal";
    }

    @Override
    public String documentSummary() {
        return reason;
    }

    /** Giá trị chọn luồng duyệt: tổng giá trị ban đầu, vì máy đã khấu hao hết vẫn có thể bán được nhiều tiền. */
    @Override
    public BigDecimal approvalAmount() {
        return totalInitial;
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("kind", kind);
        content.put("reason", reason);
        content.put("minutesNo", minutesNo);
        content.put("minutesDate", minutesDate);
        content.put("reversalOfId", getReversalOfId());
        content.put(
                "lines",
                sortedLines().stream().map(AssetDisposalLine::contentForHash).toList());
        return content;
    }

    void change(Header header, List<AssetDisposalLine.Content> newLines) {
        requireDraft();
        changeOrgUnit(header.orgUnitId());
        changeDocDate(header.docDate());
        this.kind = header.kind();
        this.reason = header.reason();
        this.minutesNo = header.minutesNo();
        this.minutesDate = header.minutesDate();
        replaceLines(newLines);
    }

    /** Thay cả bộ dòng của chứng từ nháp và tính lại các tổng: dòng đã có thì sửa tại chỗ, thiếu thì thêm, thừa thì xóa. */
    void replaceLines(List<AssetDisposalLine.Content> newLines) {
        requireDraft();
        List<AssetDisposalLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new AssetDisposalLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
        this.totalInitial = total(newLines, AssetDisposalLine.Content::initialAmount);
        this.totalDepreciation = total(newLines, AssetDisposalLine.Content::depreciation);
        this.totalWrittenOff = total(newLines, AssetDisposalLine.Content::writtenOff);
    }

    private static BigDecimal total(
            List<AssetDisposalLine.Content> lines, Function<AssetDisposalLine.Content, BigDecimal> amount) {
        return Amounts.vnd(lines.stream().map(amount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    /** Dòng theo số dòng (chỉ đọc). */
    public List<AssetDisposalLine> sortedLines() {
        List<AssetDisposalLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(AssetDisposalLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    public AssetDisposalKind getKind() {
        return kind;
    }

    public String getReason() {
        return reason;
    }

    public String getMinutesNo() {
        return minutesNo;
    }

    public LocalDate getMinutesDate() {
        return minutesDate;
    }

    public BigDecimal getTotalInitial() {
        return totalInitial;
    }

    public BigDecimal getTotalDepreciation() {
        return totalDepreciation;
    }

    public BigDecimal getTotalWrittenOff() {
        return totalWrittenOff;
    }

    public @Nullable UUID getReversedById() {
        return reversedById;
    }

    void showReversedBy(@Nullable UUID reversalId) {
        this.reversedById = reversalId;
    }
}
