package vn.mep.accounting.internal.posting;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Dòng của {@link PostingRule}, ánh xạ {@code acc.posting_rule_line}; chỉ đổi qua {@link PostingRule#change}. */
@Entity
@Table(schema = "acc", name = "posting_rule_line")
@AuditTrail
public class PostingRuleLine extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "posting_rule_id", nullable = false, updatable = false)
    private PostingRule postingRule;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "side", nullable = false)
    private PostingSide side;

    @Column(name = "account_code", length = 20)
    private @Nullable String accountCode;

    @Column(name = "account_field", length = 100)
    private @Nullable String accountField;

    @Column(name = "amount_field", nullable = false, length = 100)
    private String amountField;

    @Column(name = "foreach_field", length = 100)
    private @Nullable String foreachField;

    @Enumerated(EnumType.STRING)
    @Column(name = "partner_type")
    private @Nullable PartnerType partnerType;

    @Column(name = "partner_field", length = 100)
    private @Nullable String partnerField;

    @Column(name = "org_unit_field", length = 100)
    private @Nullable String orgUnitField;

    @Column(name = "settle_doc_type", length = 30)
    private @Nullable String settleDocType;

    @Column(name = "settle_doc_field", length = 100)
    private @Nullable String settleDocField;

    @Column(name = "production_order_field", length = 100)
    private @Nullable String productionOrderField;

    /** Dành cho JPA: Hibernate gán {@code postingRule} từ cột {@code posting_rule_id} khi nạp. */
    protected PostingRuleLine() {
        this.side = PostingSide.DEBIT;
        this.amountField = "";
    }

    PostingRuleLine(PostingRule postingRule, int lineNo, PostingRuleLineSpec spec) {
        this.postingRule = Objects.requireNonNull(postingRule, "postingRule");
        this.lineNo = lineNo;
        this.side = spec.side();
        this.amountField = spec.amountField();
        change(spec);
    }

    void change(PostingRuleLineSpec spec) {
        this.side = spec.side();
        this.accountCode = spec.accountCode();
        this.accountField = spec.accountField();
        this.amountField = spec.amountField();
        this.foreachField = spec.foreachField();
        this.partnerType = spec.partnerType();
        this.partnerField = spec.partnerField();
        this.orgUnitField = spec.orgUnitField();
        this.settleDocType = spec.settleDocType();
        this.settleDocField = spec.settleDocField();
        this.productionOrderField = spec.productionOrderField();
    }

    PostingRuleLineSpec toSpec() {
        return new PostingRuleLineSpec(
                side,
                accountCode,
                accountField,
                amountField,
                foreachField,
                partnerType,
                partnerField,
                orgUnitField,
                settleDocType,
                settleDocField,
                productionOrderField);
    }

    public int getLineNo() {
        return lineNo;
    }
}
