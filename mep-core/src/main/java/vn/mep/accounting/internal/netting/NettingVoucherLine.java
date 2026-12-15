package vn.mep.accounting.internal.netting;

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
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng của {@link NettingVoucher}, ánh xạ {@code acc.netting_voucher_line}: một khoản mở phải thu ({@code CUSTOMER}, 131 bên
 * Nợ) hoặc phải trả ({@code SUPPLIER}, 331 bên Có) và số bù trừ của nó; tài khoản chép từ khoản mở lúc lập. Chỉ đổi qua
 * {@link NettingVoucher#replaceLines}.
 */
@Entity
@Table(schema = "acc", name = "netting_voucher_line")
@AuditTrail
public class NettingVoucherLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng. */
    record Content(UUID openItemId, PartnerType partnerType, String accountCode, BigDecimal amount) {

        Content {
            Objects.requireNonNull(openItemId, "openItemId");
            Objects.requireNonNull(partnerType, "partnerType");
            Objects.requireNonNull(accountCode, "accountCode");
            Objects.requireNonNull(amount, "amount");
        }

        boolean receivable() {
            return partnerType == PartnerType.CUSTOMER;
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "netting_voucher_id", nullable = false, updatable = false)
    private NettingVoucher nettingVoucher;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "open_item_id", nullable = false)
    private UUID openItemId;

    @Enumerated(EnumType.STRING)
    @Column(name = "partner_type", nullable = false)
    private PartnerType partnerType;

    @Column(name = "account_code", nullable = false, length = 20)
    private String accountCode;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    /** Dành cho JPA: Hibernate gán {@code nettingVoucher} từ cột {@code netting_voucher_id} khi nạp. */
    protected NettingVoucherLine() {
        this.openItemId = new UUID(0, 0);
        this.partnerType = PartnerType.CUSTOMER;
        this.accountCode = "";
        this.amount = BigDecimal.ZERO;
    }

    NettingVoucherLine(NettingVoucher nettingVoucher, int lineNo, Content content) {
        this.nettingVoucher = Objects.requireNonNull(nettingVoucher, "nettingVoucher");
        this.lineNo = lineNo;
        this.openItemId = content.openItemId();
        this.partnerType = content.partnerType();
        this.accountCode = content.accountCode();
        this.amount = Amounts.vnd(content.amount());
    }

    @Override
    public String documentType() {
        return NettingVoucher.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return nettingVoucher.requireId();
    }

    void change(Content content) {
        this.openItemId = content.openItemId();
        this.partnerType = content.partnerType();
        this.accountCode = content.accountCode();
        this.amount = Amounts.vnd(content.amount());
    }

    Content content() {
        return new Content(openItemId, partnerType, accountCode, amount);
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getOpenItemId() {
        return openItemId;
    }

    public PartnerType getPartnerType() {
        return partnerType;
    }

    public String getAccountCode() {
        return accountCode;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    /** Nội dung của dòng trong mã băm của chứng từ. */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("openItemId", openItemId);
        content.put("partnerType", partnerType);
        content.put("accountCode", accountCode);
        content.put("amount", amount);
        return content;
    }
}
