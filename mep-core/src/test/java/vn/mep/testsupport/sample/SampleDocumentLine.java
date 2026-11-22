package vn.mep.testsupport.sample;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng của {@link SampleDocument}, ánh xạ bảng {@code tst.sample_document_line}: bảng con có {@code tenant_id}, nạp
 * lười từ chứng từ cha, dùng để kiểm đếm câu SQL (N+1) trong test. Số lượng {@code numeric(19,4)} (scale 4).
 */
@Entity
@Table(schema = "tst", name = "sample_document_line")
public class SampleDocumentLine extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_id", nullable = false, updatable = false)
    private SampleDocument document;

    @Column(name = "line_no", nullable = false)
    private int lineNo;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    /** Dành cho JPA: Hibernate gán {@code document} từ cột {@code document_id} khi nạp. */
    protected SampleDocumentLine() {
        this.quantity = BigDecimal.ZERO;
    }

    SampleDocumentLine(SampleDocument document, int lineNo, BigDecimal quantity) {
        this.document = Objects.requireNonNull(document, "document");
        this.lineNo = lineNo;
        this.quantity = Objects.requireNonNull(quantity, "quantity");
    }

    public SampleDocument getDocument() {
        return document;
    }

    public int getLineNo() {
        return lineNo;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }
}
