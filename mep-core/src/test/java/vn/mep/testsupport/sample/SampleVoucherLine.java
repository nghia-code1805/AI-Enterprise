package vn.mep.testsupport.sample;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng của {@link SampleVoucher}, ánh xạ {@code tst.sample_voucher_line}: thực thể con <b>sở hữu</b> khóa ngoại về chứng từ
 * ({@code @ManyToOne}); nhật ký thay đổi ghi quan hệ này là id của chứng từ. Số lượng và đơn giá scale 4, thành tiền VND
 * scale 0 tính bởi {@code Amounts.lineAmount}. Chỉ sửa được qua {@link SampleVoucher#editLine} (chứng từ gốc kiểm nháp).
 */
@Entity
@Table(schema = "tst", name = "sample_voucher_line")
@AuditTrail
public class SampleVoucherLine extends TenantEntity implements DocumentLine {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sample_voucher_id", nullable = false, updatable = false)
    private SampleVoucher sampleVoucher;

    @Column(name = "line_no", nullable = false)
    private int lineNo;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Override
    public String documentType() {
        return SampleVoucher.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return sampleVoucher.requireId();
    }

    /** Dành cho JPA: Hibernate gán {@code sampleVoucher} từ cột {@code sample_voucher_id} khi nạp. */
    protected SampleVoucherLine() {
        this.quantity = BigDecimal.ZERO;
        this.unitPrice = BigDecimal.ZERO;
        this.amount = BigDecimal.ZERO;
    }

    SampleVoucherLine(SampleVoucher sampleVoucher, int lineNo, BigDecimal quantity, BigDecimal unitPrice) {
        this.sampleVoucher = Objects.requireNonNull(sampleVoucher, "sampleVoucher");
        this.lineNo = lineNo;
        this.quantity = Amounts.quantity(quantity);
        this.unitPrice = Amounts.unitPrice(unitPrice);
        this.amount = Amounts.lineAmount(quantity, unitPrice);
    }

    /** Đổi số lượng và đơn giá; gói riêng để chỉ {@link SampleVoucher#editLine} (chứng từ gốc kiểm nháp) gọi được. */
    void change(BigDecimal newQuantity, BigDecimal newUnitPrice) {
        this.quantity = Amounts.quantity(newQuantity);
        this.unitPrice = Amounts.unitPrice(newUnitPrice);
        this.amount = Amounts.lineAmount(newQuantity, newUnitPrice);
    }

    public SampleVoucher getSampleVoucher() {
        return sampleVoucher;
    }

    public int getLineNo() {
        return lineNo;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    /** Nội dung của dòng trong mã băm của chứng từ. */
    Map<String, Object> contentForHash() {
        return Map.of("lineNo", lineNo, "quantity", quantity, "unitPrice", unitPrice, "amount", amount);
    }
}
