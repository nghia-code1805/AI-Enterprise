package vn.mep.inventory.internal.count;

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
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.events.StockCountAdjusted;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Biên bản kiểm kê kho, ánh xạ {@code inv.stock_count}: chứng từ loại {@value StockCountAdjusted#DOCUMENT_TYPE}, số {@code KK-…}, lưu
 * {@code R10}, tách nhiệm {@code FULL}. <b>Bắt buộc có luồng duyệt cấu hình</b> (Kế toán trưởng rồi Giám đốc, mục 10.4): không bao giờ
 * rơi về một cấp. Giá trị chênh lệch chỉ biết lúc ghi sổ nên không dùng để chọn luồng.
 */
@Entity
@Table(schema = "inv", name = "stock_count")
@AuditTrail
public class StockCount extends DocumentEntity {

    @Column(name = "warehouse_id", nullable = false, updatable = false)
    private UUID warehouseId;

    @Column(name = "note", length = 500)
    private @Nullable String note;

    @Column(name = "shortage_total", nullable = false, precision = 19, scale = 0)
    private BigDecimal shortageTotal;

    @Column(name = "surplus_total", nullable = false, precision = 19, scale = 0)
    private BigDecimal surplusTotal;

    @OneToMany(mappedBy = "stockCount", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<StockCountLine> lines = new ArrayList<>();

    protected StockCount() {
        this.warehouseId = new UUID(0, 0);
        this.shortageTotal = BigDecimal.ZERO;
        this.surplusTotal = BigDecimal.ZERO;
    }

    StockCount(
            UUID orgUnitId,
            LocalDate docDate,
            UUID warehouseId,
            @Nullable String note,
            List<StockCountLine.Content> lines) {
        super(orgUnitId, docDate, RetentionClass.R10);
        this.warehouseId = Objects.requireNonNull(warehouseId, "warehouseId");
        this.note = note;
        this.shortageTotal = BigDecimal.ZERO;
        this.surplusTotal = BigDecimal.ZERO;
        replaceLines(lines);
    }

    @Override
    public String documentType() {
        return StockCountAdjusted.DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "KK";
    }

    @Override
    public String permissionBase() {
        return "inventory.stock-count";
    }

    @Override
    public @Nullable String documentSummary() {
        return note;
    }

    @Override
    public boolean requiresConfiguredFlow() {
        return true;
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("warehouseId", warehouseId);
        content.put("note", note);
        content.put("shortageTotal", shortageTotal);
        content.put("surplusTotal", surplusTotal);
        content.put(
                "lines",
                sortedLines().stream().map(StockCountLine::contentForHash).toList());
        return content;
    }

    public UUID getWarehouseId() {
        return warehouseId;
    }

    public @Nullable String getNote() {
        return note;
    }

    public BigDecimal getShortageTotal() {
        return shortageTotal;
    }

    public BigDecimal getSurplusTotal() {
        return surplusTotal;
    }

    public List<StockCountLine> sortedLines() {
        List<StockCountLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(StockCountLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    void changeHeader(LocalDate docDate, @Nullable String note) {
        requireDraft();
        changeDocDate(docDate);
        this.note = note;
    }

    /** Thay cả bộ dòng của bản nháp. */
    void replaceLines(List<StockCountLine.Content> newLines) {
        requireDraft();
        List<StockCountLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new StockCountLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
    }

    /** Tổng giá trị thiếu và thừa lúc ghi sổ, trước {@code markPosted}. */
    void totals(BigDecimal shortage, BigDecimal surplus) {
        this.shortageTotal = Amounts.vnd(shortage);
        this.surplusTotal = Amounts.vnd(surplus);
    }
}
