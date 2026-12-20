package vn.mep.accounting.internal.vat;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng của {@link VatDeductionRun}, ánh xạ {@code acc.vat_deduction_run_line}: một cặp tài khoản khấu trừ (Nợ thuế GTGT đầu ra 33311,
 * Có thuế GTGT được khấu trừ 133) và số tiền. Chỉ đổi qua {@link VatDeductionRun#replaceLines}.
 */
@Entity
@Table(schema = "acc", name = "vat_deduction_run_line")
@AuditTrail
public class VatDeductionRunLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng. */
    record Content(String outputAccount, String inputAccount, BigDecimal amount) {

        Content {
            Objects.requireNonNull(outputAccount, "outputAccount");
            Objects.requireNonNull(inputAccount, "inputAccount");
            Objects.requireNonNull(amount, "amount");
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vat_deduction_run_id", nullable = false, updatable = false)
    private VatDeductionRun vatDeductionRun;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "output_account", nullable = false, length = 20)
    private String outputAccount;

    @Column(name = "input_account", nullable = false, length = 20)
    private String inputAccount;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    /** Dành cho JPA: Hibernate gán {@code vatDeductionRun} từ cột {@code vat_deduction_run_id} khi nạp. */
    protected VatDeductionRunLine() {
        this.outputAccount = "";
        this.inputAccount = "";
        this.amount = BigDecimal.ZERO;
    }

    VatDeductionRunLine(VatDeductionRun vatDeductionRun, int lineNo, Content content) {
        this.vatDeductionRun = Objects.requireNonNull(vatDeductionRun, "vatDeductionRun");
        this.lineNo = lineNo;
        this.outputAccount = content.outputAccount();
        this.inputAccount = content.inputAccount();
        this.amount = Amounts.vnd(content.amount());
    }

    @Override
    public String documentType() {
        return VatDeductionRun.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return vatDeductionRun.requireId();
    }

    void change(Content content) {
        this.outputAccount = content.outputAccount();
        this.inputAccount = content.inputAccount();
        this.amount = Amounts.vnd(content.amount());
    }

    Content content() {
        return new Content(outputAccount, inputAccount, amount);
    }

    public int getLineNo() {
        return lineNo;
    }

    public String getOutputAccount() {
        return outputAccount;
    }

    public String getInputAccount() {
        return inputAccount;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    /** Nội dung của dòng trong mã băm của chứng từ. */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("outputAccount", outputAccount);
        content.put("inputAccount", inputAccount);
        content.put("amount", amount);
        return content;
    }
}
