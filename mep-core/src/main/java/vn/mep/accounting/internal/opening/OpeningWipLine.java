package vn.mep.accounting.internal.opening;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng chi phí dở dang đầu kỳ của {@link OpeningBalance}, ánh xạ {@code acc.opening_balance_wip_line}; không {@code @AuditTrail} (xem
 * {@link OpeningAccountLine}).
 */
@Entity
@Table(schema = "acc", name = "opening_balance_wip_line")
public class OpeningWipLine extends TenantEntity implements DocumentLine {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "opening_balance_id", nullable = false, updatable = false)
    private OpeningBalance openingBalance;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "production_order_id", nullable = false, updatable = false)
    private UUID productionOrderId;

    @Column(name = "account_code", nullable = false, updatable = false, length = 20)
    private String accountCode;

    @Column(name = "material_amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal materialAmount;

    @Column(name = "labor_amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal laborAmount;

    @Column(name = "overhead_amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal overheadAmount;

    /** Dành cho JPA. */
    protected OpeningWipLine() {
        this.productionOrderId = new UUID(0, 0);
        this.accountCode = "";
        this.materialAmount = BigDecimal.ZERO;
        this.laborAmount = BigDecimal.ZERO;
        this.overheadAmount = BigDecimal.ZERO;
    }

    OpeningWipLine(OpeningBalance openingBalance, int lineNo, OpeningBalance.WipItem content) {
        this.openingBalance = Objects.requireNonNull(openingBalance, "openingBalance");
        this.lineNo = lineNo;
        this.productionOrderId = content.productionOrderId();
        this.accountCode = content.accountCode();
        this.materialAmount = Amounts.vnd(content.materialAmount());
        this.laborAmount = Amounts.vnd(content.laborAmount());
        this.overheadAmount = Amounts.vnd(content.overheadAmount());
    }

    @Override
    public String documentType() {
        return OpeningBalance.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return openingBalance.requireId();
    }

    public int getLineNo() {
        return lineNo;
    }

    OpeningBalance.WipItem content() {
        return new OpeningBalance.WipItem(productionOrderId, accountCode, materialAmount, laborAmount, overheadAmount);
    }
}
