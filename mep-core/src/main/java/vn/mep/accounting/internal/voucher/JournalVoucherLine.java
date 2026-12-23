package vn.mep.accounting.internal.voucher;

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
import vn.mep.accounting.internal.gl.ForeignAmount;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng của {@link JournalVoucher}, ánh xạ {@code acc.journal_voucher_line}: đúng một bên Nợ hoặc Có dương (VND), kèm đối tượng
 * công nợ và đơn vị chịu chi phí. Chỉ đổi qua {@link JournalVoucher#replaceLines} (chứng từ gốc kiểm nháp).
 */
@Entity
@Table(schema = "acc", name = "journal_voucher_line")
@AuditTrail
public class JournalVoucherLine extends TenantEntity implements DocumentLine {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "journal_voucher_id", nullable = false, updatable = false)
    private JournalVoucher journalVoucher;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "account_code", nullable = false, length = 20)
    private String accountCode;

    @Column(name = "debit", nullable = false, precision = 19, scale = 0)
    private BigDecimal debit;

    @Column(name = "credit", nullable = false, precision = 19, scale = 0)
    private BigDecimal credit;

    @Column(name = "description")
    private @Nullable String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "partner_type")
    private @Nullable PartnerType partnerType;

    @Column(name = "partner_id")
    private @Nullable UUID partnerId;

    @Column(name = "org_unit_id")
    private @Nullable UUID orgUnitId;

    @Column(name = "currency", length = 3)
    private @Nullable String currency;

    @Column(name = "fx_amount", precision = 19, scale = 3)
    private @Nullable BigDecimal fxAmount;

    @Column(name = "fx_rate", precision = 19, scale = 4)
    private @Nullable BigDecimal fxRate;

    @Column(name = "production_order_id")
    private @Nullable UUID productionOrderId;

    /** Dành cho JPA: Hibernate gán {@code journalVoucher} từ cột {@code journal_voucher_id} khi nạp. */
    protected JournalVoucherLine() {
        this.accountCode = "";
        this.debit = BigDecimal.ZERO;
        this.credit = BigDecimal.ZERO;
    }

    JournalVoucherLine(JournalVoucher journalVoucher, int lineNo, LedgerLine line) {
        this.journalVoucher = Objects.requireNonNull(journalVoucher, "journalVoucher");
        this.lineNo = lineNo;
        this.accountCode = "";
        this.debit = BigDecimal.ZERO;
        this.credit = BigDecimal.ZERO;
        change(line);
    }

    @Override
    public String documentType() {
        return JournalVoucher.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return journalVoucher.requireId();
    }

    /** Đổi nội dung dòng (số dòng giữ nguyên); người gọi đã kiểm dòng đúng dạng ({@code GeneralLedger.requireWellFormed}). */
    void change(LedgerLine line) {
        this.accountCode = line.accountCode().strip();
        this.debit = Amounts.vnd(line.debit());
        this.credit = Amounts.vnd(line.credit());
        this.description = line.description();
        this.partnerType = line.partnerType();
        this.partnerId = line.partnerId();
        this.orgUnitId = line.orgUnitId();
        ForeignAmount foreign = line.foreign();
        this.currency = foreign == null ? null : foreign.currency();
        // Chuẩn hóa scale như cột (dạng đã được GeneralLedger.requireWellFormed kiểm nên không cần làm tròn).
        this.fxAmount = foreign == null ? null : foreign.amount().setScale(3);
        this.fxRate = foreign == null ? null : foreign.rate().setScale(4);
        this.productionOrderId = line.productionOrderId();
    }

    /** Dòng dưới dạng đầu vào của sổ cái. */
    public LedgerLine toLedgerLine() {
        String code = currency;
        BigDecimal amount = fxAmount;
        BigDecimal rate = fxRate;
        ForeignAmount foreign =
                code == null || amount == null || rate == null ? null : new ForeignAmount(code, amount, rate);
        return new LedgerLine(
                accountCode,
                debit,
                credit,
                description,
                partnerType,
                partnerId,
                orgUnitId,
                null,
                foreign,
                productionOrderId);
    }

    public int getLineNo() {
        return lineNo;
    }

    public String getAccountCode() {
        return accountCode;
    }

    public BigDecimal getDebit() {
        return debit;
    }

    public BigDecimal getCredit() {
        return credit;
    }

    public @Nullable String getDescription() {
        return description;
    }

    public @Nullable PartnerType getPartnerType() {
        return partnerType;
    }

    public @Nullable UUID getPartnerId() {
        return partnerId;
    }

    public @Nullable UUID getOrgUnitId() {
        return orgUnitId;
    }

    public @Nullable String getCurrency() {
        return currency;
    }

    public @Nullable BigDecimal getFxAmount() {
        return fxAmount;
    }

    public @Nullable BigDecimal getFxRate() {
        return fxRate;
    }

    public @Nullable UUID getProductionOrderId() {
        return productionOrderId;
    }

    /** Nội dung của dòng trong mã băm của phiếu (giá trị đã chuẩn hóa scale như cột). */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("accountCode", accountCode);
        content.put("debit", debit);
        content.put("credit", credit);
        content.put("description", description);
        content.put("partnerType", partnerType);
        content.put("partnerId", partnerId);
        content.put("orgUnitId", orgUnitId);
        if (currency != null) {
            // Chỉ dòng ngoại tệ mới có ba khóa: băm của phiếu VND đã ghi sổ trước ADR 0041 không đổi.
            content.put("currency", currency);
            content.put("fxAmount", fxAmount);
            content.put("fxRate", fxRate);
        }
        if (productionOrderId != null) {
            // Như trên: phiếu ghi sổ trước GĐ 3 giữ nguyên mã băm.
            content.put("productionOrderId", productionOrderId);
        }
        return content;
    }
}
