package vn.mep.accounting.internal.tax;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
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
 * Chứng từ thuế thu nhập doanh nghiệp, ánh xạ {@code acc.income_tax_run} (ADR 0071): loại {@value #DOCUMENT_TYPE}, số {@code TNDN-<năm>-<6 chữ số>}
 * cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, ngày là cuối quý hoặc 31/12. Số do {@link IncomeTax} tính ({@link #apply}); phiếu đảo mang
 * đúng số của chứng từ gốc và không sửa được.
 */
@Entity
@Table(schema = "acc", name = "income_tax_run")
@AuditTrail
public class IncomeTaxRun extends DocumentEntity {

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "INCOME_TAX_RUN";

    /** Số chữ số lẻ của thuế suất và phần trăm giảm. */
    static final int PERCENT_SCALE = 2;

    @Column(name = "fiscal_year", nullable = false, updatable = false)
    private int fiscalYear;

    /** Quý 1–4; {@code null} là chứng từ năm. */
    @Column(name = "quarter", updatable = false)
    private @Nullable Integer quarter;

    @Column(name = "expense_account", nullable = false, length = 20)
    private String expenseAccount = "";

    @Column(name = "payable_account", nullable = false, length = 20)
    private String payableAccount = "";

    @Column(name = "ledger_profit", nullable = false, precision = 19, scale = 0)
    private BigDecimal ledgerProfit = BigDecimal.ZERO;

    @Column(name = "prior_profit", nullable = false, precision = 19, scale = 0)
    private BigDecimal priorProfit = BigDecimal.ZERO;

    @Column(name = "prior_profit_reason", length = 500)
    private @Nullable String priorProfitReason;

    @Column(name = "income_before_loss", nullable = false, precision = 19, scale = 0)
    private BigDecimal incomeBeforeLoss = BigDecimal.ZERO;

    @Column(name = "loss_used", nullable = false, precision = 19, scale = 0)
    private BigDecimal lossUsed = BigDecimal.ZERO;

    @Column(name = "taxable_income", nullable = false, precision = 19, scale = 0)
    private BigDecimal taxableIncome = BigDecimal.ZERO;

    @Column(name = "previous_revenue", precision = 19, scale = 0)
    private @Nullable BigDecimal previousRevenue;

    @Column(name = "suggested_rate", precision = 5, scale = PERCENT_SCALE)
    private @Nullable BigDecimal suggestedRate;

    @Column(name = "tax_rate", nullable = false, precision = 5, scale = PERCENT_SCALE)
    private BigDecimal taxRate = BigDecimal.ZERO;

    @Column(name = "rate_reason", length = 500)
    private @Nullable String rateReason;

    @Column(name = "reduction_percent", nullable = false, precision = 5, scale = PERCENT_SCALE)
    private BigDecimal reductionPercent = BigDecimal.ZERO;

    @Column(name = "reduction_reason", length = 500)
    private @Nullable String reductionReason;

    @Column(name = "cumulative_tax", nullable = false, precision = 19, scale = 0)
    private BigDecimal cumulativeTax = BigDecimal.ZERO;

    @Column(name = "booked_tax", nullable = false, precision = 19, scale = 0)
    private BigDecimal bookedTax = BigDecimal.ZERO;

    @Column(name = "booked_outside", nullable = false, precision = 19, scale = 0)
    private BigDecimal bookedOutside = BigDecimal.ZERO;

    @Column(name = "booked_outside_reason", length = 500)
    private @Nullable String bookedOutsideReason;

    @Column(name = "outside_expense", nullable = false, precision = 19, scale = 0)
    private BigDecimal outsideExpense = BigDecimal.ZERO;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount = BigDecimal.ZERO;

    @Column(name = "description", nullable = false)
    private String description = "";

    /** Dòng nhập tay; nạp lười, lưu và xóa theo chứng từ. */
    @OneToMany(mappedBy = "incomeTaxRun", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<IncomeTaxRunItem> items = new ArrayList<>();

    /** Dành cho JPA. */
    protected IncomeTaxRun() {}

    IncomeTaxRun(UUID orgUnitId, int fiscalYear, @Nullable Integer quarter) {
        super(orgUnitId, dateOf(fiscalYear, quarter), RetentionClass.R10);
        this.fiscalYear = fiscalYear;
        this.quarter = quarter;
    }

    /** Ngày chứng từ: cuối quý, hoặc 31/12 với chứng từ năm. */
    static LocalDate dateOf(int fiscalYear, @Nullable Integer quarter) {
        return YearMonth.of(fiscalYear, quarter == null ? 12 : quarter * 3).atEndOfMonth();
    }

    /** Phiếu đảo nháp của {@code original}: cùng ngày, cùng số. Người gọi đã kiểm phiếu gốc. */
    static IncomeTaxRun reversalOf(IncomeTaxRun original, String description) {
        IncomeTaxRun reversal = new IncomeTaxRun(original.getOrgUnitId(), original.fiscalYear, original.quarter);
        reversal.describe(original.expenseAccount, original.payableAccount, description);
        reversal.apply(original.inputs(), original.ledger());
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "TNDN";
    }

    @Override
    public String permissionBase() {
        return "accounting.income-tax";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    /** Giá trị chọn luồng duyệt theo hạn mức: giá trị tuyệt đối của số ghi kỳ này. */
    @Override
    public BigDecimal approvalAmount() {
        return amount.abs();
    }

    /** Thứ tự của kỳ trong năm: quý 1–4, chứng từ năm là 5. */
    int periodOrder() {
        return orderOf(quarter);
    }

    static int orderOf(@Nullable Integer quarter) {
        return quarter == null ? 5 : quarter;
    }

    void describe(String newExpenseAccount, String newPayableAccount, String newDescription) {
        requireDraft();
        this.expenseAccount = newExpenseAccount;
        this.payableAccount = newPayableAccount;
        this.description = newDescription;
    }

    /** Đặt phần kế toán nhập và phần lấy từ sổ, rồi tính lại mọi số của chứng từ nháp. */
    void apply(IncomeTax.Inputs inputs, IncomeTax.Ledger ledger) {
        requireDraft();
        this.priorProfit = inputs.priorProfit();
        this.priorProfitReason = inputs.priorProfitReason();
        this.taxRate = percent(inputs.taxRate());
        this.rateReason = inputs.rateReason();
        this.reductionPercent = percent(inputs.reductionPercent());
        this.reductionReason = inputs.reductionReason();
        this.bookedOutside = inputs.bookedOutside();
        this.bookedOutsideReason = inputs.bookedOutsideReason();
        this.ledgerProfit = ledger.profit();
        this.bookedTax = ledger.bookedTax();
        this.outsideExpense = ledger.outsideExpense();
        this.previousRevenue = ledger.previousRevenue();
        this.suggestedRate = ledger.suggestedRate() == null ? null : percent(ledger.suggestedRate());
        IncomeTax.Result result = IncomeTax.compute(inputs, ledger);
        this.incomeBeforeLoss = result.incomeBeforeLoss();
        this.lossUsed = result.lossUsed();
        this.taxableIncome = result.taxableIncome();
        this.cumulativeTax = result.cumulativeTax();
        this.amount = result.amount();
        replaceItems(inputs.items());
    }

    /** Không làm tròn: người gọi đã kiểm số chữ số lẻ. */
    private static BigDecimal percent(BigDecimal value) {
        return value.setScale(PERCENT_SCALE);
    }

    private void replaceItems(List<IncomeTax.Item> newItems) {
        List<IncomeTaxRunItem> current = new ArrayList<>(sortedItems());
        for (int i = 0; i < newItems.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newItems.get(i));
            } else {
                items.add(new IncomeTaxRunItem(this, i + 1, newItems.get(i)));
            }
        }
        for (int i = newItems.size(); i < current.size(); i++) {
            items.remove(current.get(i));
        }
    }

    IncomeTax.Inputs inputs() {
        return new IncomeTax.Inputs(
                itemContents(),
                priorProfit,
                priorProfitReason,
                taxRate,
                rateReason,
                reductionPercent,
                reductionReason,
                bookedOutside,
                bookedOutsideReason);
    }

    IncomeTax.Ledger ledger() {
        return new IncomeTax.Ledger(ledgerProfit, bookedTax, outsideExpense, previousRevenue, suggestedRate);
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("fiscalYear", fiscalYear);
        content.put("quarter", quarter);
        content.put("expenseAccount", expenseAccount);
        content.put("payableAccount", payableAccount);
        content.put("ledgerProfit", ledgerProfit);
        content.put("priorProfit", priorProfit);
        content.put("priorProfitReason", priorProfitReason);
        content.put("incomeBeforeLoss", incomeBeforeLoss);
        content.put("lossUsed", lossUsed);
        content.put("taxableIncome", taxableIncome);
        content.put("previousRevenue", previousRevenue);
        content.put("suggestedRate", suggestedRate);
        content.put("taxRate", taxRate);
        content.put("rateReason", rateReason);
        content.put("reductionPercent", reductionPercent);
        content.put("reductionReason", reductionReason);
        content.put("cumulativeTax", cumulativeTax);
        content.put("bookedTax", bookedTax);
        content.put("bookedOutside", bookedOutside);
        content.put("bookedOutsideReason", bookedOutsideReason);
        content.put("outsideExpense", outsideExpense);
        content.put("amount", amount);
        content.put("description", description);
        content.put("reversalOfId", getReversalOfId());
        content.put(
                "items",
                sortedItems().stream().map(IncomeTaxRunItem::contentForHash).toList());
        return content;
    }

    /** Dòng nhập tay theo số dòng (chỉ đọc). */
    List<IncomeTaxRunItem> sortedItems() {
        List<IncomeTaxRunItem> sorted = new ArrayList<>(items);
        sorted.sort(Comparator.comparingInt(IncomeTaxRunItem::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    List<IncomeTax.Item> itemContents() {
        return sortedItems().stream().map(IncomeTaxRunItem::content).toList();
    }

    public int getFiscalYear() {
        return fiscalYear;
    }

    public @Nullable Integer getQuarter() {
        return quarter;
    }

    public String getExpenseAccount() {
        return expenseAccount;
    }

    public String getPayableAccount() {
        return payableAccount;
    }

    public BigDecimal getIncomeBeforeLoss() {
        return incomeBeforeLoss;
    }

    public BigDecimal getLossUsed() {
        return lossUsed;
    }

    public BigDecimal getTaxableIncome() {
        return taxableIncome;
    }

    public BigDecimal getCumulativeTax() {
        return cumulativeTax;
    }

    /** Số ghi kỳ này: dương là Nợ 82111 / Có 3334, âm là ngược lại. */
    public BigDecimal getAmount() {
        return amount;
    }

    public String getDescription() {
        return description;
    }
}
