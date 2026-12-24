package vn.mep.accounting.internal.costing;

import jakarta.persistence.Column;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Lớp nền của năm loại dòng của {@link CostingRun}. Nội dung một dòng là record {@code C}; dòng chỉ đổi qua
 * {@code CostingRun.replace…}, theo số thứ tự. Ba loại dòng do hệ thống tính không gắn {@code @AuditTrail}: mỗi lần tính lại sửa hàng
 * nghìn dòng mà không ai nhập số nào, còn chứng từ đã ghi sổ thì không đổi được.
 */
@MappedSuperclass
abstract class CostingRunLine<C> extends TenantEntity implements DocumentLine {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "costing_run_id", nullable = false, updatable = false)
    private CostingRun costingRun;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    /** Dành cho JPA: Hibernate gán {@code costingRun} từ cột {@code costing_run_id} khi nạp. */
    protected CostingRunLine() {}

    CostingRunLine(CostingRun costingRun, int lineNo) {
        this.costingRun = Objects.requireNonNull(costingRun, "costingRun");
        this.lineNo = lineNo;
    }

    abstract void change(C content);

    abstract C content();

    @Override
    public String documentType() {
        return CostingRun.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return costingRun.requireId();
    }

    int getLineNo() {
        return lineNo;
    }

    /** Nội dung của dòng trong mã băm của chứng từ. */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> hashed = new LinkedHashMap<>();
        hashed.put("lineNo", lineNo);
        hashed.put("content", content());
        return hashed;
    }
}
