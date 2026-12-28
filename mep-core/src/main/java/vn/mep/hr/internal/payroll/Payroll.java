package vn.mep.hr.internal.payroll;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.BatchSize;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Bảng lương của một pháp nhân trong một tháng, ánh xạ {@code hr.payroll}: chứng từ {@value #DOCUMENT_TYPE}, số {@code BL-<năm>-<6 chữ số>}, lưu
 * {@code R10}, tách nhiệm {@code FULL}, bắt buộc có luồng duyệt (ADR 0058). Ngày chứng từ là ngày cuối tháng lương.
 * <p>
 * Người dùng sửa phần đầu, số nhập tay và yêu cầu tính; kết quả ({@link Result}) do {@link PayrollRunner} ở core-worker ghi bằng JDBC nên ở đây
 * chỉ đọc: việc của worker không vào lịch sử sửa chứng từ.
 */
@Entity
@Table(schema = "hr", name = "payroll")
@AuditTrail
public class Payroll extends DocumentEntity {

    public static final String DOCUMENT_TYPE = "PAYROLL";

    /** Phần đầu. */
    public record Header(
            UUID orgUnitId,
            YearMonth month,
            LocalDate payDate,
            @Nullable String note) {}

    /** Tình trạng tính. */
    public enum CalcStatus {
        /** Chưa yêu cầu tính lần nào. */
        NONE,
        /** Đã yêu cầu, core-worker chưa xong. */
        REQUESTED,
        DONE
    }

    @Column(name = "pay_month", nullable = false)
    private LocalDate payMonth = LocalDate.EPOCH;

    @Column(name = "pay_date", nullable = false)
    private LocalDate payDate = LocalDate.EPOCH;

    @Column(name = "note")
    private @Nullable String note;

    @Column(name = "calc_request_no", nullable = false)
    private int calcRequestNo;

    @Column(name = "calc_requested_at")
    private @Nullable Instant calcRequestedAt;

    @Embedded
    private PayrollTotals result = new PayrollTotals();

    @OneToMany(mappedBy = "payroll", cascade = CascadeType.ALL, orphanRemoval = true)
    @BatchSize(size = 100)
    private List<PayrollInput> inputs = new ArrayList<>();

    @OneToMany(mappedBy = "payroll", cascade = CascadeType.ALL, orphanRemoval = true)
    @BatchSize(size = 100)
    private List<PayrollOverride> overrides = new ArrayList<>();

    /** Dành cho JPA. */
    protected Payroll() {}

    Payroll(Header header) {
        super(header.orgUnitId(), header.month().atEndOfMonth(), RetentionClass.R10);
        this.payMonth = header.month().atDay(1);
        this.payDate = header.payDate();
        this.note = header.note();
    }

    /** Phiếu đảo nháp của bảng lương đã ghi sổ: cùng pháp nhân, tháng, ngày; số tổng và dòng chi phí chép bằng {@link PayrollPosting}. */
    static Payroll reversalOf(Payroll original, String note) {
        Payroll reversal =
                new Payroll(new Header(original.getOrgUnitId(), original.getMonth(), original.getPayDate(), note));
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    /** Sửa phần không định danh; pháp nhân và tháng cố định từ lúc lập. */
    void change(LocalDate newPayDate, @Nullable String newNote) {
        requireDraft();
        this.payDate = newPayDate;
        this.note = newNote;
    }

    /** Thay cả bộ số nhập: dòng cùng người, cùng khoản sửa tại chỗ để nhật ký chỉ ghi dòng thật sự đổi. */
    void replaceInputs(List<PayrollInput.Content> contents) {
        requireDraft();
        Map<PayrollInput.Key, PayrollInput> old = new HashMap<>();
        inputs.forEach(input -> old.put(input.content().key(), input));
        for (PayrollInput.Content content : contents) {
            PayrollInput input = old.remove(content.key());
            if (input == null) {
                inputs.add(new PayrollInput(this, content));
            } else {
                input.change(content);
            }
        }
        inputs.removeAll(old.values());
    }

    void replaceOverrides(List<PayrollOverride.Content> contents) {
        requireDraft();
        Map<UUID, PayrollOverride> old = new HashMap<>();
        overrides.forEach(override -> old.put(override.content().employeeId(), override));
        for (PayrollOverride.Content content : contents) {
            PayrollOverride override = old.remove(content.employeeId());
            if (override == null) {
                overrides.add(new PayrollOverride(this, content));
            } else {
                override.change(content);
            }
        }
        overrides.removeAll(old.values());
    }

    /** Ghi một yêu cầu tính mới; yêu cầu trước còn chạy thì kết quả của nó bị bỏ. */
    int requestCalculation(Instant at) {
        requireDraft();
        this.calcRequestedAt = at;
        return ++calcRequestNo;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "BL";
    }

    @Override
    public String permissionBase() {
        return "hr.payroll";
    }

    @Override
    public @Nullable String documentSummary() {
        return note;
    }

    /** Tiền lương: không lên danh sách chung (TK-213). */
    @Override
    public boolean confidentialAmount() {
        return true;
    }

    @Override
    public boolean requiresConfiguredFlow() {
        return true;
    }

    @Override
    public BigDecimal approvalAmount() {
        return result.getGross();
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("payMonth", payMonth);
        content.put("payDate", payDate);
        content.put("note", note);
        content.put("reversalOfId", getReversalOfId());
        content.put("sourceHash", result.getSourceHash());
        content.put("headcount", result.getHeadcount());
        content.put("gross", result.getGross().toPlainString());
        content.put("employeeInsurance", result.getEmployeeInsurance().toPlainString());
        content.put("incomeTax", result.getIncomeTax().toPlainString());
        content.put("otherDeductions", result.getOtherDeductions().toPlainString());
        content.put("net", result.getNet().toPlainString());
        content.put("employerCost", result.getEmployerCost().toPlainString());
        return content;
    }

    public boolean isReversal() {
        return getReversalOfId() != null;
    }

    public YearMonth getMonth() {
        return YearMonth.from(payMonth);
    }

    public LocalDate getPayDate() {
        return payDate;
    }

    public @Nullable String getNote() {
        return note;
    }

    public int getCalcRequestNo() {
        return calcRequestNo;
    }

    public @Nullable Instant getCalcRequestedAt() {
        return calcRequestedAt;
    }

    public CalcStatus getCalcStatus() {
        if (calcRequestNo == 0) {
            return CalcStatus.NONE;
        }
        return result.getCalculatedNo() == calcRequestNo ? CalcStatus.DONE : CalcStatus.REQUESTED;
    }

    /** Số tổng của lần tính gần nhất đã xong. */
    public PayrollTotals getResult() {
        return result;
    }

    /** Số nhập theo nhân viên rồi theo khoản. */
    public List<PayrollInput.Content> inputs() {
        return inputs.stream()
                .map(PayrollInput::content)
                .sorted(Comparator.comparing(PayrollInput.Content::employeeId)
                        .thenComparing(PayrollInput.Content::componentCode))
                .toList();
    }

    public List<PayrollOverride.Content> overrides() {
        return overrides.stream()
                .map(PayrollOverride::content)
                .sorted(Comparator.comparing(PayrollOverride.Content::employeeId))
                .toList();
    }
}
