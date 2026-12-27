package vn.mep.accounting.internal.tax;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/** Dòng nhập tay của {@link IncomeTaxRun}, ánh xạ {@code acc.income_tax_run_item}. Chỉ đổi qua {@link IncomeTaxRun#apply}. */
@Entity
@Table(schema = "acc", name = "income_tax_run_item")
@AuditTrail
public class IncomeTaxRunItem extends TenantEntity implements DocumentLine {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "income_tax_run_id", nullable = false, updatable = false)
    private IncomeTaxRun incomeTaxRun;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false)
    private IncomeTaxItemKind kind;

    @Column(name = "loss_year")
    private @Nullable Integer lossYear;

    @Column(name = "description", length = 500)
    private @Nullable String description;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    /** Dành cho JPA: Hibernate gán {@code incomeTaxRun} từ cột {@code income_tax_run_id} khi nạp. */
    protected IncomeTaxRunItem() {
        this.kind = IncomeTaxItemKind.INCREASE;
        this.amount = BigDecimal.ZERO;
    }

    IncomeTaxRunItem(IncomeTaxRun incomeTaxRun, int lineNo, IncomeTax.Item content) {
        this();
        this.incomeTaxRun = Objects.requireNonNull(incomeTaxRun, "incomeTaxRun");
        this.lineNo = lineNo;
        change(content);
    }

    @Override
    public String documentType() {
        return IncomeTaxRun.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return incomeTaxRun.requireId();
    }

    void change(IncomeTax.Item content) {
        this.kind = content.kind();
        this.lossYear = content.lossYear();
        this.description = content.description();
        this.amount = content.amount();
    }

    IncomeTax.Item content() {
        return new IncomeTax.Item(kind, lossYear, description, amount);
    }

    public int getLineNo() {
        return lineNo;
    }

    /** Nội dung của dòng trong mã băm của chứng từ. */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("kind", kind.name());
        content.put("lossYear", lossYear);
        content.put("description", description);
        content.put("amount", amount);
        return content;
    }
}
