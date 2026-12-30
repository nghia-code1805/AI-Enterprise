package vn.mep.purchasing.internal.requisition;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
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
 * Đề nghị mua, ánh xạ {@code pur.requisition}: chứng từ loại {@value #DOCUMENT_TYPE}, số {@code DNM-…} cấp khi duyệt, lưu
 * {@code R5}, tách nhiệm {@code FULL}. Không có giá trị chọn luồng ({@link #approvalAmount()} trống): chỉ khớp luồng không giới
 * hạn khoản tiền của loại này, không có luồng thì một cấp.
 */
@Entity
@Table(schema = "pur", name = "requisition")
@AuditTrail
public class Requisition extends DocumentEntity {

    /** Loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "REQUISITION";

    @Column(name = "description", nullable = false)
    private String description;

    @OneToMany(mappedBy = "requisition", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<RequisitionLine> lines = new ArrayList<>();

    @Transient
    private @Nullable UUID purchaseOrderId;

    protected Requisition() {
        this.description = "";
    }

    Requisition(UUID orgUnitId, LocalDate docDate, String description, List<RequisitionLine.Content> lines) {
        super(orgUnitId, docDate, RetentionClass.R5);
        this.description = description;
        replaceLines(lines);
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "DNM";
    }

    @Override
    public String permissionBase() {
        return "purchasing.requisition";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("description", description);
        content.put(
                "lines",
                sortedLines().stream().map(RequisitionLine::contentForHash).toList());
        return content;
    }

    /** Đơn mua lập từ đề nghị này; service điền khi trả ra ngoài, không phải cột. */
    public @Nullable UUID getPurchaseOrderId() {
        return purchaseOrderId;
    }

    void showPurchaseOrder(@Nullable UUID orderId) {
        this.purchaseOrderId = orderId;
    }

    public String getDescription() {
        return description;
    }

    public List<RequisitionLine> sortedLines() {
        List<RequisitionLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(RequisitionLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    void change(UUID orgUnitId, LocalDate docDate, String description) {
        requireDraft();
        changeOrgUnit(orgUnitId);
        changeDocDate(docDate);
        this.description = description;
    }

    /** Thay cả bộ dòng của bản nháp: dòng số {@code i} có rồi thì sửa tại chỗ, thiếu thì thêm, thừa thì xóa. */
    void replaceLines(List<RequisitionLine.Content> newLines) {
        requireDraft();
        List<RequisitionLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new RequisitionLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
    }
}
